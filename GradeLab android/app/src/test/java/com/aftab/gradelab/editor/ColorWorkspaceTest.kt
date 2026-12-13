package com.aftab.gradelab.editor

import androidx.compose.ui.geometry.Offset
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorWorkspaceTest {
    @Test
    fun balanceAxesAreIndependentAndResetToNeutral() {
        val axes = balanceRanges.values.flatten()
        assertEquals(9, axes.distinct().size)
        val base = GradeSettings().withAdjustment(Adjustment.Temperature, 14f)
        for (axis in axes) {
            assertEquals(GradeTool.Balance, axis.gradeTool)
            assertTrue(axis in AnimationProperties)
            val grade = base.withAdjustment(axis, -150f)
            assertEquals(-100f, grade[axis], 0f)
            assertEquals(2, grade.adjustments.size)
            assertEquals(base, grade.withAdjustment(axis, 0f))
        }
    }

    @Test
    fun hueCurveEyedropperAddsNeutralAnchorsAcrossTheHueSeam() {
        val curve = CurveChannel.HueVsHue.neutral.anchorHue(.99f)
        assertEquals(3, curve.points.size)
        assertTrue(curve.isIdentity)
        val point = curve.points.indexOfFirst { it.x > .98f }
        val moved = curve.movePoint(point, ToneCurvePoint(.99f, .86f))
        assertEquals(moved.sample(0f), moved.sample(1f), .0001f)
        assertEquals(.5f, moved.sample(.5f), .0001f)
        assertTrue(moved.sample(.99f) > .8f)
    }

    @Test
    fun hueWarpWrapsAndDoesNotAffectTheOtherPlaneOrUnrelatedColors() {
        val plane = WarpPlane.HueSaturation
        val point = WarpPoint(plane, MaskUv(.99f, .75f), MaskUv(.07f, .85f))
        val points = listOf(point)
        assertEquals(.08f, warpDisplacement(points, plane, .99f, .75f).x, .0001f)
        assertTrue(warpDisplacement(points, plane, .01f, .75f).x > .07f)
        assertEquals(MaskUv(0f, 0f), warpDisplacement(points, plane, .5f, .75f))
        assertEquals(MaskUv(0f, 0f), warpDisplacement(points, WarpPlane.ChromaLuma, .99f, .75f))
        val buffer = ByteBuffer.allocate(WarpTextureWidth * WarpTextureHeight * 4)
        writeWarpField(emptyList(), buffer)
        assertEquals(32768, buffer.short.toInt() and 0xffff)
    }

    @Test
    fun warpWheelPlacesRedAtTheTopAndSnapsAcrossTheHueSeam() {
        val plane = WarpPlane.HueSaturation
        val plot = WarpPlot(plane, Offset(150f, 100f), 10f)
        assertEquals(150f, plot.screen(MaskUv(0f, 1f)).x, .0001f)
        assertEquals(10f, plot.screen(MaskUv(0f, 1f)).y, .0001f)
        assertEquals(240f, plot.screen(MaskUv(.25f, 1f)).x, .0001f)
        val pixel = plot.screen(MaskUv(.99f, .82f))
        val raw = plot.value(pixel)
        assertEquals(.99f, raw.x, .0001f)
        assertEquals(.82f, raw.y, .0001f)
        assertEquals(MaskUv(0f, .8f), plot.snap(raw, WarpDensity.Medium))
        assertEquals(MaskUv(0f, .2f), plot.snap(plot.value(Offset(150f, 100f)), WarpDensity.Medium))

        val moved = WarpPoint(plane, MaskUv(.99f, .8f), MaskUv(.5f, .3f))
        val snap = plot.snap(raw, WarpDensity.Medium)
        assertEquals(moved, plot.pointNearSource(listOf(moved), snap, .04f))
    }

    @Test
    fun chromaLumaPlotClampsToItsBoundsAndUsesIndependentAxes() {
        val plot = WarpPlot(WarpPlane.ChromaLuma, Offset(150f, 100f), 10f)
        assertEquals(Offset(10f, 190f), plot.screen(MaskUv(0f, 0f)))
        assertEquals(Offset(290f, 10f), plot.screen(MaskUv(1f, 1f)))
        assertEquals(MaskUv(1f, 1f), plot.value(Offset(395f, -20f)))
        assertEquals(MaskUv(.5f, 2f / 3f), plot.snap(MaskUv(.47f, .61f), WarpDensity.Low))
    }

    @Test
    fun masksEvaluateTheirOwnCurvesAndGeometryWithoutTouchingTheGlobalGrade() {
        val points = listOf(MaskUv(.2f, .2f), MaskUv(.7f, .2f), MaskUv(.7f, .6f), MaskUv(.2f, .6f))
        val drawing = LocalMask().freehand(points)
        assertEquals(MaskShape.Freehand, drawing.shape)
        assertTrue(polygonDistance(drawing.vertices, .5f, .5f) < 0f)
        assertTrue(polygonDistance(drawing.vertices, 1.2f, .5f) > 0f)
        val layer = MaskedGrade("layer", drawing)
        val exposure = MaskLayerControl(layer.id, Adjustment.Exposure)
        val size = MaskGeometryControl(layer.id, MaskField.Width)
        val curve = CurveProperty(CurveChannel.Master, layer.id)
        val edited = ToneCurve.neutral.addPoint(ToneCurvePoint(.5f, .7f)).first
        val animation = GradeAnimation()
            .put(exposure, 0L, 0f).put(exposure, 1_000L, 1f)
            .put(size, 0L, 40f).put(size, 1_000L, 60f)
            .put(curve, 0L, ToneCurve.neutral).put(curve, 1_000L, edited)
        assertFalse(layer.visible)
        val sampled = animation.evaluate(GradeSettings(masks = listOf(layer)), 500L)
        assertEquals(0f, sampled[Adjustment.Exposure], 0f)
        assertEquals(.5f, exposure.value(sampled), .0001f)
        assertEquals(.5f, sampled.masks.single().mask.width, .0001f)
        assertEquals(.6f, curve.read(sampled).sample(.5f), .0001f)
        assertTrue(sampled.advanced.curves.isEmpty())
        assertTrue(sampled.masks.single().visible)
    }

    @Test
    fun scopesPlaceSamplesByColorAndHorizontalPosition() {
        val rgba = ByteBuffer.wrap(intArrayOf(0, 0, 0, 255, 255, 0, 0, 255).map { it.toByte() }.toByteArray())
        val scopes = analyzeScopes(rgba, 2, 1)
        assertEquals(1, scopes.waveform[0])
        assertEquals(1, scopes.waveform[13 * TraceBins + TraceBins / 2])
        assertEquals(1, scopes.parade[0][(TraceBins - 1) * TraceBins + TraceBins / 2])
        assertEquals(2, scopes.vector.sum())
        assertEquals(2, scopes.histogram.red.sum())
    }

    @Test
    fun shotMatchIsNeutralAgainstIdenticalFramesAndCompensatesForExposure() {
        val original = ShotProfile(.05f, .2f, .6f, 0f, 0f, .2f)
        val all = MatchComponent.entries.toSet()
        val unchanged = solveShotMatch(original, original, MatchMode.Shot).applied(GradeSettings(), all, 1f)
        assertEquals(GradeSettings(), unchanged)
        val lighter = original.copy(shadows = .1f, median = .4f, highlights = .95f)
        val solved = solveShotMatch(original, lighter, MatchMode.Shot)
        assertTrue(solved.applied(GradeSettings(), all, 1f)[Adjustment.Exposure] > .8f)
        assertEquals(0f, solved.applied(GradeSettings(), all - MatchComponent.Exposure, 1f)[Adjustment.Exposure], 0f)
    }
}
