package com.aftab.gradelab.editor

import com.aftab.gradelab.R

// Author in source time so trimming and splitting only change the visible window.
internal data class GradeKeyframe(
    val sourceMs: Long, val value: AnimationValue, val interpolation: KeyframeInterpolation = KeyframeInterpolation.Linear,
)

internal sealed interface AnimationValue {
    data class Number(val value: Float) : AnimationValue
    data class Curve(val value: ToneCurve) : AnimationValue
    data class Color(val argb: Int) : AnimationValue
}

internal enum class KeyframeInterpolation(val label: Int) {
    Linear(R.string.keyframe_linear), Hold(R.string.keyframe_hold), EaseIn(R.string.keyframe_ease_in),
    EaseOut(R.string.keyframe_ease_out), EaseInOut(R.string.keyframe_ease_in_out);

    fun progress(t: Float) = when (this) {
        Linear -> t
        Hold -> 0f
        EaseIn -> t * t
        EaseOut -> 1f - (1f - t) * (1f - t)
        EaseInOut -> t * t * (3f - 2f * t)
    }
}

internal data class GradeAnimation(
    val tracks: Map<AnimationProperty, List<GradeKeyframe>> = emptyMap(),
) {
    fun frames(parameter: AnimationProperty): List<GradeKeyframe> = tracks[parameter].orEmpty()

    fun put(parameter: NumericAnimationProperty, sourceMs: Long, value: Float): GradeAnimation =
        put(parameter, sourceMs, AnimationValue.Number(parameter.normalized(value)))

    fun put(parameter: CurveProperty, sourceMs: Long, value: ToneCurve): GradeAnimation =
        put(parameter, sourceMs, AnimationValue.Curve(value.authored()))

    fun put(parameter: ColorAnimationProperty, sourceMs: Long, value: Int): GradeAnimation =
        put(parameter, sourceMs, AnimationValue.Color(value))

    private fun put(parameter: AnimationProperty, sourceMs: Long, value: AnimationValue): GradeAnimation {
        val frames = frames(parameter)
        val previous = frames.find { it.sourceMs == sourceMs }
        if (frames.size >= MaxFrames && previous == null) return this
        val frame = GradeKeyframe(sourceMs, value, previous?.interpolation ?: KeyframeInterpolation.Linear)
        val updated = (frames.filterNot { it.sourceMs == sourceMs } + frame).sortedBy { it.sourceMs }
        return copy(tracks = tracks + (parameter to updated))
    }

    fun remove(parameter: AnimationProperty, sourceMs: Long): GradeAnimation {
        val frames = frames(parameter).filterNot { it.sourceMs == sourceMs }
        return copy(tracks = if (frames.isEmpty()) tracks - parameter else tracks + (parameter to frames))
    }

    fun interpolation(property: AnimationProperty, sourceMs: Long, mode: KeyframeInterpolation): GradeAnimation {
        val frames = tracks[property] ?: return this
        return copy(tracks = tracks + (property to frames.map {
            if (it.sourceMs == sourceMs) it.copy(interpolation = mode) else it
        }))
    }

    fun move(
        property: AnimationProperty, origin: Long, target: Long, bounds: LongRange, frameMs: Long,
    ): GradeAnimation {
        val frames = frames(property)
        val index = frames.indexOfFirst { it.sourceMs == origin }
        if (index < 0) return this
        val left = maxOf(bounds.first, frames.getOrNull(index - 1)?.let { it.sourceMs + frameMs } ?: bounds.first)
        val right = minOf(bounds.last, frames.getOrNull(index + 1)?.let { it.sourceMs - frameMs } ?: bounds.last)
        if (left > right) return this
        val time = target.coerceIn(left, right)
        return if (time == origin) this else copy(tracks = tracks + (property to frames.mapIndexed { i, frame ->
            if (index == i) frame.copy(sourceMs = time) else frame
        }))
    }

    fun evaluate(base: GradeSettings, sourceMs: Long): GradeSettings {
        var result = base
        for (parameter in tracks.keys) {
            result = when (parameter) {
                is RelightFilter -> parameter.write(result, value(parameter, sourceMs) ?: continue)
                is GradeProperty -> parameter.write(result, value(parameter, sourceMs) ?: continue)
                is CurveProperty -> parameter.write(result, value(parameter, sourceMs) ?: continue)
                is FramingControl, is ReframeField, is SceneCameraField, is TextField, is ColorAnimationProperty, is ShapeField, is LayerMaskField -> result
            }
        }
        return result
    }

    fun evaluate(base: ClipFraming, sourceMs: Long): ClipFraming {
        if (tracks.isEmpty()) return base
        var result = base
        for (parameter in FramingControl.entries) {
            val value = value(parameter, sourceMs) ?: continue
            result = parameter.write(result, value)
        }
        return result
    }

    fun value(property: NumericAnimationProperty, sourceMs: Long): Float? =
        (interpolated(property, sourceMs) as? AnimationValue.Number)?.value

    fun value(property: CurveProperty, sourceMs: Long): ToneCurve? =
        (interpolated(property, sourceMs) as? AnimationValue.Curve)?.value

    fun value(property: ColorAnimationProperty, sourceMs: Long): Int? =
        (interpolated(property, sourceMs) as? AnimationValue.Color)?.argb

    private fun interpolated(property: AnimationProperty, time: Long): AnimationValue? {
        val frames = frames(property)
        if (frames.isEmpty()) return null
        val index = frames.binarySearchBy(time) { it.sourceMs }
        if (index >= 0) return frames[index].value
        val next = -index - 1
        if (next == 0) return frames.first().value
        if (next == frames.size) return frames.last().value
        val before = frames[next - 1]
        val after = frames[next]
        val t = (time - before.sourceMs).toFloat() / (after.sourceMs - before.sourceMs)
        val progress = before.interpolation.progress(t)
        if (progress == 0f) return before.value
        return when (property) {
            is NumericAnimationProperty -> {
                val a = (before.value as AnimationValue.Number).value
                val b = (after.value as AnimationValue.Number).value
                AnimationValue.Number(property.interpolate(a, b, progress))
            }
            is CurveProperty -> {
                val a = (before.value as AnimationValue.Curve).value
                val b = (after.value as AnimationValue.Curve).value
                AnimationValue.Curve(a.blend(b, progress))
            }
            is ColorAnimationProperty -> AnimationValue.Color(property.interpolate(
                (before.value as AnimationValue.Color).argb, (after.value as AnimationValue.Color).argb, progress,
            ))
        }
    }

    companion object {
        const val MaxFrames = 2000
    }
}

