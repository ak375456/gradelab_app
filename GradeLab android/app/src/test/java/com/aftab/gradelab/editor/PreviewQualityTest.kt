package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewQualityTest {
    @Test
    fun relightLimitsOnlyNonOriginalPreviewsWithVisibleActiveLights() {
        val asset = VideoAsset("clip", "Portrait", 4_041, 42, 864, 1080, false)
        val assets = mapOf(asset.id to asset)
        val scene = RelightSettings("depth", listOf(SceneLight(kind = LightKind.Spot)))
        fun limit(settings: RelightSettings, quality: PreviewQuality = PreviewQuality.Medium): Int? {
            val timeline = VideoTimeline(listOf(asset.fullClip("main").withRelight(settings)))
            return quality.playbackLimit(asset, timeline, assets)
        }
        assertEquals(768, limit(scene))
        assertEquals(540, limit(scene.copy(highQuality = true), PreviewQuality.Low))
        assertNull(limit(scene, PreviewQuality.Original))
        assertNull(limit(scene.copy(enabled = false)))
        assertNull(limit(scene.copy(analysis = null)))
        assertNull(limit(scene.copy(strength = 0f)))
        assertNull(limit(scene.copy(lights = listOf(SceneLight(enabled = false)))))
        val paused = VideoTimeline(listOf(asset.fullClip("main").withRelight(scene)))
        assertNull(PreviewQuality.Medium.playbackLimit(asset, paused, assets, playing = false))
        assertEquals(960, PreviewQuality.Low.playbackLimit(asset, paused, assets, playing = false))
        val overlay = TimelineTrackLayer("lights", TimelineMedia.Overlay,
            items = listOf(PlacedClip(asset.fullClip("lit").withRelight(scene), 0)))
        val base = VideoTimeline(listOf(asset.fullClip("base")))
        fun overlayLimit(layer: TimelineTrackLayer) =
            PreviewQuality.Medium.playbackLimit(asset, base.copy(layers = listOf(layer)), assets)
        assertEquals(768, overlayLimit(overlay))
        assertNull(overlayLimit(overlay.copy(settings = overlay.settings.copy(hidden = true))))
    }

    @Test
    fun previewSizeCapsTheLongEdgeWithoutUpscaling() {
        assertEquals(ExportDimensions(3840, 2160), previewDimensions(3840, 2160, PreviewQuality.Original.longEdge))
        assertEquals(ExportDimensions(1920, 1080), previewDimensions(3840, 2160, PreviewQuality.Medium.longEdge))
        assertEquals(ExportDimensions(540, 960), previewDimensions(2160, 3840, PreviewQuality.Low.longEdge))
        assertEquals(ExportDimensions(640, 360), previewDimensions(640, 360, PreviewQuality.Low.longEdge))
    }

    @Test
    fun previewSkipsReconfigurationForSmallCanvasUnlessThereIsAnOversizedVisibleSource() {
        val hd = VideoAsset("hd", "HD", 5_000, 40, 1920, 1080, false)
        val fourK = hd.copy(id = "4k", width = 3840, height = 2160)
        val overlay = TimelineTrackLayer("overlay", TimelineMedia.Overlay,
            items = listOf(PlacedClip(fourK.fullClip("large"), 0)))
        val footage = VideoTimeline(listOf(hd.fullClip("main")))
        val assets = mapOf(hd.id to hd, fourK.id to fourK)

        assertEquals(PreviewQuality.Medium, PreviewQuality.restore(null))
        assertEquals(PreviewQuality.Low, PreviewQuality.restore("Low"))
        assertNull(PreviewQuality.Medium.playbackLimit(hd, footage, assets))
        assertEquals(960, PreviewQuality.Low.playbackLimit(hd, footage, assets))
        assertEquals(1920, PreviewQuality.Medium.playbackLimit(hd, footage.copy(layers = listOf(overlay)), assets))
        val hidden = overlay.copy(settings = overlay.settings.copy(hidden = true))
        assertNull(PreviewQuality.Medium.playbackLimit(hd, footage.copy(layers = listOf(hidden)), assets))
    }
}
