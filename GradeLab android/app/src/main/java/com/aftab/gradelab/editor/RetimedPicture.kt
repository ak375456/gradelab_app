package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.ceil

internal enum class OpticalFlowQuality(val title: Int) {
    Preview(R.string.speed_flow_preview),
    High(R.string.speed_flow_high),
}

internal enum class FrameInterpolation(val label: Int) {
    Sampling(R.string.speed_sampling), Blending(R.string.speed_blending), Flow(R.string.speed_optical_flow),
}

internal enum class RetimedAudio(val label: Int) {
    PreservePitch(R.string.speed_audio_preserve), FollowPitch(R.string.speed_audio_follow), Mute(R.string.speed_audio_mute),
}

internal data class InlineFreeze(
    val sourceMs: Long, val widthMs: Long, val durationMs: Long, val replacementHold: Boolean = false,
) {
    val endMs get() = sourceMs + widthMs
}

internal fun VideoClip.visibleFreezes() = inlineFreezes.filter { it.sourceMs >= startMs && it.endMs <= endMs }

/** Prepared picture only. The clip still owns the original source, grade and edit points. */
internal data class RetimedPicture(
    val assetId: String, val startMs: Long, val endMs: Long, val scale: Int, val reversed: Boolean,
    val quality: OpticalFlowQuality = OpticalFlowQuality.Preview,
    val interpolation: FrameInterpolation = if (scale > 1) FrameInterpolation.Flow else FrameInterpolation.Sampling,
    val sourceHolds: List<LongRange> = emptyList(),
) {
    fun contains(start: Long, end: Long) = start >= startMs && end <= endMs && start < end

    fun range(start: Long, end: Long): Pair<Long, Long> {
        require(contains(start, end))
        return if (reversed) (endMs - end) * scale to (endMs - start) * scale
        else (start - startMs) * scale to (end - startMs) * scale
    }

    fun usable(clip: VideoClip, scale: Int): Boolean =
        this.scale >= scale && (scale > 1 || this.scale == 1) && reversed == clip.reversed && contains(clip.startMs, clip.endMs) &&
            (this.scale == 1 || (interpolation == clip.frameInterpolation &&
                (interpolation != FrameInterpolation.Flow || quality == clip.opticalFlowQuality) &&
                sourceHolds.filter { it.first < clip.endMs && it.last >= clip.startMs } ==
                clip.visibleFreezes().map { it.sourceMs until it.endMs }))
}

internal fun VideoClip.interpolationScale(sourceFps: Double, outputFps: Double): Int {
    if (frameInterpolation == FrameInterpolation.Sampling) return 1
    val minimum = minimumRampRate()
    if (minimum >= 1.0) return 1
    val proxyFps = maxOf(sourceFps, outputFps).coerceIn(24.0, 60.0)
    return if (sourceFps * minimum >= proxyFps) 1 else ceil(1.0 / minimum).toInt().coerceIn(2, 8)
}
