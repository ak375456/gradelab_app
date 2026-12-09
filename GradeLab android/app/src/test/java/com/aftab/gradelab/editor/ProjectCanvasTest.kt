package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectCanvasTest {
    private val source = VideoAsset("source", "Original", 4_000, 17, 3840, 2160, true,
        nominalFrameRate = 60000.0 / 1001)
    private val timeline = VideoTimeline(listOf(source.fullClip("clip")))

    @Test
    fun canvasOverridesGeometryAndRateWithoutChangingSourceMetadata() {
        val custom = ProjectCanvas(ExportDimensions(1080, 1920), ExportFrameRate.Fps24)
        val legacy = SavedProject(source.id, source.name, assets = mapOf(source.id to source), timeline = timeline)
        val project = legacy.copy(canvas = custom)
        val result = project.canvasFor(timeline)

        assertEquals(source, legacy.canvasFor(timeline))
        assertEquals(source, project.sourceCanvas(timeline))
        assertEquals(1080, result.width)
        assertEquals(1920, result.height)
        assertEquals(24.0, result.exportFps, 0.0)
        assertEquals(42L, result.frameMs)
        assertEquals(timeline.durationMs, project.timeline?.durationMs)
        assertEquals(source.exportFps, custom.copy(frameRate = ExportFrameRate.Canvas).resolve(source).exportFps, 0.0)
    }

    @Test
    fun customSizeUsesTheIosDimensionBounds() {
        assertEquals(ExportDimensions(64, 4096), canvasDimensions(64, 4096))
        assertEquals(ExportDimensions(1080, 1350), canvasDimensions(1080, 1350))
        assertNull(canvasDimensions(63, 1080))
        assertNull(canvasDimensions(1081, 1920))
        assertNull(canvasDimensions(4098, 1080))
    }

    @Test
    fun exportPreferenceDoesNotRebuildPreviewAndColorNeedsAClockOnlyForGaps() {
        val canvas = ProjectCanvas(background = -1)
        assertTrue(canvas.matchesPreview(canvas.copy(exportFollowsCanvas = false)))
        assertFalse(canvas.matchesPreview(canvas.copy(background = CanvasBlack)))
        assertFalse(canvas.needsBackgroundClock(timeline))
        val hidden = timeline.copy(mainTrack = timeline.mainTrack.copy(hidden = true))
        assertTrue(canvas.needsBackgroundClock(hidden))
        assertFalse(ProjectCanvas().needsBackgroundClock(hidden))
    }
}
