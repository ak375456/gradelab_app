package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerCompositingTest {
    @Test
    fun masksHaveSourceSpaceFeatherRotationAndInversion() {
        val mask = LayerMask()
            .with(LayerMaskField.Width, .8f)
            .with(LayerMaskField.Height, .4f)
            .with(LayerMaskField.Feather, .25f)
        val inside = MaskUv(.85f, .5f)
        val coverage = mask.coverage(inside)
        assertTrue(coverage > 0f && coverage < 1f)
        assertEquals(1f, mask.coverage(MaskUv(.5f, .5f)), .001f)
        assertEquals(0f, mask.with(LayerMaskField.Rotation, 90f).coverage(inside), .001f)
        assertEquals(1f - coverage, mask.copy(inverted = true).coverage(inside), .001f)
        assertEquals(1f, mask.copy(enabled = false).coverage(MaskUv(0f, 0f)), .001f)

        val linear = LayerMask(kind = LayerMaskKind.Linear).with(LayerMaskField.Rotation, 90f)
        assertEquals(1f, linear.coverage(MaskUv(.5f, .1f)), .001f)
        assertEquals(0f, linear.coverage(MaskUv(.5f, .9f)), .001f)
    }

    @Test
    fun shapesAndMasksUseSourceTimeForNumericAndColorKeyframes() {
        val animation = GradeAnimation().put(ShapeField.Width, 100, .2f).put(ShapeField.Width, 300, .6f)
            .put(ShapeInk.Fill, 100, 0xFF000000.toInt()).put(ShapeInk.Fill, 300, -1)
            .put(LayerMaskField.X, 100, .2f).put(LayerMaskField.X, 300, .8f)
        val clip = VideoClip("layer", "asset", 100, 400, animation = animation, shapeLayer = ShapeLayer(),
            layerMask = LayerMask())
        val shape = requireNotNull(clip.shapeAt(100))
        assertEquals(.4f, shape[ShapeField.Width], .001f)
        assertEquals(0xFF808080.toInt(), shape[ShapeInk.Fill])
        assertEquals(.5f, requireNotNull(clip.layerMaskAt(100))[LayerMaskField.X], .001f)
    }

    @Test
    fun mattesRejectCyclesAndDropReferencesWhenTheSourceIsDeleted() {
        val a = VideoClip("a", "media", 0, 1_000, trackMatte = TrackMatte("b"))
        val b = VideoClip("b", "text", 0, 1_000, textLayer = TextLayer(), trackMatte = TrackMatte("c"))
        val c = VideoClip("c", "shape", 0, 1_000, shapeLayer = ShapeLayer())
        val timeline = VideoTimeline(listOf(a), layers = listOf(
            TimelineTrackLayer("shapes", TimelineMedia.Shape, items = listOf(PlacedClip(c, 0))),
            TimelineTrackLayer("text", TimelineMedia.Text, items = listOf(PlacedClip(b, 0))),
        ))
        assertTrue(timeline.canUseMatte("a", "c"))
        assertFalse(timeline.canUseMatte("c", "a"))
        assertFalse(timeline.canUseMatte("c", "c"))
        val removed = timeline.copy(layers = timeline.layers.drop(1)).reconcileMattes()
        assertEquals(a.trackMatte, removed.findClip("a")?.item?.clip?.trackMatte)
        assertNull(removed.findClip("b")?.item?.clip?.trackMatte)
    }

    @Test
    fun matteModeAndSourceVisibilityUpdateWithinAnExistingComposition() {
        val shape = VideoClip("matte", "shape-asset", 0, 1_000, shapeLayer = ShapeLayer())
        val target = VideoClip("target", "footage", 0, 1_000, trackMatte = TrackMatte(shape.id))
        val timeline = VideoTimeline(listOf(target), layers = listOf(
            TimelineTrackLayer("shapes", TimelineMedia.Shape, items = listOf(PlacedClip(shape, 0))),
        ))
        val edited = timeline.mapClip(target.id) {
            it.copy(trackMatte = TrackMatte(shape.id, TrackMatteMode.AlphaInverted, showSource = true))
        }
        assertTrue(timeline.matchesPlayback(edited))
        assertEquals(setOf(shape.id), timeline.trackMattes().consumed)
        assertTrue(edited.trackMattes().consumed.isEmpty())
        assertFalse(timeline.matchesPlayback(timeline.copy(layers = emptyList()).reconcileMattes()))
    }

    @Test
    fun hidingTextKeepsTheSamePreviewInputsForEitherSideOfAMatte() {
        val video = VideoClip("video", "footage", 0, 2_000)
        val title = VideoClip("title", "title-artwork", 0, 1_000, textLayer = TextLayer())
        for (targetIsText in listOf(true, false)) {
            val picture = if (targetIsText) video else video.copy(trackMatte = TrackMatte(title.id))
            val text = if (targetIsText) title.copy(trackMatte = TrackMatte(video.id)) else title
            val track = TimelineTrackLayer("text", TimelineMedia.Text, items = listOf(PlacedClip(text, 500)))
            val shown = VideoTimeline(listOf(picture), layers = listOf(track))
            val hidden = shown.copy(layers = listOf(track.copy(settings = TrackSettings(hidden = true))))
            assertTrue(shown.matchesPlayback(hidden))
            assertTrue(hidden.matchesPlayback(shown))
            assertTrue(hidden.graphicLayers().isEmpty())
            assertEquals(shown.trackMattes(), hidden.trackMattes())
            assertFalse(shown.matchesPlayback(shown.copy(layers = emptyList()).reconcileMattes()))
        }
    }

    @Test
    fun movingTheOnlyShapeWithinItsTrackKeepsTheTrack() {
        val footage = VideoClip("footage", "video", 0, 2_000)
        val shape = VideoClip("shape", "artwork", 0, 1_000, shapeLayer = ShapeLayer())
        val shapeTrack = TimelineTrackLayer("shape-track", TimelineMedia.Shape, items = listOf(PlacedClip(shape, 0)))
        val timeline = VideoTimeline(listOf(footage), layers = listOf(shapeTrack))
        val moved = timeline.placeClip(shape, VideoAsset(shape.assetId, "Shape", 1_000, 40, 100, 100, false, TimelineMedia.Shape),
            shapeTrack.id, 200, moving = true).withoutEmptyTracks()
        assertEquals(listOf(shapeTrack.copy(items = listOf(PlacedClip(shape, 200)))), moved.layers)
    }

    @Test
    fun plainShapeLayersUseOnePictureInputUntilAMatteNeedsTheLayerCompositor() {
        val footage = VideoAsset("video", "Footage", 2_000, 40, 160, 96, false, videoColor = VideoColor.Hlg)
        val shapeAsset = footage.copy(id = "artwork", type = TimelineMedia.Shape, videoColor = VideoColor.Sdr)
        val shape = shapeAsset.fullClip("shape").copy(shapeLayer = ShapeLayer())
        val target = footage.fullClip("footage")
        val timeline = VideoTimeline(listOf(target), layers = listOf(
            TimelineTrackLayer("shapes", TimelineMedia.Shape, items = listOf(PlacedClip(shape, 0))),
        ))
        val assets = mapOf(footage.id to footage, shapeAsset.id to shapeAsset)
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, false), timeline.videoColor(assets))
        val masked = timeline.mapClip(target.id) { it.copy(layerMask = LayerMask()) }
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, false), masked.videoColor(assets))
        val matted = timeline.mapClip(target.id) { it.copy(trackMatte = TrackMatte(shape.id)) }
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, true), matted.videoColor(assets))
    }

    @Test
    fun textAndShapeMattesKeepOneDecodedPictureInInteractivePreview() {
        for (color in listOf(VideoColor.Sdr, VideoColor.Hlg)) {
            val video = VideoAsset("video", "Footage", 3_000, 40, 192, 108, true, videoColor = color)
            val text = VideoClip("title", "text", 0, 1_600, textLayer = TextLayer())
            val shape = VideoClip("shape", "artwork", 0, 1_600, shapeLayer = ShapeLayer())
            for ((matte, kind) in listOf(text to TimelineMedia.Text, shape to TimelineMedia.Shape)) {
                val first = video.fullClip("main").copy(trackMatte = TrackMatte(matte.id))
                val row = TimelineTrackLayer(kind.name, kind, items = listOf(PlacedClip(matte, 0)))
                val edit = VideoTimeline(listOf(first), layers = listOf(row))
                val assets = mapOf(video.id to video)
                assertFalse(edit.videoColor(assets, interactivePreview = true).composite)
                assertTrue(edit.videoColor(assets).composite)
                assertTrue(edit.copy(mainTrack = TrackSettings(hidden = true))
                    .videoColor(assets, interactivePreview = true).composite)
                val extraVideo = VideoClip("overlay", video.id, 0, 1_000)
                val layered = edit.copy(layers = edit.layers +
                    TimelineTrackLayer("overlay", TimelineMedia.Overlay, items = listOf(PlacedClip(extraVideo, 1_000))))
                assertTrue(layered.videoColor(assets, interactivePreview = true).composite)
            }
        }
    }

    @Test
    fun maskedSdrFootageUsesTheReplayablePathUntilItHasOverlappingPictures() {
        val asset = VideoAsset("video", "Footage", 2_000, 40, 192, 108, false)
        val masked = asset.fullClip("main").copy(layerMask = LayerMask())
        val assets = mapOf(asset.id to asset)
        val timeline = VideoTimeline(listOf(masked))
        assertFalse(timeline.videoColor(assets, interactivePreview = true).composite)
        assertTrue(timeline.videoColor(assets).composite)

        val overlay = asset.fullClip("overlay")
        val layered = timeline.copy(layers = listOf(
            TimelineTrackLayer("overlays", TimelineMedia.Overlay, items = listOf(PlacedClip(overlay, 0))),
        ))
        assertTrue(layered.videoColor(assets, interactivePreview = true).composite)
    }

    @Test
    fun maskScaleAnimatesBothDimensionsAndCoverageTogether() {
        val mask = LayerMask(LayerMaskKind.Rectangle).with(LayerMaskField.Width, .4f)
            .with(LayerMaskField.Height, .2f).with(LayerMaskField.Feather, 0f)
        val clip = VideoClip("mask", "video", 0, 1_200, layerMask = mask,
            animation = GradeAnimation().put(LayerMaskField.Scale, 0, 1f).put(LayerMaskField.Scale, 1_000, 2f))
        val expanded = requireNotNull(clip.layerMaskAt(1_000))
        assertEquals(.8f, expanded.width, .001f)
        assertEquals(.4f, expanded.height, .001f)
        assertEquals(0f, mask.coverage(MaskUv(.8f, .65f)), .001f)
        assertEquals(1f, expanded.coverage(MaskUv(.8f, .65f)), .001f)
    }

    @Test
    fun linkedSizingKeepsProportionsAtEitherLimit() {
        val size = LinkedSize(.8f, .2f)
        val larger = size.scaledBy(5f, .01f..2f)
        val smaller = size.scaledBy(.001f, .01f..2f)
        assertEquals(2f, larger.width, .001f)
        assertEquals(.5f, larger.height, .001f)
        assertEquals(.04f, smaller.width, .001f)
        assertEquals(.01f, smaller.height, .001f)
    }

    @Test
    fun standaloneRenderKeepsOnlyAlignedMatteDependencies() {
        val first = VideoClip("earlier", "footage", 0, 1_000)
        val target = VideoClip("target", "footage", 1_000, 2_000,
            trackMatte = TrackMatte("shape", TrackMatteMode.AlphaInverted, showSource = true))
        val shape = VideoClip("shape", "shape-asset", 100, 1_400, shapeLayer = ShapeLayer())
        val timeline = VideoTimeline(listOf(first, target), layers = listOf(
            TimelineTrackLayer("shapes", TimelineMedia.Shape, items = listOf(PlacedClip(shape, 700))),
        ))
        val isolated = timeline.isolateVisualClip(requireNotNull(timeline.findClip(target.id)))
        assertEquals(1_000L, isolated.durationMs)
        assertEquals(listOf(target.id), isolated.clips.map(VideoClip::id))
        assertEquals(TrackMatte("shape", TrackMatteMode.AlphaInverted), isolated.clips.single().trackMatte)
        val dependency = requireNotNull(isolated.findClip(shape.id))
        assertTrue(dependency.track.settings.muted)
        assertEquals(0L, dependency.item.timeMs)
        assertEquals(400L, dependency.item.clip.startMs)
    }
}