internal enum class TitlePlacement(val label: Int) {
    Top(R.string.title_top), Center(R.string.title_center), Bottom(R.string.title_bottom),
}

internal data class ClipTitle(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val placement: TitlePlacement = TitlePlacement.Bottom,
    val size: Int = DefaultSize,
) {
    fun visibleAt(sourceMs: Long) = sourceMs in startMs until endMs

    companion object {
        const val MaxLength = 140
        const val DefaultSize = 100
        const val MinSize = 60
        const val MaxSize = 140
    }
}

internal data class ClipTransition(
    val outgoingId: String,
    val incomingId: String,
    val style: TransitionStyle,
    val durationMs: Long,
    val centered: Boolean = !style.isDip,
) {
    fun spanOnEachClip(outgoing: VideoClip, incoming: VideoClip): Long =
        (minOf(durationMs, outgoing.durationMs, incoming.durationMs) / 2).coerceAtLeast(0)

    companion object {
        const val MinDuration = 100L
        const val MaxDuration = 5000L
        const val DefaultDuration = 500L
    }
}

internal data class ClipFade(val style: TransitionStyle, val spanMs: Long)

internal data class ClipFinish(
    val title: ClipTitle?,
    val incoming: ClipFade?,
    val outgoing: ClipFade?,
) {
    val isEmpty get() = title == null && incoming == null && outgoing == null

    fun fadeAt(localMs: Long, durationMs: Long, frameMs: Long): Pair<Float, Float> {
        val from = incoming
        if (from != null && localMs < from.spanMs) {
            return from.style.luminance to eased(1f - localMs.toFloat() / from.spanMs)
        }
        val to = outgoing
        if (to != null && localMs >= durationMs - to.spanMs) {
            val rampMs = (to.spanMs - frameMs).coerceAtLeast(1)
            return to.style.luminance to eased((localMs - durationMs + to.spanMs).toFloat() / rampMs)
        }
        return 0f to 0f
    }

    private fun eased(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}

// Media3 supplies composition-relative frame timestamps in both preview and export.
internal fun clipLocalTime(frameUs: Long, timelineStartMs: Long, durationMs: Long): Long =
    (frameUs / 1000L - timelineStartMs).coerceIn(0, (durationMs - 1).coerceAtLeast(0))
