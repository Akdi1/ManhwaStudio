package com.manhwakings.fastreplace

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AiGatewaySettings(val baseUrl: String, val accessToken: String)

class AiGatewaySettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ai_gateway_settings_v1", Context.MODE_PRIVATE)

    fun load(): AiGatewaySettings {
        val url = prefs.getString("base_url", "") ?: ""
        val encrypted = prefs.getString("token", "") ?: ""
        return AiGatewaySettings(url, if (encrypted.isBlank()) "" else runCatching { decrypt(encrypted) }.getOrDefault(""))
    }

    fun save(baseUrl: String, accessToken: String) {
        val normalized = baseUrl.trim().trimEnd('/')
        require(normalized.startsWith("https://")) { "يجب أن يبدأ عنوان Worker بـ https://" }
        require(accessToken.isNotBlank()) { "أدخل رمز الوصول الذي أنشأته في Cloudflare" }
        prefs.edit()
            .putString("base_url", normalized)
            .putString("token", encrypt(accessToken.trim()))
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val combined = Base64.decode(value, Base64.NO_WRAP)
        require(combined.size > 12) { "تعذر فك رمز الوصول المحفوظ" }
        val iv = combined.copyOfRange(0, 12)
        val encrypted = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    companion object { private const val KEY_ALIAS = "manhwa_studio_ai_gateway_v1" }
}

class AiGatewayClient(private val settings: AiGatewaySettings) {
    fun health(): JSONObject {
        val connection = (URL(settings.baseUrl.trimEnd('/') + "/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Authorization", "Bearer ${settings.accessToken}")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IllegalStateException("فشل اختبار Worker (HTTP $status): $raw")
            return JSONObject(raw)
        } finally {
            connection.disconnect()
        }
    }

    fun post(path: String, body: JSONObject): JSONObject {
        val url = URL(settings.baseUrl.trimEnd('/') + path)
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${settings.accessToken}")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrElse { JSONObject().put("error", raw.take(500)) }
            if (status !in 200..299) {
                val code = json.optString("error", "HTTP_$status")
                val kind = when {
                    status == 429 || code.contains("QUOTA", true) || code.contains("RATE_LIMIT", true) -> AiProviderFailureKind.QUOTA_EXHAUSTED
                    status == 402 || code.contains("BILLING", true) -> AiProviderFailureKind.BILLING_REQUIRED
                    status == 401 || code == "UNAUTHORIZED" -> AiProviderFailureKind.AUTHENTICATION
                    status == 403 -> AiProviderFailureKind.AUTHENTICATION
                    status == 400 || status == 413 -> AiProviderFailureKind.INVALID_REQUEST
                    status >= 500 || status == 408 -> AiProviderFailureKind.TEMPORARILY_UNAVAILABLE
                    else -> AiProviderFailureKind.UNKNOWN
                }
                throw AiProviderRequestException(kind, "الخدمة أعادت HTTP $status: ${json.optString("message", code)}")
            }
            return json
        } catch (e: AiProviderRequestException) {
            throw e
        } catch (e: Exception) {
            throw AiProviderRequestException(
                AiProviderFailureKind.PROVIDER_NETWORK_ERROR,
                "تعذر الاتصال ببوابة الذكاء الاصطناعي: ${e.message}",
                e
            )
        } finally {
            connection.disconnect()
        }
    }
}

data class AiTimelineProgress(val message: String, val completed: Int, val total: Int)
private data class TranscriptPayload(val text: String, val timedText: String)

