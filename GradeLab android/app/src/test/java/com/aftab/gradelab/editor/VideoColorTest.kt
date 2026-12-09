package com.aftab.gradelab.editor

import android.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoColorTest {
    private val hlg = asset("hlg", VideoColor.Hlg)
    private val pq = asset("pq", VideoColor.Hdr10)
    private val sdr = asset("sdr", VideoColor.Sdr)
    private val assets = listOf(hlg, pq, sdr).associateBy(VideoAsset::id)

    @Test
    fun identifiesHdrFromBothPrimariesAndTransfer() {
        assertEquals(VideoColor.Hlg, videoColor(MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_STANDARD_BT2020))
        assertEquals(VideoColor.Hdr10, videoColor(MediaFormat.COLOR_TRANSFER_ST2084, MediaFormat.COLOR_STANDARD_BT2020))
        assertEquals(VideoColor.Sdr, videoColor(0, 0))
        assertNull(videoColor(MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_STANDARD_BT709))
        assertNull(videoColor(0, MediaFormat.COLOR_STANDARD_BT2020))
    }

    @Test
    fun sameTransferMainTrackRemainsHdr() {
        val timeline = VideoTimeline(listOf(hlg.fullClip("first"), hlg.fullClip("second")))
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, false), timeline.videoColor(assets))
        assertEquals(TimelineVideoColor(true, VideoColor.Hdr10, false),
            VideoTimeline(listOf(pq.fullClip("pq"))).videoColor(assets))
    }

    @Test
    fun mixedTimelinesKeepTheFirstHdrTransferOnTheMainTrack() {
        for ((first, second) in listOf(hlg to sdr, sdr to hlg, hlg to pq, pq to hlg)) {
            val timeline = VideoTimeline(listOf(first.fullClip("first"), second.fullClip("second")))
            val hdr = if (first.videoColor.isHdr) first.videoColor else second.videoColor
            assertEquals(TimelineVideoColor(true, hdr, true), timeline.videoColor(assets))
        }
    }

    @Test
    fun centeredHdrTransitionsUseLiveVideoInPreviewAndExport() {
        val timeline = VideoTimeline(listOf(hlg.fullClip("first"), hlg.fullClip("second")))
            .withTransition(ClipTransition("first", "second", TransitionStyle.CrossDissolve, 480, centered = true))
        val expected = TimelineVideoColor(true, VideoColor.Hlg, true)
        assertEquals(expected, timeline.videoColor(assets))
        assertEquals(expected, timeline.videoColor(assets, useTransitionStills = true))
    }

    @Test
    fun visibleLayersAndAudioTailsUseHdrCompositingAndHiddenLayersUseDirectHdr() {
        val overlay = TimelineTrackLayer("overlay", TimelineMedia.Overlay,
            items = listOf(PlacedClip(sdr.fullClip("over"), 0)))
        val main = listOf(hlg.fullClip("main"))
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, true),
            VideoTimeline(main, layers = listOf(overlay)).videoColor(assets))
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, false),
            VideoTimeline(main, layers = listOf(overlay.copy(settings = TrackSettings(hidden = true)))).videoColor(assets))
        val audio = TimelineTrackLayer("audio", TimelineMedia.Audio,
            items = listOf(PlacedClip(sdr.fullClip("audio").copy(audioOnly = true), 100)))
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, true),
            VideoTimeline(main, layers = listOf(audio)).videoColor(assets))
    }

    private fun asset(id: String, color: VideoColor) =
        VideoAsset(id, id, 2_000, 33, 1280, 720, true, videoColor = color)
}
