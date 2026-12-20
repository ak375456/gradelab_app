package com.aftab.gradelab.editor

import com.aftab.gradelab.camera.matchesCameraLook
import org.junit.Assert.*
import org.junit.Test

class PhaseThreeTest {
    @Test fun lookSearchMatchesPartialNamesAndWhitespace() {
        val looks = listOf("Soft Blue", "Noir", "Deep BLUE", "Café")
        assertEquals(listOf("Soft Blue", "Deep BLUE"), looks.filter { matchesCameraLook(it, "  blU ") })
        assertEquals(looks, looks.filter { matchesCameraLook(it, "  ") })
        assertTrue(matchesCameraLook("Café", "FÉ"))
        assertFalse(matchesCameraLook("Noir", "blue"))
    }

    @Test fun cameraCutsTriggerTrackingAdviceIndependentlyOfCrop() {
        val samples = listOf(0, 0, 1, 1, 1, 2).mapIndexed { i, segment ->
            CameraSample(i * 50L, .0, .0, .0, segment)
        }
        val analysis = Stabilization(0, 300, 1.0, smoothCameraPath(samples))
        assertEquals(2, analysis.unreliableFrames)
        assertFalse(analysis.limitedCorrection)
        assertEquals(0, analysis.copy(samples = samples.take(2)).unreliableFrames)
    }

    @Test fun correctionWarningFollowsPresetAndStrength() {
        val samples = listOf(CameraSample(0, .0, .0, .0, 0), CameraSample(50, .15, .0, .0, 0))
        val effect = Stabilization(0, 100, 1.0, samples)
        assertTrue(effect.limitedCorrection)
        assertTrue(effect.zoom <= 1.28f)
        assertFalse(effect.copy(strength = .2f).limitedCorrection)
        assertFalse(effect.copy(preset = StabilizationPreset.Strong).limitedCorrection)
        assertEquals(0, effect.unreliableFrames)
    }

    @Test fun eachCurveChannelHasSpecificGuidance() {
        assertEquals(CurveChannel.entries.size, CurveChannel.entries.map { it.guidance }.distinct().size)
    }
}
