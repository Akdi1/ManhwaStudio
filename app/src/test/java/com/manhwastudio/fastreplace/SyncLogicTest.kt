package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SyncLogicTest {
    private fun levels(vararg parts: Pair<Int, Float>) =
        parts.flatMap { (count, level) -> List(count) { level } }.toFloatArray()

    @Test
    fun ignoresLeadingAndTrailingSilence() {
        val data = levels(50 to 0f, 100 to 1f, 60 to 0f, 100 to 1f, 50 to 0f)
        assertEquals(listOf(Silence(3000, 4200)), SyncLogic.findSilences(data, 20, 600))
    }

    @Test
    fun picksLongestPausesInTimeOrder() {
        val silences = listOf(Silence(1000, 1700), Silence(4000, 6000), Silence(8000, 9500))
        assertEquals(listOf(5850L, 9350L), SyncLogic.boundariesFromSilences(silences, 3, 12_000))
    }

    @Test
    fun rejectsTapsThatAreTooClose() {
        val one = SyncLogic.addBoundary(emptyList(), 2000, 3, 10_000)
        assertEquals(one, SyncLogic.addBoundary(one, 2200, 3, 10_000))
        assertEquals(listOf(2000L, 5000L), SyncLogic.addBoundary(one, 5000, 3, 10_000))
    }

    @Test
    fun nudgeKeepsMinimumLength() {
        assertEquals(listOf(500L, 3000L), SyncLogic.nudge(listOf(600L, 3000L), 0, -400, 10_000))
    }

    @Test
    fun cuesCoverTheWholeRecording() {
        val cues = SyncLogic.cues(listOf(2000L, 5000L), 3, 9000)
        assertEquals(listOf(0L, 2000L, 5000L), cues.map { it.startMs })
        assertEquals(9000L, cues.last().endMs)
        assertThrows(IllegalArgumentException::class.java) { SyncLogic.cues(listOf(2000L), 3, 9000) }
    }

    @Test
    fun sortsNumbersNaturally() {
        assertEquals(
            listOf("1.png", "2.png", "10.png"),
            listOf("10.png", "1.png", "2.png").sortedWith(SyncLogic.naturalOrder)
        )
    }
}
