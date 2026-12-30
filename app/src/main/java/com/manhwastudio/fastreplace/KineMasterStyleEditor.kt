package com.manhwakings.fastreplace

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import kotlin.random.Random

/**
 * Rebuilds the image layers of a template while keeping its style.
 *
 * Images are "slots" in order of appearance. Each slot has a lane (its screen position);
 * a slot stays visible until the next slot of the same lane appears. This covers both
 * one-image-at-a-time templates and side-by-side templates whose images alternate.
 * Images visible for the whole video (logo, frame) are overlays and are never replaced.
 */
object KineMasterStyleEditor {

    data class Size(val width: Int, val height: Int)

    data class Result(
        val project: ByteArray,
        /** Archive entry -> index of the new image whose bytes go there (existing and added entries). */
        val images: Map<String, Int>,
        /** Entries in [images] that do not exist in the template yet. */
        val addedEntries: Set<String>,
        /** Time at which the first new image appears. */
        val firstStartMs: Long,
        val endMs: Long
    )

    private const val TOLERANCE_MS = 100L
    private const val IMAGE = 7L
    private const val AUDIO = 3L

    private class Field(val number: Int, val wire: Int, val raw: ByteArray, val value: Long, val payload: ByteArray)

    private class Layer(val bytes: ByteArray) {
        val fields = parse(bytes)
        val type = fields.firstOrNull { it.number == 3 && it.wire == 0 }?.value ?: -1L
        /** Field that holds this layer's data: 9 for images, 7 for text, and so on. */
        val dataNumber = fields.firstOrNull { f ->
            f.wire == 2 && f.number > 3 && child(f.payload, 100) != null
        }?.number
        val data: ByteArray? = fields.firstOrNull { it.number == dataNumber }?.payload
        private val timing = data?.let { child(it, 100) }
        // Audio layers keep their start directly in field 6/101; the others use data/100/100.
        val start: Long = timing?.let { varint(it, 100) }
            ?: fields.firstOrNull { it.number == 6 && it.wire == 2 }?.let { varint(it.payload, 101) }
            ?: 0L
        val end: Long = timing?.let { varint(it, 101) } ?: 0L
        val entry: String = if (type == IMAGE && data != null) {
            val path = child(data, 101)?.toString(Charsets.UTF_8).orEmpty()
            URLDecoder.decode(path.removePrefix("kmm://path-rel/").replace("+", "%2B"), "UTF-8")
        } else ""
        private val keyframe = timing?.let { child(it, 108) }
        val lane: Pair<Int, Int> = Pair(
            Math.round((keyframe?.let { float(it, 103) } ?: 0f) / 20f),
            Math.round((keyframe?.let { float(it, 104) } ?: 0f) / 20f)
        )
    }

    /** Asset entries of overlay images (visible for the whole video). */
    fun overlayEntries(project: ByteArray): Set<String> =
        split(layers(project)).second.map { it.entry }.toSet()

    /** Slot entries in order of appearance. */
    fun slotEntries(project: ByteArray): List<String> = split(layers(project)).first.map { it.entry }

    /** Average time between two images in the template. */
    fun rhythmMs(project: ByteArray): Long {
        val slots = split(layers(project)).first
        return (slots.maxOf { it.end } - slots.minOf { it.start }) / slots.size
    }

