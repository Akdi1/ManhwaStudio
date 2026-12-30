package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.zip.ZipInputStream

/** One screen, in order: template, first narrated image, images, narration, sync, export. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeScreen(onOpenLongCut: () -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()

    val templatesDir = remember { File(context.filesDir, "saved_kine_templates").apply { mkdirs() } }
    var saved by remember { mutableStateOf(listTemplates(templatesDir)) }

    var template by remember { mutableStateOf<Uri?>(null) }
    var templateName by remember { mutableStateOf("") }
    var refs by remember { mutableStateOf<List<AssetRef>>(emptyList()) }
    var thumbs by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    var templateAudio by remember { mutableStateOf<String?>(null) }

    var picked by remember { mutableStateOf<List<PickedImage>>(emptyList()) }
    var images by remember { mutableStateOf<List<PickedImage>>(emptyList()) }
    var startImage by remember { mutableIntStateOf(1) }
    var rhythm by remember { mutableLongStateOf(0L) }
    var length by remember { mutableStateOf(SyncLogic.Length.TEMPLATE) }
    var minutes by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Int?>(null) }
    // The last removed image and its position, for one-step undo.
    var removed by remember { mutableStateOf<Pair<Int, PickedImage>?>(null) }

    var audio by remember { mutableStateOf<Uri?>(null) }
    var audioName by remember { mutableStateOf("") }
    var removeAudio by remember { mutableStateOf(true) }
    var duration by remember { mutableLongStateOf(0L) }

    // boundaries[i] = time at which image i+2 appears
    var boundaries by remember { mutableStateOf<List<Long>>(emptyList()) }
    var minPause by remember { mutableFloatStateOf(1.2f) }
    var speed by remember { mutableFloatStateOf(1f) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }

    // Sentence-by-sentence sync: where each sentence starts, and how many images each one got.
    var sentences by remember { mutableStateOf<List<Long>>(emptyList()) }
    var counts by remember { mutableStateOf<List<Int>>(emptyList()) }
    var sentencePause by remember { mutableFloatStateOf(0.5f) }
    var stopAt by remember { mutableStateOf<Long?>(null) }

    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var status by remember { mutableStateOf("ابدأ باختيار قالب KineMaster") }

    fun pause() {
        player?.takeIf { it.isPlaying }?.pause()
        playing = false
        stopAt = null
    }

    fun play(from: Long? = null) {
        stopAt = null
        val current = player ?: return
        if (from != null) {
            current.seekTo(from.coerceAtLeast(0L).toInt())
            position = from.coerceAtLeast(0L)
        }
        current.start()
        runCatching { current.playbackParams = current.playbackParams.setSpeed(speed) }
        playing = true
    }

    DisposableEffect(Unit) { onDispose { player?.release() } }
    LaunchedEffect(playing) {
        while (playing) {
            val current = player ?: break
            position = current.currentPosition.toLong()
            if (!current.isPlaying) playing = false
            stopAt?.let { if (position >= it) pause() }
            delay(50)
        }
    }

    fun resetSync() {
        pause()
        boundaries = emptyList()
        counts = emptyList()
    }

    /** Recomputes the timing from the sentence assignment; later sentences are not used yet. */
    fun applyCounts(next: List<Int>): Boolean = try {
        boundaries = if (next.isEmpty()) emptyList() else SyncLogic.boundariesFromSentences(
            sentences, next, next.sum(), sentences.getOrNull(next.size) ?: duration
        )
        counts = next
        true
    } catch (e: Exception) {
        status = e.message ?: "تعذرت المزامنة."
        false
    }

    /** Jumps back while tapping: taps made after the new position are dropped so they can be redone. */
    fun rewind(ms: Long) {
        val to = ((player?.currentPosition?.toLong() ?: 0L) - ms).coerceAtLeast(0L)
        boundaries = boundaries.filter { it < to }
        counts = emptyList()
        play(to)
    }

    fun setImages(list: List<PickedImage>) {
        // Changes after the synced images do not affect the timing, so keep it.
        val synced = if (boundaries.isNotEmpty() || counts.isNotEmpty()) boundaries.size + 1 else 0
        if (list.take(synced).map { it.uri } != images.take(synced).map { it.uri }) resetSync()
        images = list
        selected = null
    }

    fun moveImage(from: Int, to: Int) {
        if (from !in images.indices || to !in images.indices) return
        setImages(images.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    fun removeImage(index: Int) {
        val image = images[index]
        removed = index to image
        picked = picked - image
        setImages(images.filterIndexed { i, _ -> i != index })
        status = "حُذفت: ${image.name}"
    }

    fun restoreImage() {
        val (index, image) = removed ?: return
        removed = null
        picked = picked + image
        setImages(images.toMutableList().also { it.add(index.coerceAtMost(it.size), image) })
        status = "أُعيدت: ${image.name}"
    }

    fun openTemplate(uri: Uri, name: String) {
        busy = true
        progress = 0f
        status = "جارٍ فحص القالب…"
        template = null
        refs = emptyList()
        thumbs = emptyMap()
        resetSync()
        scope.launch {
            try {
                val (found, project) = withContext(Dispatchers.IO) { ProjectEngine.scan(resolver, uri) }
                val previews = withContext(Dispatchers.IO) {
                    readThumbnails(resolver, uri, found.take(10).map { it.entry }.toSet())
                }
                rhythm = runCatching { KineMasterStyleEditor.rhythmMs(project) }.getOrDefault(0L)
                templateAudio = runCatching {
                    KineMasterAudioLayerInspector.inspect(project).minByOrNull { it.timelineStartMs }?.assetEntry
                }.getOrNull()
                template = uri
                templateName = name
                refs = found
                thumbs = previews
                startImage = 1
                status = "القالب جاهز: ${found.size} صورة."
            } catch (e: Exception) {
                status = "تعذر قراءة القالب: ${e.message}"
            }
            busy = false
        }
    }

    val templatePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openTemplate(uri, displayName(resolver, uri))
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val loaded = withContext(Dispatchers.IO) { uris.map { readImage(resolver, it) } }
            picked = loaded
            removed = null
            setImages(loaded)
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                resetSync()
                sentences = emptyList()
                player?.release()
                player = null
                audio = null
                val ms = withContext(Dispatchers.IO) { readDuration(context, uri) }
                val created = withContext(Dispatchers.IO) {
                    MediaPlayer().apply {
                        setDataSource(context, uri)
                        prepare()
                    }
                }
                player = created
                audio = uri
                duration = ms
                position = 0L
                audioName = displayName(resolver, uri)
                status = "التسجيل: $audioName — ${formatTime(ms)}"
            } catch (e: Exception) {
                status = "تعذر قراءة التسجيل: ${e.message}"
            }
        }
    }

    fun saveTemplate(uri: Uri) {
        busy = true
        progress = 0f
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val name = templateName.removeSuffix(".kine").replace(Regex("[/\\\\]"), "_")
                    resolver.openInputStream(uri)!!.use { input ->
                        File(templatesDir, "$name.kine").outputStream().use { input.copyTo(it) }
                    }
                }
                saved = listTemplates(templatesDir)
                status = "حُفظ القالب داخل التطبيق."
            } catch (e: Exception) {
                status = "تعذر حفظ القالب: ${e.message}"
            }
            busy = false
        }
    }

    val needed = if (refs.isEmpty()) 0 else refs.size - startImage + 1
    val countMatches = needed > 0 && images.isNotEmpty()
    val syncStarted = boundaries.isNotEmpty()
    // A partial sync exports only the images that have a time.
    val timed = syncStarted || counts.isNotEmpty()
    val used = if (timed) minOf(boundaries.size + 1, images.size) else images.size

    val savePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { destination ->
        val source = template
        if (destination != null && source != null) {
            busy = true
            progress = 0f
            pause()
            status = "جارٍ إنشاء المشروع…"
            scope.launch {
                try {
                    val narration = audio
                    val synced = if (narration != null && timed) listOf(0L) + boundaries else emptyList()
                    val choice = if (narration == null && length == SyncLogic.Length.RECORDING) {
                        SyncLogic.Length.TEMPLATE
                    } else length
                    // "Ends with the recording" keeps only the synced images.
                    val exported = if (choice == SyncLogic.Length.RECORDING && synced.isNotEmpty()) {
                        images.take(synced.size)
                    } else images
                    val plan = SyncLogic.plan(
                        synced, exported.size, if (narration != null) duration else 0L, choice,
                        ((minutes.toDoubleOrNull() ?: 0.0) * 60_000).toLong()
                    )
                    withContext(Dispatchers.IO) {
                        ProjectEngine.replace(
                            context, resolver, source, destination, startImage - 1, exported,
                            narration != null || removeAudio, narration, duration, plan.offsets, plan.durationMs
                        ) { progress = it }
                    }
                    status = "اكتمل المشروع. افتحه في KineMaster للمسات الأخيرة."
                } catch (e: Exception) {
                    status = "لم يكتمل التصدير: ${e.message}"
                }
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("ManhwaStudio", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = { pause(); onOpenLongCut() }, enabled = !busy) { Text("LongCut") }
                }
            )
        },
        bottomBar = {
            Surface {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (busy && progress > 0f && progress < 1f) Text("${(progress * 100).toInt()}%")
                    Text(status)
                    selected?.let { from ->
                        Text("الصورة ${from + 1} محددة: اضغط المكان الذي تريد نقلها إليه.")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { moveImage(from, 0) }) { Text("إلى الأول") }
                            TextButton(onClick = { moveImage(from, images.lastIndex) }) { Text("إلى الآخر") }
                            TextButton(onClick = { selected = null }) { Text("إلغاء") }
                        }
                    }
                    if (removed != null && selected == null) {
                        TextButton(onClick = { restoreImage() }, enabled = !busy) { Text("تراجع عن الحذف") }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Step("1. القالب")
                Button(onClick = { templatePicker.launch(arrayOf("*/*")) }, enabled = !busy) {
                    Text(if (template == null) "اختيار ملف .kine" else templateName)
                }
                template?.let { uri ->
                    if (uri.scheme != "file") {
                        TextButton(onClick = { saveTemplate(uri) }, enabled = !busy) { Text("حفظ القالب في التطبيق") }
                    }
                }
                saved.forEach { file ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { openTemplate(Uri.fromFile(file), file.name) },
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) { Text(file.name) }
                        TextButton(
                            onClick = {
                                file.delete()
                                saved = listTemplates(templatesDir)
                            },
                            enabled = !busy
                        ) { Text("حذف") }
                    }
                }
            }

            if (refs.isNotEmpty()) item {
                Step("2. أول صورة في السرد (المقدمة قبلها تبقى، والشعار لا يُحسب)")
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    refs.forEachIndexed { index, ref ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            thumbs[ref.entry]?.let {
                                Image(it.asImageBitmap(), null, Modifier.size(64.dp), contentScale = ContentScale.Crop)
                            }
                            FilterChip(
                                selected = startImage == index + 1,
                                onClick = {
                                    if (startImage != index + 1) resetSync()
                                    startImage = index + 1
                                },
                                label = { Text("${index + 1}") },
                                enabled = !busy
                            )
                        }
                    }
                }
            }

            if (refs.isNotEmpty()) item {
                Step("3. صور الحلقة الجديدة")
                Button(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = !busy) {
                    Text("اختيار الصور دفعة واحدة")
                }
                Text(
                    "في القالب $needed — المختار ${images.size}",
                    color = if (countMatches) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                )
                if (images.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { setImages(picked) }, enabled = !busy) { Text("ترتيب الاختيار") }
                        TextButton(
                            onClick = {
                                setImages(picked.sortedWith(compareBy(SyncLogic.naturalOrder) { it.name }))
                            },
                            enabled = !busy
                        ) { Text("الاسم") }
                        TextButton(
                            onClick = { setImages(picked.sortedBy { imageDate(it) }) },
                            enabled = !busy
                        ) { Text("الأقدم أولاً") }
                        TextButton(
                            onClick = { setImages(picked.sortedByDescending { imageDate(it) }) },
                            enabled = !busy
                        ) { Text("الأحدث أولاً") }
                        TextButton(onClick = { setImages(images.reversed()) }, enabled = !busy) { Text("عكس") }
                    }
                }
            }

            if (refs.isNotEmpty()) itemsIndexed(images) { index, image ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            if (selected == index) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
                        )
                        .clickable(enabled = !busy) {
                            val from = selected
                            when (from) {
                                null -> selected = index
                                index -> selected = null
                                else -> moveImage(from, index)
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(image.uri, null, Modifier.size(52.dp), contentScale = ContentScale.Crop)
                    Text("${index + 1}. ${image.name}", Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1)
                    TextButton(
                        onClick = { setImages(images.toMutableList().also { Collections.swap(it, index, index - 1) }) },
                        enabled = !busy && index > 0
                    ) { Text("▲") }
                    TextButton(
                        onClick = { setImages(images.toMutableList().also { Collections.swap(it, index, index + 1) }) },
                        enabled = !busy && index < images.lastIndex
                    ) { Text("▼") }
                    TextButton(onClick = { removeImage(index) }, enabled = !busy) {
                        Text("✕", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (refs.isNotEmpty()) item {
                Step("4. التسجيل الصوتي الجديد")
                val extension = templateAudio?.substringAfterLast('.')
                Text(
                    if (extension == null) "هذا القالب بلا مسار صوت قابل للاستخدام: أضف له مساراً في KineMaster أولاً."
                    else "يجب أن يكون التسجيل بصيغة .$extension مثل صوت القالب."
                )
                Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }, enabled = !busy && extension != null) {
                    Text(if (audio == null) "اختيار التسجيل" else audioName)
                }
                if (audio == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(removeAudio, { removeAudio = it }, enabled = !busy)
                        Text("حذف أصوات القالب (التصدير دون تسجيل)")
                    }
                } else {
                    Text("تُحذف كل الأصوات القديمة، ويبدأ التسجيل عند الصورة $startImage.")
                    TextButton(
                        onClick = {
                            resetSync()
                            sentences = emptyList()
                            player?.release()
                            player = null
                            audio = null
                        },
                        enabled = !busy
                    ) { Text("إزالة التسجيل") }
                }
            }

            if (audio != null && countMatches && images.size > 1) {
                item {
                    Step("5. المزامنة (اختيارية: بدونها تبقى مدد صور القالب)")
                    Text("أ) جملة بجملة — الأدق: أنت تحدد صور كل جملة", fontWeight = FontWeight.Bold)
                    if (sentences.isEmpty()) {
                        Text("أقل وقفة بين جملتين: ${String.format(Locale.US, "%.1f", sentencePause)} ثانية")
                        Slider(sentencePause, { sentencePause = it }, valueRange = 0.2f..1.5f, enabled = !busy)
                        Button(
                            onClick = {
                                val source = audio ?: return@Button
                                resetSync()
                                busy = true
                                progress = 0f
                                status = "جارٍ تقسيم الصوت إلى جمل…"
                                scope.launch {
                                    try {
                                        val found = withContext(Dispatchers.Default) {
                                            SyncLogic.findSilences(
                                                AudioLevels.read(context, source), AudioLevels.WINDOW_MS,
                                                (sentencePause * 1000).toLong()
                                            )
                                        }
                                        sentences = SyncLogic.sentenceStarts(found, duration)
                                        status = "قُسم الصوت إلى ${sentences.size} جملة."
                                    } catch (e: Exception) {
                                        status = "تعذر التحليل: ${e.message}"
                                    }
                                    busy = false
                                }
                            },
                            enabled = !busy
                        ) { Text("تقسيم الصوت إلى جمل") }
                    } else {
                        SentenceSync(
                            images = images,
                            starts = sentences,
                            counts = counts,
                            durationMs = duration,
                            playing = playing,
                            enabled = !busy,
                            onPlay = { from, to ->
                                play(from)
                                stopAt = to
                            },
                            onPause = { pause() },
                            onSplit = {
                                val now = player?.currentPosition?.toLong() ?: 0L
                                val index = counts.size
                                val end = sentences.getOrNull(index + 1) ?: duration
                                if (now > sentences[index] && now < end) {
                                    val changed = SyncLogic.splitSentence(sentences, now, duration)
                                    if (changed != sentences) {
                                        sentences = changed
                                        pause()
                                    }
                                }
                            },
                            onMergeNext = {
                                sentences = sentences.filterIndexed { i, _ -> i != counts.size + 1 }
                            },
                            onAssign = { count ->
                                pause()
                                val next = counts + count
                                if (applyCounts(next)) {
                                    if (next.sum() == images.size || next.size == sentences.size) {
                                        status = "اكتملت المزامنة. راجعها ثم صدّر."
                                    } else {
                                        play(sentences[next.size])
                                        stopAt = sentences.getOrNull(next.size + 1) ?: duration
                                    }
                                }
                            },
                            onUndo = {
                                pause()
                                applyCounts(counts.dropLast(1))
                            },
                            onRestart = {
                                resetSync()
                                sentences = emptyList()
                            }
                        )
                    }

                    Text("ب) من الوقفات تلقائياً — أقل وقفة: ${String.format(Locale.US, "%.1f", minPause)} ثانية")
                    Slider(minPause, { minPause = it }, valueRange = 0.4f..3f, enabled = !busy)
                    Button(
                        onClick = {
                            val source = audio ?: return@Button
                            resetSync()
                            busy = true
                            progress = 0f
                            status = "جارٍ تحليل الوقفات على الهاتف…"
                            scope.launch {
                                try {
                                    val found = withContext(Dispatchers.Default) {
                                        SyncLogic.findSilences(
                                            AudioLevels.read(context, source), AudioLevels.WINDOW_MS,
                                            (minPause * 1000).toLong()
                                        )
                                    }
                                    boundaries = SyncLogic.boundariesFromSilences(found, images.size, duration)
                                    status = "وُجدت ${found.size} وقفة، والمطلوب ${images.size - 1}. " +
                                        if (found.size == images.size - 1) "راجع التوقيتات." else "العدد مختلف: راجع كل انتقال."
                                } catch (e: Exception) {
                                    status = "تعذر التحليل: ${e.message}"
                                }
                                busy = false
                            }
                        },
                        enabled = !busy
                    ) { Text("كشف الوقفات") }

                    Text("ج) بالنقر أثناء الاستماع — ${formatTime(position)} / ${formatTime(duration)}")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1f, 1.25f, 1.5f).forEach { value ->
                            FilterChip(
                                selected = speed == value,
                                onClick = {
                                    speed = value
                                    if (playing) play()
                                },
                                label = { Text("${value}x") }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { if (playing) pause() else play() }, enabled = !busy) {
                            Text(if (playing) "إيقاف" else "تشغيل")
                        }
                        OutlinedButton(onClick = { resetSync(); play(0L) }, enabled = !busy) {
                            Text("من البداية")
                        }
                        OutlinedButton(
                            onClick = {
                                val removed = boundaries.lastOrNull() ?: return@OutlinedButton
                                boundaries = boundaries.dropLast(1)
                                counts = emptyList()
                                play(removed - 3000L)
                            },
                            enabled = !busy && boundaries.isNotEmpty()
                        ) { Text("تراجع") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { rewind(5_000) }, enabled = !busy) { Text("رجوع 5 ث") }
                        OutlinedButton(onClick = { rewind(10_000) }, enabled = !busy) { Text("رجوع 10 ث") }
                    }
                    images.getOrNull(boundaries.size)?.let { current ->
                        Text("على الشاشة الآن: الصورة ${boundaries.size + 1}")
                        AsyncImage(current.uri, null, Modifier.size(160.dp), contentScale = ContentScale.Fit)
                    }
                    images.getOrNull(boundaries.size + 1)?.let { next ->
                        Text("التالية: اضغط الزر عندما يحين وقتها")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(next.uri, null, Modifier.size(96.dp), contentScale = ContentScale.Fit)
                            Button(
                                onClick = {
                                    val now = player?.currentPosition?.toLong() ?: return@Button
                                    counts = emptyList()
                                    boundaries = SyncLogic.addBoundary(boundaries, now, images.size, duration)
                                },
                                modifier = Modifier.weight(1f).height(96.dp),
                                enabled = !busy && playing
                            ) { Text("الصورة ${boundaries.size + 2} الآن") }
                        }
                    }
                    Text("اكتمل ${boundaries.size} من ${images.size - 1} انتقال")
                    if (syncStarted) {
                        TextButton(onClick = { resetSync() }, enabled = !busy) { Text("إلغاء المزامنة") }
                    }
                }
                if (boundaries.isNotEmpty()) item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(images[0].uri, null, Modifier.size(40.dp), contentScale = ContentScale.Crop)
                        Text("1: من البداية", Modifier.weight(1f).padding(horizontal = 8.dp))
                        TextButton(onClick = { play(0L) }) { Text("سماع") }
                    }
                }
                itemsIndexed(boundaries) { index, time ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        images.getOrNull(index + 1)?.let {
                            AsyncImage(it.uri, null, Modifier.size(40.dp), contentScale = ContentScale.Crop)
                        }
                        Text(
                            "${index + 2}: ${formatTime(time)}.${(time % 1000) / 100}",
                            Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        TextButton(onClick = { boundaries = SyncLogic.nudge(boundaries, index, -200, duration) }) { Text("−0.2") }
                        TextButton(onClick = { boundaries = SyncLogic.nudge(boundaries, index, 200, duration) }) { Text("+0.2") }
                        TextButton(onClick = { play(time - 1500L) }) { Text("سماع") }
                    }
                }
            }

            if (refs.isNotEmpty()) item {
                Step("6. التصدير")
                if (images.isEmpty()) {
                    Text("اختر صور الحلقة أولاً.", color = MaterialTheme.colorScheme.error)
                } else {
                    Text("مدة الفيديو")
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            length == SyncLogic.Length.TEMPLATE, { length = SyncLogic.Length.TEMPLATE },
                            { Text("حسب القالب") }
                        )
                        FilterChip(
                            length == SyncLogic.Length.CUSTOM, { length = SyncLogic.Length.CUSTOM },
                            { Text("أحددها") }
                        )
                        if (audio != null) FilterChip(
                            length == SyncLogic.Length.RECORDING, { length = SyncLogic.Length.RECORDING },
                            { Text("تنتهي مع التسجيل") }
                        )
                    }
                    when {
                        length == SyncLogic.Length.CUSTOM -> OutlinedTextField(
                            minutes, { text -> minutes = text.filter { it.isDigit() || it == '.' }.take(5) },
                            label = { Text("المدة بالدقائق، مثلاً 25") }, singleLine = true
                        )
                        length == SyncLogic.Length.RECORDING && audio != null ->
                            Text(if (timed) "تُصدَّر الصور المزامَنة فقط: $used." else "تتوزع كل الصور على التسجيل.")
                        rhythm > 0 -> {
                            val rest = images.size - if (audio != null && timed) used else 0
                            val estimate = rhythm * rest + if (audio != null && timed) duration else 0L
                            Text("تُصدَّر ${images.size} صورة — المدة التقريبية ${formatTime(estimate)}")
                        }
                    }
                }
                Button(
                    onClick = { savePicker.launch(templateName.removeSuffix(".kine") + "_NEW.kine") },
                    enabled = !busy && countMatches,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("تصدير المشروع الجديد") }
            }
        }
    }
}

