package com.manhwakings.fastreplace

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.nio.ByteBuffer

/**
 * Removes KineMaster audio layers from the TLIN protobuf while preserving
 * every other field byte-for-byte. Video files are remuxed without audio.
 *
 * The parser deliberately fails closed on unsupported protobuf wire types.
 */
internal object KineMasterAudioCleaner {
    data class CleanResult(
        val projectBytes: ByteArray,
        val removedAudioLayers: Int,
        val removedAudioAssets: Set<String>
    )

    private data class ProtoField(
        val number: Int,
        val wireType: Int,
        val start: Int,
        val end: Int,
        val varintValue: Long? = null
    )

    fun cleanProject(projectBytes: ByteArray): CleanResult {
        require(projectBytes.size >= 16) { "ملف المشروع الداخلي قصير جداً" }
        require(
            projectBytes[0] == 0xF3.toByte() &&
                projectBytes[1] == 0x4B.toByte() &&
                projectBytes[2] == 0x4D.toByte() &&
                projectBytes[3] == 0xEA.toByte()
        ) { "صيغة ملف KineMaster غير معروفة" }

        val output = ByteArrayOutputStream(projectBytes.size)
        output.write(projectBytes, 0, 8)

        var position = 8
        var timelineFound = false
        var removedCount = 0
        val removedAssets = linkedSetOf<String>()

        while (position < projectBytes.size) {
            require(position + 8 <= projectBytes.size) { "بيانات حاوية المشروع غير مكتملة" }
            val chunkStart = position
            val tag = String(projectBytes, position, 4, Charsets.US_ASCII)
            val length = readBigEndianInt(projectBytes, position + 4)
            val payloadStart = position + 8
            val payloadEndLong = payloadStart.toLong() + length.toLong()
            require(length >= 0 && payloadEndLong <= projectBytes.size.toLong()) {
                "حجم جزء المشروع غير صالح"
            }
            val payloadEnd = payloadEndLong.toInt()

            if (tag == "TLIN") {
                require(!timelineFound) { "يحتوي المشروع على أكثر من مسار زمني غير مدعوم" }
                timelineFound = true
                val timeline = projectBytes.copyOfRange(payloadStart, payloadEnd)
                val fields = parseFields(timeline)
                val rewritten = ByteArrayOutputStream(timeline.size)

                for (field in fields) {
                    if (field.number == 2 && field.wireType == 2) {
                        val layer = timeline.copyOfRange(field.payloadStart(timeline), field.end)
                        val layerFields = parseFields(layer)
                        val type = layerFields.firstOrNull {
                            it.number == 3 && it.wireType == 0
                        }?.varintValue

                        if (type == 3L) {
                            removedCount++
                            // Read the URI from its length-delimited protobuf field.
                            // Scanning raw binary bytes can accidentally absorb following fields.
                            val metadata = layerFields.firstOrNull {
                                it.number == 6 && it.wireType == 2
                            }?.let { metadataField ->
                                layer.copyOfRange(metadataField.payloadStart(layer), metadataField.end)
                            }
                            if (metadata != null) {
                                val metadataFields = parseFields(metadata)
                                metadataFields.filter {
                                    it.number == 112 && it.wireType == 2
                                }.forEach { uriField ->
                                    try {
                                        val encodedUri = String(
                                            metadata.copyOfRange(uriField.payloadStart(metadata), uriField.end),
                                            Charsets.UTF_8
                                        )
                                        val prefix = "kmm://path-rel/contents%2F"
                                        if (encodedUri.startsWith(prefix)) {
                                            val decoded = URLDecoder.decode(
                                                encodedUri.removePrefix(prefix).replace("+", "%2B"), "UTF-8"
                                            )
                                            require(
                                                decoded.isNotBlank() &&
                                                    !decoded.contains(47.toChar()) &&
                                                    !decoded.contains(92.toChar()) &&
                                                    decoded != "." && decoded != ".."
                                            )
                                            removedAssets.add("contents/" + decoded)
                                        }
                                    } catch (_: Exception) {
                                        // Keep going; the timeline layer itself is still removed.
                                    }
                                }
                            }
                            continue
                        }
                    }
                    rewritten.write(timeline, field.start, field.end - field.start)
                }

                val newPayload = rewritten.toByteArray()
                writeChunkHeader(output, tag, newPayload.size)
                output.write(newPayload)
            } else {
                output.write(projectBytes, chunkStart, payloadEnd - chunkStart)
            }

            position = payloadEnd
        }

        require(timelineFound) { "لم يتم العثور على جزء الخط الزمني TLIN" }
        return CleanResult(output.toByteArray(), removedCount, removedAssets)
    }

    fun isRemovedAudioAsset(name: String, removedAssets: Set<String>): Boolean =
        name in removedAssets

    fun isAudioOnlyAsset(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in setOf("mp3", "m4a", "aac", "wav", "ogg", "opus", "flac", "wma")
    }

