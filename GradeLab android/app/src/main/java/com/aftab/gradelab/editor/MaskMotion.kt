package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import org.json.JSONArray

internal enum class TrackDirection(val label: Int) {
    Forward(R.string.mask_track_forward), Backward(R.string.mask_track_backward),
}

internal data class MaskMotionPoint(
    val sourceMs: Long,
    val offset: MaskUv,
    val scale: MaskUv = MaskUv(1f, 1f),
)

/** Motion samples live in source time, so trims and splits leave their timing intact. */
internal data class MaskMotion(val points: List<MaskMotionPoint> = emptyList()) {
    fun offsetAt(sourceMs: Long): MaskUv = sampleAt(sourceMs).offset

    fun sampleAt(sourceMs: Long): MaskMotionPoint {
        if (points.isEmpty()) return MaskMotionPoint(sourceMs, MaskUv(0f, 0f))
        val index = points.binarySearchBy(sourceMs) { it.sourceMs }
        if (index >= 0) return points[index]
        val next = -index - 1
        if (next == 0) return points.first()
        if (next == points.size) return points.last()
        val a = points[next - 1]
        val b = points[next]
        val t = (sourceMs - a.sourceMs).toFloat() / (b.sourceMs - a.sourceMs)
        fun interpolate(a: MaskUv, b: MaskUv) = MaskUv(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        return MaskMotionPoint(sourceMs, interpolate(a.offset, b.offset), interpolate(a.scale, b.scale))
    }

    fun replacing(window: TrackWindow, samples: List<MaskMotionPoint>): MaskMotion {
        if (samples.size < 2) return this
        val range = minOf(window.anchorMs, window.targetMs)..maxOf(window.anchorMs, window.targetMs)
        val result = points.filterNot { it.sourceMs in range } + samples
        // Hold the last confident location through any untracked part of this run.
        val last = samples.last()
        val withHold = if (last.sourceMs == window.targetMs) result else
            result + last.copy(sourceMs = window.targetMs)
        return MaskMotion(withHold.sortedBy { it.sourceMs })
    }
}

internal data class TrackWindow(val anchorMs: Long, val targetMs: Long, val stepMs: Long) {
    fun times(): Sequence<Long> = sequence {
        var time = anchorMs
        while (time != targetMs) {
            // Avoid an extra near-identical seek at the end of a sampling interval.
            val distance = kotlin.math.abs(targetMs - time)
            time = when {
                distance <= stepMs + stepMs / 2 -> targetMs
                targetMs > anchorMs -> time + stepMs
                else -> time - stepMs
            }
            yield(time)
        }
    }
}

internal fun trackWindow(clip: VideoClip, sourceMs: Long, frameMs: Long, direction: TrackDirection): TrackWindow? {
    val anchor = sourceMs.coerceIn(clip.startMs, clip.endMs - 1)
    val target = if ((direction == TrackDirection.Forward) != clip.reversed) clip.endMs - 1 else clip.startMs
    if (kotlin.math.abs(anchor - target) < frameMs) return null
    return TrackWindow(anchor, target, maxOf(125L, frameMs * 2))
}

internal fun MaskMotion.toJson() = JSONArray().apply {
    points.forEach { point ->
        put(JSONArray().put(point.sourceMs).put(point.offset.x.toDouble()).put(point.offset.y.toDouble())
            .put(point.scale.x.toDouble()).put(point.scale.y.toDouble()))
    }
}

internal fun readMaskMotion(samples: JSONArray?): MaskMotion {
    if (samples == null) return MaskMotion()
    val points = (0 until samples.length()).mapNotNull { index ->
        val entry = samples.optJSONArray(index) ?: return@mapNotNull null
        val time = entry.optLong(0, -1)
        val x = entry.optDouble(1).toFloat()
        val y = entry.optDouble(2).toFloat()
        if (time < 0 || !x.isFinite() || !y.isFinite()) return@mapNotNull null
        fun scale(index: Int) = entry.optDouble(index, 1.0).toFloat()
            .takeIf { it.isFinite() }?.coerceIn(.125f, 8f) ?: 1f
        MaskMotionPoint(time, MaskUv(x.coerceIn(-1f, 1f), y.coerceIn(-1f, 1f)), MaskUv(scale(3), scale(4)))
    }.distinctBy { it.sourceMs }.sortedBy { it.sourceMs }
    return MaskMotion(points)
}

internal data class TrackingContinuation(val clipId: String, val maskId: String?, val layerId: String?, val direction: TrackDirection)

internal fun AnimationProperty.isMaskGeometry(maskId: String?, layer: Boolean): Boolean =
    if (layer) this is LayerMaskField else this is MaskGeometryControl && id == maskId

/** Bake just the displayed geometry. All other masks and local grading tracks survive. */
internal fun VideoClip.clearMaskGeometry(localMs: Long, maskId: String?, layer: Boolean): VideoClip {
    val remaining = animation.copy(tracks = animation.tracks.filterKeys { !it.isMaskGeometry(maskId, layer) })
    if (layer) return copy(layerMask = layerMaskAt(localMs), animation = remaining)
    val mask = gradeAt(localMs).maskAt(maskId)?.resolvedAt(sourceTimeAt(localMs)) ?: return this
    return copy(grade = grade.withMask(maskId) { mask }, animation = remaining)
}
