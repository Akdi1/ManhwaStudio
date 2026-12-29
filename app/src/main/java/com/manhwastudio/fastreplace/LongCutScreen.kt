package com.manhwakings.fastreplace

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private data class Video(val uri: Uri, val name: String, val durationMs: Long)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LongCutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var video by remember { mutableStateOf<Video?>(null) }
    var frame by remember { mutableStateOf<Bitmap?>(null) }
    var previewAt by remember { mutableFloatStateOf(0.1f) }

    var customBackground by remember { mutableStateOf<Bitmap?>(null) }
    val builtIn = remember {
        context.assets.open("manhwa_kings_background.png").use { BitmapFactory.decodeStream(it)!! }
    }
    val background = customBackground ?: builtIn

    var title by remember { mutableStateOf("") }
    var showPart by remember { mutableStateOf(true) }
    var captionY by remember { mutableFloatStateOf(0.30f) }
    var size by remember { mutableFloatStateOf(1f) }
    var centerY by remember { mutableFloatStateOf(LongCutLogic.WINDOW_CENTER_Y) }
    var fill by remember { mutableStateOf(true) }
    var height by remember { mutableIntStateOf(1920) }

    var byCount by remember { mutableStateOf(false) }
    var seconds by remember { mutableStateOf("60") }
    var count by remember { mutableStateOf("3") }
    var segments by remember { mutableStateOf<List<Segment>>(emptyList()) }
    var skipped by remember { mutableStateOf<Set<Int>>(emptySet()) }

    var job by remember { mutableStateOf<Job?>(null) }
    var current by remember { mutableFloatStateOf(0f) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("اختر فيديو للبدء") }
    val exporting = job != null

    BackHandler(enabled = exporting) { status = "أوقف التصدير قبل الخروج." }
    DisposableEffect(exporting) {
        view.keepScreenOn = exporting
        onDispose { view.keepScreenOn = false }
    }

    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val duration = withContext(Dispatchers.IO) { videoDuration(context, uri) }
                video = Video(uri, displayName(context.contentResolver, uri), duration)
                segments = emptyList()
                frame = null
                if (title.isBlank()) title = video!!.name.substringBeforeLast('.')
                status = "تم تحميل الفيديو — المدة ${formatTime(duration)}"
            } catch (e: Exception) {
                status = "تعذر قراءة الفيديو: ${e.message}"
            }
        }
    }

    val pickBackground = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { readBitmap(context, uri) }.getOrNull() }
            if (loaded == null) status = "تعذر قراءة صورة الخلفية." else customBackground = loaded
        }
    }

    LaunchedEffect(video, previewAt) {
        val source = video ?: return@LaunchedEffect
        frame = withContext(Dispatchers.IO) {
            runCatching { readFrame(context, source.uri, (source.durationMs * previewAt).toLong()) }.getOrNull()
        }
    }

    fun caption(segment: Segment?) = if (showPart) "الجزء ${segment?.number ?: 1}" else ""

    val preview = remember(frame, background, title, showPart, captionY, size, centerY, fill, segments) {
        renderPreview(frame, background, title, caption(segments.firstOrNull()), captionY, size, centerY, fill)
    }

    fun plan() {
        val source = video ?: return
        try {
            segments = if (byCount) LongCutLogic.planByCount(source.durationMs, count.toIntOrNull() ?: 0)
            else LongCutLogic.planByDuration(source.durationMs, (seconds.toLongOrNull() ?: 0L) * 1000)
            skipped = emptySet()
            status = "الخطة: ${segments.size} جزءاً."
        } catch (e: Exception) {
            segments = emptyList()
            status = e.message ?: "تعذر إنشاء الخطة."
        }
    }

    fun export() {
        val source = video ?: return
        val shape = frame ?: run {
            status = "انتظر ظهور المعاينة أولاً."
            return
        }
        val selected = segments.filter { it.number !in skipped }
        val width = if (height == 1920) 1080 else 720
        done = 0
        total = selected.size
        job = scope.launch {
            var temp: File? = null
            var folder = ""
            try {
                val placement = LongCutLogic.place(width, height, shape.width, shape.height, size, centerY, fill)
                for (segment in selected) {
                    current = 0f
                    status = "جارٍ تصدير الجزء ${segment.number}…"
                    val layer = withContext(Dispatchers.Default) {
                        LongCutExporter.overlay(background, width, height, placement, title, caption(segment), captionY)
                    }
                    val output = File(context.cacheDir, "longcut_${segment.number}.mp4").also { it.delete() }
                    temp = output
                    LongCutExporter.export(context, source.uri, segment, placement, layer, output) { current = it }
                    folder = LongCutExporter.publish(context, output, LongCutLogic.fileName(title, segment.number))
                    output.delete()
                    done++
                }
                status = "اكتمل: $done ملفاً في $folder"
            } catch (e: CancellationException) {
                status = "أُوقف التصدير بعد $done من $total."
                throw e
            } catch (e: Exception) {
                status = "فشل التصدير بعد $done من $total: ${e.message}"
            } finally {
                temp?.delete()
                job = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("LongCut", fontWeight = FontWeight.Bold) },
                actions = { TextButton(onClick = onBack, enabled = !exporting) { Text("رجوع") } }
            )
        },
        bottomBar = {
            Surface {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    if (exporting) {
                        LinearProgressIndicator(
                            progress = { if (total == 0) 0f else (done + current) / total },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("$done من $total — ${(current * 100).toInt()}% (ابقَ داخل التطبيق)")
                    }
                    Text(status)
                    if (exporting) {
                        OutlinedButton(onClick = { job?.cancel() }) { Text("إيقاف") }
                    } else if (segments.isNotEmpty()) {
                        Button(
                            onClick = { export() },
                            enabled = segments.size > skipped.size,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("تصدير ${segments.size - skipped.size} جزءاً") }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Button(
                    onClick = { pickVideo.launch(arrayOf("video/*")) },
                    enabled = !exporting,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(video?.name ?: "اختيار الفيديو الطويل") }
            }

            item {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(preview.asImageBitmap(), "معاينة", Modifier.fillMaxWidth(0.7f).aspectRatio(9f / 16f))
                }
                if (video != null) {
                    Text("لقطة المعاينة")
                    Slider(previewAt, { previewAt = it }, enabled = !exporting)
                }
            }

            item {
                Text("التصميم", fontWeight = FontWeight.Bold)
                Text("حجم الفيديو: ${(size * 100).toInt()}%")
                Slider(size, { size = it }, valueRange = 0.6f..1.6f, enabled = !exporting)
                Text("موضع الفيديو (أعلى ← أسفل)")
                Slider(centerY, { centerY = it }, valueRange = 0.2f..0.8f, enabled = !exporting)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(fill, { fill = true }, { Text("ملء الإطار") }, enabled = !exporting)
                    FilterChip(!fill, { fill = false }, { Text("الفيديو كاملاً") }, enabled = !exporting)
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TextButton(
                        onClick = {
                            size = 1f
                            centerY = LongCutLogic.WINDOW_CENTER_Y
                            captionY = 0.30f
                        },
                        enabled = !exporting
                    ) { Text("ضبط القالب الأصلي") }
                    TextButton(onClick = { pickBackground.launch(arrayOf("image/*")) }, enabled = !exporting) {
                        Text("خلفية أخرى")
                    }
                    if (customBackground != null) {
                        TextButton(onClick = { customBackground = null }, enabled = !exporting) {
                            Text("خلفية Manhwa Kings")
                        }
                    }
                }
            }

            item {
                Text("العنوان", fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    title, { title = it },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !exporting,
                    label = { Text("اسم الحلقة (اتركه فارغاً لإخفائه)") }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(showPart, { showPart = it }, enabled = !exporting)
                    Text("كتابة رقم الجزء")
                }
                Text("موضع العنوان")
                Slider(captionY, { captionY = it }, valueRange = 0.02f..0.98f, enabled = !exporting)
            }

            item {
                Text("التقسيم", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!byCount, { byCount = false; segments = emptyList() }, { Text("حسب المدة") }, enabled = !exporting)
                    FilterChip(byCount, { byCount = true; segments = emptyList() }, { Text("حسب العدد") }, enabled = !exporting)
                }
                if (!byCount) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(30, 60, 90, 180).forEach { value ->
                            FilterChip(
                                seconds == value.toString(),
                                { seconds = value.toString(); segments = emptyList() },
                                { Text(if (value < 120) "$value ث" else "${value / 60} د") },
                                enabled = !exporting
                            )
                        }
                    }
                }
                OutlinedTextField(
                    if (byCount) count else seconds,
                    { text ->
                        val digits = text.filter(Char::isDigit).take(5)
                        if (byCount) count = digits else seconds = digits
                        segments = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !exporting,
                    label = { Text(if (byCount) "عدد الأجزاء" else "مدة الجزء بالثواني") }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(height == 1920, { height = 1920 }, { Text("1080p") }, enabled = !exporting)
                    FilterChip(height == 1280, { height = 1280 }, { Text("720p (أسرع)") }, enabled = !exporting)
                }
                Button(
                    onClick = { plan() },
                    enabled = video != null && !exporting,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("إنشاء خطة التقسيم") }
            }

            items(segments) { segment ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        segment.number !in skipped,
                        { checked ->
                            skipped = if (checked) skipped - segment.number else skipped + segment.number
                        },
                        enabled = !exporting
                    )
                    Text(
                        String.format(
                            Locale.US, "%d) %s → %s", segment.number,
                            formatTime(segment.startMs), formatTime(segment.endMs)
                        )
                    )
                }
            }
        }
    }
}

