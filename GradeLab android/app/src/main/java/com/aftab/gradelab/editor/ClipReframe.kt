package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

/** Pan values describe travel from one legal edge of the source to the other. */
internal data class ClipReframe(
    val x: Float = .5f,
    val y: Float = .5f,
    val zoom: Float = 1f,
    val focusX: Float = .5f,
    val focusY: Float = .5f,
    val blur: Float = 0f,
    val radius: Float = .24f,
    val cropFit: Boolean = false,
    val cropWidth: Float = 1f,
    val cropHeight: Float = 1f,
    val roll: Float = 0f,
) {
    operator fun get(field: ReframeField): Float = when (field) {
        ReframeField.PanX -> x
        ReframeField.PanY -> y
        ReframeField.Width -> cropWidth
        ReframeField.Height -> cropHeight
        ReframeField.Roll -> roll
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
            ReframeField.Width -> copy(cropWidth = value)
            ReframeField.Height -> copy(cropHeight = value)
            ReframeField.Roll -> copy(roll = value)
            ReframeField.Zoom -> copy(zoom = value)
            ReframeField.FocusX -> copy(focusX = value)
            ReframeField.FocusY -> copy(focusY = value)
            ReframeField.Blur -> copy(blur = value)
            ReframeField.Radius -> copy(radius = value)
        }
    }

    // Use source height as the unit on both axes so rotations stay circular on portrait footage.
    fun frame(source: Float, canvas: Float): CropFrame {
        val radians = roll * PI.toFloat() / 180f
        val c = cos(radians)
        val s = sin(radians)
        val w = if (cropFit) source * cropWidth else canvas
        val h = if (cropFit) cropHeight else 1f
        val limit = minOf(source / (abs(c) * w + abs(s) * h), 1f / (abs(s) * w + abs(c) * h))
        val scale = (if (cropFit) minOf(1f, limit) else limit) / zoom
        val right = MaskUv(c * w * scale / source, s * w * scale)
        val down = MaskUv(-s * h * scale / source, c * h * scale)
        val travel = MaskUv((1f - abs(right.x) - abs(down.x)).coerceAtLeast(0f),
            (1f - abs(right.y) - abs(down.y)).coerceAtLeast(0f))
        val center = MaskUv(.5f + (x - .5f) * travel.x, .5f + (y - .5f) * travel.y)
        return CropFrame(ClipPlacement(center, right, down), w * scale, h * scale, travel,
            MaskUv(minOf(1f, w / h / canvas), minOf(1f, canvas * h / w)))
    }

    fun crop(sourceAspect: Float, canvasAspect: Float): MaskRect {
        val f = frame(sourceAspect, canvasAspect)
        return MaskRect(f.map.center.x - f.width / sourceAspect / 2, f.map.center.y - f.height / 2,
            f.width / sourceAspect, f.height)
    }

    fun adjusting(field: ReframeField, value: Float, source: Float, canvas: Float): ClipReframe {
        val travel = frame(source, canvas).travel
        val locked = (field == ReframeField.PanX && travel.x < .0001f) ||
            (field == ReframeField.PanY && travel.y < .0001f)
        val start = if (!cropFit && locked && abs(value - .5f) > .001f) copy(zoom = 1.12f) else this
        return start.with(field, value)
    }

    private fun centered(point: MaskUv, source: Float, canvas: Float): ClipReframe {
        val travel = frame(source, canvas).travel
        fun pan(at: Float, span: Float, fallback: Float) =
            if (span < .0001f) fallback else (.5f + (at - .5f) / span).coerceIn(0f, 1f)
        return copy(x = pan(point.x, travel.x, x), y = pan(point.y, travel.y, y))
    }

    fun moved(delta: MaskUv, factor: Float, source: Float, canvas: Float, rotation: Float = 0f): ClipReframe {
        val before = frame(source, canvas)
        var next = with(ReframeField.Zoom, zoom * factor).with(ReframeField.Roll, roll + rotation)
        val travel = next.frame(source, canvas).travel
        val needsRoom = (travel.x < .0001f && abs(delta.x) > .01f) || (travel.y < .0001f && abs(delta.y) > .01f)
        if (!cropFit && needsRoom && abs(factor - 1f) < .01f && abs(rotation) < .01f) {
            next = next.copy(zoom = maxOf(next.zoom, 1.12f))
        }
        return next.centered(before.map.center + delta, source, canvas)
    }

    fun resized(grip: MaskUv, delta: MaskUv, source: Float, canvas: Float): ClipReframe {
        val before = frame(source, canvas)
        val direction = MaskUv(grip.x * 2 - 1, grip.y * 2 - 1)
        val c = cos(roll * PI.toFloat() / 180)
        val s = sin(roll * PI.toFloat() / 180)
        val w = (before.width + direction.x * (delta.x * source * c + delta.y * s)).coerceIn(.05f * source / zoom, source)
        val h = (before.height + direction.y * (delta.y * c - delta.x * source * s)).coerceIn(.05f / zoom, 1f)
        val limit = minOf(source / (abs(c) * w + abs(s) * h), 1f / (abs(s) * w + abs(c) * h))
        val z = limit.coerceIn(1f, zoom)
        val next = copy(zoom = z, cropWidth = (w * z / source).coerceIn(.05f, 1f), cropHeight = (h * z).coerceIn(.05f, 1f))
        val after = next.frame(source, canvas)
        val dx = direction.x * (after.width - before.width) / 2
        val dy = direction.y * (after.height - before.height) / 2
        return next.centered(before.map.center + MaskUv((c * dx - s * dy) / source, s * dx + c * dy), source, canvas)
    }

    fun focusing(sourcePoint: MaskUv, sourceAspect: Float, canvasAspect: Float): ClipReframe {
        val point = frame(sourceAspect, canvasAspect).map.toSource(sourcePoint)
        return with(ReframeField.FocusX, point.x).with(ReframeField.FocusY, point.y)
            .copy(blur = if (blur == 0f) .45f else blur)
    }

    fun toJson() = JSONObject().also { json ->
        if (cropFit) json.put("cropFit", true)
        for (field in ReframeField.entries) json.put(field.name, get(field).toDouble())
    }

    companion object {
        fun fromJson(json: JSONObject): ClipReframe = ReframeField.entries.fold(ClipReframe(cropFit = json.optBoolean("cropFit", false))) { reframe, field ->
            reframe.with(field, json.optDouble(field.name, field.default.toDouble()).toFloat())
        }
    }
}

