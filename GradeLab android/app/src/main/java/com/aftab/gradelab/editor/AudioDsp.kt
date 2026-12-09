package com.aftab.gradelab.editor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Prepared for one clip. No allocations in the per-frame processing path. */
internal class AudioDsp(rate: Int, channels: Int, audio: ClipAudio) {
    private val compressor = audio.effects.compressor
    private val attack = exp(-1_000.0 / (rate * compressor.attack))
    private val release = exp(-1_000.0 / (rate * compressor.release))
    private val smoothing = 1 - exp(-100.0 / rate)
    private val tone = audio.effects.tone
    private val filters = if (tone.enabled && tone.hasSettings) List(channels) {
        listOfNotNull(
            Biquad.cut(tone.lowCut, rate, highPass = true).takeIf { tone.lowCut > 0 },
            Biquad.shelf(200f, tone.bass, rate, high = false).takeIf { tone.bass != 0f },
            Biquad.peak(1_000f, tone.mid, rate).takeIf { tone.mid != 0f },
            Biquad.shelf(4_000f, tone.treble, rate, high = true).takeIf { tone.treble != 0f },
            Biquad.cut(tone.highCut, rate, highPass = false).takeIf { tone.highCut < 20_000f },
        )
    } else null
    private val effects = audio.effects
    private val space = if (effects.echo.enabled || effects.reverb.enabled || effects.texture.enabled) {
        List(channels) { AudioSpace(rate, it, effects) }
    } else null
    private var balance = Int.MIN_VALUE
    private var left = 1.0
    private var right = 1.0

    init { setBalance(audio.balance) }

    fun setBalance(value: Int) {
        if (value == balance) return
        balance = value
        left = panGain(value)
        right = panGain(-value)
    }

    private var envelope = 0.0
    private var compression = 1.0

    fun reset() {
        envelope = 0.0
        compression = 1.0
        filters?.forEach { it.forEach(Biquad::reset) }
        space?.forEach(AudioSpace::reset)
    }

    fun beginFrame(peak: Double) {
        if (!compressor.enabled) return
        val coefficient = if (peak > envelope) attack else release
        envelope = coefficient * envelope + (1 - coefficient) * peak
        val over = 20 * log10(maxOf(1e-12, envelope)) - compressor.threshold
        val slope = 1 - 1 / compressor.ratio.toDouble()
        val reduction = when {
            over <= -3 -> 0.0
            over >= 3 -> over * slope
            else -> (over + 3) * (over + 3) * slope / 12
        }
        compression += (dbGain(compressor.makeup - reduction) - compression) * smoothing
    }

    fun process(sample: Double, channel: Int): Double {
        var output = sample * compression
        filters?.get(channel)?.let { bank ->
            for (index in bank.indices) output = bank[index].process(output)
        }
        space?.let { output = it[channel].process(output) }
        output *= when (channel) {
            0 -> left
            1 -> right
            else -> 1.0
        }
        return output.takeIf(Double::isFinite) ?: 0.0
    }
}