private fun videoDuration(context: Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(duration > 0) { "مدة الفيديو غير معروفة." }
        return duration
    } finally {
        retriever.release()
    }
}

/** A frame at [atMs], already rotated, scaled down for the preview (its aspect ratio drives the layout). */
private fun readFrame(context: Context, uri: Uri, atMs: Long): Bitmap? {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val full = retriever.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        val scale = minOf(1f, 960f / maxOf(full.width, full.height))
        return Bitmap.createScaledBitmap(full, (full.width * scale).toInt(), (full.height * scale).toInt(), true)
    } finally {
        retriever.release()
    }
}

private fun readBitmap(context: Context, uri: Uri): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2560) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options)!! }
}

private fun renderPreview(
    frame: Bitmap?,
    background: Bitmap,
    title: String,
    part: String,
    captionY: Float,
    size: Float,
    centerY: Float,
    fill: Boolean
): Bitmap {
    val width = 540
    val height = 960
    // Without a video yet, show a 16:9 placeholder.
    val placement = LongCutLogic.place(width, height, frame?.width ?: 16, frame?.height ?: 9, size, centerY, fill)
    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    canvas.drawColor(android.graphics.Color.BLACK)
    val video = placement.video
    val target = RectF(video.left, video.top, video.left + video.width, video.top + video.height)
    if (frame != null) {
        canvas.drawBitmap(frame, null, target, Paint(Paint.FILTER_BITMAP_FLAG))
    } else {
        canvas.drawRect(target, Paint().apply { color = android.graphics.Color.DKGRAY })
    }
    canvas.drawBitmap(
        LongCutExporter.overlay(background, width, height, placement, title, part, captionY), 0f, 0f, null
    )
    return result
}
