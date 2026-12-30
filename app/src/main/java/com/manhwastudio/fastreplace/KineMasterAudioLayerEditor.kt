package com.manhwakings.fastreplace

import java.io.ByteArrayOutputStream

/**
 * Conservative editor for an audio layer already saved by KineMaster.
 * It never synthesizes a new layer: at least one existing audio layer is required.
 * When several exist, the earliest is reused and the remaining audio timeline records are removed.
 * Unknown protobuf fields and the selected saved asset URI/ID are preserved byte-for-byte.
 */
internal object KineMasterAudioLayerEditor {
    data class Result(
        val projectBytes: ByteArray,
        val assetEntry: String,
        val timelineStartMs: Long,
        val timelineEndMs: Long,
        val sourceDurationMs: Long,
        val removedAudioLayers: Int,
        val removedAudioAssets: Set<String>
    )

    private data class Field(
        val number: Int,
        val wire: Int,
        val start: Int,
        val end: Int,
        val payloadStart: Int = -1,
        val payloadEnd: Int = -1,
        val value: Long? = null
    )

    /**
     * The saved KineMaster asset URI includes a filename extension. Replacing its bytes
     * with a different container/codec while keeping that extension can make the project
     * unreadable, so reject mismatches instead of silently exporting a risky archive.
     */
    fun requireCompatibleAudioFormat(assetEntry: String, mimeType: String?, sourceName: String?) {
        val assetExtension = assetEntry.substringAfterLast('.', "").lowercase()
        val sourceExtension = sourceName.orEmpty().substringAfterLast('.', "").lowercase()
        val mime = mimeType.orEmpty().substringBefore(';').trim().lowercase()
        val compatibleMimes = when (assetExtension) {
            "mp3" -> setOf("audio/mpeg", "audio/mp3")
            "m4a", "mp4" -> setOf("audio/mp4", "audio/m4a", "audio/x-m4a")
            "wav" -> setOf("audio/wav", "audio/x-wav", "audio/wave")
            "aac" -> setOf("audio/aac", "audio/x-aac")
            "ogg", "oga" -> setOf("audio/ogg", "application/ogg")
            "flac" -> setOf("audio/flac", "audio/x-flac")
            "amr" -> setOf("audio/amr", "audio/3gpp")
            else -> emptySet()
        }
        require(compatibleMimes.isNotEmpty()) {
            "امتداد ملف الصوت داخل القالب غير مدعوم: .$assetExtension"
        }
        require(mime in compatibleMimes || (mime.isBlank() && sourceExtension == assetExtension)) {
            "صيغة التسجيل الجديد لا تطابق صيغة مسار الصوت المحفوظ داخل القالب (.$assetExtension). اختر تسجيلاً بنفس الصيغة لتجنب تلف المشروع."
        }
    }

