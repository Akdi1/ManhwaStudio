package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class KineMasterAudioLayerEditorTest {
    private val audioLayerHex =
        "08f896a8a0ead487e5bb0110a69af5a799adaeb8191803328301a80600b006c913c806e907d006cb13d80600e00602f806648207226b6d6d3a2f2f706174682d72656c2f636f6e74656e7473253246313030312e6d7033920707312e2e2e6d7033980700a00700a80700d00700da0704008ae001e207026464f00700f80700800800900800980800a00800a80800c20800ca0800d20800e00864e80800"

    @Test
    fun retimesExistingKineMasterAudioLayerAndPreservesAssetReference() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val original = projectWithTimelineLayer(layer)

        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(
            original, timelineStartMs = 1250L, sourceDurationMs = 60_000L
        )
        val audio = KineMasterAudioLayerInspector.inspect(edited.projectBytes).single()

        assertEquals("contents/1001.mp3", edited.assetEntry)
        assertEquals(1250L, audio.timelineStartMs)
        assertEquals(61_250L, audio.timelineEndMs)
        assertEquals(60_000L, audio.sourceDurationMs)
        assertTrue(String(edited.projectBytes, Charsets.ISO_8859_1).contains("FTRX"))
    }

    @Test
    fun acceptsMp3NarrationForSavedMp3Asset() {
        KineMasterAudioLayerEditor.requireCompatibleAudioFormat(
            "contents/1001.mp3", "audio/mpeg", "episode.mp3"
        )
    }

    @Test
    fun rejectsM4aNarrationForSavedMp3Asset() {
        val failure = runCatching {
            KineMasterAudioLayerEditor.requireCompatibleAudioFormat(
                "contents/1001.mp3", "audio/mp4", "episode.m4a"
            )
        }.exceptionOrNull()
        assertTrue("A codec/container mismatch must fail before export", failure != null)
    }

    @Test
    fun acceptsWavNarrationForSavedWavAsset() {
        KineMasterAudioLayerEditor.requireCompatibleAudioFormat(
            "contents/narration.wav", "audio/wav", "episode.wav"
        )
    }

    @Test
    fun refusesToInventAudioLayerWhenTemplateHasNone() {
        val imageLayer = byteArrayOf(0x18, 0x07)
        val failure = runCatching {
            KineMasterAudioLayerEditor.retimeExistingAudio(
                projectWithTimelineLayer(imageLayer), 0L, 10_000L
            )
        }.exceptionOrNull()
        assertTrue("An unknown KineMaster audio layer must never be synthesized", failure != null)
    }


    @Test
    fun rejectsNegativeTimelineStartBeforeEditingProject() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val failure = runCatching {
            KineMasterAudioLayerEditor.retimeExistingAudio(
                projectWithTimelineLayer(layer), timelineStartMs = -1L, sourceDurationMs = 1_000L
            )
        }.exceptionOrNull()
        assertTrue("A negative timeline start must be rejected", failure != null)
    }

    @Test
    fun rejectsTimelineEndOverflowInsteadOfWrappingDuration() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val failure = runCatching {
            KineMasterAudioLayerEditor.retimeExistingAudio(
                projectWithTimelineLayer(layer),
                timelineStartMs = Long.MAX_VALUE - 10L,
                sourceDurationMs = 20L
            )
        }.exceptionOrNull()
        assertTrue("Timeline end overflow must be rejected", failure != null)
    }

    @Test
    fun retimesDelayedAudioLayerWithoutChangingItsSavedIdentityOrName() {
        val delayedHex =
            "08f896a8a0ead487e5bb0110a69af5a799adaeb8191803328401a8068f05b006e016c806e907d006e011d80600e0060ff806648207226b6d6d3a2f2f706174682d72656c2f636f6e74656e7473253246313030312e6d7033920707312e2e2e6d7033980700a00700a80700d00700da0704008ae001e207026464f00700f80700800800900800980800a00800a80800c20800ca0800d20800e00864e80800"
        val layer = delayedHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(
            projectWithTimelineLayer(layer), timelineStartMs = 3_000L, sourceDurationMs = 90_000L
        )
        val audio = KineMasterAudioLayerInspector.inspect(edited.projectBytes).single()
        assertEquals(3_000L, audio.timelineStartMs)
        assertEquals(93_000L, audio.timelineEndMs)
        assertEquals(90_000L, audio.sourceDurationMs)
        assertEquals(1001L, audio.assetId)
        assertEquals("1...mp3", audio.displayName)
    }

    @Test
    fun replacesMultipleAudioLayersWithOneNarrationLayer() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val timeline = byteArrayOf(0x12) + encodeVarint(layer.size.toLong()) + layer +
            byteArrayOf(0x12) + encodeVarint(layer.size.toLong()) + layer
        val project = projectWithTimelineBytes(timeline)

        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(project, 1_500L, 10_000L)
        val audioLayers = KineMasterAudioLayerInspector.inspect(edited.projectBytes)

        assertEquals("Only one narration layer should remain", 1, audioLayers.size)
        assertEquals("One previous audio layer should be reported as removed", 1, edited.removedAudioLayers)
        assertEquals("contents/1001.mp3", edited.assetEntry)
        assertTrue("A shared asset still referenced by the retained layer must not be removed", edited.removedAudioAssets.isEmpty())
        assertEquals(1_500L, audioLayers.single().timelineStartMs)
        assertEquals(11_500L, audioLayers.single().timelineEndMs)
    }


    @Test
    fun replacesThreeAudioLayersWithOneNarrationLayerAndKeepsTimelineValid() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val timeline = ByteArrayOutputStream().apply {
            repeat(3) {
                write(byteArrayOf(0x12))
                write(encodeVarint(layer.size.toLong()))
                write(layer)
            }
        }.toByteArray()
        val project = projectWithTimelineBytes(timeline)

        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(project, 2_000L, 30_000L)
        val audioLayers = KineMasterAudioLayerInspector.inspect(edited.projectBytes)

        assertEquals("All previous audio layers must collapse to one narration layer", 1, audioLayers.size)
        assertEquals("Two previous audio layers should be reported as removed", 2, edited.removedAudioLayers)
        assertEquals("contents/1001.mp3", edited.assetEntry)
        assertEquals(2_000L, audioLayers.single().timelineStartMs)
        assertEquals(32_000L, audioLayers.single().timelineEndMs)
    }

    @Test
    fun reportsOnlySupersededAudioAssetsThatAreNoLongerReferenced() {
        val firstLayer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val secondHex = audioLayerHex.replace("313030312e6d7033", "313030322e6d7033")
        val secondLayer = secondHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val timeline = byteArrayOf(0x12) + encodeVarint(firstLayer.size.toLong()) + firstLayer +
            byteArrayOf(0x12) + encodeVarint(secondLayer.size.toLong()) + secondLayer

        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(
            projectWithTimelineBytes(timeline), 1_000L, 20_000L
        )

        assertEquals("contents/1001.mp3", edited.assetEntry)
        assertEquals(setOf("contents/1002.mp3"), edited.removedAudioAssets)
    }

    @Test
    fun removesExtraAudioLayersButPreservesNonAudioTimelineFields() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        // Unknown/non-audio TLIN fields must survive byte-for-byte when audio layers collapse.
        val preservedFields = byteArrayOf(0x08, 0x07, 0x52, 0x04, 0x6B, 0x65, 0x65, 0x70)
        val timeline = preservedFields + byteArrayOf(0x12) +
            encodeVarint(layer.size.toLong()) + layer +
            byteArrayOf(0x12) + encodeVarint(layer.size.toLong()) + layer

        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(
            projectWithTimelineBytes(timeline), 750L, 12_000L
        )
        val editedBytes = edited.projectBytes

        assertEquals(1, KineMasterAudioLayerInspector.inspect(editedBytes).size)
        assertTrue(
            "Non-audio TLIN fields should remain unchanged",
            editedBytes.toList().windowed(preservedFields.size).any { it == preservedFields.toList() }
        )
    }


    @Test
    fun reusesEarliestAudioLayerWhenSavedLayersHaveDifferentStartTimes() {
        val firstLayer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        // Put the later-starting layer first in TLIN to prove selection is timeline-based,
        // not simply the first serialized audio record.
        val delayedHex =
            "08f896a8a0ead487e5bb0110a69af5a799adaeb8191803328401a8068f05b006e016c806e907d006e011d80600e0060ff806648207226b6d6d3a2f2f706174682d72656c2f636f6e74656e7473253246313030312e6d7033920707312e2e2e6d7033980700a00700a80700d00700da0704008ae001e207026464f00700f80700800800900800980800a00800a80800c20800ca0800d20800e00864e80800"
        val laterLayer = delayedHex.replace("313030312e6d7033", "313030322e6d7033")
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val timeline = byteArrayOf(0x12) + encodeVarint(laterLayer.size.toLong()) + laterLayer +
            byteArrayOf(0x12) + encodeVarint(firstLayer.size.toLong()) + firstLayer
        val project = projectWithTimelineBytes(timeline)
        val originalStarts = KineMasterAudioLayerInspector.inspect(project).map { it.timelineStartMs }
        assertTrue("The fixture must contain different audio start times", originalStarts.distinct().size == 2)

        val expectedAsset = if (originalStarts[0] < originalStarts[1]) {
            "contents/1002.mp3"
        } else {
            "contents/1001.mp3"
        }
        val edited = KineMasterAudioLayerEditor.retimeExistingAudio(project, 2_500L, 15_000L)

        assertEquals("The earliest timeline layer must be reused, even if it is not first in TLIN", expectedAsset, edited.assetEntry)
        assertEquals(1, KineMasterAudioLayerInspector.inspect(edited.projectBytes).size)
        assertEquals(1, edited.removedAudioLayers)
    }

    private fun encodeVarint(value: Long): ByteArray {
        var remaining = value
        val out = ByteArrayOutputStream()
        while (remaining ushr 7 != 0L) {
            out.write(((remaining.toInt() and 0x7F) or 0x80))
            remaining = remaining ushr 7
        }
        out.write(remaining.toInt())
        return out.toByteArray()
    }

    private fun projectWithTimelineLayer(layer: ByteArray): ByteArray {
        val timeline = byteArrayOf(0x12) + encodeVarint(layer.size.toLong()) + layer
        return projectWithTimelineBytes(timeline)
    }

    private fun projectWithTimelineBytes(timeline: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            write(byteArrayOf(0xF3.toByte(), 0x4B, 0x4D, 0xEA.toByte(), 0, 0, 0, 1))
            write("TLIN".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(
                ((timeline.size ushr 24) and 0xFF).toByte(),
                ((timeline.size ushr 16) and 0xFF).toByte(),
                ((timeline.size ushr 8) and 0xFF).toByte(),
                (timeline.size and 0xFF).toByte()
            ))
            write(timeline)
            write("FTRX".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(0, 0, 0, 0))
        }.toByteArray()
    }
}
