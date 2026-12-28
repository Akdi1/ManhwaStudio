package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class KineMasterAudioCleanerTest {

    @Test
    fun removesOnlyAudioLayersAndReportsTheirAssetReferences() {
        val audioAsset = "kmm://path-rel/contents%2Fnarration.mp3"
        val original = project(
            layer(3, audioAsset),
            layer(7, "kmm://path-rel/contents%2Fpanel.jpg"),
            layer(4, null)
        )

        val cleaned = KineMasterAudioCleaner.cleanProject(original)
        val inventory = KineMasterTimelineInspector.inspect(cleaned.projectBytes)

        assertEquals(1, cleaned.removedAudioLayers)
        assertTrue(cleaned.removedAudioAssets.contains("contents/narration.mp3"))
        assertEquals(1, inventory.imageLayers)
        assertEquals(0, inventory.audioLayers)
        assertEquals(1, inventory.otherLayers)
        assertEquals(2, KineMasterTimelineInspector.inspect(original).let {
            it.imageLayers + it.audioLayers
        })
    }

    @Test
    fun removesAllThreeAudioLayersAndKeepsImageAndOtherLayers() {
        val original = project(
            layer(3, "kmm://path-rel/contents%2Fvoice-one.mp3"),
            layer(7, "kmm://path-rel/contents%2Fpanel.jpg"),
            layer(3, "kmm://path-rel/contents%2Fvoice-two.mp3"),
            layer(4, null),
            layer(3, "kmm://path-rel/contents%2Fmusic.mp3")
        )

        val cleaned = KineMasterAudioCleaner.cleanProject(original)
        val inventory = KineMasterTimelineInspector.inspect(cleaned.projectBytes)

        assertEquals(3, cleaned.removedAudioLayers)
        assertEquals(
            setOf(
                "contents/voice-one.mp3",
                "contents/voice-two.mp3",
                "contents/music.mp3"
            ),
            cleaned.removedAudioAssets
        )
        assertEquals(1, inventory.imageLayers)
        assertEquals(0, inventory.audioLayers)
        assertEquals(1, inventory.otherLayers)
    }


    @Test
    fun keepsProjectWithoutAudioLayersUnchanged() {
        val original = project(
            layer(7, "kmm://path-rel/contents%2Fpanel.jpg"),
            layer(4, null)
        )

        val cleaned = KineMasterAudioCleaner.cleanProject(original)
        val inventory = KineMasterTimelineInspector.inspect(cleaned.projectBytes)

        assertEquals(0, cleaned.removedAudioLayers)
        assertTrue(cleaned.removedAudioAssets.isEmpty())
        assertTrue(original.contentEquals(cleaned.projectBytes))
        assertEquals(0, inventory.audioLayers)
        assertEquals(1, inventory.imageLayers)
        assertEquals(1, inventory.otherLayers)
    }

    @Test
    fun decodesPlusInAudioAssetNameWithoutConsumingFollowingFields() {
        val metadata = message(
            lengthField(112, "kmm://path-rel/contents%2Fvoice+take.mp3".toByteArray(Charsets.UTF_8)),
            lengthField(114, "voice take.mp3".toByteArray(Charsets.UTF_8)),
            varintField(140, 100L)
        )
        val audioLayer = message(
            varintField(3, 3L),
            lengthField(6, metadata)
        )
        val cleaned = KineMasterAudioCleaner.cleanProject(project(audioLayer))
        assertTrue(cleaned.removedAudioAssets.contains("contents/voice+take.mp3"))
    }

    @Test
    fun removesOnlyAudioAssetsExplicitlyReferencedByDeletedLayers() {
        val removedByTimeline = setOf("contents/old-narration.mp3")
        assertTrue(KineMasterAudioCleaner.isRemovedAudioAsset("contents/old-narration.mp3", removedByTimeline))
        assertTrue(!KineMasterAudioCleaner.isRemovedAudioAsset("contents/music-used-elsewhere.mp3", removedByTimeline))
        assertTrue(!KineMasterAudioCleaner.isRemovedAudioAsset("contents/sfx.wav", removedByTimeline))
    }

    @Test
    fun neverReportsTraversalAudioAssetForDeletion() {
        val unsafeUri = "kmm://path-rel/contents%2F..%2Foutside.mp3"
        val original = project(layer(3, unsafeUri))

        val cleaned = KineMasterAudioCleaner.cleanProject(original)

        assertEquals(1, cleaned.removedAudioLayers)
        assertTrue("Traversal paths must never be treated as archive entries", cleaned.removedAudioAssets.isEmpty())
        assertEquals(0, KineMasterTimelineInspector.inspect(cleaned.projectBytes).audioLayers)
    }

    @Test
    fun rejectsTruncatedProtobufLayerWithoutProducingProject() {
        val malformed = project(byteArrayOf(0x80.toByte()))
        val failure = runCatching { KineMasterAudioCleaner.cleanProject(malformed) }.exceptionOrNull()
        assertTrue("Malformed layer must fail closed", failure != null)
    }

    @Test
    fun rejectsOverflowingProtobufVarint() {
        val malformedLayer = byteArrayOf(
            0x08,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02
        )
        val failure = runCatching {
            KineMasterAudioCleaner.cleanProject(project(malformedLayer))
        }.exceptionOrNull()
        assertTrue("Overflowing varint must fail closed", failure != null)
    }

    private fun project(vararg layers: ByteArray): ByteArray {
        val timeline = message(*layers.map { lengthField(2, it) }.toTypedArray())
        return ByteArrayOutputStream().apply {
            write(byteArrayOf(0xF3.toByte(), 0x4B, 0x4D, 0xEA.toByte(), 0, 0, 0, 0))
            write("TLIN".toByteArray(Charsets.US_ASCII))
            write(
                byteArrayOf(
                    (timeline.size ushr 24).toByte(),
                    (timeline.size ushr 16).toByte(),
                    (timeline.size ushr 8).toByte(),
                    timeline.size.toByte()
                )
            )
            write(timeline)
        }.toByteArray()
    }

    private fun layer(type: Int, asset: String?): ByteArray {
        val metadata = if (asset == null) {
            byteArrayOf()
        } else {
            message(lengthField(112, asset.toByteArray(Charsets.UTF_8)))
        }
        return message(
            varintField(3, type.toLong()),
            if (asset == null) byteArrayOf() else lengthField(6, metadata)
        )
    }

    private fun message(vararg fields: ByteArray): ByteArray =
        ByteArrayOutputStream().apply { fields.forEach(::write) }.toByteArray()

    private fun varintField(number: Int, value: Long): ByteArray =
        ByteArrayOutputStream().apply {
            writeVarint((number shl 3).toLong())
            writeVarint(value)
        }.toByteArray()

    private fun lengthField(number: Int, value: ByteArray): ByteArray =
        ByteArrayOutputStream().apply {
            writeVarint(((number shl 3) or 2).toLong())
            writeVarint(value.size.toLong())
            write(value)
        }.toByteArray()

    private fun ByteArrayOutputStream.writeVarint(raw: Long) {
        var value = raw
        while ((value and -128L) != 0L) {
            write(((value and 0x7F) or 0x80).toInt())
            value = value ushr 7
        }
        write(value.toInt())
    }
}
