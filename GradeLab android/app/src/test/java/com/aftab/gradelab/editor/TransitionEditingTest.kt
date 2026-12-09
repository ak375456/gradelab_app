package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitionEditingTest {
    private val asset = VideoAsset("source", "Footage", 2_000, 40, 1920, 1080, true)

    @Test
    fun previewUsesTheLiveClipOnEachSideOfTheCutAndKeepsTheOriginalTrack() {
        val assets = mapOf(asset.id to asset)
        val timeline = VideoTimeline(listOf(asset.fullClip("whole")))
            .splitForTransition("whole", 800, "right", asset.frameMs)
            .withTransition(ClipTransition("whole", "right", TransitionStyle.SlideLeft, 480))
        val span = timeline.transitionSpans(timeline.trackRows().single()).single()

        assertNull(span.previewSource("whole", span.startMs * 1_000 - 1))
        assertEquals(false, span.previewSource("whole", span.startMs * 1_000))
        assertEquals(false, span.previewSource("whole", span.cut.timeMs * 1_000 - 1))
        assertNull(span.previewSource("right", span.cut.timeMs * 1_000 - 1))
        assertNull(span.previewSource("whole", span.cut.timeMs * 1_000))
        assertEquals(true, span.previewSource("right", span.cut.timeMs * 1_000))
        assertNull(span.previewSource("right", span.endMs * 1_000))
        assertEquals(TransitionEdge(asset.id, 800), span.cut.previewEdge(forIncoming = false, assets))
        assertEquals(TransitionEdge(asset.id, 760), span.cut.previewEdge(forIncoming = true, assets))
        assertFalse(timeline.videoColor(assets, useTransitionStills = true).composite)
        assertTrue(timeline.videoColor(assets).composite)
    }

    @Test
    fun transitionKeepsAdjacentSamplesTogetherOnlyAcrossAContinuousSource() {
        val other = asset.copy(id = "other")
        val assets = mapOf(asset.id to asset, other.id to other)
        val transition = ClipTransition("left", "right", TransitionStyle.SlideLeft, 480)
        val joined = VideoTimeline(listOf(asset.fullClip("left")))
            .split(800, "right", asset.frameMs).withTransition(transition)
        fun runs(timeline: VideoTimeline): List<List<String>> {
            val row = timeline.trackRows().single()
            return transitionAudioRuns(row, timeline.transitionSpans(row), assets)
                .map { run -> run.map { it.clip.id } }
        }

        assertEquals(listOf(listOf("left", "right")), runs(joined))
        assertEquals(listOf(listOf("left"), listOf("right")), runs(joined.copy(transitions = emptyList())))
        assertEquals(listOf(listOf("left"), listOf("right")), runs(joined.update("right") { it.copy(startMs = 1_000) }))
        assertEquals(listOf(listOf("left"), listOf("right")), runs(joined.update("right") { it.copy(assetId = other.id) }))
        assertEquals(listOf(listOf("left"), listOf("right")), runs(joined.update("right") { it.copy(audioSeparated = true) }))
    }

    @Test
    fun transitionLimitKeepsAdjacentSpansApartOnWholeFrames() {
        val clips = listOf(
            asset.fullClip("first"),
            VideoClip("second", asset.id, 0, 400),
            asset.fullClip("third"),
        )
        val timeline = VideoTimeline(clips)
            .withTransition(ClipTransition("first", "second", TransitionStyle.CrossDissolve, 480))
        val next = requireNotNull(timeline.transitionCut("second"))
        val limits = requireNotNull(timeline.transitionDurationLimits(next, 40))
        assertEquals(160L..320L, limits)
        val duration = snapTransitionDuration(500, limits, 40)
        val edited = timeline.withTransition(ClipTransition("second", "third", TransitionStyle.WipeLeft, duration))
        val spans = edited.transitionSpans(edited.trackRows().single())
        assertEquals(spans[0].endMs, spans[1].startMs)
        assertEquals(.5f, requireNotNull(spans[1].progress(next.timeMs * 1_000)), .0001f)
        assertNull(spans[1].progress(spans[1].endMs * 1_000))
        assertEquals(timeline.durationMs, edited.durationMs)
    }

    @Test
    fun splittingOverlayPreservesAudioAndAllowsTransitionOnlyAtACut() {
        val clip = asset.fullClip("overlay").copy(audio = ClipAudio(volume = 60, fadeInMs = 120, fadeOutMs = 200))
        val row = TimelineTrackLayer("overlay-track", TimelineMedia.Overlay, items = listOf(PlacedClip(clip, 400)))
        val timeline = VideoTimeline(listOf(asset.fullClip("main")), layers = listOf(row))
        val split = timeline.splitForTransition(clip.id, 1_081, "right", 40)
        val cut = requireNotNull(split.transitionCut(clip.id, "right"))
        val edited = split.withTransition(ClipTransition(clip.id, "right", TransitionStyle.FilmBurn, 480))
        assertEquals(1_080L, cut.timeMs)
        assertEquals(timeline.durationMs, edited.durationMs)
        assertEquals(clip.audio.copy(fadeOutMs = 0), cut.outgoing.clip.audio)
        assertEquals(clip.audio.copy(fadeInMs = 0), cut.incoming.clip.audio)
        assertEquals(clip.durationMs, cut.outgoing.clip.durationMs + cut.incoming.clip.durationMs)
        assertEquals(cut, edited.transitionAt(1_080, 40, row.id))
        val moved = edited.copy(layers = listOf(row.copy(items = listOf(cut.outgoing, cut.incoming.copy(timeMs = 1_120)))))
        assertTrue(moved.reconcileTransitions().transitions.isEmpty())
    }

    @Test
    fun sourceHandlesFillTheOverlapWithoutRetimingTheRestOfTheClip() {
        val trimmed = PlacedClip(VideoClip("trimmed", asset.id, 320, 1_560), 480)
        val source = transitionVideoSource(trimmed, asset, leadMs = 240, tailMs = 320)
        assertEquals(240L, source.startMs)
        assertEquals(2_040L, source.endMs)
        assertEquals(80L, source.sourceStartMs)
        assertEquals(1_880L, source.sourceEndMs)
        assertNull(source.lead)
        assertNull(source.tail)

        val full = PlacedClip(asset.fullClip("full"), 480)
        val edge = transitionVideoSource(full, asset, leadMs = 240, tailMs = 360)
        assertEquals(0L, edge.sourceStartMs)
        assertEquals(2_000L, edge.sourceEndMs)
        assertEquals(2_600L, edge.endMs - edge.startMs)
        val lead = requireNotNull(edge.lead)
        val tail = requireNotNull(edge.tail)
        assertEquals(280_000.0, (lead.endUs - lead.startUs).toDouble() / lead.speed, .1)
        assertEquals(400_000.0, (tail.endUs - tail.startUs).toDouble() / tail.speed, .1)
    }

    @Test
    fun visualLanesReuseADecoderAndOldDipsStillUseTheLegacyPath() {
        val timeline = VideoTimeline(listOf(asset.fullClip("a"), asset.fullClip("b"), asset.fullClip("c")))
            .withTransition(ClipTransition("a", "b", TransitionStyle.Black, 480, centered = true))
            .withTransition(ClipTransition("b", "c", TransitionStyle.White, 480))
        val row = timeline.trackRows().single()
        val lanes = transitionVideoLanes(row, timeline.transitionSpans(row), mapOf(asset.id to asset))
        assertEquals(listOf(listOf("a", "c"), listOf("b")), lanes.map { lane -> lane.map { it.item.clip.id } })
        assertEquals(2_240L, lanes[0].first().endMs)
        assertEquals(1_760L, lanes[1].first().startMs)
        assertEquals(4_000L, lanes[1].first().endMs)
        assertFalse(lanes[1].first().contains(4_000))
        assertNull(timeline.finishAt(0).outgoing)
        assertEquals(TransitionStyle.White, timeline.finishAt(1).outgoing?.style)
    }
}
