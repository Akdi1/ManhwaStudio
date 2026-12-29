package com.manhwakings.fastreplace

data class Segment(val number: Int, val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

data class Box(val left: Float, val top: Float, val width: Float, val height: Float)

/** Where the video goes on the vertical canvas. */
data class Placement(
    /** Factor applied to the video after it has been fitted inside the canvas. */
    val scale: Float,
    /** The part of the background that is cut open to show the video. */
    val window: Box,
    /** The whole video frame, which may be larger than the window when filling it. */
    val video: Box
)

/** Pure planning and layout math, covered by JVM tests. */
object LongCutLogic {
    /** The white window of the built-in Manhwa Kings background, as fractions of its height. */
    const val WINDOW_CENTER_Y = 0.501f
    const val WINDOW_HEIGHT = 0.3073f

    /** A last piece shorter than this is merged into the one before it. */
    const val MIN_TAIL_MS = 5_000L

    fun planByDuration(durationMs: Long, chunkMs: Long): List<Segment> {
        require(durationMs > 0) { "مدة الفيديو غير معروفة." }
        require(chunkMs >= 1_000) { "مدة الجزء يجب أن تكون ثانية على الأقل." }
        val starts = (0 until durationMs step chunkMs).toMutableList()
        if (starts.size > 1 && durationMs - starts.last() < MIN_TAIL_MS) starts.removeAt(starts.lastIndex)
        return starts.mapIndexed { i, start ->
            Segment(i + 1, start, if (i == starts.lastIndex) durationMs else start + chunkMs)
        }
    }

    fun planByCount(durationMs: Long, count: Int): List<Segment> {
        require(durationMs > 0) { "مدة الفيديو غير معروفة." }
        require(count in 1..200) { "عدد الأجزاء يجب أن يكون بين 1 و200." }
        require(durationMs / count >= 1_000) { "الفيديو أقصر من أن يُقسم إلى $count جزءاً." }
        return (0 until count).map { Segment(it + 1, durationMs * it / count, durationMs * (it + 1) / count) }
    }

    fun place(
        canvasWidth: Int,
        canvasHeight: Int,
        videoWidth: Int,
        videoHeight: Int,
        size: Float,
        centerY: Float,
        fill: Boolean
    ): Placement {
        require(videoWidth > 0 && videoHeight > 0) { "أبعاد الفيديو غير معروفة." }
        val targetWidth = canvasWidth * size
        val targetHeight = canvasHeight * WINDOW_HEIGHT * size
        val fit = minOf(canvasWidth.toFloat() / videoWidth, canvasHeight.toFloat() / videoHeight)
        val fittedWidth = videoWidth * fit
        val fittedHeight = videoHeight * fit
        val x = targetWidth / fittedWidth
        val y = targetHeight / fittedHeight
        val scale = if (fill) maxOf(x, y) else minOf(x, y)

        fun centred(width: Float, height: Float) =
            Box((canvasWidth - width) / 2, canvasHeight * centerY - height / 2, width, height)

        val video = centred(fittedWidth * scale, fittedHeight * scale)
        return Placement(scale, if (fill) centred(targetWidth, targetHeight) else video, video)
    }

    fun fileName(title: String, number: Int): String {
        val safe = title.trim().ifBlank { "Episode" }.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80)
        return "%s_الجزء_%02d.mp4".format(java.util.Locale.US, safe, number)
    }
}
