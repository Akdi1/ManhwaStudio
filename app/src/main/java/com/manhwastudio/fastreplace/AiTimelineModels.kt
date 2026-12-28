package com.manhwakings.fastreplace

/** Provider-neutral contract for semantic audio-to-image timing. */
enum class AiProvider(val title: String, val capabilityNote: String) {
    GEMINI("Gemini", "الأولوية الأولى: تفريغ الصوت ثم مطابقة الصور دلالياً."),
    CHATGPT("ChatGPT", "الأولوية الثانية: تفريغ التسجيل ثم تحليل النص والصور."),
    CLAUDE("Claude", "الأولوية الثالثة: تحليل النص والصور بعد تفريغ التسجيل.")
}

data class TimelineCue(val imageIndex: Int, val startMs: Long, val endMs: Long, val reason: String)

data class TimelineAnalysis(
    val provider: AiProvider,
    val cues: List<TimelineCue>,
    val transcript: String,
    val providersUsed: List<AiProvider> = listOf(provider)
)

/** Rejects output that changes, skips, or reorders the user's images. */
object TimelineValidator {
    fun validate(cues: List<TimelineCue>, imageCount: Int, audioDurationMs: Long): List<TimelineCue> {
        require(imageCount > 0) { "لا توجد صور" }
        require(audioDurationMs > 0L) { "مدة التسجيل غير صالحة" }
        require(cues.size == imageCount) { "عدد التوقيتات لا يطابق عدد الصور" }
        require(cues.map { it.imageIndex } == (0 until imageCount).toList()) {
            "نتيجة الذكاء الاصطناعي غيّرت ترتيب الصور أو أسقطت صورة"
        }
        var previousEnd = 0L
        cues.forEachIndexed { index, cue ->
            require(cue.startMs == previousEnd && cue.endMs > cue.startMs) {
                "يوجد فراغ أو تداخل أو توقيت غير صالح عند الصورة ${index + 1}"
            }
            require(cue.endMs <= audioDurationMs) {
                "توقيت الصورة ${index + 1} يتجاوز مدة التسجيل"
            }
            previousEnd = cue.endMs
        }
        require(previousEnd == audioDurationMs) {
            "يجب أن تغطي الصور مدة التسجيل كاملة"
        }
        return cues
    }
}

/** Reviewed semantic timing handed from analysis to Fast Replace. */
data class TimelineHandoff(
    val audioUri: String,
    val durationMs: Long,
    val imageUris: List<String>,
    val cues: List<TimelineCue>
)
