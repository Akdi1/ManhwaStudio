package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.Deflater

internal data class KineImageTiming(
    val entry: String,
    val startMs: Long,
    val endMs: Long
) {
    val durationMs: Long get() = endMs - startMs
}

/**
 * Fail-closed KineMaster image-boundary editor.
 * The field path was verified against the user's KineMaster-saved duration test.
 * Only a unique image boundary shared by exactly one following image is editable.
 */
internal object KineMasterTimingEditor {
    private data class Field(
        val number: Int, val wire: Int, val start: Int, val end: Int,
        val value: Long? = null, val payloadStart: Int? = null, val payloadLength: Int? = null
    )
    private data class Layer(val fieldIndex: Int, val timing: KineImageTiming)

    fun inspect(project: ByteArray): List<KineImageTiming> =
        readLayers(findTimeline(project)).map { it.timing }
            .sortedWith(compareBy<KineImageTiming> { it.startMs }.thenBy { it.entry })

    /**
     * Applies reviewed audio-relative cues to existing image layers beginning at startImageIndex.
     * timelineStartMs anchors cue zero to the selected first replaced image, preserving earlier layers.
     * This edits only verified image timing fields; it does not create layers or insert audio.
     */
    fun applyCues(
        project: ByteArray,
        cues: List<TimelineCue>,
        timelineStartMs: Long,
        startImageIndex: Int = 0
    ): ByteArray {
        require(timelineStartMs >= 0L) { "بداية المقطع داخل المشروع غير صالحة." }
        val timeline = findTimeline(project)
        val layers = readLayers(timeline)
        val ordered = layers.sortedWith(
            compareBy<Layer> { it.timing.startMs }.thenBy { it.timing.entry }
        )
        require(startImageIndex in ordered.indices) { "موضع أول صورة مستبدلة غير صالح." }
        val remainingLayers = ordered.drop(startImageIndex)
        require(cues.size == remainingLayers.size) {
            "يجب أن يطابق عدد التوقيتات عدد طبقات الصور المتبقية بعد موضع البداية؛ تجنباً لترك صور القالب القديمة أو الكتابة خارجها."
        }
        val targetLayers = remainingLayers
        val duration = cues.lastOrNull()?.endMs ?: 0L
        TimelineValidator.validate(cues, cues.size, duration)
        val edits = targetLayers.mapIndexed { index, layer ->
            val cue = cues[index]
            val start = Math.addExact(timelineStartMs, cue.startMs)
            val end = Math.addExact(timelineStartMs, cue.endMs)
            require(end > start) { "مدة الصورة ${index + 1} غير صالحة." }
            layer.fieldIndex to listOf(
                listOf(9, 100, 100) to start,
                listOf(9, 100, 101) to end
            )
        }.toMap()
        val rewritten = rewriteTimelineMany(timeline, edits)
        val result = replaceTimeline(project, rewritten)
        val verified = readLayers(findTimeline(result)).associateBy { it.fieldIndex }
        targetLayers.forEachIndexed { index, original ->
            val cue = cues[index]
            val actual = verified[original.fieldIndex]?.timing
                ?: error("اختفت طبقة الصورة ${index + 1} بعد التعديل.")
            require(
                actual.startMs == timelineStartMs + cue.startMs &&
                    actual.endMs == timelineStartMs + cue.endMs
            ) { "فشل التحقق من توقيت الصورة ${index + 1}." }
        }
        return result
    }

