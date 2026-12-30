package com.manhwakings.fastreplace

/** A silent stretch of the narration, in milliseconds. */
data class Silence(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/** Pure timing logic: no Android classes, so it is covered by JVM tests. */
object SyncLogic {
    const val MIN_IMAGE_MS = 500L

    /**
     * Finds pauses inside the recording. [levels] holds one RMS value per [windowMs].
     * "Silent" means far below the typical speech level, so it follows the recording volume.
     * Leading and trailing silence are not image boundaries and are ignored.
     */
    fun findSilences(levels: FloatArray, windowMs: Long, minSilenceMs: Long): List<Silence> {
        if (levels.isEmpty()) return emptyList()
        val sorted = levels.sortedArray()
        val speech = sorted[((sorted.size - 1) * 0.9).toInt()]
        if (speech <= 0f) return emptyList()
        val threshold = speech * 0.1f
        val result = mutableListOf<Silence>()
        var runStart = -1
        levels.forEachIndexed { i, level ->
            if (level < threshold) {
                if (runStart < 0) runStart = i
            } else {
                // A run starting at 0 is leading silence.
                if (runStart > 0 && (i - runStart) * windowMs >= minSilenceMs) {
                    result += Silence(runStart * windowMs, i * windowMs)
                }
                runStart = -1
            }
        }
        return result
    }

    /**
     * Chooses up to imageCount-1 boundaries from the longest pauses, in time order.
     * Each new image appears just before speech resumes.
     */
    fun boundariesFromSilences(silences: List<Silence>, imageCount: Int, durationMs: Long): List<Long> {
        val chosen = mutableListOf<Long>()
        for (silence in silences.sortedByDescending { it.lengthMs }) {
            if (chosen.size >= imageCount - 1) break
            val at = maxOf(silence.startMs, silence.endMs - 150L)
            if (at >= MIN_IMAGE_MS && at <= durationMs - MIN_IMAGE_MS &&
                chosen.all { kotlin.math.abs(it - at) >= MIN_IMAGE_MS }
            ) chosen += at
        }
        return chosen.sorted()
    }

    /** Where each spoken sentence starts: 0, then just before speech resumes after every pause. */
    fun sentenceStarts(silences: List<Silence>, durationMs: Long): List<Long> =
        listOf(0L) + boundariesFromSilences(silences, Int.MAX_VALUE, durationMs)

    /** Splits a sentence that has no pause in it; unchanged when the cut is too close to another one. */
    fun splitSentence(starts: List<Long>, atMs: Long, durationMs: Long): List<Long> =
        if (atMs <= 0L || (starts + durationMs).any { kotlin.math.abs(it - atMs) < MIN_IMAGE_MS }) starts
        else (starts + atMs).sorted()

    /**
     * counts[i] is how many images, in order, belong to sentence i. Images of one sentence share its
     * time equally; a sentence with 0 images keeps the previous image on screen.
     */
    fun boundariesFromSentences(starts: List<Long>, counts: List<Int>, imageCount: Int, durationMs: Long): List<Long> {
        require(counts.size <= starts.size && counts.sum() == imageCount) { "وزّع كل الصور على الجمل." }
        require(counts.firstOrNull() != 0) { "الجملة الأولى تحتاج صورة." }
        val used = counts.indices.filter { counts[it] > 0 }
        val imageStarts = used.flatMapIndexed { k, sentence ->
            val from = starts[sentence]
            val length = (used.getOrNull(k + 1)?.let { starts[it] } ?: durationMs) - from
            val count = counts[sentence]
            require(length / count >= MIN_IMAGE_MS) { "الجملة ${sentence + 1} أقصر من أن تتسع لـ $count صور." }
            (0 until count).map { from + length * it / count }
        }
        return imageStarts.drop(1)
    }

    /** How long the video should be: the template's pace, a chosen length, or the recording. */
    enum class Length { TEMPLATE, CUSTOM, RECORDING }

    /** offsets = null keeps the template rhythm; durationMs is the length of the new part. */
    data class Plan(val offsets: List<Long>?, val durationMs: Long)

    /**
     * @param synced appearance times of the images that were synced with the recording (starting at 0),
     * or empty when nothing was synced. Images after them are placed once the recording ends.
     */
    fun plan(synced: List<Long>, imageCount: Int, recordingMs: Long, length: Length, customMs: Long): Plan {
        val rest = imageCount - synced.size
        return when (length) {
            Length.TEMPLATE ->
                if (synced.isEmpty()) Plan(null, recordingMs) else Plan(synced, recordingMs)
            Length.RECORDING -> {
                require(recordingMs > 0) { "لا يوجد تسجيل." }
                if (synced.isEmpty()) spread(synced, 0L, recordingMs, imageCount)
                else Plan(synced, recordingMs)
            }
            Length.CUSTOM -> {
                require(customMs > 0) { "اكتب مدة الفيديو بالدقائق." }
                require(customMs >= recordingMs) { "مدة الفيديو أقصر من التسجيل." }
                if (synced.isEmpty()) spread(synced, 0L, customMs, imageCount)
                else if (rest == 0) Plan(synced, customMs)
                else spread(synced, recordingMs, customMs, rest)
            }
        }
    }

    private fun spread(before: List<Long>, from: Long, to: Long, count: Int): Plan {
        val each = (to - from) / count
        require(each >= MIN_IMAGE_MS) { "المدة لا تكفي لعرض $count صورة." }
        return Plan(before + (0 until count).map { from + each * it }, to)
    }

    /** Adds a tapped boundary; returns the list unchanged when the tap is too close to the previous one. */
    fun addBoundary(boundaries: List<Long>, atMs: Long, imageCount: Int, durationMs: Long): List<Long> {
        val previous = boundaries.lastOrNull() ?: 0L
        if (boundaries.size >= imageCount - 1) return boundaries
        if (atMs - previous < MIN_IMAGE_MS || durationMs - atMs < MIN_IMAGE_MS) return boundaries
        return boundaries + atMs
    }

    /** Moves one boundary while keeping every image at least MIN_IMAGE_MS long. */
    fun nudge(boundaries: List<Long>, index: Int, deltaMs: Long, durationMs: Long): List<Long> {
        val low = (if (index == 0) 0L else boundaries[index - 1]) + MIN_IMAGE_MS
        val high = (if (index == boundaries.lastIndex) durationMs else boundaries[index + 1]) - MIN_IMAGE_MS
        if (low > high) return boundaries
        return boundaries.toMutableList().also { it[index] = (it[index] + deltaMs).coerceIn(low, high) }
    }

    /** boundaries[i] is where image i+1 starts; the first image starts at 0. */
    fun cues(boundaries: List<Long>, imageCount: Int, durationMs: Long): List<TimelineCue> {
        require(boundaries.size == imageCount - 1) {
            "المزامنة غير مكتملة: ${boundaries.size} من ${imageCount - 1} انتقال."
        }
        val starts = listOf(0L) + boundaries
        val list = starts.mapIndexed { i, start ->
            TimelineCue(i, start, if (i == starts.lastIndex) durationMs else starts[i + 1])
        }
        return TimelineValidator.validate(list, imageCount, durationMs)
    }

    /** Sorts "2.png" before "10.png". */
    val naturalOrder: Comparator<String> = Comparator { a, b ->
        val parts = Regex("\\d+|\\D+")
        val x = parts.findAll(a.lowercase()).map { it.value }.toList()
        val y = parts.findAll(b.lowercase()).map { it.value }.toList()
        var result = 0
        var i = 0
        while (result == 0 && i < minOf(x.size, y.size)) {
            val p = x[i]
            val q = y[i]
            val numbers = p[0] in '0'..'9' && q[0] in '0'..'9'
            result = if (numbers) p.toBigInteger().compareTo(q.toBigInteger()) else p.compareTo(q)
            i++
        }
        if (result != 0) result else x.size - y.size
    }
}
