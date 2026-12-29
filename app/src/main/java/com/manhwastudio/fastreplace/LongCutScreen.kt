package com.manhwakings.fastreplace

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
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
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private data class Segment(
    val number: Int,
    val startMs: Long,
    val endMs: Long
)

private val Red = Color(0xFFE50920)
private val Gold = Color(0xFFFFC64A)

@OptIn(UnstableApi::class)
@Composable
internal fun LongCutScreen(onBack: () -> Unit) {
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
                        "التصدير الحالي يقص الفيديو الأصلي فقط؛ لا يدمج الخلفية معه بعد.",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