    /**
     * @param startSlot first slot to replace; earlier slots are the intro and stay.
     * @param count number of new images; fewer shortens the video, more repeats the style.
     * @param offsetsMs appearance time of the new images relative to the first, or null to keep the template
     * rhythm. With fewer offsets than images, the rest follow the template rhythm after [blockDurationMs].
     * @param blockDurationMs length of the new part when [offsetsMs] is given (the narration length).
     * @param sizes pixel size of each new image, when known, to keep the on-screen size of the template.
     */
    fun build(
        project: ByteArray,
        startSlot: Int,
        count: Int,
        offsetsMs: List<Long>? = null,
        blockDurationMs: Long = 0L,
        sizes: List<Size?> = emptyList(),
        extensions: List<String> = emptyList(),
        random: Random = Random.Default
    ): Result {
        val all = layers(project)
        val (slots, overlays) = split(all)
        require(startSlot in slots.indices) { "صورة البداية غير صالحة." }
        require(count > 0) { "اختر الصور الجديدة أولاً." }
        require(slots.map { it.entry }.toSet().size == slots.size) {
            "القالب يكرر نفس ملف الصورة في أكثر من طبقة، وهذا غير مدعوم بعد."
        }
        val templateEnd = slots.maxOf { it.end }
        val blockStart = slots[startSlot].start

        // The repeating lane pattern, e.g. left,right.
        val lanes = slots.map { it.lane }
        val period = (1..lanes.size).first { p -> lanes.indices.all { lanes[it] == lanes[it % p] } }
        val models = (0 until count).map { i ->
            val index = startSlot + i
            if (index < slots.size) slots[index] else {
                val lane = lanes[index % period]
                val sameLane = slots.indices.filter { it >= startSlot && slots[it].lane == lane }
                    .ifEmpty { slots.indices.filter { slots[it].lane == lane } }
                slots[sameLane[(index - slots.size) % sameLane.size]]
            }
        }

        val starts: List<Long>
        val end: Long
        // The gaps between appearances in the template, repeated when there are more images.
        val times = slots.drop(startSlot).map { it.start } + templateEnd
        val gaps = times.zipWithNext { a, b -> b - a }.filter { it > 0 }.ifEmpty { listOf(3_000L) }
        if (offsetsMs != null) {
            require(offsetsMs.size in 1..count && offsetsMs.first() == 0L) { "توقيتات الصور غير مكتملة." }
            require(offsetsMs.zipWithNext().all { it.second > it.first } && blockDurationMs > offsetsMs.last()) {
                "توقيتات الصور غير مرتبة."
            }
            var after = blockStart + blockDurationMs
            val list = offsetsMs.map { blockStart + it }.toMutableList()
            for (i in offsetsMs.size until count) {
                list += after
                after += gaps[i % gaps.size]
            }
            starts = list
            end = after
        } else {
            var time = blockStart
            val list = mutableListOf<Long>()
            for (i in 0 until count) {
                val index = startSlot + i
                if (index < slots.size) time = slots[index].start
                list += time
                if (index >= slots.size - 1) time += gaps[i % gaps.size]
            }
            starts = list
            end = when {
                startSlot + count < slots.size -> slots[startSlot + count].start
                startSlot + count == slots.size -> templateEnd
                else -> time
            }
        }
        require(starts.all { it < end }) { "مدة آخر صورة غير صالحة." }

        class Planned(val model: Layer, val start: Long, val newIndex: Int?, val entry: String)

        val used = all.map { it.entry }.toMutableSet()
        // KineMaster numbers its elements (9/118 on images); copies need new numbers.
        var lastId = all.mapNotNull { layer -> layer.data?.let { varint(it, 118) } }
            .filter { it in 0..1_000_000_000L }.maxOrNull() ?: 0L
        val planned = slots.take(startSlot).map { Planned(it, it.start, null, it.entry) } +
            models.mapIndexed { i, model ->
                val index = startSlot + i
                val entry = if (index < slots.size) model.entry else {
                    val extension = extensions.getOrNull(i)?.takeIf { it.isNotBlank() }
                        ?: model.entry.substringAfterLast('.', "jpg")
                    var n = i + 1
                    while ("contents/studio_$n.$extension" in used) n++
                    "contents/studio_$n.$extension".also { used += it }
                }
                Planned(model, starts[i], i, entry)
            }

        val canvas = canvasSize(project)
        val images = planned.mapIndexed { position, item ->
            val next = planned.drop(position + 1).firstOrNull { it.model.lane == item.model.lane }
            val itemEnd = minOf(next?.start ?: end, end)
            var bytes = withTiming(item.model, item.start, itemEnd)
            val index = item.newIndex
            if (index != null) {
                if (startSlot + index >= slots.size) bytes = asCopy(bytes, item.entry, random, ++lastId)
                val size = sizes.getOrNull(index)
                if (size != null && canvas != null) bytes = fitImage(bytes, size, canvas)
            }
            val copy = index != null && startSlot + index >= slots.size
            Triple(item.start, if (copy) all.size else all.indexOf(item.model), bytes)
        }

        // Everything else: overlays and text that lasted to the end follow the new end.
        val others = all.filter { it !in slots }.mapNotNull { layer ->
            val changed: Pair<Long, ByteArray>? = when {
                layer.type == AUDIO || layer.data == null -> layer.start to layer.bytes
                end == templateEnd -> layer.start to layer.bytes
                layer in overlays || layer.end >= templateEnd - TOLERANCE_MS ->
                    if (layer.start >= end) null else layer.start to withTiming(layer, layer.start, end)
                layer.start >= end -> null
                layer.end > end -> layer.start to withTiming(layer, layer.start, end)
                else -> layer.start to layer.bytes
            }
            changed?.let { Triple(it.first, all.indexOf(layer), it.second) }
        }

        // KineMaster stores layers in order of start time; ties keep the template's order.
        val ordered = (others + images).sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
        return Result(
            project = replaceLayers(project, ordered, end - templateEnd),
            images = planned.filter { it.newIndex != null }.associate { it.entry to it.newIndex!! },
            addedEntries = planned.withIndex()
                .filter { (_, p) -> p.newIndex != null && startSlot + p.newIndex >= slots.size }
                .map { it.value.entry }.toSet(),
            firstStartMs = starts.first(),
            endMs = end
        )
    }

