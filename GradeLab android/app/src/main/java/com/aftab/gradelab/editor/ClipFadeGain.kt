package com.aftab.gradelab.editor

import androidx.media3.common.C
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.util.UnstableApi

/** Media3 resets the sample position at the edited item boundary or at the seek offset into it. */
@UnstableApi
internal class ClipFadeGain(private val durationMs: Long, private val audio: ClipAudio) : GainProcessor.GainProvider {
    override fun getGainFactorAtSamplePosition(samplePosition: Long, sampleRate: Int): Float {
        val start = frames(audio.fadeInMs.toLong(), sampleRate)
        if (samplePosition < start) return (samplePosition.toDouble() / start).toFloat()
        val end = frames(audio.fadeOutMs.toLong(), sampleRate)
        val total = frames(durationMs, sampleRate)
        if (end > 0 && samplePosition >= total - end) {
            val remaining = (total - 1 - samplePosition).coerceAtLeast(0)
            return (remaining.toDouble() / (end - 1).coerceAtLeast(1)).toFloat()
        }
        return 1f
    }

    override fun isUnityUntil(samplePosition: Long, sampleRate: Int): Long {
        val start = frames(audio.fadeInMs.toLong(), sampleRate)
        if (samplePosition < start) return C.TIME_UNSET
        val end = frames(audio.fadeOutMs.toLong(), sampleRate)
        if (end == 0L) return C.TIME_END_OF_SOURCE
        val firstAttenuated = frames(durationMs, sampleRate) - end + if (end > 1) 1 else 0
        return if (samplePosition < firstAttenuated) firstAttenuated else C.TIME_UNSET
    }

    private fun frames(ms: Long, sampleRate: Int): Long = ms * sampleRate / 1000
}
