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
    fun refusesToInventAudioLayerWhenTemplateHasNone() {
        val imageLayer = byteArrayOf(0x18, 0x07)
        val failure = runCatching {
            KineMasterAudioLayerEditor.retimeExistingAudio(
                projectWithTimelineLayer(imageLayer), 0L, 10_000L
            )
        }.exceptionOrNull()
        assertTrue("An unknown KineMaster audio layer must never be synthesized", failure != null)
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
