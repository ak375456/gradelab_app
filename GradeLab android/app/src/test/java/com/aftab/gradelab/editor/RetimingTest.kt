package com.aftab.gradelab.editor

import androidx.annotation.OptIn
import androidx.media3.common.util.SpeedProviderUtil
import androidx.media3.common.util.UnstableApi
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class RetimingTest {
    private val clip = VideoClip("clip", "source", 1_000, 5_000, speedPoints = listOf(
        SpeedPoint(1_000, 500, SpeedEase.Hold),
        SpeedPoint(2_000, 2_000, SpeedEase.EaseInOut),
        SpeedPoint(5_000, 1_000),
    ))
    private val source = VideoAsset("source", "Video", 8_000, 40, 1280, 720, true)

    @Test
    fun rampIntegratesSpeedAndUsesTheSameClockAsMedia3() {
        assertEquals(.5, clip.speedPoints.rateAt(1_500.0, clip.speed), .0001)
        assertEquals(1.5, clip.speedPoints.rateAt(3_500.0, clip.speed), .0001)
        assertEquals(2_000L, clip.timelineOffsetAt(1_000), 1L)
        assertEquals(1_500L, clip.sourceTimeAt(1_000), 1L)
        for (source in listOf(1_200L, 1_990L, 3_500L, 4_900L)) {
            assertEquals(source, clip.sourceTimeAt(clip.timelineOffsetAt(source - clip.startMs)), 2L)
        }
        val length = SpeedProviderUtil.getDurationAfterSpeedProviderApplied(clip.timing.speedProvider(), 4_000_000)
        assertEquals(clip.durationMs * 1_000L, length, 60L)
        val trim = clip.copy(startMs = 2_500, endMs = 4_800)
        assertEquals(clip.speedPoints, trim.speedPoints)
        assertTrue(trim.durationMs < clip.durationMs)
    }

    @Test
    fun bezierHandlesCanSlowDownBetweenEqualAnchorsAndRespectTheTrim() {
        val ramp = clip.copy(startMs = 1_000, endMs = 5_000, opticalFlow = true, speedPoints = listOf(
            SpeedPoint(1_000, 1_000, SpeedEase.Bezier, outgoing = SpeedHandle(dy = -2.0)),
            SpeedPoint(5_000, 1_000, incoming = SpeedHandle(dy = -2.0)),
        ))
        assertEquals(1.0, ramp.speedPoints.rateAt(1_000.0, ramp.speed), .0001)
        assertEquals(Math.pow(2.0, -1.5), ramp.speedPoints.rateAt(3_000.0, ramp.speed), .0001)
        assertEquals(Math.pow(2.0, -1.5), ramp.minimumRampRate(), .0001)
        assertTrue(ramp.copy(endMs = 2_000).minimumRampRate() > ramp.minimumRampRate())
        assertEquals(3, ramp.interpolationScale(30.0, 30.0))
        assertEquals(3_000L, ramp.sourceTimeAt(ramp.timelineOffsetAt(2_000)), 2L)
    }

    @Test
    fun presetsFitTheSourceTrimAndRemainEditableAsSpeedPoints() {
        for (preset in SpeedRampPreset.entries) {
            val points = preset.points(clip)
            assertEquals(clip.startMs, points.first().sourceMs)
            assertEquals(clip.endMs, points.last().sourceMs)
            assertTrue(points.zipWithNext().all { (left, right) -> left.sourceMs < right.sourceMs })
            assertTrue(points.all { it.rate in ClipSpeedRange && it.ease == SpeedEase.EaseInOut })

            val applied = clip.copy(speedPoints = points)
            assertEquals(preset, applied.matchingSpeedRampPreset())
            assertNull(applied.copy(speedPoints = points.dropLast(1)).matchingSpeedRampPreset())
            assertNull(applied.copy(speedPoints = emptyList()).matchingSpeedRampPreset())
        }
        assertEquals(SpeedPoint(1_880, 4_000), SpeedRampPreset.Montage.points(clip)[1])
    }

    @Test
    fun presetPreviewsFollowPlaybackOrderAndShortTrimsKeepTheirSpeedChange() {
        val flash = SpeedRampPreset.FlashIn
        val forward = flash.previewRates(clip)
        val reversed = flash.previewRates(clip.copy(reversed = true))
        assertEquals(4.0, forward.first(), .0001)
        assertEquals(1.0, forward.last(), .0001)
        assertEquals(1.0, reversed.first(), .0001)
        assertEquals(4.0, reversed.last(), .0001)
        assertTrue(forward.zip(reversed.asReversed()).all { (a, b) -> abs(a - b) < .0001 })

        val short = clip.copy(startMs = 1_000, endMs = 1_004)
        val bullet = SpeedRampPreset.Bullet.points(short)
        assertEquals(listOf(SpeedPoint(1_000, 1_000), SpeedPoint(1_002, ClipSpeedRange.first),
            SpeedPoint(1_004, 1_000)), bullet)
        assertTrue(short.copy(speedPoints = bullet).durationMs > short.sourceDurationMs)
    }

    @Test
    fun reversedRampAndPreparedPictureUsePlaybackOrderAndKeepTheSameLength() {
        val picture = RetimedPicture("proxy", 1_000, 5_000, 4, true)
        val reversed = clip.copy(reversed = true, retimedPicture = picture, opticalFlow = true)
        assertEquals(clip.durationMs, reversed.durationMs)
        assertEquals(4_999L, reversed.sourceTimeAt(0))
        assertEquals(1_000L, reversed.sourceTimeAt(reversed.durationMs))
        assertEquals(clip.durationMs - clip.timelineOffsetAt(2_500), reversed.timelineOffsetAt(2_500), 1L)
        assertFalse(reversed.hasSourceAudio(source))
        assertEquals(4_000L to 12_000L, picture.range(2_000, 4_000))
        assertTrue(picture.usable(reversed.copy(startMs = 2_000, endMs = 4_000), 2))
        assertFalse(picture.usable(reversed.copy(reversed = false), 2))
        assertFalse(picture.usable(reversed, 8))
        val high = reversed.copy(opticalFlowQuality = OpticalFlowQuality.High)
        assertFalse(picture.usable(high, 4))
        assertTrue(picture.copy(quality = OpticalFlowQuality.High).usable(high, 4))

        val provider = reversed.timing.speedProvider(picture.scale, leadMs = 160, tailMs = 240, edgeMs = 40)
        val length = SpeedProviderUtil.getDurationAfterSpeedProviderApplied(provider, 16_000_000)
        assertEquals((reversed.durationMs + 400) * 1_000L, length, 70L)
        val timeline = VideoTimeline(listOf(reversed))
        val split = timeline.split(reversed.timelineOffsetAt(2_500), "right", 40)
        assertEquals(3_500L, split.clips[0].startMs, 2L)
        assertEquals(split.clips[0].startMs, split.clips[1].endMs)
        assertTrue(split.clips.all { it.reversed && it.retimedPicture == picture })
    }

    @Test
    fun slowMotionOnlyPreparesExtraFramesWhenTheSourceNeedsThem() {
        assertEquals(1, clip.interpolationScale(25.0, 30.0))
        assertEquals(2, clip.copy(opticalFlow = true).interpolationScale(25.0, 30.0))
        assertEquals(8, clip.copy(opticalFlow = true, speed = 125, speedPoints = emptyList()).interpolationScale(25.0, 30.0))
        assertEquals(1, clip.copy(opticalFlow = true, speedPoints = emptyList()).interpolationScale(30.0, 30.0))
    }

    @Test
    fun opticalFlowRecoversTheDirectionOfAMovingTextureAndRejectsACut() {
        val width = 144
        val height = 96
        fun texture(x: Int, y: Int): Int {
            val luma = ((x / 4 * 73 xor y / 4 * 31 xor (x / 4 * y / 4) * 19) and 255)
            return 0xFF000000.toInt() or (luma shl 16) or (luma shl 8) or luma
        }
        val a = IntArray(width * height) { texture(it % width, it / width) }
        val b = IntArray(width * height) { texture((it % width - 8).coerceAtLeast(0), it / width) }
        val motion = OpticalFlow(a, b, width, height)
        val high = OpticalFlow(a, b, width, height, OpticalFlowQuality.High)
        assertTrue(high.usable)
        assertTrue(high.step < motion.step)
        fun middle(reversed: Boolean): Int {
            val packed = motion.packedField(reversed)[motion.fieldHeight / 2 * motion.fieldWidth + motion.fieldWidth / 2]
            return (packed ushr 16 and 255) - 128
        }
        assertTrue(motion.usable)
        assertTrue(abs(middle(false) - 8) <= 4)
        assertTrue(abs(middle(true) + 8) <= 4)
        assertFalse(OpticalFlow(IntArray(width * height), IntArray(width * height) { -1 }, width, height).usable)
    }

    private fun assertEquals(expected: Long, actual: Long, tolerance: Long) {
        assertTrue("Expected ${expected} within ${tolerance}, got ${actual}", abs(expected - actual) <= tolerance)
    }
}
