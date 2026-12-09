package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTimelineTest {
    private val asset = VideoAsset("source", "Video", 5_000, 33, 1920, 1080, true)
    private val grade = GradeSettings(look = Look.SoftFilm, intensity = 45)
    private val first = VideoClip("first", asset.id, 400, 2400, grade, ClipAudio(volume = 70))
    private val second = VideoClip("second", asset.id, 3000, 5000)
    private val timeline = VideoTimeline(listOf(first, second))

    @Test
    fun splitUsesClipSourceOffsetAndPreservesGradeAndVolume() {
        val edited = timeline.split(720, "cut", asset.frameMs)

        assertEquals(listOf("first", "cut", "second"), edited.clips.map { it.id })
        assertEquals(1120L, edited.clips[0].endMs)
        assertEquals(1120L, edited.clips[1].startMs)
        assertEquals(2400L, edited.clips[1].endMs)
        assertEquals(grade, edited.clips[1].grade)
        assertEquals(70, edited.clips[1].audio.volume)
        assertEquals(timeline.durationMs, edited.durationMs)
        assertEquals("cut", edited.at(720)?.clip?.id)
        assertEquals(0L, edited.at(720)?.localMs)
    }

    @Test
    fun splitAtSeamsAndSubframeEdgesIsIgnored() {
        for (time in listOf(0L, 32L, 1970L, 2000L, 4000L)) {
            assertEquals(timeline, timeline.split(time, "invalid", asset.frameMs))
        }
    }

    @Test
    fun trimKeepsAssetBoundsAndClosesTheGap() {
        val edited = timeline.trim(first.id, 500, 1900, asset)
        assertEquals(1400L, edited.startOf(second.id))
        assertEquals(3400L, edited.durationMs)
        assertEquals(500L, edited.positionAfterEdit(timeline, 600L))
        assertEquals(timeline, timeline.trim(first.id, 0, asset.durationMs + 1, asset))
        assertEquals(timeline, timeline.trim(first.id, 0, 20, asset))
    }

    @Test
    fun reorderingKeepsTheSameFrameSelectedAndLastClipCannotBeRemoved() {
        val moved = timeline.move(second.id, -1)
        assertEquals(listOf(second, first), moved.clips)
        assertEquals(250L, moved.positionAfterEdit(timeline, 2250))
        assertEquals(timeline, timeline.move(first.id, -1))
        val single = moved.remove(first.id)
        assertEquals(single, single.remove(second.id))
    }

    @Test
    fun undoAndRedoPreserveInterleavedTimelineAndGradeEdits() {
        val gradeOnly = timeline.update(second.id) { it.copy(grade = grade) }
        val cut = gradeOnly.split(900, "cut", asset.frameMs)
        val history = EditHistory(EditorEdit(timeline = timeline))

        history.adjust(EditorEdit(timeline = gradeOnly))
        history.commit()
        history.adjust(EditorEdit(timeline = cut))
        history.commit()

        assertTrue(timeline.matchesPlayback(gradeOnly))
        assertFalse(gradeOnly.matchesPlayback(cut))
        assertTrue(history.undo())
        assertEquals(gradeOnly, history.current.timeline)
        assertTrue(history.undo())
        assertEquals(timeline, history.current.timeline)
        assertTrue(history.redo())
        assertTrue(history.redo())
        assertEquals(cut, history.current.timeline)
    }
}
