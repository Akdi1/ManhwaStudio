package com.manhwakings.fastreplace

data class TimelineCue(val imageIndex: Int, val startMs: Long, val endMs: Long, val reason: String = "")

/** Rejects timings that skip or reorder images, leave gaps, or do not cover the whole recording. */
object TimelineValidator {
    fun validate(cues: List<TimelineCue>, imageCount: Int, audioDurationMs: Long): List<TimelineCue> {
        require(imageCount > 0) { "لا توجد صور" }
        require(audioDurationMs > 0L) { "مدة التسجيل غير صالحة" }
        require(cues.size == imageCount) { "عدد التوقيتات لا يطابق عدد الصور" }
        require(cues.map { it.imageIndex } == (0 until imageCount).toList()) {
            "التوقيتات غيّرت ترتيب الصور أو أسقطت صورة"
        }
        var previousEnd = 0L
        cues.forEachIndexed { index, cue ->
            require(cue.startMs == previousEnd && cue.endMs > cue.startMs) {
                "يوجد فراغ أو تداخل أو توقيت غير صالح عند الصورة ${index + 1}"
            }
            require(cue.endMs <= audioDurationMs) { "توقيت الصورة ${index + 1} يتجاوز مدة التسجيل" }
            previousEnd = cue.endMs
        }
        require(previousEnd == audioDurationMs) { "يجب أن تغطي الصور مدة التسجيل كاملة" }
        return cues
    }
}
