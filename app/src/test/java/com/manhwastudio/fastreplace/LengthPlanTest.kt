package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LengthPlanTest {
    private val custom = SyncLogic.Length.CUSTOM

    @Test
    fun restFillsTheChosenLengthAfterTheRecording() {
        val plan = SyncLogic.plan(listOf(0L, 5_000), 4, 10_000, custom, 30_000)
        assertEquals(listOf(0L, 5_000, 10_000, 20_000), plan.offsets)
        assertEquals(30_000, plan.durationMs)
    }

    @Test
    fun templatePaceWithoutSyncIsUnchanged() {
        assertNull(SyncLogic.plan(emptyList(), 4, 10_000, SyncLogic.Length.TEMPLATE, 0).offsets)
    }

    @Test(expected = IllegalArgumentException::class)
    fun videoCannotBeShorterThanTheRecording() {
        SyncLogic.plan(emptyList(), 4, 10_000, custom, 5_000)
    }
}
