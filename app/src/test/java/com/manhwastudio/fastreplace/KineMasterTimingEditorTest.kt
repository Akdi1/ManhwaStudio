package com.manhwakings.fastreplace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream

class KineMasterTimingEditorTest {

    @Test
    fun rejectsTruncatedFixedWidthProtobufField() {
        val malformedLayer = byteArrayOf(0x09, 0x01, 0x02)
        val malformed = project(malformedLayer)

        assertThrows(IllegalArgumentException::class.java) {
            KineMasterTimingEditor.inspect(malformed)
        }
    }

    @Test
    fun rejectsOverflowingProtobufVarint() {
        val malformedLayer = byteArrayOf(
            0x08,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x02
        )
        val malformed = project(malformedLayer)

        assertThrows(IllegalArgumentException::class.java) {
            KineMasterTimingEditor.inspect(malformed)
        }
    }

    @Test
    fun adjustsOnlyTheSharedImageBoundaryAndPreservesOtherTiming() {
        val original = project(
            image("contents/one.jpg", 1_000, 2_000),
            image("contents/two.jpg", 2_000, 4_000)
        )
        val before = KineMasterTimingEditor.inspect(original)

        val edited = KineMasterTimingEditor.adjust(original, "contents/one.jpg", 500)

        val after = KineMasterTimingEditor.inspect(edited)
        assertEquals(1_000L, after.single { it.entry == "contents/one.jpg" }.startMs)
        assertEquals(2_500L, after.single { it.entry == "contents/one.jpg" }.endMs)
        assertEquals(2_500L, after.single { it.entry == "contents/two.jpg" }.startMs)
        assertEquals(4_000L, after.single { it.entry == "contents/two.jpg" }.endMs)
        assertEquals(2_000L, before.single { it.entry == "contents/one.jpg" }.endMs)
        assertNotEquals(original.toList(), edited.toList())
    }

    @Test
    fun refusesAmbiguousSharedBoundary() {
        val original = project(
            image("contents/one.jpg", 1_000, 2_000),
            image("contents/two.jpg", 2_000, 4_000),
            image("contents/three.jpg", 2_000, 5_000)
        )

        assertThrows(IllegalArgumentException::class.java) {
            KineMasterTimingEditor.adjust(original, "contents/one.jpg", 100)
        }
    }

    @Test
    fun refusesChangesThatWouldMakeEitherImageTooShort() {
        val original = project(
            image("contents/one.jpg", 1_000, 1_600),
            image("contents/two.jpg", 1_600, 4_000)
        )

        assertThrows(IllegalArgumentException::class.java) {
            KineMasterTimingEditor.adjust(original, "contents/one.jpg", -200)
        }
    }

    @Test
    fun appliesReviewedCuesToAllExistingImagesFromTheChosenTimelineOffset() {
        val original = project(
            image("contents/one.jpg", 1_000, 2_000),
            image("contents/two.jpg", 2_000, 4_000)
        )
        val cues = listOf(
            TimelineCue(0, 0, 3_000, "first scene"),
            TimelineCue(1, 3_000, 6_000, "second scene")
        )

        val edited = KineMasterTimingEditor.applyCues(original, cues, 10_000)

        val actual = KineMasterTimingEditor.inspect(edited)
        assertEquals(10_000L, actual.single { it.entry == "contents/one.jpg" }.startMs)
        assertEquals(13_000L, actual.single { it.entry == "contents/one.jpg" }.endMs)
        assertEquals(13_000L, actual.single { it.entry == "contents/two.jpg" }.startMs)
        assertEquals(16_000L, actual.single { it.entry == "contents/two.jpg" }.endMs)
        assertEquals(1_000L, KineMasterTimingEditor.inspect(original).first().startMs)
    }

    @Test
    fun appliesCuesFromSelectedImageAndPreservesIntroWithoutTouchingEarlierLayer() {
        val original = project(
            image("contents/intro.jpg", 0, 2_000),
            image("contents/episode1.jpg", 2_000, 4_000),
            image("contents/episode2.jpg", 4_000, 6_000)
        )
        val cues = listOf(
            TimelineCue(0, 0, 3_000, "first episode scene"),
            TimelineCue(1, 3_000, 7_000, "second episode scene")
        )

        val edited = KineMasterTimingEditor.applyCues(
            original, cues, timelineStartMs = 2_000, startImageIndex = 1
        )
        val actual = KineMasterTimingEditor.inspect(edited).associateBy { it.entry }

        assertEquals(0L, actual.getValue("contents/intro.jpg").startMs)
        assertEquals(2_000L, actual.getValue("contents/intro.jpg").endMs)
        assertEquals(2_000L, actual.getValue("contents/episode1.jpg").startMs)
        assertEquals(5_000L, actual.getValue("contents/episode1.jpg").endMs)
        assertEquals(5_000L, actual.getValue("contents/episode2.jpg").startMs)
        assertEquals(9_000L, actual.getValue("contents/episode2.jpg").endMs)
        assertEquals(6_000L, KineMasterTimingEditor.inspect(original).last().endMs)
    }

    @Test
    fun rejectsPartialCueCoverageAfterSelectedStartToAvoidLeavingOldTemplateImages() {
        val original = project(
            image("contents/intro.jpg", 0, 2_000),
            image("contents/episode1.jpg", 2_000, 4_000),
            image("contents/episode2.jpg", 4_000, 6_000)
        )
        val incompleteCues = listOf(
            TimelineCue(0, 0, 3_000, "first scene")
        )

        assertThrows(IllegalArgumentException::class.java) {
            KineMasterTimingEditor.applyCues(
                original, incompleteCues, timelineStartMs = 2_000, startImageIndex = 1
            )
        }
    }

    @Test
    fun removingTrailingImagesEndsTheTimelineAtTheLastKeptImage() {
        val original = project(
            image("contents/intro.jpg", 0, 2_000),
            image("contents/one.jpg", 2_000, 4_000),
            image("contents/two.jpg", 4_000, 6_000)
        )

        val edited = KineMasterTimingEditor.removeImageLayers(original, setOf("contents/two.jpg"))

        val actual = KineMasterTimingEditor.inspect(edited)
        assertEquals(listOf("contents/intro.jpg", "contents/one.jpg"), actual.map { it.entry })
        assertEquals(4_000L, actual.last().endMs)
    }

    private fun image(entry: String, start: Long, end: Long): ByteArray {
        val timing = message(
            varintField(100, start),
            varintField(101, end)
        )
        val metadata = message(lengthField(100, timing))
        return message(
            lengthField(1, "kmm://path-rel/contents%2F${entry.substringAfter("contents/")}".toByteArray()),
            varintField(3, 7),
            lengthField(9, metadata)
        )
    }

    private fun project(vararg layers: ByteArray): ByteArray {
        val timeline = message(*layers.map { lengthField(2, it) }.toTypedArray())
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xF3.toByte(), 0x4B, 0x4D, 0xEA.toByte(), 0, 0, 0, 0))
        out.write("TLIN".toByteArray(Charsets.US_ASCII))
        out.write(byteArrayOf(
            (timeline.size ushr 24).toByte(),
            (timeline.size ushr 16).toByte(),
            (timeline.size ushr 8).toByte(),
            timeline.size.toByte()
        ))
        out.write(timeline)
        return out.toByteArray()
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
