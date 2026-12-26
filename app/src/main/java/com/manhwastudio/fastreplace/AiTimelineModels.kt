package com.manhwakings.fastreplace

/** Provider-neutral contract for semantic audio-to-image timing. */
enum class AiProvider(val title: String, val capabilityNote: String) {
    CHATGPT("ChatGPT", "يحتاج إلى تفريغ التسجيل أولاً، ثم تحليل النص والصور. التسجيلات الطويلة تُقسّم إلى مقاطع."),
    GEMINI("Gemini", "يدعم تحليل الصوت والصور معاً؛ تُرسل الملفات فقط بعد موافقتك."),
    CLAUDE("Claude", "يحلل النص والصور؛ يحتاج إلى نص مفرّغ بتوقيتات من محرك تفريغ منفصل.")
}

data class TimelineCue(val imageIndex: Int, val startMs: Long, val endMs: Long, val reason: String)
data class TimelineAnalysis(val provider: AiProvider, val cues: List<TimelineCue>, val transcript: String)

/** Rejects output that changes, skips, or reorders the user's images. */
object TimelineValidator {
    fun validate(cues: List<TimelineCue>, imageCount: Int, audioDurationMs: Long): List<TimelineCue> {
        require(imageCount > 0) { "لا توجد صور" }
        require(audioDurationMs > 0L) { "مدة التسجيل غير صالحة" }
        require(cues.size == imageCount) { "عدد التوقيتات لا يطابق عدد الصور" }
        val ordered = cues.sortedBy { it.imageIndex }
        require(ordered.map { it.imageIndex } == (0 until imageCount).toList()) {
            "نتيجة الذكاء الاصطناعي غيّرت ترتيب الصور أو أسقطت صورة"
        }
        var previousEnd = 0L
        ordered.forEachIndexed { index, cue ->
            require(cue.startMs >= 0L && cue.endMs > cue.startMs) { "توقيت غير صالح للصورة ${index + 1}" }
            require(cue.endMs <= audioDurationMs) { "توقيت الصورة ${index + 1} يتجاوز مدة التسجيل" }
            require(cue.startMs >= previousEnd) { "هناك تداخل غير مدعوم بين توقيتات الصور" }
            previousEnd = cue.endMs
        }
        require(ordered.first().startMs == 0L) { "يجب أن تبدأ الصورة الأولى عند بداية التسجيل" }
        require(ordered.last().endMs == audioDurationMs) { "يجب أن تنتهي الصورة الأخيرة عند نهاية التسجيل" }
        return ordered
    }
}
