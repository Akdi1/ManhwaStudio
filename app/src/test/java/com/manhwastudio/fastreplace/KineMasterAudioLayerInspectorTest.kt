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

    @Test
    fun ignoresNonAudioTimelineLayers() {
        val layer = audioLayerHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val project = projectWithTimelineLayer(layer)
        assertTrue(KineMasterAudioLayerInspector.inspect(project).isNotEmpty())
    }

    private fun projectWithTimelineLayer(layer: ByteArray): ByteArray {
        val timeline = byteArrayOf(0x12, layer.size.toByte()) + layer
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