    fun retimeExistingAudio(
        projectBytes: ByteArray,
        timelineStartMs: Long,
        sourceDurationMs: Long
    ): Result {
        require(timelineStartMs >= 0L) { "بداية الصوت غير صالحة." }
        require(sourceDurationMs > 0L) { "مدة ملف الصوت غير صالحة." }
        val timelineEndMs = Math.addExact(timelineStartMs, sourceDurationMs)
        require(projectBytes.size >= 16) { "ملف المشروع الداخلي قصير جداً." }
        require(
            projectBytes[0] == 0xF3.toByte() && projectBytes[1] == 0x4B.toByte() &&
                projectBytes[2] == 0x4D.toByte() && projectBytes[3] == 0xEA.toByte()
        ) { "صيغة ملف KineMaster غير معروفة." }

        var position = 8
        var timelineSeen = false
        var result: Result? = null
        val output = ByteArrayOutputStream(projectBytes.size)
        output.write(projectBytes, 0, 8)
        while (position < projectBytes.size) {
            require(position + 8 <= projectBytes.size) { "بيانات حاوية المشروع غير مكتملة." }
            val tag = String(projectBytes, position, 4, Charsets.US_ASCII)
            val length = readInt(projectBytes, position + 4)
            val payloadStart = position + 8
            val payloadEnd = payloadStart.toLong() + length.toLong()
            require(length >= 0 && payloadEnd <= projectBytes.size) { "حجم جزء المشروع غير صالح." }
            val end = payloadEnd.toInt()
            if (tag == "TLIN") {
                require(!timelineSeen) { "أكثر من جزء TLIN غير مدعوم." }
                timelineSeen = true
                val timeline = projectBytes.copyOfRange(payloadStart, end)
                val fields = parse(timeline)
                val audioFields = fields.filter { field ->
                    field.number == 2 && field.wire == 2 &&
                        parse(timeline.copyOfRange(field.payloadStart, field.payloadEnd))
                            .firstOrNull { it.number == 3 && it.wire == 0 }?.value == 3L
                }
                require(audioFields.isNotEmpty()) {
                    "القالب لا يحتوي على مسار صوت محفوظ يمكن إعادة استخدامه. لم تتم إضافة طبقة جديدة لأن صيغة KineMaster غير مؤكدة."
                }
                // Reuse the earliest saved audio layer as the structural template.
                // Other audio layer records are omitted when replacing narration.
                val audioCandidates = audioFields.map { field ->
                    val candidateLayer = timeline.copyOfRange(field.payloadStart, field.payloadEnd)
                    val candidateMetaField = parse(candidateLayer).firstOrNull {
                        it.number == 6 && it.wire == 2
                    } ?: error("بيانات طبقة صوت غير موجودة.")
                    val candidateMetadata = candidateLayer.copyOfRange(
                        candidateMetaField.payloadStart, candidateMetaField.payloadEnd
                    )
                    val candidateStart = parse(candidateMetadata).firstOrNull {
                        it.number == 101 && it.wire == 0
                    }?.value ?: error("بداية مسار صوت غير موجودة.")
                    Triple(field, candidateLayer, candidateStart)
                }
                val selectedAudio = audioCandidates.minBy { it.third }
                val audioField = selectedAudio.first
                val layer = selectedAudio.second
                val layerFields = parse(layer)
                val metadataFields = layerFields.filter { it.number == 6 && it.wire == 2 }
                require(metadataFields.size == 1) { "بيانات طبقة الصوت غير فريدة." }
                val metadataField = metadataFields.single()
                val metadata = layer.copyOfRange(metadataField.payloadStart, metadataField.payloadEnd)
                val metaFields = parse(metadata)
                fun requiredValue(number: Int): Long {
                    val found = metaFields.filter { it.number == number && it.wire == 0 }
                    require(found.size == 1) { "حقل صوتي مطلوب غير فريد أو مفقود: $number" }
                    return found.single().value ?: error("قيمة حقل صوتي غير صالحة.")
                }
                requiredValue(101); requiredValue(102); requiredValue(106)
                val uriFields = metaFields.filter { it.number == 112 && it.wire == 2 }
                require(uriFields.size == 1) { "مسار ملف الصوت غير فريد أو مفقود." }
                val selectedAssetEntry = assetEntryFromLayer(layer)
                    ?: error("مسار ملف الصوت المحفوظ غير صالح.")
                // Only remove an old audio file when no retained timeline layer references it.
                // Some KineMaster templates may share one archive asset between multiple layers.
                val retainedAssetEntries = fields
                    .filter { it.number == 2 && it.wire == 2 && (it !in audioFields || it == audioField) }
                    .mapNotNull { field ->
                        assetEntryFromLayer(timeline.copyOfRange(field.payloadStart, field.payloadEnd))
                    }.toSet()
                val removedAudioAssets = audioCandidates
                    .filter { it.first != audioField }
                    .mapNotNull { assetEntryFromLayer(it.second) }
                    .toSet() - retainedAssetEntries

                // 107/108 trim the start and end of the source: they belong to the old recording.
                val replacements = mutableMapOf(
                    101 to timelineStartMs,
                    102 to timelineEndMs,
                    106 to sourceDurationMs
                )
                for (trim in listOf(107, 108)) {
                    if (metaFields.count { it.number == trim && it.wire == 0 } == 1) replacements[trim] = 0L
                }
                val changedMetadata = resetEnvelope(rewrite(metadata, replacements), sourceDurationMs)
                val changedLayer = replaceLengthField(layer, metadataField, changedMetadata)
                val changedTimelineOut = ByteArrayOutputStream(timeline.size)
                fields.forEach { field ->
                    when {
                        field == audioField -> {
                            writeVarint(changedTimelineOut, ((field.number shl 3) or 2).toLong())
                            writeVarint(changedTimelineOut, changedLayer.size.toLong())
                            changedTimelineOut.write(changedLayer)
                        }
                        field in audioFields -> Unit
                        else -> changedTimelineOut.write(timeline, field.start, field.end - field.start)
                    }
                }
                val changedTimeline = changedTimelineOut.toByteArray()
                writeChunk(output, tag, changedTimeline)
                result = Result(
                    ByteArray(0), selectedAssetEntry, timelineStartMs, timelineEndMs,
                    sourceDurationMs, audioFields.size - 1, removedAudioAssets
                )
            } else {
                output.write(projectBytes, position, end - position)
            }
            position = end
        }
        require(timelineSeen && result != null) { "لم يتم العثور على جزء TLIN أو مسار صوت." }
        return result!!.copy(projectBytes = output.toByteArray())
    }

