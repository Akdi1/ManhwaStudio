package com.manhwakings.fastreplace

/**
 * Read-only inventory of KineMaster timeline layers.
 *
 * This class never rewrites project data. It recognizes layer type identifiers
 * only; timing fields remain opaque until their meaning is verified against
 * KineMaster-generated test projects.
 */
internal object KineMasterTimelineInspector {
    data class Inventory(
        val imageLayers: Int,
        val audioLayers: Int,
        val otherLayers: Int,
        val layerTypes: Map<Long, Int>
    )

    private data class Field(
        val number: Int,
        val wireType: Int,
        val start: Int,
        val end: Int,
        val value: Long? = null,
        val payloadStart: Int? = null,
        val payloadLength: Int? = null
    )

    fun inspect(projectBytes: ByteArray): Inventory {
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
            val payloadStart = position + 8
            if (tag == "TLIN") {
                require(timeline == null) { "أكثر من جزء TLIN غير مدعوم" }
                timeline = projectBytes.copyOfRange(payloadStart, payloadStart + length)
            }
            position = payloadStart + length
        }

        val data = timeline ?: error("لم يتم العثور على جزء TLIN")
        val counts = linkedMapOf<Long, Int>()
        var images = 0
        var audio = 0
        var other = 0

        for (field in parseFields(data)) {
            if (field.number != 2 || field.wireType != 2) continue
            val start = field.payloadStart ?: error("حقل طبقة غير صالح")
            val length = field.payloadLength ?: error("حقل طبقة غير صالح")
            val layer = data.copyOfRange(start, start + length)
            val type = parseFields(layer).firstOrNull {
                it.number == 3 && it.wireType == 0
            }?.value ?: continue

            counts[type] = (counts[type] ?: 0) + 1
            when (type) {
                7L -> images++
                3L -> audio++
                else -> other++
            }
        }

        return Inventory(images, audio, other, counts)
    }

    private fun parseFields(data: ByteArray): List<Field> {
        val result = mutableListOf<Field>()
        var position = 0
        while (position < data.size) {
            val start = position
            val key = readVarint(data, position)
            position = key.second
            val rawNumber = key.first ushr 3
            require(rawNumber in 1L..536870911L) { "رقم حقل protobuf غير صالح" }
            val number = rawNumber.toInt()
            val wireType = (key.first and 7L).toInt()

            var value: Long? = null
            var payloadStart: Int? = null
            var payloadLength: Int? = null
            when (wireType) {
                0 -> {
                    val decoded = readVarint(data, position)
                    value = decoded.first
                    position = decoded.second
                }
                1 -> {
                    require(position.toLong() + 8L <= data.size.toLong()) {
                        "بيانات protobuf مبتورة"
                    }
                    position += 8
                }
                2 -> {
                    val decoded = readVarint(data, position)
                    position = decoded.second
                    require(decoded.first <= Int.MAX_VALUE.toLong()) { "حقل protobuf كبير جداً" }
                    val size = decoded.first.toInt()
                    require(size >= 0 && position.toLong() + size.toLong() <= data.size.toLong()) {
                        "بيانات protobuf مبتورة"
                    }
                    payloadStart = position
                    payloadLength = size
                    position += size
                }
                5 -> {
                    require(position.toLong() + 4L <= data.size.toLong()) {
                        "بيانات protobuf مبتورة"
                    }
                    position += 4
                }
                else -> error("نوع protobuf غير مدعوم: $wireType")
            }
            require(position <= data.size) { "بيانات protobuf مبتورة" }
            result += Field(number, wireType, start, position, value, payloadStart, payloadLength)
        }
        return result
    }

    private fun readVarint(data: ByteArray, initialPosition: Int): Pair<Long, Int> {
        var position = initialPosition
        var result = 0L
        var shift = 0
        while (position < data.size && shift < 64) {
            val byte = data[position].toInt() and 0xFF
            position++
            // The tenth byte of a 64-bit varint may carry only one payload bit.
            if (shift == 63) {
                require(byte and 0xFE == 0) { "قيمة protobuf varint تتجاوز 64 بت" }
            }
            result = result or ((byte and 0x7F).toLong() shl shift)
            if ((byte and 0x80) == 0) return result to position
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