@Composable
private fun Step(title: String) {
    Text(title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
}

private fun listTemplates(dir: File): List<File> =
    dir.listFiles()?.filter { it.isFile && it.extension.equals("kine", true) }
        ?.sortedBy { it.name.lowercase(Locale.ROOT) } ?: emptyList()

private fun imageDate(image: PickedImage): Long =
    if (image.dateTaken > 0) image.dateTaken else image.dateModified

internal fun displayName(resolver: ContentResolver, uri: Uri): String = runCatching {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"

/** Providers expose different columns, so ask for all of them and read what exists. */
private fun readImage(resolver: ContentResolver, uri: Uri): PickedImage {
    var taken = 0L
    var modified = 0L
    runCatching {
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                fun value(column: String): Long {
                    val i = c.getColumnIndex(column)
                    return if (i >= 0 && !c.isNull(i)) c.getLong(i) else 0L
                }
                taken = value("datetaken")
                modified = value(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                if (modified == 0L) modified = value("date_modified") * 1000L
            }
        }
    }
    return PickedImage(uri, displayName(resolver, uri), taken, modified)
}

private fun readDuration(context: Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        val ms = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        require(ms > 0L) { "مدة التسجيل غير معروفة." }
        return ms
    } finally {
        retriever.release()
    }
}

/** Small previews of the template's first images, read in one pass over the archive. */
private fun readThumbnails(resolver: ContentResolver, uri: Uri, entries: Set<String>): Map<String, Bitmap> {
    val result = mutableMapOf<String, Bitmap>()
    runCatching {
        ZipInputStream(resolver.openInputStream(uri)!!.buffered()).use { zip ->
            while (result.size < entries.size) {
                val entry = zip.nextEntry ?: break
                if (entry.name !in entries) continue
                val bytes = zip.readBytes()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { result[entry.name] = it }
            }
        }
    }
    return result
}
