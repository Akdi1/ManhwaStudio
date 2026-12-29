package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import java.util.zip.Deflater

private val Red = Color(0xFFE50920)
private val Gold = Color(0xFFFFC64A)

private data class Segment(
    val number: Int,
    val startMs: Long,
    val endMs: Long
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ManhwaStudioApp(contentResolver)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaStudioApp(resolver: ContentResolver) {
    var screen by remember { mutableStateOf("home") }
    var timelineHandoff by remember { mutableStateOf<TimelineHandoff?>(null) }

    when (screen) {
        "replace" -> FastReplaceApp(resolver, timelineHandoff) {
            screen = "home"
        }

        "video" -> LongCutScreen {
            screen = "home"
        }

        "timeline" -> AudioImageTimelineScreen(
            onBack = { screen = "home" },
            onApply = { handoff ->
                timelineHandoff = handoff
                screen = "replace"
            }
        )

        "timing" -> KineMasterTimingEditorScreen {
            screen = "home"
        }

        else -> MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Color(0xFF9B5CFF),
                secondary = Color(0xFF38BDF8),
                background = Color(0xFF090B18),
                surface = Color(0xFF171A2E)
            )
        ) {
            Scaffold(
                containerColor = Color(0xFF090B18),
                topBar = {
                    TopAppBar(
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFF38216B)
                                ) {
                                    Icon(
                                        Icons.Default.Movie,
                                        contentDescription = null,
                                        tint = Color(0xFFD9C2FF),
                                        modifier = Modifier.padding(9.dp).size(25.dp)
                                    )
                                }
                                Column {
                                    Text("ManhwaStudio", fontWeight = FontWeight.ExtraBold)
                                    Text(
                                        "استوديو صناعة فيديوهات المانهوا",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFFB9B7CC)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color(0xFF090B18),
                            titleContentColor = Color.White
                        )
                    )
                }
            ) { padding ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(26.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF24164B))
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = Color(0xFF6D35C8)
                                    ) {
                                        Icon(
                                            Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.padding(13.dp).size(32.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text("اصنع حلقتك بأسلوبك", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.White)
                                        Text("أدوات ذكية لمونتاج المانهوا", color = Color(0xFFD4C7F5))
                                    }
                                }
                                Text(
                                    "استبدل الصور، نسّقها مع التسجيل الصوتي، وجهّز مقاطعك من مكان واحد.",
                                    color = Color(0xFFE8E1F8),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AssistChip(onClick = {}, label = { Text("واجهة عربية") }, leadingIcon = { Icon(Icons.Default.Language, null) })
                                    AssistChip(onClick = {}, label = { Text("0 درهم") }, leadingIcon = { Icon(Icons.Default.Savings, null) })
                                }
                            }
                        }
                    }

                    item {
                        Text("مساحة العمل", color = Color(0xFFBEBBD0), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    item {
                        Button(
                            onClick = { screen = "replace" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 82.dp),
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF6338B8)),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Icon(Icons.Default.Collections, null, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text("استبدال صور KineMaster", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text("Fast Replace • احتفظ بالقالب وترتيب الصور", style = MaterialTheme.typography.bodySmall, color = Color(0xFFE5D8FF))
                            }
                            Icon(Icons.Default.ChevronRight, null)
                        }
                    }
                    item {
                        Button(
                            onClick = { screen = "timeline" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 82.dp),
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF174A86)),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Icon(Icons.Default.GraphicEq, null, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text("مزامنة الصور مع التسجيل", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text("تحليل التسجيل ومراجعة توقيت الصور", style = MaterialTheme.typography.bodySmall, color = Color(0xFFD5E9FF))
                            }
                            Icon(Icons.Default.ChevronRight, null)
                        }
                    }
                    item {
                        Button(
                            onClick = { screen = "timing" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 82.dp),
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4B4A31)),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Icon(Icons.Default.Tune, null, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text("ضبط مدد الصور", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text("اختبار تعديل توقيت صورتين متتاليتين", style = MaterialTheme.typography.bodySmall, color = Color(0xFFF0E8C9))
                            }
                            Icon(Icons.Default.ChevronRight, null)
                        }
                    }
                    item {
                        Button(
                            onClick = { screen = "video" },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 82.dp),
                            shape = RoundedCornerShape(22.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF34304F)),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            Icon(Icons.Default.Movie, null, modifier = Modifier.size(30.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text("تقسيم الفيديوهات", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Text("LongCut Studio • تجهيز المقاطع الطويلة", style = MaterialTheme.typography.bodySmall, color = Color(0xFFE0DDF0))
                            }
                            Icon(Icons.Default.ChevronRight, null)
                        }
                    }
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF15182A))
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Default.Security, null, tint = Color(0xFF55D6B0), modifier = Modifier.size(28.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("ملفاتك تبقى تحت سيطرتك", color = Color.White, fontWeight = FontWeight.Bold)
                                    Text("لا يتم تعديل القالب الأصلي عند إنشاء نسخة جديدة. المشاركة السحابية تتطلب موافقتك.", color = Color(0xFFB8B9C8), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    item {
                        Text(
                            "MANHWASTUDIO  •  الإصدار 0.3.0",
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(0xFF77798F),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

data class AssetRef(
    val entry: String,
    val display: String
)

data class PickedImage(
    val uri: Uri,
    val name: String,
    val dateTaken: Long,
    val dateModified: Long
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FastReplaceApp(
    resolver: ContentResolver,
    initialHandoff: TimelineHandoff? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var projectUri by remember { mutableStateOf<Uri?>(null) }
    var projectName by remember { mutableStateOf("") }
    val templatesDir = remember(context) {
        File(context.filesDir, "saved_kine_templates").apply { mkdirs() }
    }
    var savedTemplates by remember {
        mutableStateOf(templatesDir.listFiles()?.filter {
            it.isFile && it.extension.equals("kine", true)
        }?.sortedBy { it.name.lowercase(Locale.ROOT) } ?: emptyList())
    }
    var savingTemplate by remember { mutableStateOf(false) }
    var refs by remember { mutableStateOf<List<AssetRef>>(emptyList()) }
    // Carry the exact image URIs from semantic analysis into Fast Replace. This avoids
    // asking the user to pick the same images a second time and prevents URI/order drift.
    val handedOffImages = remember(initialHandoff) {
        initialHandoff?.imageUris?.mapIndexed { index, rawUri ->
            val uri = Uri.parse(rawUri)
            PickedImage(
                uri = uri,
                name = uri.lastPathSegment?.substringAfterLast('/') ?: "صورة ${index + 1}",
                dateTaken = 0L,
                dateModified = 0L
            )
        }.orEmpty()
    }
    var images by remember(initialHandoff) { mutableStateOf(handedOffImages) }
    var selectionOrder by remember(initialHandoff) { mutableStateOf(handedOffImages) }
    var sortMode by remember { mutableStateOf("ترتيب الاختيار") }
    var busy by remember { mutableStateOf(false) }
    var removeOldAudio by remember { mutableStateOf(true) }
    var startImage by remember { mutableIntStateOf(1) }
    var narrationUri by remember(initialHandoff) { mutableStateOf(initialHandoff?.audioUri?.let { Uri.parse(it) }) }
    var narrationName by remember(initialHandoff) { mutableStateOf(if (initialHandoff == null) "لم يتم اختيار تسجيل جديد" else "تسجيل من التحليل الدلالي") }
    var narrationDurationMs by remember(initialHandoff) { mutableLongStateOf(initialHandoff?.durationMs ?: 0L) }
    var semanticCues by remember(initialHandoff) { mutableStateOf(initialHandoff?.cues) }
    var semanticSourceImageUris by remember(initialHandoff) { mutableStateOf(initialHandoff?.imageUris.orEmpty()) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var status by remember {
        mutableStateOf("اختر مشروع KineMaster ثم الصور الجديدة")
    }

    val projectPicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                projectUri = uri
                projectName =
                    uri.lastPathSegment?.substringAfterLast('/')
                        ?: "project.kine"

                busy = true
                status = "جارٍ فحص المشروع واستخراج الصور…"

                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            ProjectEngine.scan(resolver, uri)
                        }

                        refs = result.first
                        val inventory = KineMasterTimelineInspector.inspect(result.second)

                        status =
                            "فحص القالب: ${inventory.imageLayers} طبقة صور، ${inventory.audioLayers} طبقة صوت، و${inventory.otherLayers} طبقات أخرى. اختر صورة البداية والصور الجديدة. لم يتم تعديل التوقيتات أو القالب الأصلي."
                    } catch (e: Exception) {
                        status = "تعذر قراءة المشروع: ${e.message}"
                    }

                    busy = false
                }
            }
        }

    val imagePicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments()
        ) { uris ->
            if (uris.isNotEmpty()) {
                scope.launch {
                    val loaded = withContext(Dispatchers.IO) {
                        uris.map { uri ->
                            var name = "image"
                            var dateTaken = 0L
                            var dateModified = 0L

                            resolver.query(
                                uri,
                                arrayOf(
                                    android.provider.OpenableColumns.DISPLAY_NAME,
                                    android.provider.MediaStore.Images.ImageColumns.DATE_TAKEN,
                                    android.provider.MediaStore.Images.ImageColumns.DATE_MODIFIED
                                ),
                                null,
                                null,
                                null
                            )?.use { c ->
                                if (c.moveToFirst()) {
                                    val ni = c.getColumnIndex(
                                        android.provider.OpenableColumns.DISPLAY_NAME
                                    )
                                    val ti = c.getColumnIndex(
                                        android.provider.MediaStore.Images.ImageColumns.DATE_TAKEN
                                    )
                                    val mi = c.getColumnIndex(
                                        android.provider.MediaStore.Images.ImageColumns.DATE_MODIFIED
                                    )

                                    if (ni >= 0) {
                                        name = c.getString(ni) ?: "image"
                                    }

                                    if (ti >= 0 && !c.isNull(ti)) {
                                        dateTaken = c.getLong(ti)
                                    }

                                    if (mi >= 0 && !c.isNull(mi)) {
                                        dateModified = c.getLong(mi) * 1000L
                                    }
                                }
                            }

                            PickedImage(
                                uri,
                                name,
                                dateTaken,
                                dateModified
                            )
                        }
                    }

                    selectionOrder = loaded
                    images = loaded
                    sortMode = "ترتيب الاختيار"
                    status =
                        "تم اختيار ${loaded.size} صورة. راجع ترتيبها قبل إنشاء المشروع."
                }
            }
        }

    val narrationPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val duration = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull() ?: 0L
                require(duration > 0L) { "تعذر قراءة مدة التسجيل." }
                narrationUri = uri
                narrationDurationMs = duration
                semanticCues = null
                narrationName = uri.lastPathSegment?.substringAfterLast('/') ?: "narration"
                status = "تم اختيار التسجيل الجديد: $narrationName — ${formatTime(duration)}. سيبدأ عند أول صورة مستبدلة."
            } catch (e: Exception) {
                narrationUri = null
                narrationDurationMs = 0L
                status = "تعذر قراءة التسجيل: ${e.message}"
            } finally {
                retriever.release()
            }
        }
    }

    val savePicker =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            if (uri != null && projectUri != null) {
                busy = true
                status = "جارٍ إنشاء نسخة المشروع…"

                scope.launch {
                    try {
                        require(startImage in 1..refs.size) {
                            "رقم صورة البداية خارج نطاق صور القالب."
                        }
                        val targetRefs = refs.drop(startImage - 1)
                        require(images.isNotEmpty()) {
                            "اختر الصور الجديدة أولاً."
                        }
                        if (semanticCues != null) {
                            require(images.map { it.uri.toString() } == semanticSourceImageUris) {
                                "تغيرت الصور أو ترتيبها بعد التحليل الدلالي. أعد تحليل هذه الصور بالترتيب الحالي قبل التصدير."
                            }
                        }
                        require(images.size == targetRefs.size) {
                            "عدد الصور الجديدة (" + images.size +
                                ") لا يطابق عدد صور القالب المتبقية ابتداءً من الصورة " +
                                startImage + " (" + targetRefs.size +
                                "). لن ننشئ مشروعاً يترك صوراً قديمة من القالب."
                        }

                        // Keep every selected image in its reviewed order; never truncate silently.
                        val useImages = images

                        val removedAudioLayers = withContext(Dispatchers.IO) {
                            ProjectEngine.replace(
                                context,
                                resolver,
                                projectUri!!,
                                uri,
                                targetRefs,
                                useImages,
                                removeOldAudio,
                                narrationUri,
                                narrationDurationMs,
                                semanticCues
                            ) { progress ->
                                scope.launch(Dispatchers.Main) {
                                    exportProgress = progress
                                }
                            }
                        }

                        status = if (narrationUri != null) {
                            "اكتملت نسخة الصور والصوت الجديد. بدأ الصوت عند أول صورة مستبدلة (الصورة " +
                                startImage + ")، وتم كتم صوت الفيديوهات. افتح المشروع في KineMaster لاختبار التشغيل."
                        } else if (removeOldAudio) {
                            "اكتملت النسخة الجديدة. حُذفت " + removedAudioLayers +
                                " طبقة صوت قديمة وكُتم صوت الفيديوهات. افتحها في KineMaster للاختبار."
                        } else {
                            "اكتمل استبدال الصور في نسخة جديدة. احتفظ بالأصل وافتح الناتج في KineMaster للاختبار."
                        }
                    } catch (e: Exception) {
                        status = "لم يكتمل الإنشاء: ${e.message}"
                    }

                    busy = false
                }
            }
        }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF7654A6),
            secondary = Color(0xFFB58A53)
        )
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            "KineMaster Fast Replace",
                            fontWeight = FontWeight.Bold                        )
                    }
                )
            }
        ) { pad ->

            Column(
                Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    enabled = !busy
                ) {
                    Text("العودة إلى الرئيسية")
                }

                Text(
                    "استبدال الصور دفعة واحدة",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    "استبدال الصور داخل نسخة من القالب مع الحفاظ على ترتيب الصور وبقية العناصر.",
                    color = Color.DarkGray
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = removeOldAudio,
                        onCheckedChange = { removeOldAudio = it },
                        enabled = !busy
                    )
                    Column(Modifier.weight(1f)) {
                        Text("حذف أصوات القالب القديم", fontWeight = FontWeight.SemiBold)
                        Text(
                            "يحذف مسارات الصوت القديمة ويكتم صوت الفيديوهات، مع الاحتفاظ بصورتها.",
                            fontSize = 12.sp,
                            color = Color.Gray
                        )
                    }
                }

                OutlinedButton(
                    onClick = { narrationPicker.launch(arrayOf("audio/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("اختيار تسجيل الحلقة الجديد (اختياري)") }
                Text(
                    if (narrationUri == null) narrationName
                    else "$narrationName — المدة ${formatTime(narrationDurationMs)}",
                    color = Color.DarkGray,
                    fontSize = 12.sp
                )
                if (narrationUri != null) {
                    TextButton(enabled = !busy, onClick = {
                        narrationUri = null
                        narrationDurationMs = 0L
                        semanticCues = null
                        narrationName = "لم يتم اختيار تسجيل جديد"
                    }) { Text("إزالة التسجيل المختار") }
                    Text(
                        "سيُستبدل مسار الصوت الوحيد الموجود في القالب، مع الحفاظ على هويته الداخلية، ويبدأ عند توقيت أول صورة مستبدلة. يلزم أن يحتوي القالب على مسار صوت واحد محفوظ مسبقاً.",
                        color = Color(0xFF805000),
                        fontSize = 12.sp
                    )
                }

                if (savedTemplates.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("قوالبي المحفوظة", fontWeight = FontWeight.Bold)
                            Text("اختر قالباً محفوظاً سابقاً لبدء حلقة جديدة دون إعادة استيراده.", fontSize = 12.sp, color = Color.Gray)
                            savedTemplates.forEach { template ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Movie, null, tint = Color(0xFF7654A6))
                                    Text(template.nameWithoutExtension, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1)
                                    TextButton(enabled = !busy, onClick = {
                                        val uri = Uri.fromFile(template)
                                        projectUri = uri
                                        projectName = template.name
                                        busy = true
                                        status = "جارٍ فتح القالب المحفوظ وفحصه…"
                                        scope.launch {
                                            try {
                                                val result = withContext(Dispatchers.IO) { ProjectEngine.scan(resolver, uri) }
                                                refs = result.first
                                                startImage = 1
                                                val inventory = KineMasterTimelineInspector.inspect(result.second)
                                                status = "تم فتح القالب المحفوظ: ${inventory.imageLayers} صورة و${inventory.audioLayers} صوت. الأصل المحفوظ لم يتغير."
                                            } catch (e: Exception) {
                                                status = "تعذر فتح القالب المحفوظ: ${e.message}"
                                            }
                                            busy = false
                                        }
                                    }) { Text("استخدام") }
                                    IconButton(enabled = !busy, onClick = {
                                        template.delete()
                                        savedTemplates = templatesDir.listFiles()?.filter { it.isFile && it.extension.equals("kine", true) }?.sortedBy { it.name.lowercase(Locale.ROOT) } ?: emptyList()
                                        if (projectUri == Uri.fromFile(template)) {
                                            projectUri = null
                                            projectName = ""
                                            refs = emptyList()
                                        }
                                    }) { Icon(Icons.Default.DeleteOutline, "حذف القالب المحفوظ") }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = { projectPicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                ) {
                    Icon(Icons.Default.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (projectName.isBlank()) "استيراد قالب KineMaster جديد" else "القالب الحالي: $projectName")
                }

                if (projectUri != null) {
                    OutlinedButton(
                        onClick = {
                            val sourceUri = projectUri
                            if (sourceUri != null && !savingTemplate) {
                                savingTemplate = true
                                busy = true
                                status = "جارٍ حفظ نسخة مستقلة من القالب داخل ManhwaStudio…"
                                scope.launch {
                                    try {
                                        val saved = withContext(Dispatchers.IO) {
                                            val base = projectName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _-]"), "_").trim().ifBlank { "KineMaster_Template" }
                                            var destination = File(templatesDir, "$base.kine")
                                            var suffix = 2
                                            while (destination.exists()) {
                                                destination = File(templatesDir, "${base}_$suffix.kine")
                                                suffix++
                                            }
                                            resolver.openInputStream(sourceUri)?.use { input ->
                                                destination.outputStream().buffered().use { output -> input.copyTo(output) }
                                            } ?: error("تعذر قراءة ملف القالب")
                                            destination
                                        }
                                        savedTemplates = templatesDir.listFiles()?.filter { it.isFile && it.extension.equals("kine", true) }?.sortedBy { it.name.lowercase(Locale.ROOT) } ?: emptyList()
                                        status = "تم حفظ القالب محلياً باسم ${saved.name}. يمكنك استخدامه في الحلقات القادمة دون إعادة رفعه."
                                    } catch (e: Exception) {
                                        status = "تعذر حفظ القالب: ${e.message}"
                                    } finally {
                                        savingTemplate = false
                                        busy = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && !savingTemplate
                    ) {
                        Icon(Icons.Default.BookmarkAdd, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (savingTemplate) "جارٍ حفظ القالب…" else "حفظ هذا القالب على الجهاز")
                    }
                }

                if (refs.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                "أصول الصور المكتشفة: ${refs.size}",
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                "اختر أي عدد من الصور الجديدة؛ سيتم استبدال العدد نفسه من الصور الأصلية حسب ترتيب المشروع، مع الحفاظ على بقية الصور."
                            )

                            Text("الحد الأقصى للاستبدال: ${refs.size}")
                        }
                    }

                    Button(
                        onClick = {
                            imagePicker.launch(arrayOf("image/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy
                    ) {
                        Icon(Icons.Default.AddPhotoAlternate, null)
                        Spacer(Modifier.width(8.dp))
                        Text("2. اختر الصور الجديدة دفعة واحدة")
                    }

                    if (images.isNotEmpty()) {
                        Text(
                            "الصور المختارة: ${images.size} — يمكنك ترتيبها قبل التصدير",
                            fontWeight = FontWeight.Bold
                        )

                        Text("اختر طريقة الترتيب ثم راجع القائمة قبل التصدير:", fontSize = 12.sp, color = Color.Gray)

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            OutlinedButton(
                                onClick = {
                                    images = selectionOrder
                                    sortMode = "ترتيب الاختيار"
                                },
                                enabled = !busy
                            ) { Text("حسب اختياري") }

                            OutlinedButton(
                                onClick = {
                                    images = selectionOrder.sortedBy { it.name.lowercase(Locale.ROOT) }
                                    sortMode = "الاسم: A إلى Z"
                                },
                                enabled = !busy
                            ) { Text("الاسم A–Z") }

                            OutlinedButton(
                                onClick = {
                                    images = selectionOrder.sortedByDescending { it.name.lowercase(Locale.ROOT) }
                                    sortMode = "الاسم: Z إلى A"
                                },
                                enabled = !busy
                            ) { Text("الاسم Z–A") }

                            OutlinedButton(
                                onClick = {
                                    images = selectionOrder.sortedBy {
                                        (if (it.dateTaken > 0) it.dateTaken else it.dateModified)
                                            .takeIf { value -> value > 0 } ?: Long.MAX_VALUE
                                    }
                                    sortMode = "التاريخ: الأقدم إلى الأحدث"
                                },
                                enabled = !busy
                            ) { Text("الأقدم ← الأحدث") }

                            OutlinedButton(
                                onClick = {
                                    images = selectionOrder.sortedByDescending {
                                        (if (it.dateTaken > 0) it.dateTaken else it.dateModified)
                                            .takeIf { value -> value > 0 } ?: Long.MIN_VALUE
                                    }
                                    sortMode = "التاريخ: الأحدث إلى الأقدم"
                                },
                                enabled = !busy
                            ) { Text("الأحدث ← الأقدم") }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "الترتيب: $sortMode",
                                Modifier.weight(1f),
                                fontSize = 12.sp,
                                color = Color.Gray
                            )

                            TextButton(
                                onClick = {
                                    images = emptyList()
                                    selectionOrder = emptyList()
                                    sortMode = "ترتيب الاختيار"
                                }
                            ) {
                                Text("مسح الصور")
                            }
                        }

                        val requiredCount =
                            minOf(images.size, refs.size)

                        Text(                            "سيتم استبدال: $requiredCount من ${refs.size} صورة أصلية | الصور الزائدة: ${(images.size - refs.size).coerceAtLeast(0)}",
                            fontWeight = FontWeight.SemiBold,
                            color = if (images.size == requiredCount)
                                Color(0xFF287A45)
                            else
                                Color(0xFF9A5B18)
                        )

                        Text(
                            "الأقدم/الأحدث يعتمد على بيانات المعرض إن كانت متاحة؛ بعض الصور المنقولة لا تحتوي تاريخ التقاط.",
                            fontSize = 11.sp,
                            color = Color.Gray
                        )

                        LazyColumn(
                            Modifier
                                .weight(1f, fill = false)
                                .heightIn(max = 250.dp)
                        ) {
                            itemsIndexed(images) { index, item ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AsyncImage(
                                        item.uri,
                                        null,
                                        Modifier.size(52.dp),
                                        contentScale = ContentScale.Crop
                                    )

                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .padding(horizontal = 8.dp)
                                    ) {
                                        Text(
                                            "${index + 1}. ${item.name}",
                                            maxLines = 1
                                        )

                                        Text(
                                            item.uri.lastPathSegment ?: "",
                                            fontSize = 10.sp,
                                            color = Color.Gray,
                                            maxLines = 1
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            if (index > 0) {
                                                images = images.toMutableList().also {
                                                    val a = it[index - 1]
                                                    it[index - 1] = it[index]
                                                    it[index] = a
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowUp,
                                            "رفع"
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            if (index < images.lastIndex) {
                                                images = images.toMutableList().also {
                                                    val a = it[index + 1]
                                                    it[index + 1] = it[index]
                                                    it[index] = a
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowDown,
                                            "خفض"
                                        )
                                    }

                                    IconButton(
                                        onClick = {
                                            images = images.toMutableList().also {
                                                it.removeAt(index)
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            "حذف من الاختيار"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        "اختر صورة البداية من المشروع",
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (1..refs.size).forEach { number ->
                            FilterChip(
                                selected = startImage == number,
                                onClick = {
                                    if (startImage != number) semanticCues = null
                                    startImage = number
                                },
                                enabled = !busy && refs.size >= number,
                                label = { Text("الصورة $number") }
                            )
                        }
                    }

                    Button(
                        onClick = {
                            exportProgress = 0f
                            status = "في انتظار اختيار مكان حفظ نسخة KineMaster الجديدة…"
                            savePicker.launch(
                                projectName.substringBeforeLast('.') +
                                    "_REPLACED.kine"
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && images.isNotEmpty() && refs.size >= startImage
                    ) {
                        Icon(Icons.Default.Save, null)
                        Spacer(Modifier.width(8.dp))
                        Text("تصدير المشروع")
                    }

                    if (refs.isNotEmpty()) {
                        val expectedImages = (refs.size - startImage + 1).coerceAtLeast(0)
                        if (images.size != expectedImages) {
                            Text(
                                "عدد الصور غير مطابق: اخترت ${images.size} صورة، بينما يلزم ${expectedImages} صورة ابتداءً من صورة القالب رقم ${startImage}. لن يتم تجاهل أي صورة؛ سيُمنع التصدير حتى يتطابق العدد.",
                                color = Color(0xFF9A5B18),
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                if (busy) {
                    LinearProgressIndicator(
                        progress = { exportProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("تقدم إنشاء ملف المشروع: ${(exportProgress.coerceIn(0f, 1f) * 100).toInt()}%")
                }

                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = Color(0xFFF4F0F8)
                    )
                ) {
                    Text(
                        status,
                        Modifier.padding(12.dp)
                    )
                }

                Text(
                    "ملاحظة: هذه نسخة أولية. يجب اختبار الملف الناتج داخل KineMaster قبل الاعتماد عليه، لأن تنسيق المشروع خاص بالتطبيق وقد يختلف حسب الإصدار.",
                    fontSize = 12.sp,
                    color = Color.Gray
                )
            }
        }
    }
}

object ProjectEngine {
    private val imageExt = setOf("jpg", "jpeg", "png", "webp")
    fun scan(
        resolver: ContentResolver,
        uri: Uri
    ): Pair<List<AssetRef>, ByteArray> {
        val tmp = File.createTempFile("km_scan", ".kine")

        resolver.openInputStream(uri)!!.buffered(256 * 1024).use { input ->
            tmp.outputStream().buffered(256 * 1024).use { output ->
                input.copyTo(output, bufferSize = 256 * 1024)
            }
        }

        ZipFile(tmp).use { zip ->
            val metas = zip.entries()
                .asSequence()
                .filter { it.name.endsWith(".kmproject", true) }
                .toList()

            require(metas.size == 1) {
                "لم يتم العثور على ملف مشروع داخلي واحد"
            }

            val bytes = zip.getInputStream(metas[0]).use {
                it.readBytes()
            }

            val refs = Regex(
                "kmm://path-rel/contents%2F([A-Za-z0-9%._() \\-]+)"
            ).findAll(String(bytes, Charsets.ISO_8859_1))
                .mapNotNull { m ->
                    val name = try {
                        "contents/" + URLDecoder.decode(
                            m.groupValues[1],
                            "UTF-8"
                        )
                    } catch (_: Exception) {
                        return@mapNotNull null
                    }

                    if (
                        name.substringAfterLast('.', "").lowercase() in imageExt
                    ) name else null
                }
                .distinct()
                .map {
                    AssetRef(it, it.substringAfterLast('/'))
                }
                .toList()

            require(refs.isNotEmpty()) {
                "لم يتم العثور على صور مرتبطة بالخط الزمني"
            }

            refs.forEach { ref ->
                val imageEntry = zip.getEntry(ref.entry)
                    ?: error("ملف صورة مفقود: ${ref.display}")
                // Read referenced image bytes so ZipFile verifies the entry CRC during import.
                zip.getInputStream(imageEntry).use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (input.read(buffer) != -1) { /* verify complete image entry */ }
                }
            }

            // Match the selectable asset list to actual timeline order, not protobuf byte order.
            val timelineOrder = KineMasterTimingEditor.inspect(bytes)
                .withIndex()
                .associate { it.value.entry to it.index }
            val orderedRefs = refs.sortedBy { timelineOrder[it.entry] ?: Int.MAX_VALUE }
            require(orderedRefs.all { it.entry in timelineOrder }) {
                "تعذر ربط بعض الصور بمواضعها داخل الخط الزمني."
            }
            return orderedRefs to bytes
        }
    }

    fun replace(
        context: Context,
        resolver: ContentResolver,
        source: Uri,
        destination: Uri,
        targets: List<AssetRef>,
        replacements: List<PickedImage>,
        removeOldAudio: Boolean,
        narrationUri: Uri? = null,
        narrationDurationMs: Long = 0L,
        semanticCues: List<TimelineCue>? = null,
        onProgress: (Float) -> Unit = {}
    ): Int {
        require(targets.size == replacements.size)

        val temp = File.createTempFile("km_replace", ".kine")
        val exportTemp = File.createTempFile("km_export_verified", ".kine", context.cacheDir)
        val temporaryVideoFiles = mutableListOf<File>()

        return try {
            resolver.openInputStream(source)!!.buffered(256 * 1024).use { input ->
                temp.outputStream().buffered(256 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            }

            val map = targets.mapIndexed { i, ref ->
                ref.entry to replacements[i].uri
            }.toMap()

            var removedAudioLayers = 0
            var retimedAudioForVerification: KineMasterAudioLayerEditor.Result? = null
            ZipFile(temp).use { zip ->
                val projectEntries = zip.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projectEntries.size == 1) {
                    "يجب أن يحتوي القالب على ملف مشروع داخلي واحد فقط."
                }
                val projectEntry = projectEntries.single()

                val originalProjectBytes = zip.getInputStream(projectEntry).use { it.readBytes() }
                val retimedAudio = if (narrationUri != null) {
                    require(removeOldAudio) {
                        "فعّل حذف صوت القالب القديم قبل إضافة تسجيل الحلقة."
                    }
                    require(targets.isNotEmpty()) { "اختر الصور الجديدة أولاً." }
                    // The archive's asset-reference order is not guaranteed to match timeline order.
                    // Anchor narration to the earliest timeline image among the selected replacement targets.
                    val targetEntries = targets.map { it.entry }.toSet()
                    val originalTimings = KineMasterTimingEditor.inspect(originalProjectBytes)
                    val firstImage = originalTimings
                        .filter { it.entry in targetEntries }
                        .minByOrNull { it.startMs }
                        ?: error("تعذر تحديد بداية أول صورة مستبدلة داخل القالب.")
                    val firstImageIndex = originalTimings.indexOfFirst { it.entry == firstImage.entry }
                    require(firstImageIndex >= 0) { "تعذر تحديد موضع أول صورة في الخط الزمني." }
                    val expectedTargetEntries = originalTimings.drop(firstImageIndex).map { it.entry }.toSet()
                    require(expectedTargetEntries == targetEntries) {
                        "الصور المختارة لا تطابق كل طبقات الصور المتبقية من صورة البداية؛ أعد فحص القالب والصور."
                    }
                    val cueEditedProject = if (semanticCues != null) {
                        require(semanticCues.size == targets.size) {
                            "عدد توقيتات التحليل الدلالي لا يطابق عدد الصور المستبدلة."
                        }
                        TimelineValidator.validate(semanticCues, targets.size, narrationDurationMs)
                        KineMasterTimingEditor.applyCues(
                            originalProjectBytes,
                            semanticCues,
                            firstImage.startMs,
                            firstImageIndex
                        )
                    } else originalProjectBytes
                    val edited = KineMasterAudioLayerEditor.retimeExistingAudio(
                        cueEditedProject, firstImage.startMs, narrationDurationMs
                    )
                    require(zip.getEntry(edited.assetEntry) != null) {
                        "ملف الصوت المرجعي غير موجود داخل القالب: ${edited.assetEntry}"
                    }
                    KineMasterAudioLayerEditor.requireCompatibleAudioFormat(
                        edited.assetEntry,
                        resolver.getType(narrationUri),
                        narrationUri.lastPathSegment
                    )
                    edited
                } else null

                retimedAudioForVerification = retimedAudio
                val cleanedProject = if (removeOldAudio && retimedAudio == null) {
                    KineMasterAudioCleaner.cleanProject(originalProjectBytes)
                } else null

                val projectBytesToWrite = retimedAudio?.projectBytes ?: cleanedProject?.projectBytes
                val narrationAssetEntry = retimedAudio?.assetEntry
                val removedAudioAssets = retimedAudio?.removedAudioAssets.orEmpty()
                removedAudioLayers = retimedAudio?.removedAudioLayers ?: cleanedProject?.removedAudioLayers ?: 0
                val silentVideos = mutableMapOf<String, File>()
                if (removeOldAudio) {
                    zip.entries().asSequence()
                        .filter { it.name.substringAfterLast('.', "").equals("mp4", true) }
                        .forEach { entry ->
                            val sourceVideo = File.createTempFile("km_video_source_", ".mp4", context.cacheDir)
                            val silentVideo = File.createTempFile("km_video_silent_", ".mp4", context.cacheDir)
                            temporaryVideoFiles.add(sourceVideo)
                            temporaryVideoFiles.add(silentVideo)

                            zip.getInputStream(entry).use { input ->
                                sourceVideo.outputStream().use { input.copyTo(it) }
                            }

                            val result = KineMasterAudioCleaner.makeSilentMp4(sourceVideo, silentVideo)
                            if (result != null) {
                                silentVideos[entry.name] = result
                            } else {
                                silentVideo.delete()
                            }
                            sourceVideo.delete()
                        }
                }

                exportTemp.outputStream().buffered(256 * 1024).use { raw ->
                    ZipOutputStream(BufferedOutputStream(raw)).use { out ->
                        // Favor fast export; source media is already compressed (JPEG/MP3/MP4).
                        out.setLevel(Deflater.BEST_SPEED)
                        val entries = zip.entries().asSequence().toList()
                        fun estimatedSize(entry: java.util.zip.ZipEntry): Long {
                            if (removeOldAudio && (
                                    KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, removedAudioAssets) ||
                                        (cleanedProject != null && KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, cleanedProject.removedAudioAssets))
                                    )) return 0L
                            if (narrationAssetEntry != null && entry.name == narrationAssetEntry) {
                                return try {
                                    resolver.openAssetFileDescriptor(narrationUri!!, "r")?.use { it.length }
                                        ?.takeIf { it >= 0L } ?: entry.size.coerceAtLeast(0L)
                                } catch (_: Exception) { entry.size.coerceAtLeast(0L) }
                            }
                            map[entry.name]?.let { uri ->
                                val measured = try {
                                    resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                                } catch (_: Exception) { null }
                                return measured?.takeIf { it >= 0L } ?: entry.size.coerceAtLeast(0L)
                            }
                            if (projectBytesToWrite != null && entry.name == projectEntry.name) {
                                return projectBytesToWrite.size.toLong()
                            }
                            return silentVideos[entry.name]?.length() ?: entry.size.coerceAtLeast(0L)
                        }
                        val totalBytes = entries.sumOf(::estimatedSize).coerceAtLeast(1L)
                        val buffer = ByteArray(128 * 1024)
                        var writtenBytes = 0L
                        fun reportProgress() {
                            onProgress((writtenBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 0.99f))
                        }
                        fun copyTracked(input: java.io.InputStream) {
                            input.use {
                                var count: Int
                                while (it.read(buffer).also { read -> count = read } > 0) {
                                    out.write(buffer, 0, count)
                                    writtenBytes += count
                                    reportProgress()
                                }
                            }
                        }

                        for (entry in entries) {
                            if (removeOldAudio && (
                                    KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, removedAudioAssets) ||
                                        (cleanedProject != null && KineMasterAudioCleaner.isRemovedAudioAsset(entry.name, cleanedProject.removedAudioAssets))
                                    )) continue

                            val replacementUri = map[entry.name]
                                ?: if (narrationAssetEntry != null && entry.name == narrationAssetEntry) narrationUri else null
                            val silentVideo = silentVideos[entry.name]
                            val projectChanged = projectBytesToWrite != null && entry.name == projectEntry.name
                            val unchangedStoredAsset = replacementUri == null && silentVideo == null &&
                                !projectChanged && entry.method == ZipEntry.STORED
                            val newEntry = ZipEntry(entry.name).apply {
                                time = entry.time
                                comment = entry.comment
                                method = if (unchangedStoredAsset) ZipEntry.STORED else ZipEntry.DEFLATED
                                if (method == ZipEntry.STORED) {
                                    size = entry.size
                                    compressedSize = entry.size
                                    crc = entry.crc
                                }
                            }
                            out.putNextEntry(newEntry)

                            when {
                                replacementUri != null -> {
                                    copyTracked(resolver.openInputStream(replacementUri) ?: error("تعذر قراءة الصورة البديلة."))
                                }
                                projectChanged -> {
                                    val changedProjectBytes = projectBytesToWrite
                                        ?: error("بيانات المشروع المعدلة غير موجودة.")
                                    out.write(changedProjectBytes)
                                    writtenBytes += changedProjectBytes.size
                                    reportProgress()
                                }
                                silentVideo != null -> {
                                    copyTracked(silentVideo.inputStream())
                                }
                                else -> {
                                    copyTracked(zip.getInputStream(entry))
                                }
                            }

                            out.closeEntry()
                        }
                        onProgress(0.99f)
                    }
                }

            }

            // Validate the completed archive and every entry before exposing it to the user.
            ZipFile(exportTemp).use { verified ->
                val projectEntries = verified.entries().asSequence()
                    .filter { it.name.endsWith(".kmproject", true) }.toList()
                require(projectEntries.size == 1) { "التصدير غير صالح: يجب أن يحتوي ملف KineMaster على مشروع داخلي واحد." }
                verified.entries().asSequence().forEach { entry ->
                    verified.getInputStream(entry).use { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (input.read(buffer) >= 0) { /* consume to validate ZIP CRC */ }
                    }
                }
                val inventory = KineMasterTimelineInspector.inspect(
                    verified.getInputStream(projectEntries.single()).use { it.readBytes() }
                )
                if (retimedAudioForVerification != null) {
                    val verifiedAudio = retimedAudioForVerification!!
                    require(inventory.audioLayers == 1) {
                        "فشل التحقق: يجب أن يحتوي المشروع الناتج على مسار الصوت الجديد وحده."
                    }
                    val audio = KineMasterAudioLayerInspector.inspect(
                        verified.getInputStream(projectEntries.single()).use { it.readBytes() }
                    ).single()
                    require(
                        audio.assetEntry == verifiedAudio.assetEntry &&
                            audio.timelineStartMs == verifiedAudio.timelineStartMs &&
                            audio.timelineEndMs == verifiedAudio.timelineEndMs &&
                            audio.sourceDurationMs == verifiedAudio.sourceDurationMs
                    ) { "فشل التحقق من مسار الصوت الجديد." }
                    require(verified.getEntry(verifiedAudio.assetEntry) != null) {
                        "ملف الصوت الجديد غير موجود داخل الحزمة."
                    }
                    if (semanticCues != null) {
                        val verifiedImages = KineMasterTimingEditor.inspect(
                            verified.getInputStream(projectEntries.single()).use { it.readBytes() }
                        )
                        val firstTargetEntry = targets.firstOrNull()?.entry
                            ?: error("لا توجد صورة بداية للتحقق من التوقيتات.")
                        val firstIndex = verifiedImages.indexOfFirst { it.entry == firstTargetEntry }
                        require(firstIndex >= 0) { "اختفت صورة البداية بعد التصدير." }
                        val actualCueImages = verifiedImages.drop(firstIndex)
                        require(actualCueImages.size == semanticCues.size) {
                            "عدد صور الحلقة الناتجة لا يطابق التوقيتات الدلالية."
                        }
                        val anchorMs = actualCueImages.first().startMs
                        semanticCues.forEachIndexed { index, cue ->
                            val actual = actualCueImages[index]
                            require(
                                actual.startMs == anchorMs + cue.startMs &&
                                    actual.endMs == anchorMs + cue.endMs
                            ) { "فشل التحقق من توقيت الصورة ${index + 1} بعد التصدير." }
                        }
                    }
                } else if (removeOldAudio) {
                    require(inventory.audioLayers == 0) {
                        "فشل التحقق: ما زالت هناك مسارات صوت قديمة داخل الخط الزمني."
                    }
                }
            }
            resolver.openOutputStream(destination, "w")!!.use { output ->
                exportTemp.inputStream().buffered(256 * 1024).use { input ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            }
            onProgress(1f)
            removedAudioLayers
        } finally {
            temporaryVideoFiles.forEach { it.delete() }
            exportTemp.delete()
            temp.delete()
        }
    }
}
@OptIn(UnstableApi::class)
@Composable
private fun LongCutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var episodeTitle by remember { mutableStateOf("") }

    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var videoName by remember {
        mutableStateOf("لم يتم اختيار فيديو بعد")
    }
    var durationMs by remember { mutableStateOf(0L) }

    var splitMinutes by remember { mutableStateOf("1") }
    var splitSeconds by remember { mutableStateOf("0") }

    var segments by remember {
        mutableStateOf<List<Segment>>(emptyList())
    }

    var status by remember {
        mutableStateOf("اختر فيديو للبدء")
    }

    var exporting by remember { mutableStateOf(false) }
    var exportIndex by remember { mutableIntStateOf(0) }
    var exportTotal by remember { mutableIntStateOf(0) }

    var backgroundMode by remember {
        mutableStateOf("قالب Manhwa Kings")
    }

    var backgroundUri by remember {
        mutableStateOf<Uri?>(null)
    }

    val pickVideo =
        rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri != null) {
                videoUri = uri

                val retriever = MediaMetadataRetriever()

                try {
                    retriever.setDataSource(context, uri)

                    durationMs =
                        retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION
                        )?.toLongOrNull() ?: 0L

                    videoName = uri.lastPathSegment ?: "video"
                    segments = emptyList()

                    status =
                        "تم تحميل الفيديو — المدة ${formatTime(durationMs)}"
                } catch (e: Exception) {
                    status = "تعذر قراءة الفيديو: ${e.message}"
                } finally {
                    retriever.release()
                }
            }
        }

    val pickBackground =
        rememberLauncherForActivityResult(
            ActivityResultContracts.GetContent()
        ) { uri ->
            if (uri != null) {
                backgroundUri = uri
                backgroundMode = "خلفية مخصصة"
                status =
                    "تم اختيار الخلفية المخصصة. ستظهر في المعاينة."
            }
        }

    val bgBitmap = remember(backgroundUri) {
        if (backgroundUri == null) {
            context.assets
                .open("manhwa_kings_background.png")
                .use {
                    BitmapFactory.decodeStream(it)?.asImageBitmap()
                }
        } else {
            context.contentResolver
                .openInputStream(backgroundUri!!)
                ?.use {
                    BitmapFactory.decodeStream(it)?.asImageBitmap()
                }
        }
    }

    fun createPlan() {
        val mins = splitMinutes.toLongOrNull() ?: 0L
        val secs = splitSeconds.toLongOrNull() ?: 0L
        val chunk = (mins * 60 + secs) * 1000L

        if (videoUri == null) {
            status = "اختر الفيديو أولاً"
            return
        }

        if (chunk <= 0 || durationMs <= 0) {
            status = "أدخل مدة تقسيم صحيحة"
            return
        }

        val list = mutableListOf<Segment>()
        var start = 0L
        var n = 1

        while (start < durationMs) {
            val end = minOf(start + chunk, durationMs)
            list += Segment(n++, start, end)
            start = end
        }

        segments = list
        status =
            "تم إنشاء ${list.size} مقطعاً متتابعاً. الصوت الأصلي محفوظ."
    }

    fun exportAll() {
        val uri = videoUri ?: return

        if (segments.isEmpty() || exporting) return

        exporting = true
        exportIndex = 0
        exportTotal = segments.size

        val outDir = File(
            context.getExternalFilesDir(null),
            "LongCutExports"
        ).apply {
            mkdirs()
        }

        fun exportNext(index: Int) {
            if (index >= segments.size) {
                exporting = false
                status =
                    "اكتمل التصدير: ${segments.size} ملفاً داخل مجلد LongCutExports."
                return
            }

            val seg = segments[index]

            val clipped = MediaItem.Builder()
                .setUri(uri)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(seg.startMs)
                        .setEndPositionMs(seg.endMs)
                        .build()
                )
                .build()

            val safeTitle = episodeTitle.trim()
                .ifBlank { "Episode" }
                .replace(Regex("""[\\/:*?"<>|]"""), "_")
                .trim()
            val output = File(
                outDir,
                "${safeTitle}_الجزء_%02d.mp4".format(Locale.US, seg.number)
            )

            if (output.exists()) {
                output.delete()
            }

            val listener = object : Transformer.Listener {
                override fun onCompleted(
                    composition: androidx.media3.transformer.Composition,
                    result: ExportResult
                ) {
                    exportIndex = index + 1
                    exportNext(index + 1)
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    result: ExportResult,                    exception: ExportException
                ) {
                    exporting = false
                    status =
                        "فشل تصدير الجزء ${seg.number}: ${exception.message}"
                }
            }

            try {
                Transformer.Builder(context)
                    .addListener(listener)
                    .build()
                    .start(
                        EditedMediaItem.Builder(clipped).build(),
                        output.absolutePath
                    )
            } catch (e: Exception) {
                exporting = false
                status = "تعذر بدء التصدير: ${e.message}"
            }
        }

        status = "جارٍ التصدير…"
        exportNext(0)
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Red,
            secondary = Gold,
            background = Color(0xFF101010),
            surface = Color(0xFF1B1B1B),
            onSurface = Color.White
        )
    ) {
        Scaffold(
            containerColor = Color(0xFF101010)
        ) { padding ->

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("العودة إلى الرئيسية")
                    }
                }

                item {
                    Text(
                        "LONGCUT STUDIO",
                        color = Red,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Black
                    )

                    Text(
                        "تقسيم الفيديوهات الطويلة إلى مقاطع قصيرة",
                        color = Color.LightGray
                    )
                }

                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF202020)
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "معاينة قالب Manhwa Kings",
                                fontWeight = FontWeight.Bold
                            )

                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(9f / 16f)
                                    .background(Color.White)
                            ) {
                                bgBitmap?.let {
                                    Image(
                                        it,
                                        null,
                                        Modifier.fillMaxSize(),
                                        contentScale = ContentScale.FillBounds
                                    )
                                }

                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(0.315f)
                                        .align(Alignment.TopCenter)
                                        .offset(y = 0.dp)
                                        .padding(top = 0.dp)
                                )

                                Text(
                                    "منطقة وضع الفيديو الأفقي\n(سيتم تركيب الفيديو هنا في مرحلة إخراج القالب)",
                                    color = Color.DarkGray,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .background(
                                            Color.White.copy(alpha = 0.88f),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(8.dp)
                                )
                            }

                            Text(
                                "القالب العمودي 9:16 — الخلفية الأصلية مضمّنة",
                                color = Gold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                item {
                    Button(
                        onClick = {
                            pickVideo.launch("video/*")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Movie, null)
                        Spacer(Modifier.width(8.dp))
                        Text("اختيار فيديو طويل")
                    }

                    Text(
                        videoName,
                        color = Color.LightGray,
                        modifier = Modifier.padding(top = 6.dp)
                    )

                    if (durationMs > 0) {
                        Text(
                            "مدة الفيديو: ${formatTime(durationMs)}",
                            color = Gold
                        )
                    }
                }

                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF202020)
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "معاينة قالب Manhwa Kings",
                                fontWeight = FontWeight.Bold
                            )

                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(9f / 16f)
                                    .background(Color.White)
                            ) {
                                bgBitmap?.let {                                    Image(
                                        it,
                                        null,
                                        Modifier.fillMaxSize(),
                                        contentScale = ContentScale.FillBounds
                                    )
                                }

                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(0.315f)
                                        .align(Alignment.TopCenter)
                                        .offset(y = 0.dp)
                                        .padding(top = 0.dp)
                                )

                                Text(
                                    "منطقة وضع الفيديو الأفقي\n(سيتم تركيب الفيديو هنا في مرحلة إخراج القالب)",
                                    color = Color.DarkGray,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .background(
                                            Color.White.copy(alpha = 0.88f),
                                            RoundedCornerShape(8.dp)
                                        )
                                        .padding(8.dp)
                                )
                            }

                            Text(
                                "القالب العمودي 9:16 — الخلفية الأصلية مضمّنة",
                                color = Gold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                item {
                    Button(
                        onClick = {
                            pickVideo.launch("video/*")
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Movie, null)
                        Spacer(Modifier.width(8.dp))
                        Text("اختيار فيديو طويل")
                    }

                    Text(
                        videoName,
                        color = Color.LightGray,
                        modifier = Modifier.padding(top = 6.dp)
                    )

                    if (durationMs > 0) {
                        Text(
                            "مدة الفيديو: ${formatTime(durationMs)}",
                            color = Gold
                        )
                    }
                }

                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF202020)
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("اسم الحلقة والأجزاء", fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = episodeTitle,
                                onValueChange = { episodeTitle = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("اسم الحلقة") },
                                placeholder = { Text("مثال: زافير") }
                            )
                            Text(
                                "سيُضاف رقم الجزء تلقائياً إلى الاسم: ${episodeTitle.ifBlank { "اسم الحلقة" }} - الجزء 1، 2، 3…",
                                color = Gold,
                                style = MaterialTheme.typography.bodySmall
                            )
                            if (segments.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        val allNames = segments.joinToString("\\n") {
                                            "${episodeTitle.trim().ifBlank { "الحلقة" }} - الجزء ${it.number}"
                                        }
                                        clipboard.setText(AnnotatedString(allNames))
                                        status = "تم نسخ أسماء جميع الأجزاء."
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.ContentCopy, null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("نسخ جميع أسماء الأجزاء")
                                }
                            }
                        }
                    }
                }

                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF202020)
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "مدة كل مقطع",
                                fontWeight = FontWeight.Bold
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    splitMinutes,
                                    {
                                        splitMinutes =
                                            it.filter(Char::isDigit)
                                    },
                                    label = { Text("الدقائق") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )

                                OutlinedTextField(
                                    splitSeconds,
                                    {
                                        splitSeconds =
                                            it.filter(Char::isDigit).take(2)
                                    },
                                    label = { Text("الثواني") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true
                                )
                            }

                            Button(
                                onClick = { createPlan() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("إنشاء خطة التقسيم")
                            }
                        }
                    }
                }

                item {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFF202020)
                        )
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "إعدادات القالب",
                                fontWeight = FontWeight.Bold
                            )

                            Text(
                                "الخلفية: $backgroundMode",
                                color = Gold
                            )

                            OutlinedButton(
                                onClick = {
                                    pickBackground.launch("image/*")
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("اختيار خلفية أخرى من المعرض")
                            }

                            Text(
                                "الصوت: الاحتفاظ بالصوت الأصلي",
                                color = Color.LightGray
                            )

                            Text(
                                "موضع الفيديو: منطقة الوسط البيضاء في قالب Manhwa Kings. دمج الفيديو داخل التصميم أثناء التصدير ما زال قيد التنفيذ.",
                                color = Color.LightGray
                            )

                            Text(
                                "المقدمة والخاتمة: ستضافان في مرحلة لاحقة.",
                                color = Color.LightGray
                            )
                        }
                    }
                }

                if (segments.isNotEmpty()) {
                    item {
                        Text(
                            "المقاطع (${segments.size})",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    }

                    items(segments) { seg ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = Color(0xFF202020)
                            )
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${episodeTitle.trim().ifBlank { "الحلقة" }} - الجزء ${seg.number}",
                                        color = Gold,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(
                                                AnnotatedString("${episodeTitle.trim().ifBlank { "الحلقة" }} - الجزء ${seg.number}")
                                            )
                                            status = "تم نسخ اسم الجزء ${seg.number}."
                                        }
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "نسخ اسم الجزء", tint = Gold)
                                    }
                                }
                                Text(
                                    "${formatTime(seg.startMs)} → ${formatTime(seg.endMs)}",
                                    color = Color.White
                                )
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = { exportAll() },
                            enabled = !exporting,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (exporting)
                                    "جارٍ التصدير $exportIndex / $exportTotal"
                                else
                                    "تصدير جميع المقاطع"
                            )
                        }

                        if (exporting) {
                            LinearProgressIndicator(
                                progress = {
                                    if (exportTotal == 0) 0f
                                    else exportIndex.toFloat() / exportTotal
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                item {
                    Text(
                        status,
                        color = Gold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                    )

                    Text(
                        "ملاحظة الإصدار 0.2: يمكن اختيار الخلفية من المعرض ومعاينتها. التصدير الحالي يقص الفيديو الأصلي ويحافظ على صوته؛ لا يدمج الخلفية والفيديو في ملف عمودي نهائي بعد. تركيب الطبقات، تحريك الفيديو، المقدمة والخاتمة ما زالت قيد التطوير.",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)

    return "%02d:%02d:%02d".format(
        total / 3600,
        (total % 3600) / 60,
        total % 60
    )
}