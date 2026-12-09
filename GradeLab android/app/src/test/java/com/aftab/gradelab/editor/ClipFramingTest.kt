package com.aftab.gradelab.editor

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipFramingTest {
    @Test
    fun fitAndFillPreserveTheSourceAspect() {
        val fit = ClipFraming.Default.placement(0.5f, 2f)
        assertPoint(MaskUv(0.375f, 0f), fit.toCanvas(MaskUv(0f, 0f)))
        assertPoint(MaskUv(0.625f, 1f), fit.toCanvas(MaskUv(1f, 1f)))

        val fill = ClipFraming(fill = true).placement(0.5f, 2f)
        assertPoint(MaskUv(0f, -1.5f), fill.toCanvas(MaskUv(0f, 0f)))
        assertPoint(MaskUv(1f, 2.5f), fill.toCanvas(MaskUv(1f, 1f)))
        assertEquals(ClipPlacement.Identity, ClipFraming.Default.placement(16f / 9f, 16f / 9f))
    }

    @Test
    fun aShortViewerFitsTheEntireProjectCanvas() {
        val portrait = MaskRect(0f, 0f, 393f, 96f).fit(9f / 16f)
        assertEquals(54f, portrait.width, 0.001f)
        assertEquals(96f, portrait.height, 0.001f)
        assertEquals(169.5f, portrait.left, 0.001f)
        val landscape = MaskRect(0f, 0f, 393f, 96f).fit(16f / 9f)
        assertEquals(96f, landscape.height, 0.001f)
        assertEquals(96f * 16f / 9f, landscape.width, 0.001f)
        assertEquals(0f, landscape.top, 0.001f)
    }

    @Test
    fun quarterTurnFitsTheRotatedAspectAndMirrorActsInCanvasSpace() {
        val rotated = ClipFraming(turns = 1).placement(0.5f, 2f)
        assertPoint(MaskUv(1f, 0f), rotated.toCanvas(MaskUv(0f, 0f)))
        assertPoint(MaskUv(1f, 1f), rotated.toCanvas(MaskUv(1f, 0f)))
        val mirrored = ClipFraming(turns = 1, mirrored = true).placement(0.5f, 2f)
        assertPoint(MaskUv(0f, 0f), mirrored.toCanvas(MaskUv(0f, 0f)))
        assertPoint(MaskUv(0f, 1f), mirrored.toCanvas(MaskUv(1f, 0f)))
    }

    @Test
    fun renderMatrixAndMaskProjectionUseTheSameCoordinateMapping() {
        val source = MaskUv(0.31f, 0.79f)
        for (turn in 0..3) {
            for (mirror in listOf(false, true)) {
                val placement = ClipFraming(zoom = 122, x = 11, y = -19, turns = turn, mirrored = mirror)
                    .placement(16f / 9f, 9f / 16f)
                val matrix = placement.glMatrix()
                val inX = 2f * source.x - 1f
                val inY = 1f - 2f * source.y
                val outX = matrix[0] * inX + matrix[4] * inY + matrix[12]
                val outY = matrix[1] * inX + matrix[5] * inY + matrix[13]
                val rendered = MaskUv((outX + 1f) / 2f, (1f - outY) / 2f)
                assertPoint(rendered, placement.toCanvas(source))

                val canvas = MaskRect(36f, 20f, 450f, 800f)
                val overlay = MaskPreviewLayout(9f / 16f, canvas, placement).project(522f, 840f)
                assertPoint(canvas.toScreen(rendered), overlay.toScreen(source), 0.0001f)
                assertPoint(source, overlay.toSource(overlay.toScreen(source)))
            }
        }
    }

    @Test
    @OptIn(UnstableApi::class)
    fun existingEffectPicksUpNewFramingWithTheSameCanvasAndPlayhead() {
        val canvas = VideoAsset("canvas", "Test", 1_000, 33, 1920, 1080, false)
        var framing = ClipFraming.Default
        val effect = ClipFramingEffect(canvas) { framing }
        val size = effect.configure(1080, 1920)
        val original = effect.getGlMatrixArray(100_000)
        val originalValues = original.clone()
        framing = ClipFraming(fill = true, zoom = 150, x = 20, mirrored = true)
        val updated = effect.getGlMatrixArray(100_000)
        assertEquals(canvas.width, size.width)
        assertEquals(canvas.height, size.height)
        assertArrayEquals(originalValues, original, 0f)
        assertFalse(original.contentEquals(updated))
        assertArrayEquals(framing.placement(9f / 16f, 16f / 9f).glMatrix(), updated, 0.00001f)
    }

    @Test
    @OptIn(UnstableApi::class)
    fun frameTimestampResolvesAnimatedPlacementForATrimmedClip() {
        val canvas = VideoAsset("canvas", "Test", 2_000, 40, 1920, 1080, false)
        val clip = VideoClip("clip", canvas.id, 200, 1_600, animation = GradeAnimation()
            .put(FramingControl.Zoom, 200, 100f)
            .put(FramingControl.Zoom, 1_200, 200f)
            .put(FramingControl.Horizontal, 200, -20f)
            .put(FramingControl.Horizontal, 1_200, 20f))
        val effect = ClipFramingEffect(canvas) { time ->
            clip.framingAt(clipLocalTime(time, 3_000L, clip.durationMs))
        }
        effect.configure(canvas.width, canvas.height)
        val first = effect.getGlMatrixArray(3_000_000L)
        val halfway = effect.getGlMatrixArray(3_500_000L)
        assertEquals(1f, first[0], .00001f)
        assertEquals(-.4f, first[12], .00001f)
        assertEquals(1.5f, halfway[0], .00001f)
        assertEquals(0f, halfway[12], .00001f)
    }

    @Test
    @OptIn(UnstableApi::class)
    fun inspectionZoomUsesTheSameMappingForVideoAndMaskHandles() {
        val canvas = VideoAsset("canvas", "Test", 2_000, 33, 1920, 1080, false)
        val framed = ClipFraming(x = 12, y = -17, turns = 1, mirrored = true).placement(9f / 16f, 16f / 9f)
        val source = MaskUv(.26f, .84f)
        assertEquals(framed, framed.zoomed(100))
        for (percent in PreviewZoomLevels) {
            val zoom = ClipFramingEffect(canvas) { ClipFraming(zoom = percent) }
            zoom.configure(canvas.width, canvas.height)
            val matrix = zoom.getGlMatrixArray(0)
            val base = framed.toCanvas(source)
            val fromRender = MaskUv(.5f + (base.x - .5f) * matrix[0], .5f + (base.y - .5f) * matrix[5])
            val overlay = framed.zoomed(percent)
            assertPoint(fromRender, overlay.toCanvas(source))
            assertPoint(source, overlay.toSource(fromRender))
        }
    }

    @Test
    fun maskGuidesAreClippedToTheVisibleCanvasAfterReframing() {
        val placement = ClipFraming(zoom = 150, x = 45).placement(1f, 1f)
        val canvas = MaskRect(10f, 20f, 100f, 100f)
        val overlay = MaskPreviewLayout(1f, canvas, placement).project(120f, 140f)
        assertEquals(30f, overlay.visible.left, 0.0001f)
        assertEquals(80f, overlay.visible.width, 0.0001f)
        assertEquals(100f, overlay.visible.height, 0.0001f)

        val outside = ClipFraming(zoom = 50, x = -100).placement(1f, 1f)
        assertEquals(0f, MaskPreviewLayout(1f, canvas, outside).project(120f, 140f).visible.width, 0f)
    }

    @Test
    fun freeRotationAndAxisScalingUseCanvasPixels() {
        val source = MaskUv(.75f, .5f)
        val rotated = ClipFraming(rotation = 90f, widthScale = 2f, heightScale = .5f)
            .placement(2f, 2f)
        assertPoint(MaskUv(.5f, 1.5f), rotated.toCanvas(source))
        assertPoint(source, rotated.toSource(rotated.toCanvas(source)))
        val flipped = ClipFraming(flipped = true).placement(2f, 2f)
        assertPoint(MaskUv(.2f, .7f), flipped.toCanvas(MaskUv(.2f, .3f)))
    }

    @Test
    fun rotatedMasksRespectTheWholePictureAndRejectEmptyCorners() {
        val layout = MaskPreviewLayout(1f, placement = ClipFraming(zoom = 50, rotation = 45f).placement(1f, 1f))
        val projection = layout.project(100f, 100f)
        assertEquals(70.71f, projection.visible.width, .02f)
        assertEquals(70.71f, projection.visible.height, .02f)
        assertTrue(projection.contains(MaskUv(50f, 20f)))
        assertFalse(projection.contains(MaskUv(20f, 20f)))
        assertPoint(MaskUv(.16f, .82f), projection.toSource(projection.toScreen(MaskUv(.16f, .82f))))
    }

    @Test
    fun newTransformKeyframesResolveInSourceTimeAlongsideLegacyQuarterTurns() {
        val clip = VideoClip("video", "asset", 400, 2_000, framing = ClipFraming(turns = 1),
            animation = GradeAnimation().put(FramingControl.Width, 400, 1f).put(FramingControl.Width, 1_200, 3f)
                .put(FramingControl.Height, 400, 1f).put(FramingControl.Height, 1_200, .5f)
                .put(FramingControl.Rotation, 400, 90f).put(FramingControl.Rotation, 1_200, 180f)
                .put(FramingControl.Opacity, 400, 1f).put(FramingControl.Opacity, 1_200, 0f))
        val middle = clip.framingAt(400)
        assertEquals(135f, middle.degrees, .0001f)
        assertEquals(45f, middle.rotation, .0001f)
        assertEquals(2f, middle.widthScale, .0001f)
        assertEquals(.75f, middle.heightScale, .0001f)
        assertEquals(.5f, middle.opacity, .0001f)
        assertEquals(225f, middle.rotatedQuarter(animated = true).degrees, .0001f)
    }

    @Test
    fun blendLayoutKeepsTwoHdLayersNativeAndLargeStacksInsideTextureLimits() {
        val hd = BlendLayout.fit(1920, 1080, 2, 4096)
        assertEquals(1920, hd.tileWidth)
        assertEquals(1080, hd.tileHeight)
        assertTrue(hd.anchor(0) != hd.anchor(1))

        val hdr = BlendLayout.fit(1920, 1080, 2, 4096, hdr = true)
        assertEquals(1920, hdr.tileWidth)
        assertEquals(1080, hdr.tileHeight)
        val large = BlendLayout.fit(3840, 2160, 11, 4096)
        assertTrue(large.columns * large.rows >= 11)
        assertTrue(large.columns * large.tileWidth <= 4096)
        assertTrue(large.rows * large.tileHeight <= 4096)
        assertEquals(16f / 9f, large.tileWidth.toFloat() / large.tileHeight, .004f)
    }

    @Test
    fun changingOpacityIsLiveAndFirstAndLastBlendModesChangeThePlaybackGraph() {
        val clip = VideoClip("video", "asset", 0, 2_000)
        val starting = VideoTimeline(listOf(clip))
        val faded = starting.mapClip(clip.id) { it.copy(framing = it.framing.copy(opacity = .5f)) }
        val blended = faded.mapClip(clip.id) { it.copy(framing = it.framing.copy(blend = VisualBlend.Multiply)) }
        val other = blended.mapClip(clip.id) { it.copy(framing = it.framing.copy(blend = VisualBlend.Overlay)) }
        assertTrue(starting.matchesPlayback(faded))
        assertFalse(faded.matchesPlayback(blended))
        assertTrue(blended.matchesPlayback(other))
        assertFalse(blended.matchesPlayback(starting))
    }

    @Test
    fun framingEditsKeepTheCurrentPlaybackGraphAndCommitOnce() {
        val clip = VideoClip("clip", "asset", 0, 2_000)
        val timeline = VideoTimeline(listOf(clip))
        val history = EditHistory(timeline)
        history.adjust(timeline.update(clip.id) { it.copy(framing = ClipFraming(x = 4)) })
        history.discardDraft()
        assertFalse(history.commit())

        history.adjust(timeline.update(clip.id) { it.copy(framing = ClipFraming(x = 18)) })
        val final = timeline.update(clip.id) { it.copy(framing = ClipFraming(x = 29)) }
        history.adjust(final)
        assertTrue(timeline.matchesPlayback(final))
        assertTrue(history.commit())
        assertTrue(history.undo())
        assertEquals(timeline, history.current)
        assertFalse(history.canUndo)
        assertTrue(history.redo())
        assertEquals(final, history.current)
    }

    @Test
    fun framingIsInheritedOnBothSidesOfASplitAndSurvivesTrimming() {
        val asset = VideoAsset("asset", "Test", 2_000, 33, 1920, 1080, false)
        val framing = ClipFraming(fill = true, zoom = 175, turns = 3, mirrored = true)
        val timeline = VideoTimeline(listOf(asset.fullClip("original").copy(framing = framing)))
        val cut = timeline.trim("original", 500, 1_900, asset).split(500, "right", asset.frameMs)
        assertEquals(listOf(framing, framing), cut.clips.map { it.framing })
        assertFalse(timeline.matchesPlayback(cut))
        assertEquals(ClipFraming(zoom = 600, x = 150, y = -150, turns = 3),
            ClipFraming(zoom = 999, x = 555, y = -555, turns = -1).normalized())
    }

    private fun assertPoint(expected: MaskUv, actual: MaskUv, delta: Float = 0.00001f) {
        assertEquals(expected.x, actual.x, delta)
        assertEquals(expected.y, actual.y, delta)
    }
}
