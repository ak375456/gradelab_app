package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class TimelineLayersTest {
    private val video = VideoClip("picture", "v", 0, 2000)
    private val title = VideoClip("words", "t", 0, 2000, textLayer = TextLayer())
    private val sound = VideoClip("music", "a", 0, 2000)
    private val text = TimelineTrackLayer("title", TimelineMedia.Text, items = listOf(PlacedClip(title, 0)))
    private val audio = TimelineTrackLayer("audio", TimelineMedia.Audio, items = listOf(PlacedClip(sound, 0)))
    private val timeline = VideoTimeline(listOf(video), layers = listOf(audio, text))
    private fun VideoTimeline.ids() = trackRows().map { it.id }

    @Test fun orderChangesTheRenderPlanAndUndoRestoresTheOriginalStack() {
        assertEquals(listOf(text.id, MainTrackId, audio.id), timeline.ids())
        assertFalse(timeline.usesGraphicsCompositor())
        val moved = timeline.moveLayer(text.id, 1)
        assertEquals(listOf(MainTrackId, text.id, audio.id), moved.ids())
        assertTrue(moved.graphicsBelowPicture)
        assertTrue(moved.usesGraphicsCompositor())
        assertFalse(moved.matchesPlayback(timeline))
        assertTrue(moved.videoColor(mapOf("v" to VideoAsset("v", "Video", 2000, 33, 1920, 1080, true))).composite)
        val history = EditHistory(timeline)
        history.adjust(moved)
        assertTrue(history.commit())
        assertTrue(history.undo())
        assertEquals(timeline.ids(), history.current.ids())
        assertTrue(history.redo())
        assertEquals(moved.ids(), history.current.ids())
    }

    @Test fun lockedNeighborsAndBoundsCannotMove() {
        val locked = timeline.copy(mainTrack = TrackSettings(locked = true))
        for ((id, delta) in listOf(text.id to 1, audio.id to -1, MainTrackId to 1, MainTrackId to -1)) {
            assertSame(locked, locked.moveLayer(id, delta))
        }
        assertSame(timeline, timeline.moveLayer(text.id, -1))
        assertSame(timeline, timeline.moveLayer(audio.id, 1))
        assertSame(timeline, timeline.moveLayer("missing", 1))
        assertSame(timeline, timeline.moveLayer(text.id, 2))
    }

    @Test fun addingAndRemovingTracksKeepsSurvivorsInTheirChosenOrder() {
        val moved = timeline.moveLayer(audio.id, -1).moveLayer(audio.id, -1)
        val extra = text.copy(id = "new", items = listOf(PlacedClip(title.copy(id = "new-title"), 0)))
        val added = moved.copy(layers = moved.layers + extra)
        assertEquals(listOf("new", audio.id, text.id, MainTrackId), added.ids())
        val pruned = added.withoutClip(title.id).withoutEmptyTracks()
        assertEquals(listOf("new", audio.id, MainTrackId), pruned.ids())
        assertFalse(pruned.layerOrder.contains(text.id))
    }

    @Test fun hidingSilencesLinkedAudioWithoutForgettingManualMute() {
        val track = TrackSettings()
        assertTrue(track.audioEnabled)
        assertFalse(track.copy(hidden = true).audioEnabled)
        assertFalse(track.copy(muted = true, hidden = true).copy(hidden = false).audioEnabled)
        assertTrue(track.copy(locked = true).audioEnabled)
    }
}