    private fun split(all: List<Layer>): Pair<List<Layer>, List<Layer>> {
        val images = all.filter {
            it.type == IMAGE && it.data != null &&
                it.entry.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp")
        }
        require(images.isNotEmpty()) { "لم أجد طبقات صور في القالب." }
        val first = images.minOf { it.start }
        val last = images.maxOf { it.end }
        val (full, rest) = images.partition { it.start <= first + TOLERANCE_MS && it.end >= last - TOLERANCE_MS }
        // If every image spans the whole video there is nothing to call an overlay.
        val slots = if (rest.isEmpty()) full else rest
        val overlays = if (rest.isEmpty()) emptyList() else full
        return slots.sortedBy { it.start } to overlays
    }

    private fun withTiming(layer: Layer, start: Long, end: Long): ByteArray {
        val number = layer.dataNumber ?: return layer.bytes
        return edit(layer.bytes, number) { data ->
            edit(data, 100) { timing -> setVarint(setVarint(timing, 100, start), 101, end) }
        }
    }

    /** A new layer needs its own identifiers and its own asset. */
    private fun asCopy(layer: ByteArray, entry: String, random: Random, id: Long): ByteArray {
        var bytes = setVarint(layer, 1, random.nextLong())
        bytes = setVarint(bytes, 2, random.nextLong())
        val path = "kmm://path-rel/" + entry.replace("/", "%2F")
        return edit(bytes, 9) {
            val renamed = setBytes(it, 101, path.toByteArray(Charsets.UTF_8))
            if (varint(renamed, 118) != null) setVarint(renamed, 118, id) else renamed
        }
    }

    /**
     * Crops the new image (centred) to the template's aspect ratio and rescales it,
     * so it covers the same screen area whatever its pixel size.
     */
    private fun fitImage(layer: ByteArray, size: Size, canvas: Size): ByteArray = edit(layer, 9) { data ->
        edit(data, 100) fit@{ timing ->
            val left = float(timing, 128) ?: return@fit timing
            val top = float(timing, 129) ?: return@fit timing
            val right = float(timing, 130) ?: return@fit timing
            val bottom = float(timing, 131) ?: return@fit timing
            val oldWidth = right - left
            val oldHeight = bottom - top
            if (oldWidth <= 0f || oldHeight <= 0f || size.width <= 0 || size.height <= 0) return@fit timing
            val aspect = oldWidth / oldHeight
            var width = size.width.toFloat()
            var height = width / aspect
            if (height > size.height) {
                height = size.height.toFloat()
                width = height * aspect
            }
            var out = setFloat(timing, 128, -width / 2)
            out = setFloat(out, 129, -height / 2)
            out = setFloat(out, 130, width / 2)
            out = setFloat(out, 131, height / 2)
            out = setFloat(out, 137, size.width.toFloat() / canvas.width)
            out = setFloat(out, 138, size.height.toFloat() / canvas.height)
            val factor = oldWidth / width
            mapAll(out, 108) { keyframe ->
                var frame = keyframe
                float(frame, 107)?.let { frame = setFloat(frame, 107, it * factor) }
                float(frame, 108)?.let { frame = setFloat(frame, 108, it * factor) }
                frame
            }
        }
    }

