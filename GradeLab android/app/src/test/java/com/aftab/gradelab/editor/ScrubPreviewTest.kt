package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class ScrubPreviewTest {
    private val tasks = mutableMapOf<Runnable, Long>()
    private val seeks = mutableListOf<Long>()
    private val preview = ScrubPreview(
        durationMs = 2_000, fps = 25.0,
        schedule = { task, delay -> check(tasks.put(task, delay) == null) },
        cancel = { tasks.remove(it) },
        seek = { seeks.add(it) },
    )

    private fun runNext(delayed: Boolean = false) {
        val (task, delay) = tasks.entries.single()
        assertEquals(delayed, delay > 0)
        tasks.remove(task)
        task.run()
    }

    @Test
    fun firstSeekIsImmediateAndOnlyLatestDirectionChangeSurvivesWhileDecoding() {
        preview.request(120)
        preview.request(400)
        runNext()
        for (time in 401L..1_900L) preview.request(time)
        preview.request(100)
        assertEquals(listOf(400L), seeks)
        preview.frameRendered()
        preview.frameRendered()
        runNext()
        assertEquals(listOf(400L, 100L), seeks)
        preview.frameRendered()
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun tinyMovementsAndReturningToTheOutstandingFrameDoNotFlushIt() {
        preview.request(400)
        runNext()
        preview.request(1_100)
        preview.request(439)
        preview.frameRendered()
        runNext()
        assertTrue(tasks.isEmpty())
        preview.request(440)
        runNext()
        assertEquals(listOf(400L, 440L), seeks)
    }

    @Test
    fun missingFrameDoesNotBlockFurtherSeeksOrRepeatTheLastOne() {
        preview.request(2_000)
        runNext()
        preview.request(-1)
        runNext(delayed = true)
        runNext()
        runNext(delayed = true)
        assertEquals(listOf(1_999L, 0L), seeks)
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun scrubbingReleasesFromCutsWithinOneFrameEvenWhenZoomedOut() {
        val points = listOf(0L, 500L, 1_000L)
        assertEquals(SnapResult(41), snapScrub(41, points, 450, 40))
        assertEquals(SnapResult(500, 500), snapScrub(470, points, 450, 40))
        assertEquals(SnapResult(470), snapScrub(470, points, 0, 40))
        assertEquals(SnapResult(540), snapScrub(540, points, 20, 40))
        assertEquals(SnapResult(900), snapScrub(900, points, 450, 250))
    }

    @Test
    fun sourceFramesCannotBypassVisualEditsOrHdr() {
        val asset = VideoAsset("asset", "Video", 14_000, 33, 790, 576, true)
        val clip = asset.fullClip("clip")
        val timeline = VideoTimeline(listOf(clip))
        val state = EditorState(timeline = timeline, assets = mapOf(asset.id to asset), videoCanvas = asset)
        assertEquals(asset, state.scrubSource())
        assertNull(state.copy(viewport = PreviewViewport(2f)).scrubSource())
        assertNull(state.copy(videoCanvas = asset.copy(height = 1080)).scrubSource())
        assertNull(state.copy(assets = mapOf(asset.id to asset.copy(videoColor = VideoColor.entries.first { it.isHdr }))).scrubSource())
        assertNull(state.copy(timeline = timeline.copy(mainTrack = TrackSettings(hidden = true))).scrubSource())
        for (edited in listOf(clip.copy(framing = ClipFraming(mirrored = true)), clip.copy(reversed = true),
            clip.copy(grade = GradeSettings(intensity = 90)), clip.copy(speed = 150))) {
            assertNull(state.copy(timeline = VideoTimeline(listOf(edited))).scrubSource())
        }
    }

    @Test
    fun releaseCancelsBothPostedAndInFlightWork() {
        preview.request(600)
        preview.stop()
        assertTrue(tasks.isEmpty())
        preview.request(720)
        runNext()
        preview.request(900)
        preview.stop()
        preview.frameRendered()
        assertEquals(listOf(720L), seeks)
        assertTrue(tasks.isEmpty())
    }
}
