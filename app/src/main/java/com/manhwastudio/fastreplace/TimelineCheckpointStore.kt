package com.manhwakings.fastreplace

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedTimelineImage(val uri: String, val name: String)

data class TimelineCheckpoint(
    val audioUri: String? = null,
    val audioName: String = "لم يتم اختيار تسجيل",
    val durationMs: Long = 0L,
    val images: List<SavedTimelineImage> = emptyList(),
    val provider: AiProvider = AiProvider.GEMINI,
    val cloudConsent: Boolean = false,
    val transcript: String = "",
    val scriptText: String = "",
    val completedStage: String = "INPUTS_SELECTED",
    val cues: List<TimelineCue> = emptyList()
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
        val cueArray = JSONArray()
        checkpoint.cues.forEach { cue ->
            cueArray.put(
                JSONObject()
                    .put("imageIndex", cue.imageIndex)
                    .put("startMs", cue.startMs)
                    .put("endMs", cue.endMs)
                    .put("reason", cue.reason)
            )
        }
        val json = JSONObject()
            .put("audioUri", checkpoint.audioUri)
            .put("audioName", checkpoint.audioName)
            .put("durationMs", checkpoint.durationMs)
            .put("images", imageArray)
            .put("provider", checkpoint.provider.name)
            .put("transcript", checkpoint.transcript)
            .put("scriptText", checkpoint.scriptText)
            .put("completedStage", checkpoint.completedStage)
            .put("cues", cueArray)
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
                    if (uri.isNotBlank()) {
                        add(SavedTimelineImage(uri, item.optString("name", "صورة ${i + 1}")))
                    }
                }
            }
            val cueArray = json.optJSONArray("cues") ?: JSONArray()
            val cues = buildList {
                for (i in 0 until cueArray.length()) {
                    val item = cueArray.optJSONObject(i) ?: continue
                    add(
                        TimelineCue(
                            item.optInt("imageIndex"),
                            item.optLong("startMs"),
                            item.optLong("endMs"),
                            item.optString("reason")
                        )
                    )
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
                cloudConsent = false,
                transcript = json.optString("transcript", ""),
                scriptText = json.optString("scriptText", ""),
                completedStage = json.optString("completedStage", "INPUTS_SELECTED"),
                cues = cues
            )
        } catch (_: Exception) {
            null
        }
    }

    fun clear() {
        prefs.edit().remove(KEY_CHECKPOINT).apply()
    }

    companion object { private const val KEY_CHECKPOINT = "checkpoint" }
}
