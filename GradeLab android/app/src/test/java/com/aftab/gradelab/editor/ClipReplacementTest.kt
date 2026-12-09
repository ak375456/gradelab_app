package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipReplacementTest {
    private val source = VideoAsset("replacement", "Replacement", 5_000, 40, 1920, 1080, true)
    private val original = VideoClip("clip", "old", 400, 2_400,
        animation = GradeAnimation().put(Adjustment.Saturation, 1_400, 30f),
        stabilization = null)
    private val follow = VideoClip("next", "old", 2_500, 3_500)
    private val graphic = VideoClip("graphic", "title", 0, 1_000)
    private val sound = VideoClip("sound", "music", 0, 1_000, audioOnly = true)
    private val layers = listOf(
        TimelineTrackLayer("graphics", TimelineMedia.Text, items = listOf(PlacedClip(graphic, 2_150))),
        TimelineTrackLayer("music", TimelineMedia.Audio, items = listOf(PlacedClip(sound, 2_050))),
    )
    private val before = VideoTimeline(listOf(original, follow), layers = layers,
        markers = listOf(TimelineMarker("marker", 2_200)))

    @Test
    fun keepsTheSlotAndRemapsKeyframesToTheChosenStart() {
        val plan = before.replace(source, ReplacementTiming.KeepDuration, 1_280, useAudio = false)
        assertEquals(1_280L, plan.clip.startMs)
        assertEquals(3_280L, plan.clip.endMs)
        assertEquals(2_000L, plan.clip.durationMs)
        assertEquals(2_280L, plan.clip.animation.frames(Adjustment.Saturation).single().sourceMs)
        assertEquals(2_000L, plan.timeline.startOf(follow.id))
        assertEquals(before.layers, plan.timeline.layers)
        assertEquals(before.markers, plan.timeline.markers)
        assertTrue(plan.clip.audioSeparated)
        assertFalse(plan.holdsLastFrame)
    }

    @Test
    fun fillsAShortSourceWithItsLastFrameWithoutMovingTheNextClip() {
        val short = source.copy(durationMs = 240)
        val plan = before.replace(short, ReplacementTiming.KeepDuration, 40, useAudio = true, finalFrame = 200)
        val freeze = plan.clip.visibleFreezes().single()
        assertTrue(plan.holdsLastFrame)
        assertTrue(freeze.replacementHold)
        assertEquals(200L, freeze.sourceMs)
        assertEquals(1_840L, freeze.durationMs)
        assertEquals(2_000L, plan.clip.durationMs)
        assertEquals(2_000L, plan.timeline.startOf(follow.id))
    }

    @Test
    fun fullClipRipplesVisualLayersAndMarkersAndKeepsStandaloneAudio() {
        val plan = before.replace(source, ReplacementTiming.UseFullClip, 1_240, useAudio = true)
        assertEquals(0L, plan.clip.startMs)
        assertEquals(3_000L, plan.durationChange)
        assertEquals(5_000L, plan.timeline.startOf(follow.id))
        assertEquals(5_150L, plan.timeline.findClip(graphic.id)?.item?.timeMs)
        assertEquals(5_200L, plan.timeline.markers.single().timeMs)
        assertEquals(2_050L, plan.timeline.findClip(sound.id)?.item?.timeMs)
        assertEquals(2_500L, plan.clip.animation.frames(Adjustment.Saturation).single().sourceMs)
    }

    @Test
    fun blocksLockedRippleAndConflictsWithAnEarlierOverlay() {
        val locked = before.copy(layers = listOf(layers[0].copy(settings = TrackSettings(locked = true)), layers[1]))
        assertEquals(ReplacementEdit.Locked,
            locked.prepareReplacement(original.id, source, ReplacementTiming.UseFullClip, 0L, true))
        assertTrue(locked.prepareReplacement(original.id, source, ReplacementTiming.KeepDuration, 0L, true) is ReplacementEdit.Ready)

        val early = PlacedClip(graphic.copy(id = "early", endMs = 1_000), 1_000)
        val crossing = before.copy(layers = listOf(layers[0].copy(items = listOf(early, PlacedClip(graphic, 2_150))), layers[1]))
        assertEquals(ReplacementEdit.Overlap, crossing.prepareReplacement(original.id, source.copy(durationMs = 800),
            ReplacementTiming.UseFullClip, 0L, true))
    }

    private fun VideoTimeline.replace(
        asset: VideoAsset, mode: ReplacementTiming, offset: Long, useAudio: Boolean, finalFrame: Long? = null,
    ) = (prepareReplacement(original.id, asset, mode, offset, useAudio, finalFrame) as ReplacementEdit.Ready).plan
}