private class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
    private val b0 = b0 / a0
    private val b1 = b1 / a0
    private val b2 = b2 / a0
    private val a1 = a1 / a0
    private val a2 = a2 / a0
    private var z1 = 0.0
    private var z2 = 0.0

    fun reset() { z1 = 0.0; z2 = 0.0 }

    fun process(input: Double): Double {
        val output = b0 * input + z1
        z1 = finiteSignal(b1 * input - a1 * output + z2)
        z2 = finiteSignal(b2 * input - a2 * output)
        return output
    }

    companion object {
        private fun angle(frequency: Float, rate: Int) = 2 * PI * minOf(frequency.toDouble(), rate * .45) / rate

        fun peak(frequency: Float, gain: Float, rate: Int): Biquad {
            val w = angle(frequency, rate)
            val a = 10.0.pow(gain / 40.0)
            val alpha = sin(w) / 1.6
            val c = cos(w)
            return Biquad(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
        }

        fun cut(frequency: Float, rate: Int, highPass: Boolean): Biquad {
            val w = angle(frequency, rate)
            val c = cos(w)
            val alpha = sin(w) / sqrt(2.0)
            val b = if (highPass) (1 + c) / 2 else (1 - c) / 2
            return Biquad(b, if (highPass) -2 * b else 2 * b, b, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun shelf(frequency: Float, gain: Float, rate: Int, high: Boolean): Biquad {
            val w = angle(frequency, rate)
            val a = 10.0.pow(gain / 40.0)
            val c = cos(w)
            val beta = sqrt(2 * a) * sin(w)
            val p = a + 1
            val m = a - 1
            return if (high) Biquad(a * (p + m * c + beta), -2 * a * (m + p * c), a * (p + m * c - beta),
                p - m * c + beta, 2 * (m - p * c), p - m * c - beta)
            else Biquad(a * (p - m * c + beta), 2 * a * (m - p * c), a * (p - m * c - beta),
                p + m * c + beta, -2 * (m + p * c), p + m * c - beta)
        }
    }
}

private class AudioSpace(rate: Int, channel: Int, settings: ClipAudioEffects) {
    private val echo = settings.echo
    private val echoDelay = if (echo.enabled && echo.mix > 0) DelayLine((rate * echo.time / 1000).toInt()) else null
    private val room = settings.reverb
    private val offset = (channel % 2) * .0007
    private val combs = if (room.enabled && room.mix > 0) doubleArrayOf(.0297, .0371, .0411, .0437)
        .map { DelayLine((rate * (it + offset)).toInt()) } else emptyList()
    private val diffusion = if (combs.isNotEmpty()) doubleArrayOf(.005, .0017)
        .map { DelayLine((rate * (it + offset)).toInt()) } else emptyList()
    private val damping = DoubleArray(combs.size)
    private val feedback = .55 + room.size * .35
    private val dampingRatio = .05 + room.damping * .85
    private val texture = settings.texture
    private val drive = 1 + texture.distortion * 24.0
    private val normalization = 1 / tanh(drive)
    private val steps = 2.0.pow(16 - texture.crush * 12.0)
    private val holdLength = (1 + texture.crush * 15).toInt().coerceAtLeast(1)
    private var held = 0.0
    private var remaining = 0

    fun reset() {
        echoDelay?.reset()
        for (line in combs) line.reset()
        for (line in diffusion) line.reset()
        damping.fill(0.0)
        remaining = 0
        held = 0.0
    }

    fun process(input: Double): Double {
        var value = input
        if (texture.enabled && texture.distortion > 0) {
            value += (tanh(value * drive) * normalization - value) * texture.distortion
        }
        if (texture.enabled && texture.crush > 0) {
            if (remaining == 0) {
                held = round(value.coerceIn(-1.0, 1.0) * steps) / steps
                remaining = holdLength
            }
            remaining--
            value += (held - value) * texture.crush
        }
        echoDelay?.let { line ->
            val delayed = line.read()
            line.write(value + delayed * echo.feedback)
            value += (delayed - value) * echo.mix
        }
        if (combs.isNotEmpty()) {
            var wet = 0.0
            for (i in combs.indices) {
                val delay = combs[i].read()
                damping[i] = delay * (1 - dampingRatio) + damping[i] * dampingRatio
                combs[i].write(value + damping[i] * feedback)
                wet += delay * .25
            }
            for (i in diffusion.indices) {
                val line = diffusion[i]
                val output = line.read() - wet * .5
                line.write(wet + output * .5)
                wet = output
            }
            value += (wet * .5 - value) * room.mix
        }
        return value
    }
}

private class DelayLine(size: Int) {
    private val samples = DoubleArray(size.coerceAtLeast(1))
    private var index = 0
    private var seen = 0
    fun read() = if (seen == samples.size) samples[index] else 0.0
    fun write(sample: Double) {
        samples[index] = finiteSignal(sample)
        index = (index + 1) % samples.size
        if (seen < samples.size) seen++
    }
    fun reset() { index = 0; seen = 0 }
}

private fun finiteSignal(sample: Double) = if (abs(sample) < 1e-24) 0.0 else sample
