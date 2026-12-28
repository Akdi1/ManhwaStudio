package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KineMasterAudioLayerInspectorTest {
    // Exact audio layer bytes read from a KineMaster-saved project containing
    // two image layers and one 2.508-second MP3 audio layer.
    private val audioLayerHex =
        "08f896a8a0ead487e5bb0110a69af5a799adaeb8191803328301a80600b006c913c806e907d006cb13d80600e00602f806648207226b6d6d3a2f2f706174682d72656c2f636f6e74656e7473253246313030312e6d7033920707312e2e2e6d7033980700a00700a80700d00700da0704008ae001e207026464f00700f80700800800900800980800a00800a80800c20800ca0800d20800e00864e80800"

    @Test
    fun readsAudioLayerMetadataFromKineMasterProject() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val project = projectWithTimelineLayer(layer)

        val audio = KineMasterAudioLayerInspector.inspect(project).single()

        assertEquals("contents/1001.mp3", audio.assetEntry)
        assertEquals("1...mp3", audio.displayName)
        assertEquals(0L, audio.timelineStartMs)
        assertEquals(2505L, audio.timelineEndMs)
        assertEquals(1001L, audio.assetId)
        assertEquals(2507L, audio.sourceDurationMs)
        assertEquals(2505L, audio.timelineDurationMs)
    }

    // Exact audio layer bytes from the second user-supplied KineMaster project.
    // KineMaster placed the same referenced MP3 later on the timeline.
    @Test
    fun readsAudioLayerThatStartsAfterTimelineZero() {
        val layerHex =
            "08f896a8a0ead487e5bb0110a69af5a799adaeb8191803328401a8068f05b006e016c806e907d006e011d80600e0060ff806648207226b6d6d3a2f2f706174682d72656c2f636f6e74656e7473253246313030312e6d7033920707312e2e2e6d7033980700a00700a80700d00700da0704008ae001e207026464f00700f80700800800900800980800a00800a80800c20800ca0800d20800e00864e80800"
        val layer = layerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val audio = KineMasterAudioLayerInspector.inspect(projectWithTimelineLayer(layer)).single()

        assertEquals("contents/1001.mp3", audio.assetEntry)
        assertEquals(655L, audio.timelineStartMs)
        assertEquals(2912L, audio.timelineEndMs)
        assertEquals(2257L, audio.timelineDurationMs)
        assertEquals(2272L, audio.sourceDurationMs)
    }

    // Exact audio layer bytes from the second user-provided KineMaster project.
    // This clip starts 655 ms after the timeline origin.
    private val delayedAudioLayerHex =
        "08f896a8a0ead487e5bb0110a69af5a799adaeb8191803328401a8068f05b006e016c806e907d006e011d80600e0060ff806648207226b6d6d3a2f2f706174682d72656c2f636f6e74656e7473253246313030312e6d7033920707312e2e2e6d7033980700a00700a80700d00700da0704008ae001e207026464f00700f80700800800900800980800a00800a80800c20800ca0800d20800e00864e80800"

    @Test
    fun readsAudioLayerWithNonZeroTimelineStartFromSecondReferenceProject() {
        val layer = delayedAudioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val audio = KineMasterAudioLayerInspector.inspect(projectWithTimelineLayer(layer)).single()

        assertEquals("contents/1001.mp3", audio.assetEntry)
        assertEquals(655L, audio.timelineStartMs)
        assertEquals(2912L, audio.timelineEndMs)
        assertEquals(2257L, audio.timelineDurationMs)
        assertEquals(2272L, audio.sourceDurationMs)
    }

    @Test
    fun rejectsAudioAssetPathTraversal() {
        // Replace the eight-byte asset name with "..%2Fxxx" (../xxx after URI decoding).
        val unsafeHex = audioLayerHex.replace("313030312e6d7033", "2e2e253246787878")
        val layer = unsafeHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val failure = runCatching {
            KineMasterAudioLayerInspector.inspect(projectWithTimelineLayer(layer))
        }.exceptionOrNull()
        assertTrue("Audio asset paths must not escape the contents directory", failure != null)
    }

    @Test
    fun reportsExactlyOneAudioLayerForReferenceProject() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val project = projectWithTimelineLayer(layer)
        assertEquals(1, KineMasterAudioLayerInspector.inspect(project).size)
    }

    @Test
    fun rejectsTruncatedLayerProtobuf() {
        val project = projectWithTimelineLayer(byteArrayOf(0x80.toByte()))
        val failure = runCatching { KineMasterAudioLayerInspector.inspect(project) }.exceptionOrNull()
        assertTrue("Truncated protobuf must fail closed", failure != null)
    }

    @Test
    fun rejectsVarintThatExceeds64Bits() {
        // TLIN layer field 2 contains a field-1 key followed by an invalid 10-byte varint.
        val malformedLayer = byteArrayOf(
            0x08,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02
        )
        val project = projectWithTimelineLayer(malformedLayer)
        val failure = runCatching { KineMasterAudioLayerInspector.inspect(project) }.exceptionOrNull()
        assertTrue("Overflowing protobuf varint must fail closed", failure != null)
    }

    @Test
    fun timelineInventoryRejectsOverflowingProtobufVarint() {
        val malformedLayer = byteArrayOf(
            0x08,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02
        )
        val failure = runCatching {
            KineMasterTimelineInspector.inspect(projectWithTimelineLayer(malformedLayer))
        }.exceptionOrNull()
        assertTrue("Timeline inventory must reject overflowing protobuf varints", failure != null)
    }

    @Test
    fun timelineInventoryRejectsTruncatedFixedWidthProtobufField() {
        // Field 1, wire type 1 requires eight payload bytes; only one is present.
        val malformedLayer = byteArrayOf(0x09, 0x01)
        val failure = runCatching {
            KineMasterTimelineInspector.inspect(projectWithTimelineLayer(malformedLayer))
        }.exceptionOrNull()
        assertTrue("Timeline inventory must reject truncated fixed-width fields", failure != null)
    }

    @Test
    fun timelineInventoryRejectsTruncatedLengthDelimitedProtobufField() {
        // Field 2, wire type 2 claims 127 bytes but contains none.
        val malformedLayer = byteArrayOf(0x12, 0x7F)
        val failure = runCatching {
            KineMasterTimelineInspector.inspect(projectWithTimelineLayer(malformedLayer))
        }.exceptionOrNull()
        assertTrue("Timeline inventory must reject truncated length-delimited fields", failure != null)
    }

    @Test
    fun returnsEmptyWhenTimelineHasNoAudioLayer() {
        // Field 3 is the observed layer-type field; 7 represents an image layer.
        val imageLayer = byteArrayOf(0x18, 0x07)
        val project = projectWithTimelineLayer(imageLayer)
        assertTrue(KineMasterAudioLayerInspector.inspect(project).isEmpty())
    }

    private fun encodeVarint(value: Long): ByteArray {
        var remaining = value
        val bytes = java.io.ByteArrayOutputStream()
        while (remaining ushr 7 != 0L) {
            bytes.write(((remaining.toInt() and 0x7F) or 0x80))
            remaining = remaining ushr 7
        }
        bytes.write(remaining.toInt())
        return bytes.toByteArray()
    }

    private fun projectWithTimelineLayer(layer: ByteArray): ByteArray {
        val timeline = byteArrayOf(0x12) + encodeVarint(layer.size.toLong()) + layer
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0xF3.toByte(), 0x4B, 0x4D, 0xEA.toByte(), 0, 0, 0, 1))
        out.write("TLIN".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(
            ((timeline.size ushr 24) and 0xFF).toByte(),
            ((timeline.size ushr 16) and 0xFF).toByte(),
            ((timeline.size ushr 8) and 0xFF).toByte(),
            (timeline.size and 0xFF).toByte()
        ))
        out.write(timeline)
        out.write("FTRX".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(0, 0, 0, 0))
        return out.toByteArray()
    }
}