    /**
     * Fields 123 (times) and 124 (volumes) form the volume envelope. Keep the first and last
     * volume and span the new recording, instead of the old one.
     */
    private fun resetEnvelope(metadata: ByteArray, durationMs: Long): ByteArray {
        val fields = parse(metadata)
        val times = fields.firstOrNull { it.number == 123 && it.wire == 2 } ?: return metadata
        val volumes = fields.firstOrNull { it.number == 124 && it.wire == 2 } ?: return metadata
        if (volumes.payloadEnd - volumes.payloadStart < 1) return metadata
        val packedTimes = ByteArrayOutputStream().also {
            writeVarint(it, 0L)
            writeVarint(it, durationMs)
        }.toByteArray()
        val ends = byteArrayOf(metadata[volumes.payloadStart], metadata[volumes.payloadEnd - 1])
        val out = ByteArrayOutputStream(metadata.size + 8)
        fields.forEach { field ->
            val payload = when (field) {
                times -> packedTimes
                volumes -> ends
                else -> null
            }
            if (payload == null) out.write(metadata, field.start, field.end - field.start)
            else {
                writeVarint(out, ((field.number shl 3) or 2).toLong())
                writeVarint(out, payload.size.toLong())
                out.write(payload)
            }
        }
        return out.toByteArray()
    }

    private fun assetEntryFromLayer(layer: ByteArray): String? {
        val metadataField = parse(layer).firstOrNull { it.number == 6 && it.wire == 2 } ?: return null
        val metadata = layer.copyOfRange(metadataField.payloadStart, metadataField.payloadEnd)
        val uriField = parse(metadata).firstOrNull { it.number == 112 && it.wire == 2 } ?: return null
        val uri = String(metadata.copyOfRange(uriField.payloadStart, uriField.payloadEnd), Charsets.UTF_8)
        val prefix = "kmm://path-rel/contents%2F"
        if (!uri.startsWith(prefix)) return null
        val decoded = java.net.URLDecoder.decode(uri.removePrefix(prefix).replace("+", "%2B"), "UTF-8")
        require(decoded.isNotBlank() && !decoded.contains('/') && !decoded.contains('\\') &&
            decoded != "." && decoded != "..") { "اسم ملف صوتي غير آمن." }
        return "contents/$decoded"
    }

    private fun rewrite(data: ByteArray, replacements: Map<Int, Long>): ByteArray {
        val fields = parse(data)
        val out = ByteArrayOutputStream(data.size + 32)
        fields.forEach { field ->
            val value = replacements[field.number]
            if (value != null && field.wire == 0) {
                writeVarint(out, ((field.number shl 3) or 0).toLong())
                writeVarint(out, value)
            } else out.write(data, field.start, field.end - field.start)
        }
        require(replacements.keys.all { key -> fields.count { it.number == key && it.wire == 0 } == 1 }) {
            "تعذر تحديث حقول توقيت الصوت بأمان."
        }
        return out.toByteArray()
    }

    private fun replaceLengthField(data: ByteArray, field: Field, payload: ByteArray): ByteArray {
        require(field.wire == 2)
        val out = ByteArrayOutputStream(data.size + payload.size)
        out.write(data, 0, field.start)
        writeVarint(out, ((field.number shl 3) or 2).toLong())
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        out.write(data, field.end, data.size - field.end)
        return out.toByteArray()
    }

    private fun parse(data: ByteArray): List<Field> {
        val fields = mutableListOf<Field>()
        var p = 0
        while (p < data.size) {
            val start = p
            val key = readVarint(data, p); p = key.second
            val numberLong = key.first ushr 3
            val wire = (key.first and 7L).toInt()
            require(numberLong in 1L..536870911L) { "رقم حقل protobuf غير صالح." }
            val number = numberLong.toInt()
            var payloadStart = -1; var payloadEnd = -1; var value: Long? = null
            when (wire) {
                0 -> { val v = readVarint(data, p); value = v.first; p = v.second }
                1 -> { require(p.toLong() + 8 <= data.size); p += 8 }
                2 -> {
                    val size = readVarint(data, p); p = size.second
                    require(size.first <= Int.MAX_VALUE && p.toLong() + size.first <= data.size)
                    payloadStart = p; payloadEnd = p + size.first.toInt(); p = payloadEnd
                }
                5 -> { require(p.toLong() + 4 <= data.size); p += 4 }
                else -> error("نوع protobuf غير مدعوم: $wire")
            }
            fields += Field(number, wire, start, p, payloadStart, payloadEnd, value)
        }
        return fields
    }

    private fun readVarint(data: ByteArray, initial: Int): Pair<Long, Int> {
        var p = initial; var result = 0L; var shift = 0
        while (p < data.size && shift < 64) {
            val b = data[p++].toInt() and 0xFF
            if (shift == 63) require(b and 0xFE == 0) { "protobuf varint يتجاوز 64 بت." }
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result to p
            shift += 7
        }
        error("protobuf varint غير مكتمل.")
    }

    private fun writeVarint(out: ByteArrayOutputStream, raw: Long) {
        var value = raw
        while (value ushr 7 != 0L) {
            out.write(((value.toInt() and 0x7F) or 0x80))
            value = value ushr 7
        }
        out.write(value.toInt())
    }

    private fun writeChunk(out: ByteArrayOutputStream, tag: String, payload: ByteArray) {
        out.write(tag.toByteArray(Charsets.US_ASCII))
        writeInt(out, payload.size)
        out.write(payload)
    }

    private fun writeInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF); out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF); out.write(value and 0xFF)
    }

    private fun readInt(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
}
