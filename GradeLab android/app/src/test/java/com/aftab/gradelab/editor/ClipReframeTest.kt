package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipReframeTest {
    private val landscape = 16f / 9f
    private val portrait = 9f / 16f

    @Test
    fun panUsesTheAvailableSourceWithoutExposingEmptyPixels() {
        val left = ClipReframe(x = 0f).crop(landscape, portrait)
        val right = ClipReframe(x = 1f).crop(landscape, portrait)
        assertEquals(portrait, left.width * landscape / left.height, .0001f)
        assertEquals(0f, left.left, 0f)
        assertEquals(1f, right.left + right.width, 0f)
        val moved = ClipReframe().moved(MaskUv(.2f, .1f), 1f, landscape, portrait)
        assertTrue(moved.x > .5f)
        assertTrue(moved.zoom > 1f)
        val crop = moved.crop(landscape, portrait)
        assertTrue(crop.top >= 0f && crop.top + crop.height <= 1f)
    }

    @Test
    fun sourceGuideProjectsThroughTheCropAndTheAuthoredTransform() {
        val viewfinder = ClipReframe(x = .78f, y = .33f, zoom = 1.65f)
        val frame = viewfinder.crop(landscape, portrait)
        val transform = ClipFraming(x = 18, zoom = 82, rotation = 14f)
        val clip = VideoClip("clip", "asset", 0, 2_000, framing = transform, reframe = viewfinder)
        val sourcePoint = frame.toScreen(MaskUv(.26f, .61f))
        val expected = transform.placement(portrait, portrait).toCanvas(MaskUv(.26f, .61f))
        val mapped = clip.picturePlacement(0, landscape, portrait).toCanvas(sourcePoint)
        assertEquals(expected.x, mapped.x, .0001f)
        assertEquals(expected.y, mapped.y, .0001f)
        val focus = viewfinder.focusing(sourcePoint, landscape, portrait)
        assertEquals(.26f, focus.focusX, .0001f)
        assertEquals(.61f, focus.focusY, .0001f)
        assertTrue(focus.blur > 0f)
    }

    @Test
    fun panAndZoomEvaluateAtClipSourceTimeWithoutReplacingTheVideoGraph() {
        val animation = GradeAnimation()
            .put(ReframeField.PanX, 500, .1f).put(ReframeField.PanX, 1_500, .9f)
            .put(ReframeField.Zoom, 500, 1f).put(ReframeField.Zoom, 1_500, 3f)
        val original = VideoClip("clip", "asset", 500, 2_500)
        val framed = original.copy(reframe = ClipReframe())
        val animated = framed.copy(animation = animation)
        val middle = requireNotNull(animated.reframeAt(500))
        assertEquals(.5f, middle.x, .0001f)
        assertEquals(2f, middle.zoom, .0001f)
        assertFalse(VideoTimeline(listOf(original)).matchesPlayback(VideoTimeline(listOf(framed))))
        assertTrue(VideoTimeline(listOf(framed)).matchesPlayback(VideoTimeline(listOf(animated))))
    }
}