    fun exportCuesCopy(
        context: Context,
        resolver: ContentResolver,
        source: Uri,
        destination: Uri,
        cues: List<TimelineCue>,
        startImageIndex: Int,
        onProgress: (Float) -> Unit
    ) {
        val temp = File.createTempFile("km_cues_source_", ".kine", context.cacheDir)
        val exportTemp = File.createTempFile("km_cues_verified_", ".kine", context.cacheDir)
        try {
            resolver.openInputStream(source)?.buffered(256 * 1024)?.use { input ->
                temp.outputStream().buffered(256 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            } ?: error("تعذر فتح مشروع KineMaster.")
            ZipFile(temp).use { zip ->
                val projects = zip.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projects.size == 1) { "يجب وجود ملف مشروع داخلي واحد." }
                val projectEntry = projects.single()
                val projectBytes = zip.getInputStream(projectEntry).use { it.readBytes() }
                val originalImages = inspect(projectBytes)
                require(startImageIndex in originalImages.indices) {
                    "موضع أول صورة مستبدلة خارج نطاق صور القالب."
                }
                val timelineStartMs = originalImages[startImageIndex].startMs
                val editedProject = applyCues(
                    projectBytes, cues, timelineStartMs, startImageIndex
                )
                val entries = zip.entries().asSequence().toList()
                val totalBytes = entries.sumOf { entry ->
                    if (entry.name == projectEntry.name) editedProject.size.toLong()
                    else entry.size.coerceAtLeast(0L)
                }.coerceAtLeast(1L)
                exportTemp.outputStream().buffered(256 * 1024).use { raw ->
                    ZipOutputStream(BufferedOutputStream(raw)).use { out ->
                        out.setLevel(Deflater.BEST_SPEED)
                        val buffer = ByteArray(256 * 1024)
                        var written = 0L
                        fun report() {
                            onProgress((written.toDouble() / totalBytes).toFloat().coerceIn(0f, 0.99f))
                        }
                        entries.forEach { entry ->
                            val changedProject = entry.name == projectEntry.name
                            val stored = !changedProject && entry.method == ZipEntry.STORED
                            val outputEntry = ZipEntry(entry.name).apply {
                                time = entry.time
                                comment = entry.comment
                                method = if (stored) ZipEntry.STORED else ZipEntry.DEFLATED
                                if (stored) {
                                    size = entry.size
                                    compressedSize = entry.size
                                    crc = entry.crc
                                }
                            }
                            out.putNextEntry(outputEntry)
                            if (changedProject) {
                                out.write(editedProject)
                                written += editedProject.size
                                report()
                            } else {
                                zip.getInputStream(entry).use { input ->
                                    var count: Int
                                    while (input.read(buffer).also { count = it } > 0) {
                                        out.write(buffer, 0, count)
                                        written += count
                                        report()
                                    }
                                }
                            }
                            out.closeEntry()
                        }
                    }
                }
            }

            // Verify the complete temporary archive before exposing any bytes at the destination.
            ZipFile(exportTemp).use { verified ->
                val projects = verified.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projects.size == 1) { "فشل التحقق: ملف المشروع الداخلي غير فريد." }
                verified.entries().asSequence().forEach { entry ->
                    verified.getInputStream(entry).use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (input.read(buffer) >= 0) { /* consume to verify ZIP CRC */ }
                    }
                }
                val actual = inspect(
                    verified.getInputStream(projects.single()).use { it.readBytes() }
                )
                require(startImageIndex in actual.indices && actual.size == inspect(
                    ZipFile(temp).use { original ->
                        val entry = original.entries().asSequence()
                            .single { it.name.endsWith(".kmproject", true) }
                        original.getInputStream(entry).use { it.readBytes() }
                    }
                ).size) { "فشل التحقق من عدد طبقات الصور بعد التصدير." }
                val original = ZipFile(temp).use { originalZip ->
                    val entry = originalZip.entries().asSequence()
                        .single { it.name.endsWith(".kmproject", true) }
                    inspect(originalZip.getInputStream(entry).use { it.readBytes() })
                }
                require(actual.size == original.size) { "تغير عدد طبقات الصور أثناء التصدير." }
                cues.forEachIndexed { index, cue ->
                    val layerIndex = startImageIndex + index
                    val expectedStart = timelineStartMs + cue.startMs
                    val expectedEnd = timelineStartMs + cue.endMs
                    require(
                        actual[layerIndex].startMs == expectedStart &&
                            actual[layerIndex].endMs == expectedEnd
                    ) { "فشل التحقق من توقيت الصورة ${index + 1} بعد التصدير." }
                }
                original.take(startImageIndex).forEachIndexed { index, before ->
                    require(actual[index] == before) {
                        "تغير توقيت المقدمة قبل أول صورة مستبدلة."
                    }
                }
            }