    /**
     * Returns a silent-video replacement when the MP4 has an audio stream.
     * Returns null when the source already has no audio stream.
     */
    fun makeSilentMp4(source: File, destination: File): File? {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            extractor.setDataSource(source.absolutePath)
            val videoTracks = mutableListOf<Int>()
            var audioTrackCount = 0
            var orientation = 0

            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) videoTracks.add(index)
                if (mime.startsWith("audio/")) audioTrackCount++
            }

            if (audioTrackCount == 0) return null
            require(videoTracks.isNotEmpty()) { "يوجد صوت داخل ملف فيديو لا يحتوي على مسار صورة: " + source.name }

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(source.absolutePath)
                orientation = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                )?.toIntOrNull() ?: 0
            } finally {
                retriever.release()
            }

            destination.parentFile?.mkdirs()
            if (destination.exists()) destination.delete()
            muxer = MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            if (orientation == 90 || orientation == 180 || orientation == 270) {
                muxer.setOrientationHint(orientation)
            }

            val trackMap = mutableMapOf<Int, Int>()
            var maxBufferSize = 8 * 1024 * 1024
            for (trackIndex in videoTracks) {
                val format = extractor.getTrackFormat(trackIndex)
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
                trackMap[trackIndex] = muxer.addTrack(format)
                extractor.selectTrack(trackIndex)
            }

            muxer.start()
            started = true
            val buffer = ByteBuffer.allocateDirect(maxBufferSize.coerceAtMost(32 * 1024 * 1024))
            val info = MediaCodec.BufferInfo()

            while (true) {
                val sourceTrack = extractor.sampleTrackIndex
                if (sourceTrack < 0) break
                val outputTrack = trackMap[sourceTrack]
                if (outputTrack == null) {
                    extractor.advance()
                    continue
                }

                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break

                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(outputTrack, buffer, info)
                extractor.advance()
            }

            muxer.stop()
            started = false
            muxer.release()
            muxer = null
            require(destination.exists() && destination.length() > 0L) {
                "تعذر إنشاء نسخة الفيديو الصامت: " + source.name
            }
            return destination
        } catch (error: Exception) {
            destination.delete()
            throw error
        } finally {
            if (started) {
                try { muxer?.stop() } catch (_: Exception) {}
            }
            try { muxer?.release() } catch (_: Exception) {}
            extractor.release()
        }
    }

    private fun parseFields(data: ByteArray): List<ProtoField> {
        val result = mutableListOf<ProtoField>()
        var position = 0
        while (position < data.size) {
            val start = position
            val key = readVarint(data, position)
            position = key.second
            val rawFieldNumber = key.first ushr 3
            val wireType = (key.first and 7L).toInt()
            require(rawFieldNumber in 1L..536870911L) { "رقم حقل protobuf غير صالح" }
            val fieldNumber = rawFieldNumber.toInt()

            var value: Long? = null
            when (wireType) {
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
                    val decodedLength = readVarint(data, position)
                    position = decodedLength.second
                    require(decodedLength.first <= Int.MAX_VALUE.toLong()) { "حقل protobuf كبير جداً" }
                    val fieldLength = decodedLength.first.toInt()
                    require(fieldLength >= 0 && position.toLong() + fieldLength <= data.size) {
                        "بيانات protobuf مبتورة"
                    }
                    position += fieldLength
                }
                5 -> {
                    require(position.toLong() + 4L <= data.size) { "بيانات protobuf مبتورة" }
                    position += 4
                }
                else -> throw IllegalArgumentException("نوع protobuf غير مدعوم: " + wireType)
            }
            require(position <= data.size) { "بيانات protobuf مبتورة" }
            result.add(ProtoField(fieldNumber, wireType, start, position, value))
        }
        return result
    }

    private fun ProtoField.payloadStart(data: ByteArray): Int {
        val key = readVarint(data, start)
        val length = readVarint(data, key.second)
        return length.second
    }

    private fun readVarint(data: ByteArray, initialPosition: Int): Pair<Long, Int> {
        var position = initialPosition
        var result = 0L
        var shift = 0
        while (position < data.size && shift < 64) {
            val byte = data[position].toInt() and 0xFF
            position++
            if (shift == 63) {
                require(byte and 0xFE == 0) { "قيمة protobuf varint تتجاوز 64 بت" }
            }
            result = result or ((byte and 0x7F).toLong() shl shift)
            if ((byte and 0x80) == 0) return result to position
            shift += 7
        }
        throw IllegalArgumentException("قيمة protobuf varint غير مكتملة")
    }

    private fun readBigEndianInt(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)
    }

    private fun writeChunkHeader(output: ByteArrayOutputStream, tag: String, length: Int) {
        output.write(tag.toByteArray(Charsets.US_ASCII))
        output.write(byteArrayOf(
            (length ushr 24).toByte(),
            (length ushr 16).toByte(),
            (length ushr 8).toByte(),
            length.toByte()
        ))
    }
}
