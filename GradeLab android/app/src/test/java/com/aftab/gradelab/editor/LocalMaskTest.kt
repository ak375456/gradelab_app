package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMaskTest {
    @Test
    fun aspectFittedClipUsesTheInsideOfTheLetterboxedCanvas() {
        val layout = MaskPreviewLayout(
            canvasAspect = 16f / 9f,
            surface = MaskRect(12f, 38f, 640f, 360f),
            placement = ClipFraming.Default.placement(9f / 16f, 16f / 9f),
        )
        val picture = layout.project(664f, 436f)
        assertEquals(202.5f, picture.visible.width, 0.001f)
        assertEquals(360f, picture.visible.height, 0.001f)
        assertEquals(MaskUv(332f, 218f), picture.toScreen(MaskUv(0.5f, 0.5f)))
        val corner = picture.toScreen(MaskUv(1f, 1f))
        assertEquals(MaskUv(1f, 1f), picture.toSource(corner))
    }

    @Test
    fun resizeAndRotateUseNormalizedSourceCoordinates() {
        val mask = LocalMask(rotation = 90f)
        val start = MaskUv(0.2f, 0.1f)
        val end = MaskUv(0.3f, 0.15f)
        val resized = mask.resized(mask.sourceAt(start), mask.sourceAt(end))
        assertEquals(mask.width + 0.2f, resized.width, 0.00001f)
        assertEquals(mask.height + 0.1f, resized.height, 0.00001f)
        val turned = LocalMask().turned(MaskUv(0.5f, 0.25f), MaskUv(0.75f, 0.5f))
        assertEquals(90f, turned.rotation, 0.00001f)
    }

    @Test
    fun translationClampsAtTheImageBoundary() {
        val moved = LocalMask().moved(MaskUv(0.5f, 0.5f), MaskUv(1.8f, -0.4f))
        assertEquals(MaskUv(1f, 0f), moved.center)
    }

    @Test
    fun tileOriginsRetainFullStillCoordinates() {
        val left = MaskFrame.tile(0, 1024, 1024, 576, 1600, 1600)
        val right = MaskFrame.tile(1024, 1024, 576, 576, 1600, 1600)
        assertEquals(left.x + left.width, right.x, 0.00001f)
        assertEquals(0.64f, right.y, 0.00001f)
        assertEquals(1f, right.x + right.width, 0.00001f)
        assertEquals(1f, right.y + right.height, 0.00001f)
    }

    @Test
    fun aCancelledMaskDragDoesNotCreateUndoAndCompletedDragCreatesOneEntry() {
        val initial = GradeSettings(localMask = LocalMask())
        val history = EditHistory(initial)
        val original = requireNotNull(initial.localMask)
        history.adjust(initial.copy(localMask = original.copy(width = 0.7f)))
        history.discardDraft()
        assertEquals(initial, history.current)
        assertFalse(history.commit())

        history.adjust(initial.copy(localMask = original.copy(width = 0.8f)))
        history.adjust(initial.copy(localMask = original.copy(width = 0.9f)))
        assertTrue(history.commit())
        assertTrue(history.undo())
        assertEquals(initial, history.current)
        assertFalse(history.canUndo)
    }

    @Test
    fun aLocalAdjustmentLeavesTheGlobalGradeIntact() {
        val global = GradeSettings().withAdjustment(Adjustment.Exposure, 1.25f)
        val edit = global.copy(localMask = LocalMask().adjust(Adjustment.Exposure, -3f))
        assertEquals(1.25f, edit[Adjustment.Exposure], 0f)
        assertEquals(-2f, edit.localMask?.adjustments?.get(Adjustment.Exposure))
        assertTrue(edit.localMask?.adjust(Adjustment.Exposure, 0f)?.adjustments?.isEmpty() == true)
    }
}
