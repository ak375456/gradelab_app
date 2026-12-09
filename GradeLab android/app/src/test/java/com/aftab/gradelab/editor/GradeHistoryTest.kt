package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GradeHistoryTest {
    @Test
    fun oneDragCreatesOneUndoEntryAcrossAnExistingLook() {
        val saved = GradeSettings(look = Look.SoftFilm, intensity = 65)
        val history = EditHistory(saved)
        history.adjust(history.current.withAdjustment(Adjustment.Exposure, 0.25f))
        history.adjust(history.current.withAdjustment(Adjustment.Exposure, 1.5f))
        assertFalse(history.canUndo)

        assertTrue(history.commit())
        assertTrue(history.undo())
        assertEquals(saved, history.current)
        assertFalse(history.canUndo)
        assertTrue(history.redo())
        assertEquals(1.5f, history.current[Adjustment.Exposure], 0f)
        assertEquals(Look.SoftFilm, history.current.look)
    }

    @Test
    fun noChangePreservesRedoButNewEditClearsIt() {
        val history = EditHistory(GradeSettings())
        history.adjust(history.current.withAdjustment(Adjustment.Exposure, 1f))
        history.commit()
        history.undo()
        assertFalse(history.commit())
        assertTrue(history.canRedo)

        history.adjust(history.current.withAdjustment(Adjustment.Contrast, -105f))
        history.commit()
        assertEquals(-100f, history.current[Adjustment.Contrast], 0f)
        assertFalse(history.canRedo)
    }

    @Test
    fun resettingAnAdjustmentRemovesItsStoredValue() {
        val grade = GradeSettings()
            .withAdjustment(Adjustment.Temperature, 17.6f)
        assertEquals(18f, grade[Adjustment.Temperature], 0f)
        assertEquals(GradeSettings(), grade.withAdjustment(Adjustment.Temperature, 0f))
    }
}