class AiTimelineProcessor(
    private val resolver: ContentResolver,
    private val client: AiGatewayClient
) {
    suspend fun analyze(
        audioUri: Uri,
        imageUris: List<Uri>,
        durationMs: Long,
        preferred: AiProvider,
        consented: Set<AiProvider>,
        providedTranscript: String? = null,
        onProgress: (AiTimelineProgress) -> Unit
    ): TimelineAnalysis {
        require(durationMs > 0) { "مدة التسجيل غير صالحة" }
        require(imageUris.isNotEmpty()) { "اختر صورة واحدة على الأقل" }
        require(AiProvider.GEMINI in consented) {
            "في وضع 0 درهم، بوابة Worker الحالية تدعم Gemini فقط. وافق على Gemini قبل إرسال التسجيل للتحليل."
        }

        onProgress(AiTimelineProgress("قراءة التسجيل الصوتي محلياً…", 0, imageUris.size + 1))
        val audioBytes = resolver.openInputStream(audioUri)?.use { input ->
            // Stop after the limit instead of readBytes(), which could exhaust phone RAM
            // before the size check when a very large recording is selected.
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= MAX_AUDIO_BYTES) {
                    "حجم التسجيل أكبر من حد هذه النسخة (25 ميغابايت). قلّل حجمه أو قسّمه إلى أجزاء قبل التحليل."
                }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } ?: error("تعذر فتح التسجيل")
        val audioName = audioUri.lastPathSegment?.substringAfterLast('/') ?: "recording"
        val audioMime = resolveAudioMime(resolver.getType(audioUri), audioName)
        val audioJson = JSONObject()
            .put("mimeType", audioMime)
            .put("fileName", audioName)
            .put("data", Base64.encodeToString(audioBytes, Base64.NO_WRAP))

        val coordinator = AiProviderFallbackCoordinator()
        val supplied = providedTranscript?.trim().orEmpty()
        val aligned = if (supplied.isNotBlank()) {
            require(AiProvider.GEMINI in consented) {
                "يجب السماح لـ Gemini بمحاذاة النص مع الصوت في وضع 0 درهم."
            }
            onProgress(AiTimelineProgress("محاذاة النص الذي أدخلته مع التسجيل الصوتي…", 1, imageUris.size + 1))
            coordinator.execute(
                consentedProviders = setOf(AiProvider.GEMINI),
                preferredProvider = AiProvider.GEMINI
            ) { _ ->
                val response = client.post(
                    "/v1/align/gemini",
                    JSONObject().put("audio", audioJson).put("transcript", supplied).put("durationMs", durationMs)
                )
                val payload = parseTranscript(response).copy(text = supplied)
                if (payload.timedText.isBlank()) throw AiProviderRequestException(
                    AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
                    "لم نحصل على توقيتات للكلام من التسجيل. جرّب تسجيلاً أوضح."
                )
                payload
            }
        } else {
            // The current zero-budget Worker exposes Gemini only. Do not try disabled
            // OpenAI/Claude routes: their 403 responses are authorization failures, not
            // quota failures, and cannot be recovered by provider fallback.
            coordinator.execute(
                consentedProviders = setOf(AiProvider.GEMINI),
                preferredProvider = AiProvider.GEMINI
            ) { _ ->
                val result = client.post(
                    "/v1/transcribe/gemini",
                    JSONObject().put("audio", audioJson).put("durationMs", durationMs)
                )
                parseTranscript(result).also { payload ->
                    if (payload.text.isBlank()) throw AiProviderRequestException(
                        AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
                        "لم يرجع محرك التفريغ نصاً صوتياً."
                    )
                }
            }
        }
        val transcript = aligned.value.text
        val timestampedTranscript = aligned.value.timedText
        val usedProviders = linkedSetOf(aligned.provider)
        onProgress(AiTimelineProgress("اكتملت محاذاة النص مع الصوت عبر ${aligned.provider.title}. بدء مطابقة الصور…", 1, imageUris.size + 1))

        val cuesByIndex = mutableMapOf<Int, TimelineCue>()
        val batchSize = 8
        val batches = imageUris.indices.chunked(batchSize)
        batches.forEachIndexed { batchNumber, indices ->
            val imageArray = JSONArray()
            indices.forEach { index ->
                onProgress(AiTimelineProgress("ضغط الصورة ${index + 1} من ${imageUris.size}…", batchNumber + 1, batches.size + 1))
                val image = encodeImage(imageUris[index])
                imageArray.put(JSONObject().put("mimeType", "image/jpeg").put("data", image))
            }
            val body = JSONObject()
                .put("transcript", timestampedTranscript)
                .put("durationMs", durationMs)
                .put("imageOffset", indices.first())
                .put("totalImages", imageUris.size)
                .put("images", imageArray)
            // Keep the client aligned with the server's actual free-tier capability.
            // ChatGPT and Claude API routes are deliberately disabled in the Worker.
            val execution = coordinator.execute(
                consentedProviders = setOf(AiProvider.GEMINI),
                preferredProvider = AiProvider.GEMINI
            ) { _ ->
                val response = client.post("/v1/analyze/gemini", body)
                parseCues(response.optString("output"), indices).also { parsed ->
                    if (parsed.size != indices.size) throw AiProviderRequestException(
                        AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
                        "لم يرجع المحرك توقيتاً صالحاً لكل الصور في المجموعة."
                    )
                    val previousStart = cuesByIndex[indices.first() - 1]?.startMs
                    if (previousStart != null && parsed.first().startMs <= previousStart) {
                        throw AiProviderRequestException(
                            AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
                            "أوقات هذه المجموعة لا تتتابع مع المجموعة السابقة."
                        )
                    }
                    if (parsed.zipWithNext().any { (a, b) -> b.startMs <= a.startMs }) {
                        throw AiProviderRequestException(
                            AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
                            "أوقات الصور داخل المجموعة غير متزايدة."
                        )
                    }
                }
            }
            // Record only the provider that returned a valid result, not failed fallback attempts.
            usedProviders += execution.provider
            execution.value.forEach { cuesByIndex[it.imageIndex] = it }
            onProgress(AiTimelineProgress("تمت مطابقة المجموعة ${batchNumber + 1} من ${batches.size}.", batchNumber + 2, batches.size + 1))
        }

        val starts = (0 until imageUris.size).map { index ->
            cuesByIndex[index] ?: error("لم يرجع توقيت للصورة رقم ${index + 1}")
        }.mapIndexed { index, cue ->
            val start = if (index == 0) 0L else cue.startMs
            cue.copy(startMs = start, endMs = if (index == imageUris.lastIndex) durationMs else 0L)
        }
        val completed = starts.mapIndexed { index, cue ->
            val end = if (index == starts.lastIndex) durationMs else starts[index + 1].startMs
            cue.copy(endMs = end)
        }
        TimelineValidator.validate(completed, imageUris.size, durationMs)
        return TimelineAnalysis(usedProviders.last(), completed, transcript, usedProviders.toList())
    }

    private fun parseTranscript(response: JSONObject): TranscriptPayload {
        val plain = response.optString("transcript").trim()
        val segments = response.optJSONArray("segments") ?: JSONArray()
        val timed = buildList {
            for (i in 0 until segments.length()) {
                val segment = segments.optJSONObject(i) ?: continue
                val start = if (segment.has("startMs")) segment.optLong("startMs") else (segment.optDouble("start", 0.0) * 1000.0).toLong()
                val end = if (segment.has("endMs")) segment.optLong("endMs") else (segment.optDouble("end", 0.0) * 1000.0).toLong()
                val text = segment.optString("text").trim()
                if (text.isNotBlank()) {
                    add("[${formatClock(start)} - ${formatClock(end)}] ${text}")
                }
            }
        }.joinToString("\n")
        return TranscriptPayload(plain.ifBlank { timed }, timed.ifBlank { plain })
    }

    private fun formatClock(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val hours = safe / 3_600_000L
        val minutes = (safe % 3_600_000L) / 60_000L
        val seconds = (safe % 60_000L) / 1000L
        val millis = safe % 1000L
        return "%02d:%02d:%02d.%03d".format(hours, minutes, seconds, millis)
    }

    private fun parseCues(raw: String, batchIndices: List<Int>): List<TimelineCue> {
        val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val json = JSONObject(cleaned)
        if (json.has("error")) throw AiProviderRequestException(
            AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
            json.optString("error")
        )
        val array = json.optJSONArray("cues") ?: throw AiProviderRequestException(
            AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
            "استجابة المحرك لا تحتوي على قائمة توقيتات."
        )
        val output = mutableListOf<TimelineCue>()
        for (i in 0 until array.length()) {
            val cue = array.optJSONObject(i) ?: continue
            val index = cue.optInt("imageIndex", -1)
            if (index !in batchIndices) continue
            val start = cue.optLong("startMs", -1L)
            if (start < 0L) continue
            output += TimelineCue(index, start, start, cue.optString("reason", ""))
        }
        if (output.size != batchIndices.size || output.map { it.imageIndex }.toSet() != batchIndices.toSet()) {
            throw AiProviderRequestException(
                AiProviderFailureKind.TEMPORARILY_UNAVAILABLE,
                "عدد التوقيتات أو فهارس الصور المستلمة غير صحيح."
            )
        }
        return output.sortedBy { it.imageIndex }
    }

    private fun encodeImage(uri: Uri): String {
        // Decode from two short-lived streams instead of retaining the full original file in RAM.
        // This is especially helpful for large manga screenshots on memory-constrained phones.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: error("تعذر فتح صورة: $uri")
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "تعذر قراءة أبعاد الصورة: $uri" }

        var sample = 1
        while (bounds.outWidth / sample > 900 || bounds.outHeight / sample > 900) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val bitmap = resolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: error("صيغة الصورة غير مدعومة: $uri")

        val output = ByteArrayOutputStream()
        try {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 68, output)
        } finally {
            bitmap.recycle()
        }
        return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    companion object { private const val MAX_AUDIO_BYTES = 25 * 1024 * 1024 }
}