internal enum class ReframeField(
    override val label: Int, val range: ClosedFloatingPointRange<Float>, override val default: Float,
) : NumericAnimationProperty {
    PanX(R.string.reframe_pan_x, 0f..1f, .5f),
    PanY(R.string.reframe_pan_y, 0f..1f, .5f),
    Roll(R.string.reframe_roll, -180f..180f, 0f),
    Width(R.string.reframe_width, .05f..1f, 1f),
    Height(R.string.reframe_height, .05f..1f, 1f),
    Zoom(R.string.reframe_zoom, 1f..6f, 1f),
    Blur(R.string.reframe_blur, 0f..1f, 0f),
    Radius(R.string.reframe_radius, .03f..1f, .24f),
    FocusX(R.string.reframe_focus_x, 0f..1f, .5f),
    FocusY(R.string.reframe_focus_y, 0f..1f, .5f);

    override val key get() = "Reframe.$name"
    override fun normalized(value: Float) = if (value.isFinite()) value.coerceIn(range) else default

    companion object {
        fun framing(cropFit: Boolean) = listOf(PanX, PanY, Zoom, Roll) + if (cropFit) listOf(Width, Height) else emptyList()
    }
}

internal data class CropFrame(
    val map: ClipPlacement, val width: Float, val height: Float, val travel: MaskUv, val fit: MaskUv,
)

/** Use the inverse of the renderer's viewfinder for grading guides and tracking. */
internal fun VideoClip.picturePlacement(localMs: Long, sourceAspect: Float, canvasAspect: Float): ClipPlacement {
    val transform = framingAt(localMs)
    val frame = reframeAt(localMs)?.frame(sourceAspect, canvasAspect) ?: return transform.placement(sourceAspect, canvasAspect)
    val placement = transform.placement(canvasAspect, canvasAspect)
    fun project(source: MaskUv): MaskUv {
        val p = frame.map.toSource(source)
        return placement.toCanvas(MaskUv(.5f + (p.x - .5f) * frame.fit.x, .5f + (p.y - .5f) * frame.fit.y))
    }
    val origin = project(MaskUv(0f, 0f))
    return ClipPlacement(project(MaskUv(.5f, .5f)), project(MaskUv(1f, 0f)) - origin, project(MaskUv(0f, 1f)) - origin)
}
