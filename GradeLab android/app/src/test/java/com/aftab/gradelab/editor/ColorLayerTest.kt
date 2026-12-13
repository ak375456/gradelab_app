package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class ColorLayerTest {
    @Test fun batchIsUndoableAndSkipsLockedAndHiddenShots() {
        val first = VideoClip("a", "asset", 0, 3000)
        val second = first.copy(id = "b")
        val locked = first.copy(id = "c", locked = true)
        val overlay = first.copy(id = "d")
        val original = VideoTimeline(listOf(first, second, locked), layers = listOf(
            TimelineTrackLayer("row", TimelineMedia.Overlay, TrackSettings(hidden = true), listOf(PlacedClip(overlay, 0)))))
        val history = EditHistory(original)
        var layer = AdjustmentLayer("Shared", linked = true)
        for (n in 1..10) {
            layer = layer.copy(temperature = n.toFloat())
            history.adjust(original.withLayerEdits(listOf("a", "b", "c", "d").associateWith { listOf(layer) }))
        }
        history.commit()
        assertEquals(listOf(layer), history.current.clips[0].grade.adjustmentLayers)
        assertEquals(listOf(layer), history.current.clips[1].grade.adjustmentLayers)
        assertEquals(locked, history.current.clips[2])
        assertEquals(original.layers, history.current.layers)
        history.undo()
        assertEquals(original, history.current)
        assertFalse(history.canUndo)
    }

    @Test fun matchingReplacesOnlySceneLayers() {
        val manual = AdjustmentLayer("Manual", contrast = 15f)
        val darker = requireNotNull(shotProfile(listOf(IntArray(200) { 0xff555555.toInt() })))
        val lighter = requireNotNull(shotProfile(listOf(IntArray(200) { 0xff888888.toInt() })))
        val match = AdjustmentLayer.correction("Scene", solveShotMatch(darker, lighter, MatchMode.Shot), .75f)
        assertTrue(match.exposure > 0)
        val grade = GradeSettings(adjustmentLayers = listOf(manual, match))
        assertEquals(listOf(manual), grade.withoutSceneMatch().adjustmentLayers)
        assertEquals(.75f, match.opacity)
        assertNotEquals(manual.id, manual.detached().id)
    }

    @Test fun stockMixAndCubeResolveIndependentlyOfBaseSettings() {
        val base = GradeSettings(finishing = mapOf(FinishControl.Fade to 10f)).withAdjustment(Adjustment.Saturation, 22f)
        for (stock in FilmStock.entries) {
            val film = FilmPrint(stock)
            val grade = base.copy(filmPrint = film)
            val result = grade.resolvingFilm()
            assertEquals(result, result.resolvingFilm())
            assertEquals(10f + film.fade, result.finishing[FinishControl.Fade])
            assertEquals(base, grade.copy(filmPrint = film.copy(mix = 0f)).resolvingFilm())
            assertTrue(grade.usesSpatialFilm())
            assertNotNull(proGradeRequirement(grade))
            assertNull(proGradeRequirement(grade.cubeGrade(false)))
            assertEquals(mapOf(FinishControl.Fade to 10f + film.fade), grade.cubeGrade(false).finishing)
            if (stock == FilmStock.Mono) assertEquals(-100f, result[Adjustment.Saturation])
        }
    }
}