    // ---- container and protobuf helpers ----

    private fun chunks(project: ByteArray): List<Pair<String, ByteArray>> {
        require(
            project.size >= 16 && project[0] == 0xF3.toByte() && project[1] == 0x4B.toByte() &&
                project[2] == 0x4D.toByte() && project[3] == 0xEA.toByte()
        ) { "ملف KineMaster غير صالح." }
        val result = mutableListOf<Pair<String, ByteArray>>()
        var position = 8
        while (position < project.size) {
            require(position + 8 <= project.size) { "حاوية المشروع غير مكتملة." }
            var length = 0
            for (i in 4..7) length = (length shl 8) or (project[position + i].toInt() and 255)
            require(length >= 0 && length <= project.size - position - 8) { "حجم جزء المشروع غير صالح." }
            result += String(project, position, 4, Charsets.US_ASCII) to
                project.copyOfRange(position + 8, position + 8 + length)
            position += 8 + length
        }
        return result
    }

    private fun timeline(project: ByteArray): ByteArray {
        val found = chunks(project).filter { it.first == "TLIN" }
        require(found.size == 1) { "يجب وجود جزء TLIN واحد." }
        return found.single().second
    }

    private fun layers(project: ByteArray): List<Layer> =
        parse(timeline(project)).filter { it.number == 2 && it.wire == 2 }.map { Layer(it.payload) }

    private fun canvasSize(project: ByteArray): Size? {
        val fields = parse(timeline(project))
        val width = fields.firstOrNull { it.number == 133 && it.wire == 0 }?.value ?: return null
        val height = fields.firstOrNull { it.number == 134 && it.wire == 0 }?.value ?: return null
        return if (width > 0 && height > 0) Size(width.toInt(), height.toInt()) else null
    }

    /**
     * The main track (field 1, for example the white background) has no start times: its clips
     * follow each other, so the video length changes by resizing them from the last one backwards.
     * Returns the new bytes per field index; null means the clip is removed.
     */
    private fun resizeMainTrack(fields: List<Field>, deltaMs: Long): Map<Int, ByteArray?> {
        val changes = mutableMapOf<Int, ByteArray?>()
        var remaining = deltaMs
        for (index in fields.indices.reversed()) {
            if (remaining == 0L) break
            val field = fields[index]
            if (field.number != 1 || field.wire != 2) continue
            val data = child(field.payload, 4) ?: continue
            val duration = varint(data, 161) ?: varint(data, 135) ?: continue
            val resized = duration + remaining
            if (resized > 0) {
                changes[index] = edit(field.payload, 4) { setVarint(setVarint(it, 135, resized), 161, resized) }
                remaining = 0L
            } else {
                changes[index] = null
                remaining = resized
            }
        }
        return changes
    }

    private fun replaceLayers(project: ByteArray, layers: List<ByteArray>, deltaMs: Long): ByteArray {
        val timeline = ByteArrayOutputStream()
        var written = false
        val fields = parse(timeline(project))
        val mainTrack = resizeMainTrack(fields, deltaMs)
        fields.forEachIndexed { index, field ->
            if (field.number == 2 && field.wire == 2) {
                if (!written) layers.forEach { timeline.write(lengthField(2, it)) }
                written = true
            } else if (index in mainTrack) {
                mainTrack[index]?.let { timeline.write(lengthField(1, it)) }
            } else timeline.write(field.raw)
        }
        val out = ByteArrayOutputStream()
        out.write(project, 0, 8)
        chunks(project).forEach { (tag, payload) ->
            val data = if (tag == "TLIN") timeline.toByteArray() else payload
            out.write(tag.toByteArray(Charsets.US_ASCII))
            for (shift in intArrayOf(24, 16, 8, 0)) out.write((data.size ushr shift) and 255)
            out.write(data)
        }
        return out.toByteArray()
    }

