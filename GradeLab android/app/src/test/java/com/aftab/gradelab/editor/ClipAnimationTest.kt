package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipAnimationTest {
    private val clip = VideoClip("first", "asset", 100, 2100)
    private val next = VideoClip("next", "asset", 0, 1000)

    @Test
    fun keyframesHoldAtEndsAndInterpolateWithoutRounding() {
        val base = GradeSettings().withAdjustment(Adjustment.Contrast, 24f)
        val animation = GradeAnimation()
            .put(Adjustment.Exposure, 500, -1f)
            .put(Adjustment.Exposure, 1500, 1f)

        assertEquals(-1f, animation.evaluate(base, 0)[Adjustment.Exposure], 0f)
        assertEquals(0.25f, animation.evaluate(base, 1125)[Adjustment.Exposure], 0.00001f)
        assertEquals(1f, animation.evaluate(base, 2000)[Adjustment.Exposure], 0f)
        assertEquals(24f, animation.evaluate(base, 1125)[Adjustment.Contrast], 0f)
        assertEquals(0f, animation.remove(Adjustment.Exposure, 500).remove(Adjustment.Exposure, 1500)
            .evaluate(base, 1125)[Adjustment.Exposure], 0f)
    }

    @Test
    fun outgoingInterpolationSurvivesValueEditsAndClampsRetimeToNeighbours() {
        val property = Adjustment.Exposure
        val animation = GradeAnimation()
            .put(property, 100, 0f).put(property, 500, 1f).put(property, 900, 2f)
            .interpolation(property, 100, KeyframeInterpolation.Hold)
            .interpolation(property, 500, KeyframeInterpolation.EaseIn)
            .put(property, 100, -1f)
        assertEquals(-1f, animation.value(property, 499)!!, 0f)
        assertEquals(1f, animation.value(property, 500)!!, 0f)
        assertEquals(1.25f, animation.value(property, 700)!!, 0.0001f)

        val retimed = animation.move(property, 500, 1000, 100L..1100L, frameMs = 40)
        assertEquals(listOf(100L, 860L, 900L), retimed.frames(property).map { it.sourceMs })
        assertEquals(KeyframeInterpolation.EaseIn, retimed.frames(property)[1].interpolation)
    }

    @Test
    fun curvesAndWheelsEvaluateWithShapeBlendingAndShortestHueArc() {
        val curve = CurveProperty(CurveChannel.Master)
        val hue = WheelProperty(WheelRange.Shadows, WheelAxis.Hue)
        val saturation = HslProperty(HueBand.Red, HslAxis.Saturation)
        val mask = MaskProperty(Adjustment.Exposure)
        val stronger = ToneCurve.neutral.addPoint(ToneCurvePoint(.31f, .72f)).first
        val animated = clip.copy(
            grade = GradeSettings(localMask = LocalMask()),
            animation = GradeAnimation()
                .put(curve, 100, ToneCurve.neutral).put(curve, 1100, stronger)
                .put(hue, 100, 350f).put(hue, 1100, 10f)
                .put(saturation, 100, 0f).put(saturation, 1100, 17f)
                .put(mask, 100, 0f).put(mask, 1100, 1f)
                .put(LookStrength, 100, 0f).put(LookStrength, 1100, 100f),
        )
        val halfway = animated.gradeAt(500)
        val input = .42f
        assertEquals((input + stronger.sample(input)) / 2f, curve.read(halfway).sample(input), .00001f)
        assertEquals(0f, hue.value(halfway), 0f)
        assertEquals(8.5f, saturation.value(halfway), .00001f)
        assertEquals(.5f, mask.value(halfway), .00001f)
        assertEquals(50, halfway.intensity)
    }

    @Test
    fun transformAndTimelineMarkersFollowTrimmedSourceTime() {
        val zoom = FramingControl.Zoom
        val animated = clip.copy(startMs = 500, animation = GradeAnimation()
            .put(zoom, 100, 100f)
            .put(zoom, 500, 150f)
            .put(FramingControl.Horizontal, 500, 25f)
            .put(zoom, 1500, 250f))
        assertEquals(listOf(500L, 1500L), animated.visibleKeyframeTimes())
        assertEquals(200, animated.framingAt(500).zoom)
        assertEquals(25, animated.framingAt(500).x)
    }

    @Test
    fun splitAndTrimKeepTitlesAndKeyframesAttachedToTheirSourceFrames() {
        val animated = clip.copy(
            animation = GradeAnimation().put(Adjustment.Exposure, 100, 0f)
                .put(Adjustment.Exposure, 1700, 1f),
            title = ClipTitle("GradeLab", 350, 1600),
        )
        val timeline = VideoTimeline(listOf(animated, next))
        val asset = VideoAsset("asset", "Video", 3000, 30, 1920, 1080, true)
        val trimmed = timeline.trim(clip.id, 650, 2100, asset)
        assertEquals(animated.gradeAt(550)[Adjustment.Exposure], trimmed.clips.first().gradeAt(0)[Adjustment.Exposure], 0f)
        assertEquals(animated.title, trimmed.clips.first().title)

        val split = timeline.split(1000, "right", 30)
        val right = split.clips[1]
        assertEquals(animated.gradeAt(1150)[Adjustment.Exposure], right.gradeAt(150)[Adjustment.Exposure], 0f)
        assertTrue(right.title?.visibleAt(right.startMs + 150) == true)
        assertFalse(right.title?.visibleAt(right.startMs + 550) == true)
    }

    @Test
    fun aCutKeepsItsTransitionOnlyWhileTheTwoClipsAreAdjacent() {
        val timeline = VideoTimeline(listOf(clip, next, next.copy(id = "third")))
            .withTransition(ClipTransition(clip.id, next.id, TransitionStyle.White, 800))
        assertNull(timeline.move(next.id, 1).transitionAfter(clip.id))
        assertNull(timeline.remove(next.id).transitionAfter(clip.id))

        val split = timeline.split(1000, "right", 30)
        assertNull(split.transitionAfter(clip.id))
        assertEquals(next.id, split.transitionAfter("right")?.incomingId)
        assertEquals(TransitionStyle.White, split.finishAt(1).outgoing?.style)
        assertEquals(TransitionStyle.White, split.finishAt(2).incoming?.style)
    }

    @Test
    fun dipIsBoundedToEachSideOfTheCutAndPreservesSequenceDuration() {
        val short = next.copy(endMs = 400)
        val timeline = VideoTimeline(listOf(clip, short))
            .withTransition(ClipTransition(clip.id, short.id, TransitionStyle.Black, 1000))

        assertEquals(2400L, timeline.durationMs)
        assertEquals(200L, timeline.finishAt(0).outgoing?.spanMs)
        assertEquals(0f, timeline.finishAt(0).fadeAt(1799, 2000, 33).second, 0f)
        assertEquals(1f, timeline.finishAt(0).fadeAt(1967, 2000, 33).second, 0f)
        assertEquals(1f, timeline.finishAt(1).fadeAt(0, 400, 33).second, 0f)
        assertEquals(0.5f, timeline.finishAt(1).fadeAt(100, 400, 33).second, 0f)
        assertEquals(0f, timeline.finishAt(1).fadeAt(200, 400, 33).second, 0f)
    }

    @Test
    fun timestampConversionKeepsTheSecondClipsTrimmedOrigin() {
        assertEquals(0L, clipLocalTime(1_000_000, 2000, 1000))
        assertEquals(0L, clipLocalTime(2_000_000, 2000, 1000))
        assertEquals(333L, clipLocalTime(2_333_001, 2000, 1000))
        assertEquals(999L, clipLocalTime(3_000_000, 2000, 1000))
    }
}
