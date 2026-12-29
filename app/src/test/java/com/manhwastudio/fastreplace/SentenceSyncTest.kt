package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceSyncTest {
    @Test
    fun imagesShareTheirSentence() {
        assertEquals(
            listOf(2_000L, 4_000L, 7_000L),
            SyncLogic.boundariesFromSentences(listOf(0L, 4_000L, 7_000L), listOf(2, 1, 1), 4, 9_000)
        )
    }

    @Test
    fun sentenceWithoutImageKeepsThePreviousOne() {
        assertEquals(
            listOf(7_000L),
            SyncLogic.boundariesFromSentences(listOf(0L, 4_000L, 7_000L), listOf(1, 0, 1), 2, 9_000)
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun tooManyImagesForAShortSentence() {
        SyncLogic.boundariesFromSentences(listOf(0L, 1_000L), listOf(3, 1), 4, 9_000)
    }

    @Test
    fun splitsButNotNextToAnExistingCut() {
        assertEquals(listOf(0L, 2_000L, 4_000L), SyncLogic.splitSentence(listOf(0L, 4_000L), 2_000, 9_000))
        assertEquals(listOf(0L, 4_000L), SyncLogic.splitSentence(listOf(0L, 4_000L), 4_100, 9_000))
    }
}