/** Resolve generic/missing content-provider MIME values from the selected file extension. */
internal fun resolveAudioMime(mimeType: String?, sourceName: String?): String {
    val supplied = mimeType.orEmpty().substringBefore(';').trim().lowercase()
    val extension = sourceName.orEmpty().substringAfterLast('.', "").lowercase()
    val inferred = when (extension) {
        "mp3" -> "audio/mpeg"
        "m4a", "mp4" -> "audio/mp4"
        "wav" -> "audio/wav"
        "aac" -> "audio/aac"
        "ogg", "oga" -> "audio/ogg"
        "webm" -> "audio/webm"
        "flac" -> "audio/flac"
        "amr" -> "audio/amr"
        "3gp", "3gpp" -> "audio/3gpp"
        else -> ""
    }
    val resolved = if (supplied.isBlank() || supplied == "application/octet-stream") inferred else supplied
    require(resolved in setOf(
        "audio/mpeg", "audio/mp3", "audio/mp4", "audio/m4a", "audio/x-m4a",
        "audio/wav", "audio/x-wav", "audio/aac", "audio/ogg", "audio/webm",
        "audio/flac", "audio/3gpp", "audio/amr"
    )) { "تعذر تحديد صيغة التسجيل الصوتي. اختر ملفاً بصيغة MP3 أو M4A أو WAV أو AAC أو OGG أو FLAC أو AMR." }
    return when (resolved) {
        "audio/mp3" -> "audio/mpeg"
        "audio/m4a", "audio/x-m4a" -> "audio/mp4"
        "audio/x-wav" -> "audio/wav"
        else -> resolved
    }
}
