package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphicTrackingTest {
    private val video = VideoClip("source", "footage", 100, 2_100, reframe = ClipReframe(zoom = 2f))
    private val shape = VideoClip("shape", "graphic", 0, 2_000, shapeLayer = ShapeLayer())

    @Test
    fun trackedSourceMotionAccountsForTheCropAndOffsetMovesTheWholePath() {
        val source = PlacedClip(video, 400)
        val target = PlacedClip(shape, 400)
        val fields = GraphicPositionFields(ShapeField.X, ShapeField.Y)
        val samples = graphicTrackSamples(source, target, 900, MaskUv(.5f, .5f), 1f, 1f,
            listOf(MaskMotionPoint(100, MaskUv(-.10f, 0f)), MaskMotionPoint(600, MaskUv(0f, 0f)),
                MaskMotionPoint(1_100, MaskUv(.10f, .05f))))
        val tracked = fields.track(target, video.id, 900, samples)
        assertEquals(.5f, requireNotNull(tracked.shapeAt(500))[ShapeField.X], .001f)
        assertEquals(.7f, requireNotNull(tracked.shapeAt(1_000))[ShapeField.X], .001f)
        val shifted = fields.offset(tracked, MaskUv(.1f, -.1f))
        assertEquals(.4f, requireNotNull(shifted.shapeAt(0))[ShapeField.X], .001f)
        assertEquals(.8f, requireNotNull(shifted.shapeAt(1_000))[ShapeField.X], .001f)
        assertEquals(.4f, requireNotNull(shifted.shapeAt(500))[ShapeField.Y], .001f)
        assertEquals(tracked.animation.frames(ShapeField.X).map { it.sourceMs },
            shifted.animation.frames(ShapeField.X).map { it.sourceMs })
    }

    @Test
    fun analysisOnlyCoversTheOverlapInReversedSourceTime() {
        val source = PlacedClip(video.copy(reversed = true), 0)
        val target = PlacedClip(shape.copy(endMs = 500), 600)
        val windows = graphicTrackingWindows(source, target, 800, 40)
        assertEquals(2, windows.size)
        assertEquals(listOf(1_499L, 1_000L), windows.map { it.targetMs })
        assertTrue(windows.all { it.anchorMs == 1_299L })
    }

    @Test
    fun candidatesExcludeLockedLayersAndIndependentPositionAnimation() {
        val animated = shape.copy(id = "animated", animation = GradeAnimation().put(ShapeField.X, 0, .6f))
        val timeline = VideoTimeline(listOf(video), layers = listOf(
            TimelineTrackLayer("one", TimelineMedia.Shape, items = listOf(PlacedClip(shape, 0))),
            TimelineTrackLayer("two", TimelineMedia.Shape, items = listOf(PlacedClip(animated, 0))),
            TimelineTrackLayer("three", TimelineMedia.Shape, TrackSettings(locked = true),
                items = listOf(PlacedClip(shape.copy(id = "locked"), 0))),
        ))
        assertEquals(listOf(shape.id), timeline.graphicTrackingTargets(video.id, 500).map { it.item.clip.id })
    }
}
