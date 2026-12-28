package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AiTimelineModelsTest {
    @Test
    fun acceptsShortNarrationWhenAllImagesCoverExactlyItsDuration() {
        val cues = listOf(
            TimelineCue(0, 0, 1_200, "opening"),
            TimelineCue(1, 1_200, 2_700, "middle"),
            TimelineCue(2, 2_700, 4_000, "ending")
        )

        assertEquals(cues, TimelineValidator.validate(cues, imageCount = 3, audioDurationMs = 4_000))
    }

    @Test
    fun acceptsLongNarrationWhenAllImagesCoverExactlyItsDuration() {
        val cues = listOf(
            TimelineCue(0, 0, 90_000, "opening"),
            TimelineCue(1, 90_000, 240_000, "middle"),
            TimelineCue(2, 240_000, 1_800_000, "ending")
        )

        assertEquals(cues, TimelineValidator.validate(cues, imageCount = 3, audioDurationMs = 1_800_000))
    }

    @Test
    fun rejectsCuesThatEndBeforeShortAudioEnds() {
        val cues = listOf(
            TimelineCue(0, 0, 1_000, "opening"),
            TimelineCue(1, 1_000, 2_000, "ending")
        )

        assertThrows(IllegalArgumentException::class.java) {
            TimelineValidator.validate(cues, imageCount = 2, audioDurationMs = 2_500)
        }
    }

    @Test
    fun rejectsCuesThatExceedAudioDuration() {
        val cues = listOf(
            TimelineCue(0, 0, 1_500, "opening"),
            TimelineCue(1, 1_500, 3_000, "ending")
        )

        assertThrows(IllegalArgumentException::class.java) {
            TimelineValidator.validate(cues, imageCount = 2, audioDurationMs = 2_500)
        }
    }

    @Test
    fun rejectsSkippedImageEvenWhenTimelineDurationMatches() {
        val cues = listOf(
            TimelineCue(0, 0, 1_000, "opening"),
            TimelineCue(2, 1_000, 2_000, "ending")
        )

        assertThrows(IllegalArgumentException::class.java) {
            TimelineValidator.validate(cues, imageCount = 2, audioDurationMs = 2_000)
        }
    }
    @Test
    fun infersAudioMimeFromExtensionWhenAndroidProviderReturnsGenericType() {
        assertEquals("audio/mp4", resolveAudioMime("application/octet-stream", "narration.m4a"))
        assertEquals("audio/mpeg", resolveAudioMime(null, "narration.mp3"))
        assertEquals("audio/wav", resolveAudioMime("", "narration.wav"))
    }

    @Test
    fun keepsSpecificAudioMimeAndNormalizesAliases() {
        assertEquals("audio/mp4", resolveAudioMime("audio/x-m4a", "narration.m4a"))
        assertEquals("audio/mpeg", resolveAudioMime("audio/mp3", "narration.mp3"))
    }

    @Test
    fun rejectsUnknownAudioMimeInsteadOfPretendingItIsMp3() {
        assertThrows(IllegalArgumentException::class.java) {
            resolveAudioMime("application/octet-stream", "voice.unknown")
        }
    }

}
