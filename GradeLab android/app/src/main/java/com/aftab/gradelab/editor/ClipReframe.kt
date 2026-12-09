package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import org.json.JSONObject
import kotlin.math.abs

/** Pan values describe travel from one legal edge of the source to the other. */
internal data class ClipReframe(
    val x: Float = .5f,
    val y: Float = .5f,
    val zoom: Float = 1f,
    val focusX: Float = .5f,
    val focusY: Float = .5f,
    val blur: Float = 0f,
    val radius: Float = .24f,
) {
    operator fun get(field: ReframeField): Float = when (field) {
        ReframeField.PanX -> x
        ReframeField.PanY -> y
        ReframeField.Zoom -> zoom
        ReframeField.FocusX -> focusX
        ReframeField.FocusY -> focusY
        ReframeField.Blur -> blur
        ReframeField.Radius -> radius
    }

    fun with(field: ReframeField, raw: Float): ClipReframe {
        val value = field.normalized(raw)
        return when (field) {
            ReframeField.PanX -> copy(x = value)
            ReframeField.PanY -> copy(y = value)
            ReframeField.Zoom -> copy(zoom = value)
            ReframeField.FocusX -> copy(focusX = value)
            ReframeField.FocusY -> copy(focusY = value)
            ReframeField.Blur -> copy(blur = value)
            ReframeField.Radius -> copy(radius = value)
        }
    }

    fun crop(sourceAspect: Float, canvasAspect: Float): MaskRect {
        val ratio = canvasAspect / sourceAspect
        val width = minOf(1f, ratio) / zoom
        val height = minOf(1f, 1f / ratio) / zoom
        return MaskRect(x * (1f - width), y * (1f - height), width, height)
    }

    fun adjusting(field: ReframeField, value: Float, source: Float, canvas: Float): ClipReframe {
        val rect = crop(source, canvas)
        val axisIsFull = (field == ReframeField.PanX && rect.width >= .9999f) ||
            (field == ReframeField.PanY && rect.height >= .9999f)
        val start = if (axisIsFull && abs(value - .5f) > .001f) copy(zoom = 1.12f) else this
        return start.with(field, value)
    }

    fun moved(delta: MaskUv, factor: Float, source: Float, canvas: Float): ClipReframe {
        val before = crop(source, canvas)
        var next = with(ReframeField.Zoom, zoom * factor)
        var after = next.crop(source, canvas)
        val needsRoom = (after.width >= .9999f && abs(delta.x) > .01f) ||
            (after.height >= .9999f && abs(delta.y) > .01f)
        if (needsRoom && abs(factor - 1f) < .01f) {
            next = next.copy(zoom = maxOf(next.zoom, 1.12f))
            after = next.crop(source, canvas)
        }
        val center = before.toScreen(MaskUv(.5f, .5f)) + delta
        fun pan(at: Float, span: Float, fallback: Float) =
            if (span >= .9999f) fallback else ((at - span / 2) / (1f - span)).coerceIn(0f, 1f)
        return next.copy(x = pan(center.x, after.width, x), y = pan(center.y, after.height, y))
    }

    fun focusing(sourcePoint: MaskUv, sourceAspect: Float, canvasAspect: Float): ClipReframe {
        val point = crop(sourceAspect, canvasAspect).toSource(sourcePoint)
        return with(ReframeField.FocusX, point.x).with(ReframeField.FocusY, point.y)
            .copy(blur = if (blur == 0f) .45f else blur)
    }

    fun toJson() = JSONObject().also { json ->
        for (field in ReframeField.entries) json.put(field.name, get(field).toDouble())
    }

    companion object {
        fun fromJson(json: JSONObject): ClipReframe = ReframeField.entries.fold(ClipReframe()) { reframe, field ->
            reframe.with(field, json.optDouble(field.name, field.default.toDouble()).toFloat())
        }
    }
}

internal enum class ReframeField(
    override val label: Int, val range: ClosedFloatingPointRange<Float>, override val default: Float,
) : NumericAnimationProperty {
    PanX(R.string.reframe_pan_x, 0f..1f, .5f),
    PanY(R.string.reframe_pan_y, 0f..1f, .5f),
    Zoom(R.string.reframe_zoom, 1f..6f, 1f),
    Blur(R.string.reframe_blur, 0f..1f, 0f),
    Radius(R.string.reframe_radius, .03f..1f, .24f),
    FocusX(R.string.reframe_focus_x, 0f..1f, .5f),
    FocusY(R.string.reframe_focus_y, 0f..1f, .5f);

    override val key get() = "Reframe.$name"
    override fun normalized(value: Float) = if (value.isFinite()) value.coerceIn(range) else default

    companion object {
        val framing = listOf(PanX, PanY, Zoom)
    }
}

/** Keep source-space guides in sync with the crop and the clip's authored Transform. */
internal fun VideoClip.picturePlacement(localMs: Long, sourceAspect: Float, canvasAspect: Float): ClipPlacement {
    val transform = framingAt(localMs)
    val crop = reframeAt(localMs)?.crop(sourceAspect, canvasAspect) ?: return transform.placement(sourceAspect, canvasAspect)
    val placement = transform.placement(canvasAspect, canvasAspect)
    return ClipPlacement(
        placement.toCanvas(crop.toSource(MaskUv(.5f, .5f))),
        MaskUv(placement.right.x / crop.width, placement.right.y / crop.width),
        MaskUv(placement.down.x / crop.height, placement.down.y / crop.height),
    )
}
