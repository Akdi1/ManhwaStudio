package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

private data class TimelineImage(val uri: Uri, val name: String)

@Composable
fun AudioImageTimelineScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var audioName by remember { mutableStateOf("لم يتم اختيار تسجيل") }
    var durationMs by remember { mutableLongStateOf(0L) }
    var images by remember { mutableStateOf<List<TimelineImage>>(emptyList()) }
    var status by remember { mutableStateOf("اختر التسجيل ثم الصور بالترتيب الذي تريده.") }

    val audioPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull() ?: 0L
                audioUri = uri
                audioName = uri.lastPathSegment ?: "audio"
                status = if (durationMs > 0) {
                    "تم تحميل التسجيل. هذه الشاشة تجهّز الخط الزمني للمراجعة."
                } else {
                    "تعذر قراءة مدة التسجيل؛ جرّب ملفاً صوتياً آخر."
                }
            } catch (e: Exception) {
                status = "تعذر قراءة التسجيل: ${e.message}"
            } finally {
                retriever.release()
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            images = uris.mapIndexed { index, uri ->
                TimelineImage(uri, uri.lastPathSegment?.substringAfterLast('/') ?: "صورة ${index + 1}")
            }
            status = "تم تحميل ${uris.size} صورة. ترتيبها الحالي هو الترتيب الذي اخترته."
        }
    }

    fun time(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0)
        return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(containerColor = androidx.compose.ui.graphics.Color(0xFF101010)) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                        Text("العودة")
                    }
                    Text("مزامنة الصور مع التسجيل", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "أنت تحدد ترتيب الصور. هذه النسخة تعرض بيانات التسجيل والصور وتجهّز الخط الزمني؛ تحليل الكلام الدلالي بالذكاء الاصطناعي لم يُربط بعد.",
                        color = androidx.compose.ui.graphics.Color.LightGray
                    )
                }
                item {
                    Button(onClick = { audioPicker.launch("audio/*") }, modifier = Modifier.fillMaxWidth()) {
                        Text("1. اختيار التسجيل الصوتي")
                    }
                    Text(audioName, color = androidx.compose.ui.graphics.Color.White)
                    if (durationMs > 0) Text("المدة: ${time(durationMs)}", color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                }
                item {
                    Button(
                        onClick = { imagePicker.launch(arrayOf("image/*")) },
                        enabled = audioUri != null,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("2. اختيار الصور بالترتيب") }
                    Text("عدد الصور: ${images.size}", color = androidx.compose.ui.graphics.Color.White)
                }
                itemsIndexed(images) { index, image ->
                    Card {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AsyncImage(model = image.uri, contentDescription = null, modifier = Modifier.size(76.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("الصورة ${index + 1}")
                                Text(image.name, maxLines = 2)
                                Row {
                                    TextButton(
                                        enabled = index > 0,
                                        onClick = {
                                            val copy = images.toMutableList()
                                            val item = copy.removeAt(index)
                                            copy.add(index - 1, item)
                                            images = copy
                                        }
                                    ) { Text("↑") }
                                    TextButton(
                                        enabled = index < images.lastIndex,
                                        onClick = {
                                            val copy = images.toMutableList()
                                            val item = copy.removeAt(index)
                                            copy.add(index + 1, item)
                                            images = copy
                                        }
                                    ) { Text("↓") }
                                    TextButton(onClick = { images = images.filterIndexed { i, _ -> i != index } }) {
                                        Text("حذف")
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            status = if (durationMs > 0 && images.isNotEmpty()) {
                                "تم التحقق من المدخلات. الخطوة التالية هي ربط محرك تفريغ صوتي مع توقيتات وتحليل دلالي؛ لم يتم إنشاء توقيتات ذكية أو تصدير ملف مزامنة بعد."
                            } else {
                                "اختر تسجيلاً وصورة واحدة على الأقل."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("فحص المدخلات وتجهيز المزامنة") }
                    Text(status, color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                }
            }
        }
    }
}
