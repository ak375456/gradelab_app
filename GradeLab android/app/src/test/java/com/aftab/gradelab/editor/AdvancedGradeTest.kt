package com.aftab.gradelab.editor

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedGradeTest {
    @Test
    fun tintRailMatchesBradfordGreenGainAndSavedLayerDirection() {
        val rail = requireNotNull(GradeSpectra.forAdjustment(Adjustment.Tint))
        assertTrue(rail.first().green > rail.first().red)
        assertTrue(rail.last().red > rail.last().green && rail.last().blue > rail.last().green)

        for (value in listOf(-100f, -25f, 0f, 25f, 100f)) {
            val grade = GradeSettings().withAdjustment(Adjustment.Tint, value)
            val shaderTint = greenAxisTint(grade[Adjustment.Tint])
            assertEquals(-value, shaderTint, 0f)
            val layer = AdjustmentLayer("Tint", tint = shaderTint)
            assertEquals(value, layer.sliderTint, 0f)
        }
    }

    @Test
    fun curvesPreserveNeutralAndStayWithinEachSegment() {
        val curve = ToneCurve.fromPoints(
            listOf(ToneCurvePoint(0.25f, 0.25f), ToneCurvePoint(0.5f, 0.7f), ToneCurvePoint(0.75f, 0.75f)),
        )
        assertEquals(0.7f, curve.sample(0.5f), 0.00001f)
        assertEquals(0.5039286f, curve.sample(0.375f), 0.00001f)
        for (index in 0..100) {
            val x = index / 100f
            assertEquals(x, ToneCurve.neutral.sample(x), 0.00001f)
            val segment = (x * 4).toInt().coerceAtMost(3)
            assertTrue(curve.sample(x) in curve.points[segment].y..curve.points[segment + 1].y)
        }
    }

    @Test
    fun curvePointsCanBeAddedMovedAndRemovedAtUnevenInputs() {
        val neutral = ToneCurve.neutral
        val (curve, point) = neutral.addPoint(ToneCurvePoint(0.3f, 0.7f))
        assertEquals(3, curve.points.size)
        assertEquals(0.7f, curve.sample(0.3f), 0.00001f)
        val moved = curve.movePoint(point, ToneCurvePoint(0.62f, 0.42f))
        assertEquals(0.42f, moved.sample(0.62f), 0.00001f)
        assertEquals(neutral, moved.removePoint(point))
        assertEquals(moved, moved.removePoint(0))

        val (nearby, sameIndex) = moved.addPoint(ToneCurvePoint(0.621f, 0.4f))
        assertEquals(point, sameIndex)
        assertEquals(3, nearby.points.size)
        val limited = nearby.movePoint(point, ToneCurvePoint(1f, 0.4f))
        assertTrue(limited.points[point].x < 1f)
        assertEquals(1f, limited.sample(1f), 0.00001f)
    }

    @Test
    fun addingAnOnLinePointPreservesItForTheNextGesture() {
        val (curve, point) = ToneCurve.neutral.addPoint(ToneCurvePoint(0.41f, 0.41f))
        val grade = AdvancedGrade().withCurve(CurveChannel.Master, curve)
        assertTrue(curve.isIdentity)
        assertEquals(curve, grade.curves[CurveChannel.Master])
        assertEquals(AdvancedGrade(), grade.withCurve(CurveChannel.Master, curve.removePoint(point)))
    }

    @Test
    fun curveDragUndoesWithoutLosingAnotherTool() {
        val saved = GradeSettings(advanced = AdvancedGrade().withHsl(HueBand.Blue, HslGrade(hue = 20f)))
        val history = EditHistory(saved)
        val (curve, point) = ToneCurve.neutral.addPoint(ToneCurvePoint(0.4f, 0.5f))
        for (output in listOf(0.6f, 0.7f, 0.8f)) {
            val curves = saved.advanced.withCurve(CurveChannel.Blue, curve.movePoint(point, ToneCurvePoint(0.4f, output)))
            history.adjust(saved.copy(advanced = curves))
        }
        history.commit()
        history.undo()
        assertEquals(saved, history.current)
        assertFalse(history.canUndo)
    }

    @Test
    fun histogramBinsRgbChannelsSeparatelyAndIgnoresAlpha() {
        val pixels = ByteBuffer.wrap(byteArrayOf(0, 4, 127, 0, 255.toByte(), 4, 128.toByte(), 255.toByte()))
        val result = binRgb(pixels, 2)
        assertEquals(1, result.red[0])
        assertEquals(1, result.red[63])
        assertEquals(2, result.green[1])
        assertEquals(1, result.blue[31])
        assertEquals(1, result.blue[32])
    }
}
