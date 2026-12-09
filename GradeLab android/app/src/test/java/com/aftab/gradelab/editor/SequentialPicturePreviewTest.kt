package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SequentialPicturePreviewTest {
    private val asset = VideoAsset("movie", "Video", 2_500, 33, 720, 1280, true)
    private val left = asset.fullClip("left").copy(endMs = 1_266)
    private val right = asset.fullClip("right").copy(startMs = 1_266)
    private val overlay = TimelineTrackLayer("overlay", TimelineMedia.Overlay,
        items = listOf(PlacedClip(right, 1_266)))
    private val timeline = VideoTimeline(listOf(left), layers = listOf(overlay))
    private val assets = mapOf(asset.id to asset)

    @Test
    fun adjacentClipsKeepTheOriginalCutAndTrackAudioSettings() {
        val track = overlay.copy(settings = overlay.settings.copy(muted = true))
        val authored = timeline.copy(layers = listOf(track))
        val preview = requireNotNull(authored.sequentialPicturePreview(assets))
        assertEquals(listOf(left.id, right.id), preview.clips.map(VideoClip::id))
        assertEquals(1_266L, preview.startOf(right.id))
        assertEquals(2_500L, preview.durationMs)
        assertTrue(preview.clips.last().audioSeparated)
        assertEquals(track, authored.findClip(right.id)?.track)
        assertTrue(authored.findClip(right.id)?.item?.clip?.hasSourceAudio(asset) == true)
    }

    @Test
    fun overlapAndGapsStillUseTheCompositor() {
        for (time in listOf(1_200L, 1_300L)) {
            val shifted = overlay.copy(items = listOf(PlacedClip(right, time)))
            assertNull(timeline.copy(layers = listOf(shifted)).sequentialPicturePreview(assets))
        }
        val matte = overlay.copy(items = listOf(PlacedClip(right.copy(trackMatte = TrackMatte(left.id)), 1_266)))
        assertNull(timeline.copy(layers = listOf(matte)).sequentialPicturePreview(assets))
    }
}
