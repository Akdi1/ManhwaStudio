package com.manhwakings.fastreplace

import android.content.Intent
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private data class TimelineImage(val uri: Uri, val name: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioImageTimelineScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val checkpointStore = remember { TimelineCheckpointStore(context) }
    val settingsStore = remember { AiGatewaySettingsStore(context) }
    val initialCheckpoint = remember { checkpointStore.load() }
    val initialSettings = remember { settingsStore.load() }

    var audioUri by remember { mutableStateOf(initialCheckpoint?.audioUri?.let { Uri.parse(it) }) }
    var audioName by remember { mutableStateOf(initialCheckpoint?.audioName ?: "لم يتم اختيار تسجيل") }
    var durationMs by remember { mutableLongStateOf(initialCheckpoint?.durationMs ?: 0L) }
    val restoredImages: List<TimelineImage> = initialCheckpoint?.images?.map { saved ->
        TimelineImage(Uri.parse(saved.uri), saved.name)
    } ?: emptyList()
    var images by remember { mutableStateOf<List<TimelineImage>>(restoredImages) }
    var provider by remember { mutableStateOf(initialCheckpoint?.provider ?: AiProvider.GEMINI) }
    var providerMenu by remember { mutableStateOf(false) }
    var consentedProviders by remember { mutableStateOf(emptySet<AiProvider>()) }
    var workerUrl by remember { mutableStateOf(initialSettings.baseUrl) }
    var accessToken by remember { mutableStateOf(initialSettings.accessToken) }
    var settingsExpanded by remember { mutableStateOf(initialSettings.baseUrl.isBlank()) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var analysis by remember {
        mutableStateOf(
            initialCheckpoint?.takeIf { it.cues.isNotEmpty() }?.let {
                TimelineAnalysis(it.provider, it.cues, it.transcript)
            }
        )
    }
    var status by remember {
        mutableStateOf(
            if (initialCheckpoint?.cues?.isNotEmpty() == true)
                "استُعيدت نتيجة تحليل سابقة. راجع التوقيتات قبل تصديرها."
            else if (initialCheckpoint != null)
                "تم استعادة اختياراتك السابقة. راجع الملفات؛ الموافقات السحابية لا تُحفظ."
            else "اختر التسجيل والصور، ثم أدخل إعدادات Worker ووافق على المحركات التي تريد استخدامها."
        )
    }
    var pendingExport by remember { mutableStateOf("") }

    LaunchedEffect(audioUri, audioName, durationMs, images, provider, analysis) {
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
                    cloudConsent = false,
                    transcript = analysis?.transcript.orEmpty(),
                    completedStage = if (analysis != null) "ANALYSIS_READY_FOR_REVIEW" else "INPUTS_SELECTED",
                    cues = analysis?.cues.orEmpty()
                )
            )
        }
    }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                audioUri = uri
                audioName = uri.lastPathSegment?.substringAfterLast('/') ?: "audio"
                analysis = null
                status = if (durationMs > 0) "تم تحميل التسجيل. مدته ${formatTime(durationMs)}." else "تعذر قراءة مدة التسجيل."
            } catch (e: Exception) {
                status = "تعذر قراءة التسجيل: ${e.message}"
            } finally { retriever.release() }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            images = uris.mapIndexed { index, uri ->
                TimelineImage(uri, uri.lastPathSegment?.substringAfterLast('/') ?: "صورة ${index + 1}")
            }
            analysis = null
            status = "تم تحميل ${uris.size} صورة. ترتيبها هو ترتيب اختيارك، ويمكنك تعديله قبل التحليل."
        }
    }

    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null && pendingExport.isNotBlank()) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "w")!!.use {
                            it.write(pendingExport.toByteArray(Charsets.UTF_8))
                        }
                    }
                    status = "تم حفظ ملف التوقيتات JSON. لم يتم تعديل ملف KineMaster الأصلي."
                } catch (e: Exception) {
                    status = "تعذر حفظ الملف: ${e.message}"
                }
            }
        }
    }

    fun saveGatewaySettings() {
        try {
            settingsStore.save(workerUrl, accessToken)
            status = "تم حفظ عنوان Worker ورمز الوصول محلياً. الرمز مشفر باستخدام Android Keystore."
            settingsExpanded = false
        } catch (e: Exception) {
            status = e.message ?: "تعذر حفظ الإعدادات."
        }
    }

    fun testGateway() {
        if (workerUrl.isBlank() || accessToken.isBlank()) {
            status = "أدخل عنوان Worker ورمز الوصول أولاً."
            settingsExpanded = true
            return
        }
        busy = true
        status = "جارٍ اختبار الاتصال الآمن…"
        scope.launch {
            try {
                val health = withContext(Dispatchers.IO) {
                    AiGatewayClient(AiGatewaySettings(workerUrl.trim().trimEnd('/'), accessToken.trim())).health()
                }
                val providers = health.optJSONObject("providers") ?: JSONObject()
                val configured = listOf(
                    "Gemini" to providers.optBoolean("gemini"),
                    "ChatGPT" to providers.optBoolean("openai"),
                    "Claude" to providers.optBoolean("claude")
                ).filter { it.second }.joinToString("، ") { it.first }.ifBlank { "لا توجد مفاتيح مزودين" }
                status = "Worker متصل ورمز الوصول صحيح. المحركات المضبوطة: $configured. طلبات AI مفعلة: ${health.optBoolean("aiRequestsEnabled")}."
            } catch (e: Exception) {
                status = e.message ?: "فشل اختبار الاتصال."
            } finally {
                busy = false
            }
        }
    }

    fun startAnalysis() {
        if (audioUri == null || images.isEmpty()) {
            status = "اختر التسجيل وصورة واحدة على الأقل."
            return
        }
        if (workerUrl.isBlank() || accessToken.isBlank()) {
            settingsExpanded = true
            status = "أدخل عنوان Cloudflare Worker ورمز الوصول أولاً."
            return
        }
        if (consentedProviders.isEmpty()) {
            status = "اختر المحركات التي تسمح لها باستلام بيانات هذه المهمة."
            return
        }
        if (consentedProviders.none { it == AiProvider.GEMINI || it == AiProvider.CHATGPT }) {
            status = "Claude لا يفرّغ الصوت الخام في هذا المسار. اسمح لـ Gemini أو ChatGPT بالتفريغ أيضاً."
            return
        }
        busy = true
        analysis = null
        status = "بدأ التحليل. سيُرسل التسجيل أولاً إلى محرك التفريغ المصرّح به، ثم تُرسل الصور على مجموعات صغيرة."
        scope.launch {
            try {
                val settings = AiGatewaySettings(workerUrl.trim().trimEnd('/'), accessToken.trim())
                val processor = AiTimelineProcessor(context.contentResolver, AiGatewayClient(settings))
                val result = withContext(Dispatchers.IO) {
                    processor.analyze(
                        audioUri = audioUri!!,
                        imageUris = images.map { it.uri },
                        durationMs = durationMs,
                        preferred = provider,
                        consented = consentedProviders
                    ) { update ->
                        scope.launch(Dispatchers.Main) {
                            progress = update.message
                        }
                    }
                }
                analysis = result
                status = "اكتمل التحليل. استخدمت العملية: ${result.providersUsed.joinToString(" ← ") { it.title }}. راجع كل التوقيتات؛ النتيجة لم تُطبّق تلقائياً على KineMaster."
            } catch (e: Exception) {
                status = e.message ?: "فشل التحليل. تحقق من إعدادات Worker والمفاتيح والموافقة."
            } finally {
                busy = false
                progress = ""
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Scaffold(containerColor = androidx.compose.ui.graphics.Color(0xFF101010)) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    OutlinedButton(onClick = onBack, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("العودة") }
                    Text("مزامنة الصور مع التسجيل", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "أنت تحدد ترتيب الصور. الذكاء الاصطناعي يقرأ التسجيل ويفهم محتوى الصور، ثم يقترح توقيت ظهور كل صورة واختفائها دون تغيير ترتيبك.",
                        color = androidx.compose.ui.graphics.Color.LightGray
                    )
                }
                item {
                    Button(onClick = { audioPicker.launch(arrayOf("audio/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                        Text("1. اختيار التسجيل الصوتي")
                    }
                    Text(audioName, color = androidx.compose.ui.graphics.Color.White)
                    if (durationMs > 0) Text("المدة: ${formatTime(durationMs)}", color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                }
                item {
                    Button(onClick = { imagePicker.launch(arrayOf("image/*")) }, enabled = audioUri != null && !busy, modifier = Modifier.fillMaxWidth()) {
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
                                    TextButton(enabled = index > 0 && !busy, onClick = {
                                        val copy = images.toMutableList()
                                        val value = copy.removeAt(index)
                                        copy.add(index - 1, value)
                                        images = copy
                                        analysis = null
                                    }) { Text("↑") }
                                    TextButton(enabled = index < images.lastIndex && !busy, onClick = {
                                        val copy = images.toMutableList()
                                        val value = copy.removeAt(index)
                                        copy.add(index + 1, value)
                                        images = copy
                                        analysis = null
                                    }) { Text("↓") }
                                    TextButton(enabled = !busy, onClick = {
                                        images = images.filterIndexed { i, _ -> i != index }
                                        analysis = null
                                    }) { Text("حذف") }
                                }
                            }
                        }
                    }
                }
                item {
                    Divider()
                    Text("3. محرك البداية", style = MaterialTheme.typography.titleMedium)
                    ExposedDropdownMenuBox(expanded = providerMenu, onExpandedChange = { providerMenu = !providerMenu }) {
                        OutlinedTextField(
                            value = provider.title,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("المحرك المفضل") },
                            modifier = Modifier.menuAnchor().fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }) {
                            AiProvider.values().forEach { option ->
                                DropdownMenuItem(text = { Text(option.title) }, onClick = {
                                    provider = option
                                    providerMenu = false
                                })
                            }
                        }
                    }
                    Text("الأولوية الافتراضية: Gemini ثم ChatGPT ثم Claude. اختيار محرك بداية يغيّر نقطة الانطلاق فقط.", color = androidx.compose.ui.graphics.Color.LightGray)
                }
                item {
                    Divider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("4. إعداد الاتصال", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { settingsExpanded = !settingsExpanded }) {
                            Text(if (settingsExpanded) "إخفاء" else "إظهار")
                        }
                    }
                    if (settingsExpanded) {
                        OutlinedTextField(
                            value = workerUrl,
                            onValueChange = { workerUrl = it },
                            label = { Text("عنوان Cloudflare Worker") },
                            placeholder = { Text("https://your-worker.workers.dev") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = accessToken,
                            onValueChange = { accessToken = it },
                            label = { Text("APP_ACCESS_TOKEN") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(onClick = { saveGatewaySettings() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("حفظ إعدادات الاتصال بأمان")
                        }
                        OutlinedButton(onClick = { testGateway() }, enabled = !busy && workerUrl.isNotBlank() && accessToken.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                            Text("اختبار اتصال Worker")
                        }
                        Text("أدخل العنوان والرمز اللذين تضبطهما أنت في حساب Cloudflare. لا تضع مفاتيح Gemini أو OpenAI أو Claude هنا؛ تبقى أسراراً داخل Worker.", color = androidx.compose.ui.graphics.Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                }
                item {
                    Divider()
                    Text("5. الموافقة على مشاركة البيانات", style = MaterialTheme.typography.titleMedium)
                    AiProvider.values().forEach { option ->
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(
                                checked = option in consentedProviders,
                                enabled = !busy,
                                onCheckedChange = { checked ->
                                    consentedProviders = if (checked) consentedProviders + option else consentedProviders - option
                                }
                            )
                            Column {
                                Text("أسمح لـ ${option.title} باستلام بيانات هذه المهمة")
                                Text(option.capabilityNote, color = androidx.compose.ui.graphics.Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text("الموافقة لا تُحفظ بعد إغلاق الشاشة. التفريغ الصوتي يحتاج Gemini أو ChatGPT؛ Claude يحلل النص والصور فقط. قد تترتب رسوم على استخدام مفاتيح API الخاصة بك.", color = androidx.compose.ui.graphics.Color(0xFFFFC64A), style = MaterialTheme.typography.bodySmall)
                }
                item {
                    Button(
                        onClick = { startAnalysis() },
                        enabled = !busy && audioUri != null && images.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (busy) "جارٍ التحليل…" else "6. ابدأ التحليل الدلالي")
                    }
                    if (busy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(progress, color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                    }
                    Text(status, color = androidx.compose.ui.graphics.Color(0xFFFFC64A))
                    if (analysis != null) {
                        Text("المحركات المستخدمة: ${analysis!!.providersUsed.joinToString("، ") { it.title }}", color = androidx.compose.ui.graphics.Color.LightGray)
                        Text("النص المفرغ", style = MaterialTheme.typography.titleMedium)
                        Text(analysis!!.transcript.take(1800), color = androidx.compose.ui.graphics.Color.LightGray)
                        Text("7. مراجعة التوقيتات", style = MaterialTheme.typography.titleLarge)
                        Text("يمكنك تعديل بداية أي صورة. نهاية الصورة السابقة تتغير تلقائياً. الصورة الأولى تبدأ من الصفر.", color = androidx.compose.ui.graphics.Color.LightGray)
                    }
                }
                if (analysis != null) {
                    itemsIndexed(analysis!!.cues) { index, cue ->
                        Card {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("الصورة ${index + 1} — ${images.getOrNull(index)?.name ?: ""}")
                                Text("النهاية: ${formatTime(cue.endMs)}", color = androidx.compose.ui.graphics.Color.LightGray)
                                if (index == 0) {
                                    Text("البداية: 00:00:00 (ثابتة)", color = androidx.compose.ui.graphics.Color.LightGray)
                                } else {
                                    var startText by remember(cue.startMs) {
                                        mutableStateOf(String.format(Locale.US, "%.2f", cue.startMs / 1000.0))
                                    }
                                    OutlinedTextField(
                                        value = startText,
                                        onValueChange = { text ->
                                            startText = text
                                            val seconds = text.toDoubleOrNull()
                                            if (seconds != null && seconds >= 0) {
                                                val newStart = (seconds * 1000.0).toLong()
                                                val current = analysis!!
                                                if (newStart > current.cues[index - 1].startMs && newStart < current.cues[index].endMs) {
                                                    val updated = current.cues.toMutableList()
                                                    updated[index - 1] = updated[index - 1].copy(endMs = newStart)
                                                    updated[index] = updated[index].copy(startMs = newStart)
                                                    analysis = current.copy(cues = updated)
                                                }
                                            }
                                        },
                                        label = { Text("بداية الصورة بالثواني") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Text("سبب المطابقة: ${cue.reason}", color = androidx.compose.ui.graphics.Color.LightGray)
                            }
                        }
                    }
                    item {
                        Button(
                            onClick = {
                                try {
                                    TimelineValidator.validate(analysis!!.cues, images.size, durationMs)
                                    val cues = JSONArray().apply {
                                        analysis!!.cues.forEach { cue ->
                                            put(JSONObject()
                                                .put("imageIndex", cue.imageIndex)
                                                .put("imageName", images.getOrNull(cue.imageIndex)?.name ?: "")
                                                .put("startMs", cue.startMs)
                                                .put("endMs", cue.endMs)
                                                .put("reason", cue.reason))
                                        }
                                    }
                                    pendingExport = JSONObject()
                                        .put("format", "ManhwaStudioTimeline")
                                        .put("durationMs", durationMs)
                                        .put("transcript", analysis!!.transcript)
                                        .put("providersUsed", JSONArray(analysis!!.providersUsed.map { it.name }))
                                        .put("cues", cues)
                                        .toString(2)
                                    exportPicker.launch("manhwa-studio-timeline.json")
                                } catch (e: Exception) {
                                    status = "لا يمكن التصدير قبل تصحيح التوقيتات: ${e.message}"
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("8. تصدير التوقيتات بعد المراجعة") }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            checkpointStore.clear()
                            audioUri = null
                            audioName = "لم يتم اختيار تسجيل"
                            durationMs = 0L
                            images = emptyList()
                            analysis = null
                            provider = AiProvider.GEMINI
                            consentedProviders = emptySet()
                            status = "تم مسح الاختيارات ونتيجة التحليل المحفوظة."
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("مسح الاختيارات والنتائج المحفوظة") }
                    Text("تنبيه: ملف JSON هو جدول توقيتات للمراجعة. ربط هذه التوقيتات مباشرة بمسارات مشروع KineMaster ما زال يحتاج اختباراً وتنفيذاً منفصلاً؛ لا يتم تعديل القالب الأصلي.", color = androidx.compose.ui.graphics.Color.LightGray, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000L).coerceAtLeast(0)
    return "%02d:%02d:%02d".format(seconds / 3600, (seconds % 3600) / 60, seconds % 60)
}
