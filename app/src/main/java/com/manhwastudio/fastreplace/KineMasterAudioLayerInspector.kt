package com.manhwakings.fastreplace

import java.net.URLDecoder

/**
 * Read-only inspection of KineMaster audio layers.
 *
 * Field meanings are limited to values observed in a KineMaster-saved
 * one-audio-layer reference project. This class intentionally does not
 * rewrite or synthesize audio layers.
 */
internal object KineMasterAudioLayerInspector {
    data class AudioLayer(
        val layerId: Long,
        val layerInstanceId: Long,
        val timelineStartMs: Long,
        val timelineEndMs: Long,
        val assetId: Long,
        val sourceDurationMs: Long,
        val assetEntry: String,
        val displayName: String
    ) {
        val timelineDurationMs: Long get() = timelineEndMs - timelineStartMs
    }

    private data class Field(
        val number: Int,
        val wire: Int,
        val value: Long? = null,
        val payload: ByteArray? = null
    )

    fun inspect(projectBytes: ByteArray): List<AudioLayer> {
        require(projectBytes.size >= 16) { "ملف المشروع الداخلي قصير جداً" }
        require(
            projectBytes[0] == 0xF3.toByte() &&
                projectBytes[1] == 0x4B.toByte() &&
                projectBytes[2] == 0x4D.toByte() &&
                projectBytes[3] == 0xEA.toByte()
        ) { "صيغة ملف KineMaster غير معروفة" }

        var position = 8
        var timeline: ByteArray? = null
        while (position < projectBytes.size) {
            require(position + 8 <= projectBytes.size) { "بيانات حاوية المشروع غير مكتملة" }
            val tag = String(projectBytes, position, 4, Charsets.US_ASCII)
            val length = readInt(projectBytes, position + 4)
            require(length >= 0 && position + 8L + length <= projectBytes.size) {
                "حجم جزء المشروع غير صالح"
            }
            val start = position + 8
            if (tag == "TLIN") {
                require(timeline == null) { "أكثر من جزء TLIN غير مدعوم" }
                timeline = projectBytes.copyOfRange(start, start + length)
            }
            position = start + length
        }

        val data = timeline ?: error("لم يتم العثور على جزء TLIN")
        return parseFields(data).mapNotNull { field ->
            if (field.number != 2 || field.wire != 2) return@mapNotNull null
            val layer = field.payload ?: error("بيانات طبقة غير صالحة")
            val layerFields = parseFields(layer)
            val type = layerFields.firstValue(3) ?: return@mapNotNull null
            if (type != 3L) return@mapNotNull null

            val metadata = layerFields.firstPayload(6)
                ?: error("طبقة الصوت لا تحتوي على بياناتها الوصفية")
            val meta = parseFields(metadata)
            val startMs = meta.firstValue(101)
                ?: error("حقل بداية طبقة الصوت غير موجود")
            val endMs = meta.firstValue(102)
                ?: error("حقل نهاية طبقة الصوت غير موجود")
            val assetId = meta.firstValue(105)
                ?: error("معرّف ملف الصوت غير موجود")
            val sourceDurationMs = meta.firstValue(106)
                ?: error("مدة مصدر الصوت غير موجودة")
            val encodedUri = meta.firstPayload(112)?.toString(Charsets.UTF_8)
                ?: error("مسار ملف الصوت غير موجود")
            val encodedName = meta.firstPayload(114)?.toString(Charsets.UTF_8).orEmpty()
            val match = Regex("kmm://path-rel/contents%2F(.+)$").matchEntire(encodedUri)
                ?: error("مسار ملف الصوت غير معروف")
            // URLDecoder treats '+' as a space, while URI paths treat it literally.
            val assetName = URLDecoder.decode(match.groupValues[1].replace("+", "%2B"), "UTF-8")
            require(assetName.isNotBlank() && !assetName.contains('/') && !assetName.contains('\\')) {
                "اسم ملف الصوت غير صالح"
            }
            require(startMs >= 0 && endMs > startMs && sourceDurationMs > 0) {
                "توقيتات طبقة الصوت غير صالحة"
            }

            AudioLayer(
                layerFields.firstValue(1) ?: error("معرّف طبقة الصوت غير موجود"),
                layerFields.firstValue(2) ?: error("معرّف نسخة طبقة الصوت غير موجود"),
                startMs, endMs, assetId, sourceDurationMs,
                "contents/$assetName", encodedName
            )
        }
    }

    private fun List<Field>.firstValue(number: Int): Long? =
        firstOrNull { it.number == number && it.wire == 0 }?.value

    private fun List<Field>.firstPayload(number: Int): ByteArray? =
        firstOrNull { it.number == number && it.wire == 2 }?.payload

    private fun parseFields(data: ByteArray): List<Field> {
        val result = mutableListOf<Field>()
        var position = 0
        while (position < data.size) {
            val key = readVarint(data, position)
            position = key.second
            val fieldNumber = key.first ushr 3
            val wire = (key.first and 7L).toInt()
            require(fieldNumber in 1L..536870911L) { "رقم حقل protobuf غير صالح" }
            val number = fieldNumber.toInt()
            var value: Long? = null
            var payload: ByteArray? = null
            when (wire) {
                0 -> {
                    val decoded = readVarint(data, position)
                    value = decoded.first
                    position = decoded.second
                }
                1 -> {
                    require(position.toLong() + 8L <= data.size) { "بيانات protobuf مبتورة" }
                    position += 8
                }
                2 -> {
                    val decoded = readVarint(data, position)
                    position = decoded.second
                    require(decoded.first <= Int.MAX_VALUE.toLong()) { "حقل protobuf كبير جداً" }
                    val size = decoded.first.toInt()
                    require(size >= 0 && position.toLong() + size <= data.size) {
                        "بيانات protobuf مبتورة"
                    }
                    payload = data.copyOfRange(position, position + size)
                    position += size
                }
                5 -> {
                    require(position.toLong() + 4L <= data.size) { "بيانات protobuf مبتورة" }
                    position += 4
                }
                else -> error("نوع protobuf غير مدعوم: $wire")
            }
            require(position <= data.size) { "بيانات protobuf مبتورة" }
            result += Field(number, wire, value, payload)
        }
        return result
    }

    private fun readVarint(data: ByteArray, initial: Int): Pair<Long, Int> {
        var position = initial
        var result = 0L
        var shift = 0
        while (position < data.size && shift < 64) {
            val byte = data[position].toInt() and 0xFF
            position++
            // A 64-bit protobuf varint may use at most one payload bit in byte 10.
            if (shift == 63) {
                require(byte and 0xFE == 0) { "قيمة protobuf varint تتجاوز 64 بت" }
            }
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return result to position
            shift += 7
        }
        error("قيمة protobuf varint غير مكتملة")
    }

    private fun readInt(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
}
