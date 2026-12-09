package com.aftab.gradelab.editor

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CutoutPaintingTest {
    @Test
    fun brushCorrectionsAreLocalToTheirFrameAndLastStrokeWins() {
        val edge = 32
        val pixels = ByteBuffer.allocate(edge * edge * 4)
        val left = MaskUv(.25f, .5f)
        val right = MaskUv(.75f, .5f)
        val add = CutoutStroke(CutoutBrush.Add, listOf(left, right), .1f, 1f, 480, 520)
        val remove = add.copy(brush = CutoutBrush.Remove, points = listOf(right))
        assertTrue(add.appliesAt(480))
        assertFalse(add.appliesAt(520))
        rasterizeCutoutStrokes(listOf(add, remove), pixels, edge)
        fun channels(x: Int, y: Int): Pair<Int, Int> {
            val index = (y * edge + x) * 4
            return (pixels[index].toInt() and 255) to (pixels[index + 1].toInt() and 255)
        }
        assertEquals(0 to 255, channels(16, 16))
        assertEquals(0 to 0, channels(24, 16))
        assertEquals(255 to 0, channels(0, 1))
    }

    @Test
    fun aRedrawnLassoPreservesEarlierMotionAndLaterCorrections() {
        val original = LocalMask(center = MaskUv(.2f, .5f))
        val later = LocalMask(center = MaskUv(.8f, .5f))
        val correction = LocalMask(center = MaskUv(.5f, .5f))
        val before = BackgroundRemoval(CutoutMode.Lasso, lasso = original, trackingLostMs = 500)
        val edited = before.correctOutline(800, later).copy(trackingLostMs = 500).correctOutline(500, correction)
        assertEquals(original, edited.outlineAt(499))
        assertEquals(correction, edited.outlineAt(500))
        assertEquals(later, edited.outlineAt(800))
        assertEquals(null, edited.trackingLostMs)
    }

    @Test
    fun aCorrectionInReversePreservesFramesAlreadyPlayed() {
        val previous = LocalMask(center = MaskUv(.7f, .5f))
        val edited = LocalMask(center = MaskUv(.4f, .5f))
        val cutout = BackgroundRemoval(CutoutMode.Lasso, lasso = previous).correctOutline(500, edited, reversed = true)
        assertEquals(previous, cutout.outlineAt(501))
        assertEquals(edited, cutout.outlineAt(500))
        assertEquals(edited, cutout.outlineAt(499))
    }
}
