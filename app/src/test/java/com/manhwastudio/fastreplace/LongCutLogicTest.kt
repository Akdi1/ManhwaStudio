package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Test

class LongCutLogicTest {
    @Test
    fun mergesAVeryShortLastPiece() {
        assertEquals(
            listOf(0L to 60_000L, 60_000L to 123_000L),
            LongCutLogic.planByDuration(123_000, 60_000).map { it.startMs to it.endMs }
        )
        assertEquals(3, LongCutLogic.planByDuration(130_000, 60_000).size)
    }

    @Test
    fun splitsIntoEqualParts() {
        val parts = LongCutLogic.planByCount(10_000, 3)
        assertEquals(listOf(0L, 3_333L, 6_666L), parts.map { it.startMs })
        assertEquals(10_000L, parts.last().endMs)
    }

    @Test
    fun fillCoversTheTemplateWindow() {
        val placement = LongCutLogic.place(1080, 1920, 1920, 1080, 1f, LongCutLogic.WINDOW_CENTER_Y, true)
        assertEquals(1080f, placement.window.width, 0.5f)
        assertEquals(590f, placement.window.height, 0.5f)
        assertEquals(607.5f, placement.video.height, 0.5f)
        assertEquals(1f, placement.scale, 0.001f)
    }

    @Test
    fun fitShowsTheWholeVideoInsideTheWindow() {
        val placement = LongCutLogic.place(1080, 1920, 1080, 1920, 1f, 0.5f, false)
        assertEquals(placement.video, placement.window)
        assertEquals(590f, placement.video.height, 0.5f)
        assertEquals(332f, placement.video.width, 0.5f)
    }
}
