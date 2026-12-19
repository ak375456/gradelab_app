package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NoiseReductionTest {
    @Test fun qualityDoesNotChangeStrengthAnimationOrFrameWindow() {
        val base = GradeSettings(finishing = mapOf(FinishControl.TemporalFrames to 5f, FinishControl.NoiseLuma to 60f))
        val high = base.copy(noiseQuality = NoiseQuality.High)
        assertEquals(NoiseQuality.Preview, base.noiseQuality)
        assertEquals(high, base.forNoiseExport())
        assertSame(high, high.forNoiseExport())
        assertEquals(base.historyFrames(), high.historyFrames())
        val animation = GradeAnimation().put(FinishControl.TemporalLuma, 100, 70f)
        val clip = VideoClip("clip", "source", 0, 1000, high, animation = animation)
        assertEquals(NoiseQuality.High, clip.gradeAt(100).withTemporalNoiseFallback().noiseQuality)
        assertEquals(high, high.resetFinish(GradeTool.Effects))
        assertEquals(GradeSettings(), high.resetFinish(GradeTool.Noise))
    }

    @Test fun previewBoundsFilterCostAndHighUsesFullSpatialRadius() {
        for (edge in listOf(1280, 1920, 2400, 3840)) {
            assertEquals(NoiseQuality.Preview.motionStep(edge), 2 * NoiseQuality.High.motionStep(edge))
        }
        assertEquals(.35f, NoiseQuality.Preview.spatialRadius(.87f), .0001f)
        assertEquals(.87f, NoiseQuality.High.spatialRadius(.87f), .0001f)
        assertEquals(.2f, NoiseQuality.Preview.spatialRadius(.2f), .0001f)
    }

    @Test
    fun centeredWindowKeepsTwoFrameModeCausalAndBalancesLargerWindows() {
        for ((frames, expectedAhead) in listOf(2f to 0, 3f to 1, 5f to 2)) {
            val grade = FinishControl.TemporalFrames.write(GradeSettings(), frames)
            assertEquals(expectedAhead, grade.noiseLookAhead())
            assertEquals(frames.toInt() - 1, grade.historyFrames())
            val clip = VideoClip("clip", "source", 0, 1_000, grade)
            assertFalse(clip.mayUseCenteredNoise())
            val animated = clip.copy(animation = GradeAnimation().put(FinishControl.TemporalLuma, 500, 80f))
            assertEquals(expectedAhead > 0, animated.mayUseCenteredNoise())
        }
    }

    @Test
    fun lowLightUsesFiveFramesForVideoAndKeepsStillPhotoSettingsSpatial() {
        fun settings(forVideo: Boolean) = DenoisePreset.LowLight.adjustments(forVideo)
            .fold(GradeSettings()) { grade, (control, value) -> control.write(grade, value) }

        val video = settings(true)
        assertTrue(video.usesSpatialNoise())
        assertTrue(video.usesTemporalNoise())
        assertEquals(4, video.historyFrames())

        val photo = settings(false)
        assertTrue(photo.usesSpatialNoise())
        assertFalse(photo.usesTemporalNoise())
    }

    @Test
    fun singleFrameFallbackShowsTemporalStrengthAndPreservesStrongerSpatialCleanup() {
        val settings = GradeSettings(finishing = mapOf(
            FinishControl.TemporalLuma to 80f,
            FinishControl.TemporalChroma to 40f,
            FinishControl.NoiseChroma to 70f,
        ))

        val fallback = settings.withTemporalNoiseFallback()
        assertEquals(48f, FinishControl.NoiseLuma.value(fallback), .001f)
        assertEquals(70f, FinishControl.NoiseChroma.value(fallback), .001f)
        assertEquals(0f, FinishControl.NoiseLuma.value(settings), 0f)
        assertEquals(80f, FinishControl.TemporalLuma.value(fallback), 0f)

        val neutral = GradeSettings()
        assertSame(neutral, neutral.withTemporalNoiseFallback())
    }
}
