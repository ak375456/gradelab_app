package com.aftab.gradelab.editor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDspTest {
    @Test
    fun flatKeepsStereoAndPanMovesItWithoutChangingTheOtherChannel() {
        val center = AudioDsp(48_000, 2, ClipAudio())
        assertEquals(.3, center.process(.3, 0), 1e-12)
        assertEquals(-.2, center.process(-.2, 1), 1e-12)
        val right = AudioDsp(48_000, 2, ClipAudio(balance = 100))
        assertEquals(0.0, right.process(.5, 0), 1e-10)
        assertEquals(.5, right.process(.5, 1), 1e-10)
    }

    @Test
    fun telephoneCutsLowFrequenciesAndToneBypassRestoresThem() {
        fun level(tone: AudioTone, frequency: Int): Double {
            val dsp = AudioDsp(16_000, 1, ClipAudio(effects = ClipAudioEffects(tone = tone)))
            return (1000..8000).sumOf { sample ->
                abs(dsp.process(.25 * sin(2 * PI * frequency * sample / 16_000), 0))
            }
        }
        val telephone = AudioVoicePreset.Telephone.tone
        assertTrue(level(telephone, 55) < level(telephone.copy(enabled = false), 55) * .18)
        assertTrue(level(telephone, 1_000) > level(telephone, 55) * 8)
    }

    @Test
    fun compressorLinksBothChannelsAndRecoversOnReset() {
        val dsp = AudioDsp(48_000, 2, ClipAudio(effects = ClipAudioEffects(compressor = AudioCompressor(enabled = true))))
        repeat(24_000) { dsp.beginFrame(.92) }
        val left = dsp.process(.92, 0)
        val right = dsp.process(.46, 1)
        assertTrue(left in .08..0.6)
        assertEquals(left / 2, right, 1e-10)
        dsp.reset()
        assertEquals(.92, dsp.process(.92, 0), 1e-10)
    }

    @Test
    fun slapbackRepeatsAtItsDelayAndSeekingClearsEchoHistory() {
        val dsp = AudioDsp(1_000, 1, ClipAudio(effects = ClipAudioEffects(echo = AudioEcho(true, .3f, 100f, .15f))))
        assertEquals(.7, dsp.process(1.0, 0), 1e-6)
        repeat(99) { assertEquals(0.0, dsp.process(0.0, 0), 1e-9) }
        assertEquals(.3, dsp.process(0.0, 0), 1e-6)
        dsp.reset()
        repeat(101) { assertEquals(0.0, dsp.process(0.0, 0), 1e-9) }
    }

    @Test
    fun reverbAddsATailAndTextureCanBeBypassed() {
        val reverb = AudioDsp(1_000, 1, ClipAudio(effects = ClipAudioEffects(reverb = AudioReverb(true))))
        reverb.process(1.0, 0)
        val roomEnergy = (1..180).sumOf { abs(reverb.process(0.0, 0)) }
        assertTrue(roomEnergy > .05)

        val texture = AudioTexture(enabled = true, distortion = .85f, crush = .5f)
        val colored = AudioDsp(48_000, 1, ClipAudio(effects = ClipAudioEffects(texture = texture)))
        val dry = AudioDsp(48_000, 1, ClipAudio(effects = ClipAudioEffects(texture = texture.copy(enabled = false))))
        assertTrue(colored.process(.2, 0) > .45)
        assertEquals(.2, dry.process(.2, 0), 1e-12)
    }

    @Test
    fun duckingFollowsThePlacedVoiceAndInterpolatesBothRamps() {
        val settings = AudioDucking(enabled = true, attack = 100f, release = 200f)
        val voice = VoiceSource(VoiceKey("source", 500, 1_000), startMs = 2_000, ClipAudio())
        val peaks = FloatArray(20).also { values -> for (i in 4..7) values[i] = .7f }
        val envelope = DuckingEnvelope.fromPeaks(voice, peaks, settings)
        val low = dbGain(-12.0)
        assertEquals(listOf(VoiceInterval(2_100, 2_200)), envelope.intervals)
        assertEquals(1.0, envelope.gainAt(1_999.0), 1e-8)
        assertEquals((1 + low) / 2, envelope.gainAt(2_050.0), 1e-8)
        assertEquals(low, envelope.gainAt(2_150.0), 1e-8)
        assertEquals((1 + low) / 2, envelope.gainAt(2_300.0), 1e-8)
        assertEquals(1.0, envelope.gainAt(2_400.0), 1e-8)
    }

    @Test
    fun beatDetectionIgnoresNearbyPeaks() {
        val peaks = FloatArray(40).apply { this[5] = .8f; this[8] = .7f; this[17] = .9f }
        assertEquals(listOf(125L, 425L), detectClipBeats(peaks, 25))
    }
}
