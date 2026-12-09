package com.aftab.gradelab.editor

import kotlin.math.ceil
import kotlin.math.roundToLong

internal data class VoiceKey(val assetId: String, val startMs: Long, val endMs: Long) {
    val durationMs get() = endMs - startMs
    val bucketMs get() = maxOf(25L, ceil(durationMs / 65_536.0).toLong())
}

internal data class VoiceSource(
    val key: VoiceKey, val startMs: Long, val audio: ClipAudio, val durationMs: Long = key.durationMs,
    val timing: ClipTiming? = null,
) {
    fun timelineOffset(sourceMs: Long): Long =
        timing?.timelineOffset(sourceMs) ?: (sourceMs.toDouble() * durationMs / key.durationMs).roundToLong()
}

internal fun VideoTimeline.voiceFor(targetId: String, settings: AudioDucking): VoiceSource? {
    if (!settings.enabled || settings.sourceId == targetId) return null
    val selection = settings.sourceId?.let(::findClip) ?: return null
    val (row, item) = selection
    val clip = item.clip
    if (row.settings.muted || row.kind == TimelineMedia.Audio && row.settings.hidden ||
        clip.reversed || clip.audioSeparated || clip.audio.gain <= 0) return null
    return VoiceSource(VoiceKey(clip.assetId, clip.startMs, clip.endMs), item.timeMs, clip.audio, clip.durationMs,
        clip.timing.takeIf { clip.speedPoints.isNotEmpty() })
}

internal data class VoiceInterval(val startMs: Long, val endMs: Long)

internal class DuckingEnvelope(
    val intervals: List<VoiceInterval>, private val settings: AudioDucking,
) {
    private val low = dbGain(-settings.reduction.toDouble())

    fun gainAt(timeMs: Double): Double {
        var start = 0
        var end = intervals.size
        while (start < end) {
            val mid = (start + end) ushr 1
            if (intervals[mid].startMs <= timeMs) start = mid + 1 else end = mid
        }
        val before = intervals.getOrNull(start - 1)?.let { gain(it, timeMs) } ?: 1.0
        val after = intervals.getOrNull(start)?.let { gain(it, timeMs) } ?: 1.0
        return minOf(before, after)
    }

    private fun gain(voice: VoiceInterval, time: Double): Double = when {
        time >= voice.startMs && time <= voice.endMs -> low
        time < voice.startMs -> low + (1 - low) * ((voice.startMs - time) / settings.attack).coerceIn(0.0, 1.0)
        else -> low + (1 - low) * ((time - voice.endMs) / settings.release).coerceIn(0.0, 1.0)
    }

    companion object {
        fun fromPeaks(voice: VoiceSource, peaks: FloatArray, settings: AudioDucking): DuckingEnvelope {
            val step = voice.key.bucketMs
            val threshold = dbGain(settings.threshold.toDouble())
            val intervals = mutableListOf<VoiceInterval>()
            for (index in peaks.indices) {
                val source = index * step
                if (source >= voice.key.durationMs) break
                val local = voice.timelineOffset(source)
                val fadeIn = if (voice.audio.fadeInMs > 0) (local.toDouble() / voice.audio.fadeInMs).coerceAtMost(1.0) else 1.0
                val fadeOut = if (voice.audio.fadeOutMs > 0)
                    ((voice.durationMs - local).toDouble() / voice.audio.fadeOutMs).coerceAtMost(1.0) else 1.0
                if (peaks[index] * voice.audio.gain * minOf(fadeIn, fadeOut) < threshold) continue
                val start = voice.startMs + local
                val boundary = voice.timelineOffset(source + step)
                val end = voice.startMs + boundary.coerceIn(local, voice.durationMs)
                val last = intervals.lastOrNull()
                if (last != null && start - last.endMs <= 120) {
                    intervals[intervals.lastIndex] = last.copy(endMs = end)
                } else intervals += VoiceInterval(start, end)
            }
            return DuckingEnvelope(intervals, settings)
        }
    }
}

/** Resolves immutable peak data once per processor once background decoding has finished. */
internal class ClipDucking(
    private val voice: VoiceSource, private val settings: AudioDucking, private val peaks: (VoiceKey) -> FloatArray?,
) {
    private var envelope: DuckingEnvelope? = null

    fun current(): DuckingEnvelope? {
        envelope?.let { return it }
        val decoded = peaks(voice.key) ?: return null
        return DuckingEnvelope.fromPeaks(voice, decoded, settings).also { envelope = it }
    }
}

internal fun detectClipBeats(peaks: FloatArray, bucketMs: Long): List<Long> {
    if (peaks.size < 5) return emptyList()
    val threshold = maxOf(.12f, peaks.average().toFloat() * 1.65f)
    val beats = mutableListOf<Long>()
    for (index in 1 until peaks.lastIndex) {
        val peak = peaks[index]
        if (peak < threshold || peak < peaks[index - 1] || peak < peaks[index + 1]) continue
        val time = index * bucketMs
        if (beats.lastOrNull()?.let { time - it < 120 } != true) beats += time
    }
    return beats
}
