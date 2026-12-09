package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipSpeedTest {
    private val video = VideoAsset("video", "Footage", 4_000, 40, 1920, 1080, true)

    private fun VideoTimeline.changeClipSpeed(id: String, rate: Int) =
        changeClipTiming(id, requireNotNull(findClip(id)).item.clip.withConstantSpeed(rate))

    @Test
    fun inlineHoldAddsTimeAtTheSourceFrame() {
        val clip = video.fullClip("clip").copy(inlineFreezes = listOf(InlineFreeze(1000, 40, 740)))
        assertEquals(4700L, clip.durationMs)
        assertEquals(1000L, clip.timelineOffsetAt(1000L))
        assertEquals(1740L, clip.timelineOffsetAt(1040L))
        val timeline = VideoTimeline(listOf(clip, video.fullClip("next")))
        assertEquals(4700L, timeline.startOf("next"))
        assertFalse(timeline.matchesPlayback(VideoTimeline(listOf(clip.copy(inlineFreezes = emptyList()), video.fullClip("next")))))
    }

    @Test
    fun movingAnInlineHoldRequiresANewInterpolatedPictureButResizingDoesNot() {
        val hold = InlineFreeze(1000, 40, 740)
        val clip = video.fullClip("clip").copy(frameBlending = true, inlineFreezes = listOf(hold))
        val prepared = RetimedPicture("picture", 0, video.durationMs, 2, false,
            interpolation = FrameInterpolation.Blending, sourceHolds = listOf(1000L until 1040))
        assertTrue(prepared.usable(clip.copy(inlineFreezes = listOf(hold.copy(durationMs = 900))), 2))
        assertFalse(prepared.usable(clip.copy(inlineFreezes = listOf(hold.copy(sourceMs = 1400))), 2))
    }

    @Test
    fun speedChangesTheTimelineWhileKeepingSourceFramesAndKeyframes() {
        val clip = VideoClip("clip", video.id, 1_000, 3_000)
        val timeline = VideoTimeline(listOf(clip, video.fullClip("next")))
        val fast = timeline.changeClipSpeed("clip", 2_000)
        assertEquals(1_000L, fast.startOf("next"))
        assertEquals(1_800L, fast.at(400)?.sourceMs)
        assertEquals(400L, fast.positionAfterEdit(timeline, 800))
        assertEquals(1_800L, fast.at(400)?.clip?.sourceFrameAt(400, video.frameMs))
        assertEquals(1_000L..2_999L, fast.clips.first().let { it.startMs until it.endMs })
        assertFalse(timeline.matchesPlayback(fast))

        val split = fast.split(400, "right", video.frameMs)
        assertEquals(listOf(400L, 600L, 4_000L), split.clips.map { it.durationMs })
        assertEquals(1_800L, split.clips[1].startMs)
        assertEquals(2_000, split.clips[1].speed)
        assertEquals(timeline, fast.changeClipSpeed("clip", NormalClipSpeed))
    }

    @Test
    fun overlaysKeepTheirPlacementAndLocksCanRejectARetime() {
        val clip = VideoClip("overlay", video.id, 1_000, 2_000)
        val main = video.fullClip("main")
        val later = video.fullClip("later")
        val row = TimelineTrackLayer("layer", TimelineMedia.Overlay,
            items = listOf(PlacedClip(clip, 500), PlacedClip(later, 2_100)))
        val timeline = VideoTimeline(listOf(main, video.fullClip("locked").copy(locked = true)), layers = listOf(row))
        assertEquals(timeline, timeline.changeClipSpeed("main", 2_000))
        assertEquals(timeline, timeline.changeClipSpeed(clip.id, 500))
        val retimed = timeline.changeClipSpeed(clip.id, 2_000)
        assertEquals(500L, retimed.findClip(clip.id)?.item?.timeMs)
        assertEquals(2_100L, retimed.findClip(later.id)?.item?.timeMs)
        val trim = retimed.trimPlaced(clip.id, 1_200, 2_000, video)
        assertEquals(PlacedClip(clip.copy(startMs = 1_200, speed = 2_000), 600), trim.findClip(clip.id)?.item)
    }

    @Test
    fun freezeSplitsAtTheSourceFrameAndKeepsTheFollowingTransition() {
        val source = VideoClip("clip", video.id, 0, 4_000, speed = 2_000,
            audio = ClipAudio(fadeInMs = 500, fadeOutMs = 300))
        val timeline = VideoTimeline(listOf(source, video.fullClip("next")))
            .withTransition(ClipTransition("clip", "next", TransitionStyle.CrossDissolve, 480, centered = true))
        val freeze = VideoClip("hold", "image", 0, DefaultFreezeMs, freezeSourceMs = 1_600)
        val inserted = timeline.insertFreeze("clip", freeze, "right", video.frameMs)
        assertEquals(listOf("clip", "hold", "right", "next"), inserted.clips.map { it.id })
        assertEquals(800L, inserted.startOf("hold"))
        assertEquals(2_800L, inserted.startOf("right"))
        assertEquals(4_000L, inserted.startOf("next"))
        assertEquals(1_600L, inserted.clips[2].startMs)
        assertEquals(0, inserted.clips.first().audio.fadeOutMs)
        assertEquals(0, inserted.clips[2].audio.fadeInMs)
        assertEquals("next", inserted.transitionAfter("right")?.incomingId)
        assertNull(inserted.transitionAfter("clip"))
        assertEquals(3_500L, inserted.resizeFreeze("hold", 1_500).startOf("next"))
    }

    @Test
    fun freezeAtAnEdgeKeepsTheOriginalClipWhole() {
        val full = video.fullClip("clip")
        val timeline = VideoTimeline(listOf(full))
        val hold = VideoClip("hold", "image", 0, DefaultFreezeMs, freezeSourceMs = 0)
        assertEquals(listOf(hold, full), timeline.insertFreeze("clip", hold, "right", video.frameMs).clips)
        val atEnd = hold.copy(freezeSourceMs = video.durationMs - 1)
        assertEquals(listOf(full, atEnd), timeline.insertFreeze("clip", atEnd, "right", video.frameMs).clips)
        val locked = timeline.copy(mainTrack = TrackSettings(locked = true))
        assertEquals(locked, locked.insertFreeze("clip", hold, "right", video.frameMs))
    }

    @Test
    fun matchingRatesKeepAudioContinuousThroughATransition() {
        val timeline = VideoTimeline(listOf(video.fullClip("left").copy(speed = 2_000)))
            .split(1_000, "right", video.frameMs)
            .withTransition(ClipTransition("left", "right", TransitionStyle.CrossDissolve, 480, centered = true))

        fun runLengths(timeline: VideoTimeline): List<Int> {
            val row = timeline.trackRows().single()
            return transitionAudioRuns(row, timeline.transitionSpans(row), mapOf(video.id to video)).map { it.size }
        }

        assertEquals(listOf(2), runLengths(timeline))
        assertEquals(listOf(1, 1), runLengths(timeline.changeClipSpeed("right", 1_500)))
    }

    @Test
    fun aRetimedTransitionStillFitsBothHandlesInTimelineTime() {
        val fast = PlacedClip(VideoClip("clip", video.id, 0, 2_400, speed = 2_000), 500)
        val span = transitionVideoSource(fast, video, leadMs = 200, tailMs = 300)
        assertEquals(300L, span.startMs)
        assertEquals(2_000L, span.endMs)
        assertEquals(3_000L, span.sourceEndMs)
        val head = requireNotNull(span.lead)
        val leadMs = (head.endUs - head.startUs) / head.speed / 1_000f
        assertEquals(220f, leadMs, .01f)
        assertEquals(2f, span.middleRate, .0001f)
        assertTrue(span.contains(1_999))
    }
}
