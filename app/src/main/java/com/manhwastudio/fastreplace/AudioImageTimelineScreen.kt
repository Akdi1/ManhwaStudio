package com.manhwakings.fastreplace

import android.content.Intent
import android.media.MediaMetadataRetriever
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

private data class TimelineImage(val uri: android.net.Uri, val name: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioImageTimelineScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val checkpointStore = remember { TimelineCheckpointStore(context) }
    val initialCheckpoint = remember { checkpointStore.load() }
    var audioUri by remember { mutableStateOf(initialCheckpoint?.audioUri?.let { android.net.Uri.parse(it) }) }
    var audioName by remember { mutableStateOf(initialCheckpoint?.audioName ?: "لم يتم اختيار تسجيل") }
    var durationMs by remember { mutableLongStateOf(initialCheckpoint?.durationMs ?: 0L) }
    val restoredImages: List<TimelineImage> = initialCheckpoint?.images?.map { saved ->
        TimelineImage(android.net.Uri.parse(saved.uri), saved.name)
    } ?: emptyList()
    var images by remember { mutableStateOf<List<TimelineImage>>(restoredImages) }
    var provider by remember { mutableStateOf(initialCheckpoint?.provider ?: AiProvider.GEMINI) }
    var providerMenu by remember { mutableStateOf(false) }
    var cloudConsent by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(
            if (initialCheckpoint != null) "تم استعادة اختياراتك السابقة. راجع الملفات قبل المتابعة؛ الموافقة السحابية تحتاج تأكيداً جديداً."
            else "اختر التسجيل والصور، ثم راجع إعدادات الذكاء الاصطناعي."
        )
    }

    LaunchedEffect(audioUri, audioName, durationMs, images, provider) {
        if (audioUri == null && images.isEmpty()) {
            checkpointStore.clear()
        } else {
            checkpointStore.save(
                TimelineCheckpoint(
                    audioUri = audioUri?.toString(),
                    audioName = audioName,
                    durationMs = durationMs,
                    images = images.map { SavedTimelineImage(it.uri.toString(), it.name) },
                    provider = provider,
                    cloudConsent = cloudConsent
                )
            )
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                audioUri = uri
                audioName = uri.lastPathSegment ?: "audio"
                status = if (durationMs > 0) "تم تحميل التسجيل." else "تعذر قراءة مدة التسجيل."
            } catch (e: Exception) {
                status = "تعذر قراءة التسجيل: ${e.message}"
            } finally { retriever.release() }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
            images = uris.mapIndexed { i, uri ->
                TimelineImage(uri, uri.lastPathSegment?.substringAfterLast('/') ?: "صورة ${i + 1}")
            }
            status = "تم تحميل ${uris.size} صورة. ترتيبها الحالي هو ترتيب اختيارك."
        }
    }
    fun time(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0)
        return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(containerColor = androidx.compose.ui.graphics.Color(0xFF101010)) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("العودة") }
                    Text("مزامنة الصور مع التسجيل", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "ترتيب الصور يبقى كما حددته أنت. الذكاء الاصطناعي يحدد أوقات الظهور والاختفاء فقط.",
                        color = androidx.compose.ui.graphics.Color.LightGray
                    )
                }
                item {
                    Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Text("1. اختيار التسجيل الصوتي")
                    }
                    Text(audioName, color = androidx.compose.ui.graphics.Color.White)
                    if (durationMs > 0) Text("المدة: ${time(durationMs)}", color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                }
                item {
                    Button(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = audioUri != null, modifier = Modifier.fillMaxWidth()) {
                        Text("2. اختيار الصور بالترتيب")
                    }
                    Text("عدد الصور: ${images.size}", color = androidx.compose.ui.graphics.Color.White)
                }
                itemsIndexed(images) { index, image ->
                    Card {
                        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AsyncImage(model = image.uri, contentDescription = null, modifier = Modifier.size(76.dp))
                            Column(Modifier.weight(1f)) {
                                Text("الصورة ${index + 1}")
                                Text(image.name, maxLines = 2)
                                Row {
                                    TextButton(enabled = index > 0, onClick = {
                                        val copy = images.toMutableList(); val v = copy.removeAt(index); copy.add(index - 1, v); images = copy
                                    }) { Text("↑") }
                                    TextButton(enabled = index < images.lastIndex, onClick = {
                                        val copy = images.toMutableList(); val v = copy.removeAt(index); copy.add(index + 1, v); images = copy
                                    }) { Text("↓") }
                                    TextButton(onClick = { images = images.filterIndexed { i, _ -> i != index } }) { Text("حذف") }
                                }
                            }
                        }
                    }
                }
                item {
                    Divider()
                    Text("3. ترتيب محركات الذكاء الاصطناعي", style = MaterialTheme.typography.titleMedium)
                    ExposedDropdownMenuBox(expanded = providerMenu, onExpandedChange = { providerMenu = !providerMenu }) {
                        OutlinedTextField(
                            value = provider.title,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("محرك البداية المفضل") },
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                            AiProvider.values().forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.title) },
                                    onClick = { provider = option; providerMenu = false }
                                )
                            }
                        }
                    }
                    Text(provider.capabilityNote, color = androidx.compose.ui.graphics.Color.LightGray)
                }
                item {
                    Divider()
                    Text("الخصوصية", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(checked = cloudConsent, onCheckedChange = { cloudConsent = it })
                        Text("أوافق على إرسال التسجيل والصور إلى المحركات الثلاثة حسب ترتيب الأولوية، عند الحاجة إلى التبديل التلقائي.")
                    }
                    Text(
                        "ترتيب التبديل: Gemini ← ChatGPT ← Claude. يمكنك اختيار محرك بداية آخر. لن ينتقل التطبيق إلى محرك آخر إلا إذا شملته موافقتك. لا تُرسل الملفات في هذه النسخة؛ واجهات API لم تُربط بعد.",
                        color = androidx.compose.ui.graphics.Color.LightGray,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                checkpointStore.clear()
                                audioUri = null
                                audioName = "لم يتم اختيار تسجيل"
                                durationMs = 0L
                                images = emptyList()
                                provider = AiProvider.GEMINI
                                cloudConsent = false
                                status = "تم مسح الاختيارات المحفوظة."
                            }
                        ) { Text("مسح الاختيارات المحفوظة") }
                    }
                    Button(
                        onClick = {
                            status = when {
                                audioUri == null || images.isEmpty() -> "اختر التسجيل وصورة واحدة على الأقل."
                                !cloudConsent -> "لم تمنح موافقتك على الإرسال؛ ستبقى الملفات على الجهاز."
                                else -> "تم حفظ الاختيارات. لا توجد واجهات API متصلة بعد؛ لم يتم إرسال أي ملف."
                            }
                        },
                        enabled = audioUri != null && images.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("تأكيد إعدادات التحليل") }
                    Text(status, color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                }
            }
        }
    }
}
