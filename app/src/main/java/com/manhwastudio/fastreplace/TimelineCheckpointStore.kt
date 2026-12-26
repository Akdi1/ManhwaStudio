package com.manhwakings.fastreplace

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Small durable checkpoint for the user's selected inputs and review progress. */
data class SavedTimelineImage(val uri: String, val name: String)

data class TimelineCheckpoint(
    val audioUri: String? = null,
    val audioName: String = "لم يتم اختيار تسجيل",
    val durationMs: Long = 0L,
    val images: List<SavedTimelineImage> = emptyList(),
    val provider: AiProvider = AiProvider.GEMINI,
    val cloudConsent: Boolean = false,
    val transcript: String = "",
    val completedStage: String = "INPUTS_SELECTED"
)

class TimelineCheckpointStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "manhwa_timeline_checkpoint_v1",
        Context.MODE_PRIVATE
    )

    fun save(checkpoint: TimelineCheckpoint) {
        val imageArray = JSONArray()
        checkpoint.images.forEach { image ->
            imageArray.put(JSONObject().put("uri", image.uri).put("name", image.name))
        }
        val json = JSONObject()
            .put("audioUri", checkpoint.audioUri)
            .put("audioName", checkpoint.audioName)
            .put("durationMs", checkpoint.durationMs)
            .put("images", imageArray)
            .put("provider", checkpoint.provider.name)
            .put("cloudConsent", checkpoint.cloudConsent)
            .put("transcript", checkpoint.transcript)
            .put("completedStage", checkpoint.completedStage)
        prefs.edit().putString(KEY_CHECKPOINT, json.toString()).apply()
    }

    fun load(): TimelineCheckpoint? {
        val raw = prefs.getString(KEY_CHECKPOINT, null) ?: return null
        return try {
            val json = JSONObject(raw)
            val imageArray = json.optJSONArray("images") ?: JSONArray()
            val images = buildList {
                for (i in 0 until imageArray.length()) {
                    val item = imageArray.optJSONObject(i) ?: continue
                    val uri = item.optString("uri")
                    if (uri.isNotBlank()) add(SavedTimelineImage(uri, item.optString("name", "صورة ${i + 1}")))
                }
            }
            val provider = runCatching {
                AiProvider.valueOf(json.optString("provider", AiProvider.GEMINI.name))
            }.getOrDefault(AiProvider.GEMINI)
            TimelineCheckpoint(
                audioUri = json.optString("audioUri").takeIf { it.isNotBlank() && it != "null" },
                audioName = json.optString("audioName", "لم يتم اختيار تسجيل"),
                durationMs = json.optLong("durationMs", 0L),
                images = images,
                provider = provider,
                // Consent is deliberately never restored: ask again for every new processing session.
                cloudConsent = false,
                transcript = json.optString("transcript", ""),
                completedStage = json.optString("completedStage", "INPUTS_SELECTED")
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_CHECKPOINT).apply()
    }

    companion object {
        private const val KEY_CHECKPOINT = "checkpoint"
    }
}
