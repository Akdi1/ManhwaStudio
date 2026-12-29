package com.manhwakings.fastreplace

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

/** A small side-by-side template: images alternate between two positions, plus a full-length logo. */
class KineMasterStyleEditorTest {

    private val template = project(
        image("contents/a.jpg", 0, 4_000, 300f),
        image("contents/logo.jpg", 0, 8_000, 1200f),
        image("contents/b.jpg", 2_000, 6_000, 900f),
        image("contents/c.jpg", 4_000, 8_000, 300f),
        image("contents/d.jpg", 6_000, 8_000, 900f)
    )

    private fun timings(bytes: ByteArray) =
        KineMasterTimingEditor.inspect(bytes).associate { it.entry to (it.startMs to it.endMs) }

    @Test
    fun logoIsNotAnImageSlot() {
        assertEquals(setOf("contents/logo.jpg"), KineMasterStyleEditor.overlayEntries(template))
        assertEquals(4, KineMasterStyleEditor.slotEntries(template).size)
    }

    @Test
    fun sameCountLeavesTheTemplateUntouched() {
        assertArrayEquals(template, KineMasterStyleEditor.build(template, 0, 4).project)
    }

    @Test
    fun fewerImagesShortenTheVideoIncludingTheLogo() {
        val result = KineMasterStyleEditor.build(template, 0, 2)

        assertEquals(4_000L, result.endMs)
        assertEquals(
            mapOf(
                "contents/a.jpg" to (0L to 4_000L),
                "contents/logo.jpg" to (0L to 4_000L),
                "contents/b.jpg" to (2_000L to 4_000L)
            ),
            timings(result.project)
        )
    }

    @Test
    fun moreImagesKeepAlternatingBetweenTheTwoPositions() {
        val result = KineMasterStyleEditor.build(template, 0, 6)
        val actual = timings(result.project)

        assertEquals(setOf("contents/studio_5.jpg", "contents/studio_6.jpg"), result.addedEntries)
        assertEquals(12_000L, result.endMs)
        assertEquals(4_000L to 8_000L, actual["contents/c.jpg"])
        assertEquals(8_000L to 12_000L, actual["contents/studio_5.jpg"])
        assertEquals(10_000L to 12_000L, actual["contents/studio_6.jpg"])
        assertEquals(0L to 12_000L, actual["contents/logo.jpg"])
    }

    @Test
    fun syncedTimesStartAtTheChosenImageAndKeepTheIntro() {
        val result = KineMasterStyleEditor.build(template, 1, 3, listOf(0L, 1_000L, 5_000L), 7_000L)
        val actual = timings(result.project)

        assertEquals(2_000L, result.firstStartMs)
        assertEquals(9_000L, result.endMs)
        assertEquals(0L to 3_000L, actual["contents/a.jpg"])
        assertEquals(2_000L to 7_000L, actual["contents/b.jpg"])
        assertEquals(3_000L to 9_000L, actual["contents/c.jpg"])
        assertEquals(7_000L to 9_000L, actual["contents/d.jpg"])
    }

    @Test
    fun mainTrackBackgroundFollowsTheNewVideoLength() {
        val withBackground = project(background(8_000), image("contents/a.jpg", 0, 4_000, 300f),
            image("contents/b.jpg", 4_000, 8_000, 300f))

        val longer = KineMasterStyleEditor.build(withBackground, 0, 3).project
        val shorter = KineMasterStyleEditor.build(withBackground, 0, 1).project

        assertEquals(true, contains(longer, background(12_000)))
        assertEquals(true, contains(shorter, background(4_000)))
    }

    private fun background(duration: Long): ByteArray {
        val data = message(varintField(135, duration), varintField(161, duration))
        return message(varintField(3, 1), lengthField(4, data))
    }

    private fun contains(bytes: ByteArray, part: ByteArray) =
        (0..bytes.size - part.size).any { start -> part.indices.all { bytes[start + it] == part[it] } }

    private fun image(entry: String, start: Long, end: Long, x: Float): ByteArray {
        val keyframe = message(floatField(103, x), floatField(104, 360f))
        val timing = message(varintField(100, start), varintField(101, end), lengthField(108, keyframe))
        val path = "kmm://path-rel/${entry.replace("/", "%2F")}"
        val data = message(lengthField(100, timing), lengthField(101, path.toByteArray()))
        return message(varintField(1, start + 1), varintField(2, end + 1), varintField(3, 7), lengthField(9, data))
    }

    private fun project(vararg layers: ByteArray): ByteArray {
        val timeline = message(*layers.map { lengthField(if (it[0] == 0x18.toByte()) 1 else 2, it) }.toTypedArray())
        val size = ByteArray(4) { ((timeline.size ushr (24 - 8 * it)) and 255).toByte() }
        return message(
            byteArrayOf(0xF3.toByte(), 0x4B, 0x4D, 0xEA.toByte(), 0, 0, 0, 0),
            "TLIN".toByteArray(), size, timeline
        )
    }

    private fun message(vararg fields: ByteArray): ByteArray =
        ByteArrayOutputStream().apply { fields.forEach(::write) }.toByteArray()

    private fun varint(raw: Long): ByteArray {
        val out = ByteArrayOutputStream()
        var value = raw
        while ((value and -128L) != 0L) {
            out.write(((value and 0x7F) or 0x80).toInt())
            value = value ushr 7
        }
        out.write(value.toInt())
        return out.toByteArray()
    }

    private fun varintField(number: Int, value: Long) = message(varint(number.toLong() shl 3), varint(value))

    private fun lengthField(number: Int, value: ByteArray) =
        message(varint((number.toLong() shl 3) or 2), varint(value.size.toLong()), value)

    private fun floatField(number: Int, value: Float): ByteArray {
        val bits = value.toRawBits()
        return message(varint((number.toLong() shl 3) or 5), ByteArray(4) { ((bits ushr (8 * it)) and 255).toByte() })
    }
}
