package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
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

@Composable
fun ManhwaStudioApp(resolver: ContentResolver) {
    var screen by remember { mutableStateOf("home") }

    when (screen) {
        "replace" -> FastReplaceApp(resolver) {
            screen = "home"
        }

        "video" -> LongCutScreen {
            screen = "home"
        }

        else -> MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Red,
                secondary = Gold
            )
        ) {
            Scaffold(
                containerColor = Color(0xFF101010)
            ) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(28.dp))

                    Text(
                        "MANHWA STUDIO",
                        color = Red,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Black
                    )

                    Text(
                        "مساحة عمل متكاملة لإنتاج المانهوا",
                        color = Color.LightGray
                    )

                    Spacer(Modifier.height(18.dp))

                    Button(
                        onClick = { screen = "replace" },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                    ) {
                        Icon(Icons.Default.Collections, null)
                        Spacer(Modifier.width(10.dp))
                        Text("استبدال صور KineMaster")
                    }

                    Button(
                        onClick = { screen = "video" },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                    ) {
                        Icon(Icons.Default.Movie, null)
                        Spacer(Modifier.width(10.dp))
                        Text("تقسيم الفيديوهات — LongCut Studio")
                    }

                    Text(
                        "الإصدار 0.3.0 — نسخة دمج أولية",
                        color = Color.Gray,
                        fontSize = 12.sp
                    )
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
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()

    var projectUri by remember { mutableStateOf<Uri?>(null) }
    var projectName by remember { mutableStateOf("") }
    var refs by remember { mutableStateOf<List<AssetRef>>(emptyList()) }
    var images by remember { mutableStateOf<List<PickedImage>>(emptyList()) }
    var sortMode by remember { mutableStateOf("المعرض") }
    var busy by remember { mutableStateOf(false) }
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

                        status =
                            "تم العثور على ${result.first.size} صورة مرتبطة بالمشروع. اختر الصور الجديدة."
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

                    images = loaded
                    status =
                        "تم اختيار ${loaded.size} صورة. راجع ترتيبها قبل إنشاء المشروع."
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
                        val targetRefs = refs.take(
                            minOf(images.size, refs.size)
                        )

                        val useImages = images.take(targetRefs.size)

                        if (useImages.isEmpty()) {
                            error("اختر صوراً جديدة أولاً")
                        }

                        withContext(Dispatchers.IO) {
                            ProjectEngine.replace(
                                resolver,
                                projectUri!!,
                                uri,
                                targetRefs,
                                useImages
                            )
                        }

                        status =
                            "اكتمل إنشاء نسخة جديدة. احتفظ بالأصل وافتح الملف الناتج في KineMaster للاختبار."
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
                            fontWeight = FontWeight.Bold
                        )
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
                    "مشروع جديد مع الحفاظ على الصوت والفيديو وبقية ملفات المشروع دون تغيير متعمد.",
                    color = Color.DarkGray
                )

                Button(
                    onClick = {
                        projectPicker.launch(arrayOf("*/*"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy
                ) {
                    Icon(Icons.Default.FolderOpen, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (projectName.isBlank())
                            "1. اختر ملف مشروع .kine"
                        else
                            "المشروع: $projectName"
                    )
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

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.horizontalScroll(
                                rememberScrollState()
                            )
                        ) {
                            OutlinedButton(
                                onClick = {
                                    images = images.sortedBy {
                                        it.name.lowercase()
                                    }
                                    sortMode = "الاسم تصاعدياً"
                                }
                            ) {
                                Text("حسب الاسم")
                            }

                            OutlinedButton(
                                onClick = {
                                    images = images.sortedBy {
                                        if (it.dateTaken > 0)
                                            it.dateTaken
                                        else
                                            it.dateModified
                                    }
                                    sortMode = "الأقدم أولاً"
                                }
                            ) {
                                Text("الأقدم أولاً")
                            }

                            OutlinedButton(
                                onClick = {
                                    images = images.sortedByDescending {
                                        if (it.dateTaken > 0)
                                            it.dateTaken
                                        else
                                            it.dateModified
                                    }
                                    sortMode = "الأحدث أولاً"
                                }
                            ) {
                                Text("الأحدث أولاً")
                            }

                            OutlinedButton(
                                onClick = {
                                    images = images.reversed()
                                    sortMode = "معكوس"
                                }
                            ) {
                                Text("عكس")
                            }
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
                                    sortMode = "المعرض"
                                }
                            ) {
                                Text("مسح الصور")
                            }
                        }

                        val requiredCount =
                            minOf(images.size, refs.size)

                        Text(
                            "سيتم استبدال: $requiredCount من ${refs.size} صورة أصلية | الصور الزائدة: ${(images.size - refs.size).coerceAtLeast(0)}",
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
                                            f
