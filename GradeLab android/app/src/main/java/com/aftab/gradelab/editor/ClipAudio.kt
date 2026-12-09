package com.aftab.gradelab.editor

import kotlin.math.PI
import kotlin.math.cos

internal data class ClipAudio(
    val volume: Int = 100,
    val muted: Boolean = false,
    val balance: Int = 0,
    val fadeInMs: Int = 0,
    val fadeOutMs: Int = 0,
    val effects: ClipAudioEffects = ClipAudioEffects.Default,
) {
    val gain get() = if (muted) 0f else volume / 100f
    val hasFades get() = fadeInMs > 0 || fadeOutMs > 0
    val leftGain get() = (gain * panGain(balance)).toFloat()
    val rightGain get() = (gain * panGain(-balance)).toFloat()

    fun normalized(maxFade: Int = MaxFadeMs) = copy(
        volume = volume.coerceIn(0, 100),
        balance = balance.coerceIn(-100, 100),
        fadeInMs = fadeInMs.coerceIn(0, maxFade),
        fadeOutMs = fadeOutMs.coerceIn(0, maxFade),
    )

    companion object {
        val Default = ClipAudio()
        private const val MaxFadeMs = 10_000

        fun maxFadeAt(durationMs: Long): Int = minOf(durationMs / 2, MaxFadeMs.toLong()).toInt()
    }
}

internal fun panGain(amount: Int): Double = cos(amount.coerceIn(0, 100) * PI / 200)