            val totalCopyBytes = exportTemp.length().coerceAtLeast(1L)
            resolver.openOutputStream(destination, "w")?.use { output ->
                exportTemp.inputStream().buffered(256 * 1024).use { input ->
                    val buffer = ByteArray(256 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        onProgress((copied.toDouble() / totalCopyBytes).toFloat().coerceIn(0f, 0.99f))
                    }
                }
            } ?: error("تعذر حفظ نسخة المشروع.")
            onProgress(1f)
        } finally {
            temp.delete()
            exportTemp.delete()
        }
    }

    fun adjust(project: ByteArray, imageEntry: String, deltaMs: Long): ByteArray {
        require(deltaMs != 0L) { "أدخل مقدار تغيير أكبر من صفر." }
        val timeline = findTimeline(project)
        val layers = readLayers(timeline)
        val target = layers.singleOrNull { it.timing.entry == imageEntry }
            ?: error("لم يتم العثور على الصورة المختارة بصورة فريدة.")
        val successors = layers.filter {
            it.fieldIndex != target.fieldIndex && it.timing.startMs == target.timing.endMs
        }
        require(successors.size == 1) {
            "لا توجد صورة تالية واحدة بحد زمني مطابق. أوقفنا التعديل لحماية بقية المسارات."
        }
        val next = successors.single()
        val boundary = target.timing.endMs + deltaMs
        require(boundary - target.timing.startMs >= 500L) {
            "سيصبح زمن الصورة المختارة أقل من نصف ثانية."
        }
        require(next.timing.endMs - boundary >= 500L) {
            "سيصبح زمن الصورة التالية أقل من نصف ثانية."
        }

        val rewrittenTimeline = rewriteTimeline(
            timeline,
            mapOf(
                target.fieldIndex to (listOf(9, 100, 101) to boundary),
                next.fieldIndex to (listOf(9, 100, 100) to boundary)
            )
        )
        val result = replaceTimeline(project, rewrittenTimeline)
        val verified = readLayers(findTimeline(result))
        val edited = verified.single { it.timing.entry == imageEntry }.timing
        val following = verified.single { it.timing.entry == next.timing.entry }.timing
        require(edited.endMs == boundary && following.startMs == boundary) {
            "فشل التحقق من التوقيت بعد التعديل؛ لم يتم اعتماد النتيجة."
        }
        return result
    }

    fun exportCopy(
        context: Context, resolver: ContentResolver, source: Uri, destination: Uri,
        imageEntry: String, deltaMs: Long, onProgress: (Float) -> Unit
    ) {
        val temp = File.createTempFile("km_timing_source_", ".kine", context.cacheDir)
        try {
            resolver.openInputStream(source)?.buffered(256 * 1024)?.use { input ->
                temp.outputStream().buffered(256 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            } ?: error("تعذر فتح ملف KineMaster الأصلي.")
            ZipFile(temp).use { zip ->
                val projects = zip.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projects.size == 1) { "يجب أن يحتوي الملف على مشروع داخلي واحد." }
                val projectEntry = projects.single()
                val changed = adjust(
                    zip.getInputStream(projectEntry).use { it.readBytes() }, imageEntry, deltaMs
                )
                resolver.openOutputStream(destination, "w")?.use { raw ->
                    ZipOutputStream(BufferedOutputStream(raw)).use { out ->
                        out.setLevel(Deflater.BEST_SPEED)
                        val entries = zip.entries().asSequence().toList()
                        // Measure payload bytes, not ZIP entry count, so large media files
                        // visibly advance the progress indicator while they are copied.
                        val totalBytes = entries.sumOf { entry ->
                            if (entry.name == projectEntry.name) changed.size.toLong()
                            else entry.size.coerceAtLeast(0L)
                        }.coerceAtLeast(1L)
                        val buffer = ByteArray(128 * 1024)
                        var writtenBytes = 0L
                        for (entry in entries) {
                            val outputEntry = ZipEntry(entry.name).apply {
                                time = entry.time
                                comment = entry.comment
                                // The embedded project bytes changed; its old ZIP CRC/size are no longer valid.
                                method = if (entry.name != projectEntry.name && entry.method == ZipEntry.STORED) {
                                    ZipEntry.STORED
                                } else {
                                    ZipEntry.DEFLATED
                                }
                                if (method == ZipEntry.STORED) {
                                    // Preserve already-uncompressed JPEG/MP3/MP4 assets without recompressing them.
                                    size = entry.size
                                    compressedSize = entry.size
                                    crc = entry.crc
                                }
                            }
                            out.putNextEntry(outputEntry)
                            if (entry.name == projectEntry.name) {
                                out.write(changed)
                                writtenBytes += changed.size
                                onProgress((writtenBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f))
                            } else {
                                zip.getInputStream(entry).use { input ->
                                    var count: Int
                                    while (input.read(buffer).also { count = it } > 0) {
                                        out.write(buffer, 0, count)
                                        writtenBytes += count
                                        onProgress((writtenBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f))
                                    }
                                }
                            }
                            out.closeEntry()
                            onProgress((writtenBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f))
                        }
                    }
                } ?: error("تعذر إنشاء ملف الإخراج.")
            }
        } finally {
            temp.delete()
        }
    }

    private fun readLayers(timeline: ByteArray): List<Layer> {
        val result = mutableListOf<Layer>()
        parse(timeline).forEachIndexed { index, layerField ->
            if (layerField.number != 2 || layerField.wire != 2) return@forEachIndexed
            val layer = payload(timeline, layerField)
            val fields = parse(layer)
            if (fields.firstOrNull { it.number == 3 && it.wire == 0 }?.value != 7L) return@forEachIndexed
            val ref = Regex("kmm://path-rel/contents%2F([A-Za-z0-9%._() \\-]+)")
                .find(String(layer, Charsets.ISO_8859_1)) ?: return@forEachIndexed
            val entry = try {
                "contents/" + URLDecoder.decode(ref.groupValues[1], "UTF-8")
            } catch (_: Exception) { return@forEachIndexed }

            val metadata = fields.singleOrNull { it.number == 9 && it.wire == 2 }
                ?: error("بنية بيانات الصورة غير معروفة؛ أوقفنا التحليل.")
            val metaBytes = payload(layer, metadata)
            val container = parse(metaBytes).singleOrNull { it.number == 100 && it.wire == 2 }
                ?: error("لم نعثر على حاوية توقيت الصورة.")
            val timing = payload(metaBytes, container)
            val timingFields = parse(timing)
            val start = timingFields.singleOrNull { it.number == 100 && it.wire == 0 }?.value
                ?: error("حقل بداية الصورة غير معروف.")
            val end = timingFields.singleOrNull { it.number == 101 && it.wire == 0 }?.value
                ?: error("حقل نهاية الصورة غير معروف.")
            require(start >= 0L && end > start) { "وجدنا توقيت صورة غير صالح." }
            result += Layer(index, KineImageTiming(entry, start, end))
        }
        return result
    }

    private fun rewriteTimeline(data: ByteArray, edits: Map<Int, Pair<List<Int>, Long>>): ByteArray =
        rewriteTimelineMany(data, edits.mapValues { listOf(it.value) })

    private fun rewriteTimelineMany(
        data: ByteArray,
        edits: Map<Int, List<Pair<List<Int>, Long>>>
    ): ByteArray {
        val out = ByteArrayOutputStream(data.size + 64)
        parse(data).forEachIndexed { index, field ->
            val layerEdits = edits[index]
            if (field.number == 2 && field.wire == 2 && layerEdits != null) {
                var layer = payload(data, field)
                layerEdits.forEach { (path, value) ->
                    layer = rewritePath(layer, path, value)
                }
                key(out, field.number, 2); varint(out, layer.size.toLong()); out.write(layer)
            } else out.write(data, field.start, field.end - field.start)
        }
        return out.toByteArray()
    }

    private fun rewritePath(data: ByteArray, path: List<Int>, value: Long): ByteArray {
        require(path.isNotEmpty())
        val out = ByteArrayOutputStream(data.size + 16)
        var changed = false
        for (field in parse(data)) {
            if (!changed && field.number == path.first()) {
                if (path.size == 1) {
                    require(field.wire == 0) { "نوع حقل التوقيت غير متوقع." }
                    key(out, field.number, 0); varint(out, value)
                } else {
                    require(field.wire == 2) { "حاوية حقل التوقيت غير متوقعة." }
                    val child = rewritePath(payload(data, field), path.drop(1), value)
                    key(out, field.number, 2); varint(out, child.size.toLong()); out.write(child)
                }
                changed = true
            } else out.write(data, field.start, field.end - field.start)
        }
        require(changed) { "لم نعثر على حقل التوقيت المطلوب." }
        return out.toByteArray()
    }

    private fun replaceTimeline(project: ByteArray, timeline: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(project.size + timeline.size)
        out.write(project, 0, 8)
        var position = 8
        var found = false
        while (position < project.size) {
            require(position + 8 <= project.size) { "حاوية المشروع غير مكتملة." }
            val tag = String(project, position, 4, Charsets.US_ASCII)
            val length = readInt(project, position + 4)
            val start = position + 8
            val end = start + length
            require(length >= 0 && end <= project.size) { "حجم جزء المشروع غير صالح." }
            if (tag == "TLIN") {
                require(!found) { "يوجد أكثر من جزء TLIN." }
                found = true
                out.write(tag.toByteArray(Charsets.US_ASCII))
                bigEndianInt(out, timeline.size); out.write(timeline)
            } else out.write(project, position, end - position)
            position = end
        }
        require(found) { "لم يتم العثور على TLIN." }
        return out.toByteArray()
    }

    private fun findTimeline(project: ByteArray): ByteArray {
        require(project.size >= 16 && project[0] == 0xF3.toByte() &&
            project[1] == 0x4B.toByte() && project[2] == 0x4D.toByte() &&
            project[3] == 0xEA.toByte()) { "ملف KineMaster غير صالح." }
        var position = 8
        var found: ByteArray? = null
        while (position < project.size) {
            require(position + 8 <= project.size) { "حاوية المشروع غير مكتملة." }
            val tag = String(project, position, 4, Charsets.US_ASCII)
            val length = readInt(project, position + 4)
            val start = position + 8
            val end = start + length
            require(length >= 0 && end <= project.size) { "حجم جزء المشروع غير صالح." }
            if (tag == "TLIN") {
                require(found == null) { "أكثر من جزء TLIN غير مدعوم." }
                found = project.copyOfRange(start, end)
            }
            position = end
        }
        return found ?: error("لم يتم العثور على TLIN.")
    }

    private fun parse(data: ByteArray): List<Field> {
        val out = mutableListOf<Field>()
        var p = 0
        while (p < data.size) {
            val start = p
            val key = readVarint(data, p); p = key.second
            val rawNumber = key.first ushr 3
            val wire = (key.first and 7L).toInt()
            require(rawNumber in 1L..536870911L) { "رقم حقل protobuf غير صالح." }
            val number = rawNumber.toInt()
            var value: Long? = null
            var payloadStart: Int? = null
            var payloadLength: Int? = null
            when (wire) {
                0 -> { val v = readVarint(data, p); value = v.first; p = v.second }
                1 -> {
                    require(p.toLong() + 8L <= data.size) { "بيانات protobuf مبتورة." }
                    p += 8
                }
                2 -> {
                    val length = readVarint(data, p); p = length.second
                    require(length.first <= Int.MAX_VALUE.toLong()) { "حقل protobuf كبير جداً." }
                    val size = length.first.toInt()
                    require(size >= 0 && p.toLong() + size.toLong() <= data.size.toLong()) {
                        "بيانات protobuf مبتورة."
                    }
                    payloadStart = p
                    payloadLength = size
                    p += size
                }
                5 -> {
                    require(p.toLong() + 4L <= data.size) { "بيانات protobuf مبتورة." }
                    p += 4
                }
                else -> error("نوع protobuf غير مدعوم: $wire.")
            }
            require(p <= data.size) { "بيانات protobuf مبتورة." }
            out += Field(number, wire, start, p, value, payloadStart, payloadLength)
        }
        return out
    }

    private fun payload(data: ByteArray, field: Field): ByteArray {
        val start = field.payloadStart ?: error("حقل protobuf لا يحتوي على بيانات.")
        val length = field.payloadLength ?: error("طول حقل protobuf غير معروف.")
        return data.copyOfRange(start, start + length)
    }

    private fun readVarint(data: ByteArray, initial: Int): Pair<Long, Int> {
        var p = initial; var value = 0L; var shift = 0
        while (p < data.size && shift < 64) {
            val b = data[p++].toInt() and 0xFF
            if (shift == 63) {
                require(b and 0xFE == 0) { "قيمة protobuf varint تتجاوز 64 بت." }
            }
            value = value or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return value to p
            shift += 7
        }
        error("قيمة protobuf varint غير مكتملة.")
    }

    private fun key(out: ByteArrayOutputStream, number: Int, wire: Int) =
        varint(out, ((number shl 3) or wire).toLong())

    private fun varint(out: ByteArrayOutputStream, raw: Long) {
        var value = raw
        while ((value and -128L) != 0L) {
            out.write(((value and 0x7F) or 0x80).toInt()); value = value ushr 7
        }
        out.write(value.toInt())
    }

    private fun readInt(data: ByteArray, p: Int): Int =
        ((data[p].toInt() and 255) shl 24) or ((data[p + 1].toInt() and 255) shl 16) or
            ((data[p + 2].toInt() and 255) shl 8) or (data[p + 3].toInt() and 255)

    private fun bigEndianInt(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 255); out.write((v ushr 16) and 255)
        out.write((v ushr 8) and 255); out.write(v and 255)
    }
}

