package com.aftab.gradelab

import com.aftab.gradelab.editor.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhaseThreeDeviceTest {
    @Test fun stabilizationWarningsSurviveProjectStorage() {
        val original = Stabilization(0, 201, 1.0, listOf(
            CameraSample(0, .0, .0, .0, 0), CameraSample(100, .25, .0, .0, 0),
            CameraSample(200, .0, .0, .0, 1)))
        val saved = readStabilization(JSONObject(original.toJson().toString()))!!
        assertEquals(original, saved)
        assertEquals(1, saved.unreliableFrames)
        assertTrue(saved.limitedCorrection)
        assertEquals(original.at(90), saved.at(90))
    }
}