    private fun parse(data: ByteArray): List<Field> {
        val result = mutableListOf<Field>()
        var position = 0
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                require(position < data.size && shift < 64) { "بيانات المشروع تالفة." }
                val byte = data[position++].toInt()
                value = value or ((byte and 127).toLong() shl shift)
                if (byte and 128 == 0) return value
                shift += 7
            }
        }
        while (position < data.size) {
            val begin = position
            val key = varint()
            val number = (key ushr 3).toInt()
            val wire = (key and 7).toInt()
            require(number > 0) { "بيانات المشروع تالفة." }
            var value = 0L
            var from = position
            var length = 0
            when (wire) {
                0 -> value = varint()
                1 -> length = 8
                5 -> length = 4
                2 -> {
                    val declared = varint()
                    require(declared >= 0 && declared <= data.size - position) { "بيانات المشروع تالفة." }
                    length = declared.toInt()
                }
                else -> error("نوع بيانات غير مدعوم في المشروع.")
            }
            if (wire != 0) {
                require(length <= data.size - position) { "بيانات المشروع تالفة." }
                from = position
                position += length
            }
            result += Field(number, wire, data.copyOfRange(begin, position), value, data.copyOfRange(from, from + length))
        }
        return result
    }

    private fun child(data: ByteArray, number: Int): ByteArray? =
        runCatching { parse(data) }.getOrNull()?.firstOrNull { it.number == number && it.wire == 2 }?.payload

    private fun varint(data: ByteArray, number: Int): Long? =
        parse(data).firstOrNull { it.number == number && it.wire == 0 }?.value

    private fun float(data: ByteArray, number: Int): Float? {
        val bytes = parse(data).firstOrNull { it.number == number && it.wire == 5 }?.payload ?: return null
        var bits = 0
        for (i in 3 downTo 0) bits = (bits shl 8) or (bytes[i].toInt() and 255)
        return Float.fromBits(bits)
    }

    private fun encodeVarint(raw: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var value = raw
        while (value and 127L.inv() != 0L) {
            out.write(((value and 127L) or 128L).toInt())
            value = value ushr 7
        }
        out.write(value.toInt())
        return out.toByteArray()
    }

    private fun lengthField(number: Int, payload: ByteArray): ByteArray =
        encodeVarint((number.toLong() shl 3) or 2) + encodeVarint(payload.size.toLong()) + payload

    /** Replaces field [number] with [bytes] (already encoded), or appends it. */
    private fun put(data: ByteArray, number: Int, bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var done = false
        parse(data).forEach {
            if (it.number == number && !done) {
                out.write(bytes)
                done = true
            } else out.write(it.raw)
        }
        if (!done) out.write(bytes)
        return out.toByteArray()
    }

    private fun setVarint(data: ByteArray, number: Int, value: Long) =
        put(data, number, encodeVarint(number.toLong() shl 3) + encodeVarint(value))

    private fun setBytes(data: ByteArray, number: Int, value: ByteArray) =
        put(data, number, lengthField(number, value))

    private fun setFloat(data: ByteArray, number: Int, value: Float): ByteArray {
        val bits = value.toRawBits()
        val payload = ByteArray(4) { ((bits ushr (8 * it)) and 255).toByte() }
        return put(data, number, encodeVarint((number.toLong() shl 3) or 5) + payload)
    }

    private fun edit(data: ByteArray, number: Int, change: (ByteArray) -> ByteArray): ByteArray {
        val current = child(data, number) ?: return data
        return setBytes(data, number, change(current))
    }

    private fun mapAll(data: ByteArray, number: Int, change: (ByteArray) -> ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parse(data).forEach {
            out.write(if (it.number == number && it.wire == 2) lengthField(number, change(it.payload)) else it.raw)
        }
        return out.toByteArray()
    }
}
