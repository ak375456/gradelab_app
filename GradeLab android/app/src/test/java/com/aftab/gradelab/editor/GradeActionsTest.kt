package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class GradeActionsTest {
    private val primary = GradeSettings(adjustments = mapOf(
        Adjustment.Exposure to 1.5f, Adjustment.Contrast to -60f, Adjustment.Tint to 20f,
    ))
    private val mask = MaskedGrade("face", LocalMask(width = .37f, adjustments = primary.adjustments))
    private val base = primary.copy(masks = listOf(mask), localMask = LocalMask(), look = Look.SoftFilm, intensity = 60)
    private val animation = GradeAnimation().put(Adjustment.Exposure, 100, 1f)
        .put(FramingControl.Horizontal, 100, 5f).put(FinishControl.Grain, 250, 55f)
        .put(MaskLayerControl(mask.id, Adjustment.Tint), 200, 40f)
    private val clip = VideoClip("a", "b", 0, 2000, base, animation = animation)

    @Test fun stackingAddsClampedSlidersAndKeepsUntouchedLookAndWindows() {
        val incoming = primary.withAdjustment(Adjustment.Tint, -20f)
        val result = base.pasting(incoming, GradePasteMode.AddOnTop, true)!!
        assertEquals(base.copy(adjustments = mapOf(Adjustment.Exposure to 2f, Adjustment.Contrast to -100f)), result)
    }

    @Test fun stackingMergesCurvesBandsWheelsAndEffectsIndependently() {
        val curve = ToneCurve.fromPoints(listOf(ToneCurvePoint(.3f, .7f)))
        val start = base.copy(advanced = AdvancedGrade().withCurve(CurveChannel.Red, curve)
            .withHsl(HueBand.Red, HslGrade(hue = 10f)).withWheel(WheelRange.Shadows, WheelGrade(strength = .2f)),
            finishing = mapOf(FinishControl.Grain to 30f, FinishControl.Vignette to -33f))
        val incoming = GradeSettings(advanced = AdvancedGrade().withCurve(CurveChannel.Blue, curve)
            .withHsl(HueBand.Blue, HslGrade(hue = -20f)).withWheel(WheelRange.Highlights, WheelGrade(strength = .3f)),
            finishing = mapOf(FinishControl.Fade to 10f))
        val result = start.pasting(incoming, GradePasteMode.AddOnTop, true)!!
        assertEquals(2, result.advanced.curves.size)
        assertEquals(2, result.advanced.hsl.size)
        assertEquals(2, result.advanced.wheels.size)
        assertEquals(mapOf(FinishControl.Fade to 10f, FinishControl.Vignette to -33f), result.finishing)
    }

    @Test fun incomingLinksDetachAndOverflowNeverTruncates() {
        val layer = AdjustmentLayer("Shared", linked = true)
        val start = base.copy(adjustmentLayers = listOf(layer))
        val added = start.pasting(start, GradePasteMode.AddOnTop, true)!!
        assertEquals(layer, added.adjustmentLayers.first())
        assertNotEquals(layer.id, added.adjustmentLayers.last().id)
        assertFalse(added.adjustmentLayers.last().linked)
        val full = base.copy(adjustmentLayers = List(6) { AdjustmentLayer("Layer $it") })
        assertNull(full.pasting(start, GradePasteMode.AddOnTop, true))
        assertEquals(1, full.pasting(start, GradePasteMode.Replace, true)!!.adjustmentLayers.size)
    }

    @Test fun clipboardKeepsLightsWithoutSourceGeometryAndReusesTargetDepth() {
        val lights = RelightSettings("source", lights = listOf(SceneLight(maskId = mask.id)))
        val copied = base.copy(relight = lights).forClipboard()
        assertTrue(copied.masks.isEmpty())
        assertNull(copied.localMask)
        assertNull(copied.relight.analysis)
        assertNull(copied.relight.lights.single().maskId)
        val target = GradeSettings(relight = RelightSettings("destination"), masks = listOf(mask))
        val result = target.pasting(copied, GradePasteMode.Replace, true)!!
        assertEquals("destination", result.relight.analysis)
        assertEquals(target.masks, result.masks)
        assertEquals(copied.relight.lights, result.relight.lights)
        assertTrue(GradeSettings().pasting(copied, GradePasteMode.Replace, false)!!.relight.lights.isEmpty())
    }

    @Test fun panelResetPreservesKeyframesOtherToolsAndUndo() {
        val history = EditHistory(clip)
        val updated = clip.resetGradeTool(GradeTool.Light)
        assertEquals(base.copy(adjustments = mapOf(Adjustment.Tint to 20f)), updated.grade)
        assertEquals(animation, updated.animation)
        assertEquals(1f, updated.gradeAt(100)[Adjustment.Exposure])
        history.adjust(updated)
        assertTrue(history.commit())
        assertTrue(history.undo())
        assertEquals(clip, history.current)
        assertFalse(history.canUndo)
        assertTrue(history.redo())
        assertEquals(updated, history.current)
    }

    @Test fun fullResetKeepsMasksAndNonGradeTracks() {
        val cleared = base.resetGlobalGrade()
        assertFalse(cleared.hasGlobalGrade())
        assertEquals(base.masks, cleared.masks)
        assertEquals(base.localMask, cleared.localMask)
        assertEquals(setOf(FramingControl.Horizontal, MaskLayerControl(mask.id, Adjustment.Tint)),
            animation.tracks.keys.filterNot { it.globalGradeTrack }.toSet())
    }

    @Test fun maskToolResetDoesNotTouchGlobalGradeOrGeometry() {
        val reset = clip.resetGradeTool(GradeTool.Light, mask.id)
        assertEquals(base.adjustments, reset.grade.adjustments)
        assertEquals(mask.mask.copy(adjustments = mapOf(Adjustment.Tint to 20f)), reset.grade.masks.single().mask)
        assertEquals(animation, reset.animation)
    }

    @Test fun sceneResetKeepsOtherAdjustmentLayersAndEffectsResetKeepsAnimation() {
        val shared = AdjustmentLayer("Shared", linked = true)
        val grade = base.copy(adjustmentLayers = listOf(shared, AdjustmentLayer("Scene", scene = true)),
            finishing = mapOf(FinishControl.Grain to 20f, FinishControl.TemporalLuma to 12f))
        assertEquals(listOf(shared), grade.resetTool(GradeTool.Scene).adjustmentLayers)
        val result = clip.copy(grade = grade).resetGradeTool(GradeTool.Effects)
        assertEquals(mapOf(FinishControl.TemporalLuma to 12f), result.grade.finishing)
        assertEquals(animation, result.animation)
    }
}