@Composable
internal fun KineMasterTimingEditorScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf("لم يتم اختيار مشروع") }
    var images by remember { mutableStateOf<List<KineImageTiming>>(emptyList()) }
    var selectedEntry by remember { mutableStateOf("") }
    var deltaText by remember { mutableStateOf("1.0") }
    var status by remember { mutableStateOf("اختر مشروع KineMaster لفحص مدد الصور.") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var deltaMs by remember { mutableStateOf(0L) }
    var importedCues by remember { mutableStateOf<List<TimelineCue>>(emptyList()) }
    var timingJsonName by remember { mutableStateOf("لم يتم اختيار ملف توقيتات") }
    var startImageNumber by remember { mutableStateOf("1") }

    val timingJsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try {
                    val parsed = withContext(Dispatchers.IO) {
                        val raw = resolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: error("تعذر قراءة ملف التوقيتات.")
                        val root = JSONObject(raw)
                        require(root.optString("format") == "ManhwaStudioTimeline") {
                            "صيغة ملف التوقيتات غير معروفة."
                        }
                        val array = root.getJSONArray("cues")
                        List(array.length()) { index ->
                            val cue = array.getJSONObject(index)
                            TimelineCue(
                                imageIndex = cue.getInt("imageIndex"),
                                startMs = cue.getLong("startMs"),
                                endMs = cue.getLong("endMs"),
                                reason = cue.optString("reason")
                            )
                        }.also { cues ->
                            TimelineValidator.validate(cues, cues.size, root.getLong("durationMs"))
                        }
                    }
                    importedCues = parsed
                    timingJsonName = uri.lastPathSegment?.substringAfterLast('/') ?: "timing.json"
                    status = "تم استيراد " + parsed.size + " توقيتاً. اختر المشروع المطابق لتطبيقها."
                } catch (e: Exception) {
                    importedCues = emptyList()
                    status = e.message ?: "تعذر استيراد ملف التوقيتات."
                } finally { busy = false }
            }
        }
    }

    val saveCuesPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destination ->
        val input = source
        val cues = importedCues
        val firstImageIndex = startImageNumber.toIntOrNull()?.minus(1)
        if (destination != null && input != null && cues.isNotEmpty() && firstImageIndex != null) {
            busy = true
            progress = 0f
            status = "جارٍ تطبيق التوقيتات على نسخة جديدة من المشروع…"
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        KineMasterTimingEditor.exportCuesCopy(
                            context, resolver, input, destination, cues, firstImageIndex
                        ) { value -> scope.launch { progress = value } }
                    }
                    status = "اكتملت النسخة الجديدة. تم ضبط مدد الصور ابتداءً من الصورة المختارة؛ لم تتم إضافة مسار صوت جديد."
                } catch (e: Exception) {
                    status = e.message ?: "فشل تطبيق التوقيتات."
                } finally { busy = false }
            }
        }
    }

    val openPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            source = uri
            sourceName = uri.lastPathSegment?.substringAfterLast('/') ?: "project.kine"
            busy = true
            status = "جارٍ تحليل توقيتات الصور…"
            scope.launch {
                try {
                    val found = withContext(Dispatchers.IO) {
                        val temp = File.createTempFile("km_timing_scan_", ".kine", context.cacheDir)
                        try {
                            resolver.openInputStream(uri)?.buffered(256 * 1024)?.use { input ->
                                temp.outputStream().buffered(256 * 1024).use { output ->
                                    input.copyTo(output, bufferSize = 256 * 1024)
                                }
                            } ?: error("تعذر فتح المشروع.")
                            ZipFile(temp).use { zip ->
                                val meta = zip.entries().asSequence()
                                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                                require(meta.size == 1) { "يجب وجود ملف مشروع داخلي واحد." }
                                KineMasterTimingEditor.inspect(zip.getInputStream(meta.single()).use { it.readBytes() })
                            }
                        } finally { temp.delete() }
                    }
                    images = found
                    selectedEntry = found.firstOrNull { item ->
                        found.count { it.startMs == item.endMs } == 1
                    }?.entry.orEmpty()
                    status = "تم تحليل ${found.size} طبقة صورة. التعديل متاح فقط عند وجود صورة تالية واحدة بحد زمني مطابق."
                } catch (e: Exception) {
                    images = emptyList(); selectedEntry = ""
                    status = e.message ?: "تعذر تحليل المشروع."
                } finally { busy = false }
            }
        }
    }

    val savePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destination ->
        val input = source
        if (destination != null && input != null && selectedEntry.isNotBlank()) {
            busy = true; progress = 0f; status = "جارٍ إنشاء نسخة جديدة…"
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        KineMasterTimingEditor.exportCopy(
                            context, resolver, input, destination, selectedEntry, deltaMs
                        ) { value -> scope.launch { progress = value } }
                    }
                    status = "اكتملت النسخة. افتحها في KineMaster وتحقق من التوقيت قبل اعتمادها."
                } catch (e: Exception) {
                    status = e.message ?: "فشل إنشاء النسخة."
                } finally { busy = false }
            }
        }
    }

    val selected = images.firstOrNull { it.entry == selectedEntry }
    val next = selected?.let { current ->
        images.singleOrNull { it.entry != current.entry && it.startMs == current.endMs }
    }

    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                OutlinedButton(onClick = onBack, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("العودة")
                }
                Text("ضبط مدة الصور في KineMaster", style = MaterialTheme.typography.headlineSmall)
                Text("يغيّر الحد بين صورتين متتاليتين فقط، وينشئ نسخة جديدة دون تعديل القالب الأصلي.")
                Button(
                    onClick = { openPicker.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) },
                    enabled = !busy, modifier = Modifier.fillMaxWidth()
                ) { Text("اختيار مشروع KineMaster") }
                Text(sourceName)
                OutlinedButton(
                    onClick = { timingJsonPicker.launch(arrayOf("application/json", "text/json", "*/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("استيراد توقيتات الصوت JSON") }
                Text(timingJsonName)
                if (importedCues.isNotEmpty()) {
                    Text("التوقيتات المستوردة: " + importedCues.size + " صورة")
                    OutlinedTextField(
                        value = startImageNumber,
                        onValueChange = { startImageNumber = it.filter(Char::isDigit).take(4) },
                        label = { Text("رقم أول صورة مستبدلة في القالب (1 = الأولى)") },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy,
                        singleLine = true
                    )
                    val firstIndex = startImageNumber.toIntOrNull()?.minus(1)
                    val remainingImages = firstIndex?.let { images.size - it } ?: 0
                    Text(
                        "ستبقى الصور السابقة كما هي، وتبدأ مدد الصور المستوردة عند الصورة رقم " +
                            (firstIndex?.plus(1) ?: "؟") +
                            ". يجب أن يطابق عدد التوقيتات عدد الصور المتبقية تماماً حتى لا تبقى صور قديمة من القالب.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = { saveCuesPicker.launch("ManhwaStudio_synced_timing.kine") },
                        enabled = !busy && source != null && firstIndex != null &&
                            firstIndex in images.indices && importedCues.size == remainingImages,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("تطبيق التوقيتات وإنشاء نسخة KineMaster") }
                    if (firstIndex != null && (firstIndex !in images.indices || importedCues.size != remainingImages)) {
                        Text(
                            "يجب أن يساوي عدد التوقيتات (" + importedCues.size +
                                ") عدد الصور المتبقية بعد نقطة البداية (" + remainingImages +
                                "). لن نترك صور قالب قديمة أو نعدل صوراً خارج النطاق.",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            if (selected != null && next != null) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("الصورة المختارة: ${selected.entry.substringAfterLast('/')}")
                            Text("مدتها: ${"%.3f".format(selected.durationMs / 1000.0)} ثانية")
                            Text("الصورة التالية: ${next.entry.substringAfterLast('/')}")
                            Text("مدتها: ${"%.3f".format(next.durationMs / 1000.0)} ثانية")
                            OutlinedTextField(
                                value = deltaText, onValueChange = { deltaText = it },
                                label = { Text("التغيير بالثواني (+ زيادة / - تقليل)") },
                                modifier = Modifier.fillMaxWidth(), enabled = !busy, singleLine = true
                            )
                            Button(
                                enabled = !busy && source != null,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    val amount = deltaText.replace(',', '.').toDoubleOrNull()
                                    if (amount == null || amount == 0.0) status = "أدخل رقماً مثل 1 أو -0.5."
                                    else {
                                        deltaMs = (amount * 1000.0).toLong()
                                        savePicker.launch("ManhwaStudio_timing_test.kine")
                                    }
                                }
                            ) { Text("إنشاء نسخة بالتعديل") }
                        }
                    }
                }
            } else if (images.isNotEmpty()) {
                item { Text("لم نجد صورة تالية واحدة بحد مطابق؛ لن نعدّل التوقيتات لحماية المشروع.") }
            }
            if (busy) {
                item { CircularProgressIndicator(); Text("التقدم: ${(progress * 100).toInt()}%") }
            }
            item { Text(status) }
            item { Text("طبقات الصور (${images.size})", style = MaterialTheme.typography.titleMedium) }
            items(images) { timing ->
                val editable = images.count { it.startMs == timing.endMs } == 1
                Card(Modifier.fillMaxWidth().clickable(enabled = editable && !busy) {
                    selectedEntry = timing.entry
                }) {
                    Column(Modifier.padding(10.dp)) {
                        Text(timing.entry.substringAfterLast('/'))
                        Text("البداية ${timing.startMs} ms • النهاية ${timing.endMs} ms • المدة ${"%.2f".format(timing.durationMs / 1000.0)} s")
                        Text(if (editable) "قابلة للتعديل مع الصورة التالية" else "للعرض فقط: لا يوجد حد تالٍ فريد")
                    }
                }
            }
        }
    }
}
