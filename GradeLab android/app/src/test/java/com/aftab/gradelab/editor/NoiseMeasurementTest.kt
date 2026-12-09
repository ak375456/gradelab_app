package com.aftab.gradelab.editor

import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseMeasurementTest {
    @Test
    fun distinguishesNoiseFromAHighContrastEdge() {
        val size = 96
        fun gray(value: Int) = 0xff000000.toInt() or (value shl 16) or (value shl 8) or value
        val clean = IntArray(size * size) { if (it % size > 51) gray(160) else gray(80) }
        val random = Random(24)
        val noisy = IntArray(clean.size) {
            val value = (clean[it] and 255) + random.nextInt(-10, 11)
            gray(value)
        }
        val cleanEstimate = requireNotNull(measureNoise(clean, size, size))
        val noisyEstimate = requireNotNull(measureNoise(noisy, size, size))
        assertTrue(cleanEstimate.luma < .1f)
        assertTrue(noisyEstimate.luma > 4f)
        assertTrue(noisyEstimate.chroma < .1f)
    }
}
