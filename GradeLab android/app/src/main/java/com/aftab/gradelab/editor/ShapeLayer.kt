package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.roundToInt

internal enum class ShapeKind(val label: Int, val symbol: String) {
    Rectangle(R.string.mask_rectangle, "▢"),
    Ellipse(R.string.mask_ellipse, "○"),
    Triangle(R.string.shape_triangle, "△"),
    Star(R.string.shape_star, "☆"),
    Polygon(R.string.shape_polygon, "⬡"),
    Arrow(R.string.shape_arrow, "➜"),
    Line(R.string.shape_line, "━"),
}

internal enum class ShapeField(
    override val label: Int, val range: ClosedFloatingPointRange<Float>, override val default: Float,
) : NumericAnimationProperty {
    Width(R.string.shape_width, .005f..2f, .3f),
    Height(R.string.shape_height, .005f..2f, .3f),
    Corner(R.string.text_roundness, 0f..1f, 0f),
    Points(R.string.shape_points, 3f..20f, 5f),
    Inner(R.string.shape_inner_radius, 0.05f..0.95f, .5f),
    X(R.string.framing_x, -1f..2f, .5f),
    Y(R.string.framing_y, -1f..2f, .5f),
    Scale(R.string.text_scale, .05f..6f, 1f),
    ScaleX(R.string.text_scale_x, .1f..6f, 1f),
    ScaleY(R.string.text_scale_y, .1f..6f, 1f),
    Rotation(R.string.text_rotation, -720f..720f, 0f),
    AnchorX(R.string.text_pivot_x, 0f..1f, .5f),
    AnchorY(R.string.text_pivot_y, 0f..1f, .5f),
    Opacity(R.string.text_opacity, 0f..1f, 1f),
    FillOpacity(R.string.text_fill_opacity, 0f..1f, 1f),
    Angle(R.string.text_gradient_angle, -180f..180f, 90f),
    Stroke(R.string.text_stroke_width, 0f..64f, 0f),
    ShadowOpacity(R.string.text_shadow_opacity, 0f..1f, 0f),
    ShadowBlur(R.string.text_shadow_radius, 0f..100f, 8f),
    ShadowX(R.string.text_shadow_x, -150f..150f, 0f),
    ShadowY(R.string.text_shadow_y, -150f..150f, 4f),
    GlowOpacity(R.string.text_glow_opacity, 0f..1f, 0f),
    GlowRadius(R.string.text_glow_radius, 0f..100f, 12f);

    override val key get() = "Shape.$name"
    override fun normalized(value: Float) = value.coerceIn(range).let { if (this == Points) it.roundToInt().toFloat() else it }
}

internal enum class ShapeInk(override val label: Int, override val argb: Int) : ColorAnimationProperty {
    Fill(R.string.text_fill_color, 0xFF29B8FF.toInt()),
    GradientStart(R.string.text_gradient_start, 0xFF29B8FF.toInt()),
    GradientEnd(R.string.text_gradient_end, 0xFF9D60FF.toInt()),
    Stroke(R.string.text_stroke_color, 0xFF000000.toInt()),
    Shadow(R.string.text_shadow_color, 0xFF000000.toInt()),
    Glow(R.string.text_glow_color, -1);

    override val key get() = "ShapeColor.$name"
}

internal data class ShapeLayer(
    val kind: ShapeKind = ShapeKind.Rectangle,
    val gradient: Boolean = false,
    val lockAspect: Boolean = true,
    val blend: VisualBlend = VisualBlend.Normal,
    val fields: Map<ShapeField, Float> = emptyMap(),
    val inks: Map<ShapeInk, Int> = emptyMap(),
) {
    operator fun get(field: ShapeField) = fields[field] ?: field.default
    operator fun get(ink: ShapeInk) = inks[ink] ?: ink.argb

    fun with(field: ShapeField, value: Float): ShapeLayer {
        val number = field.normalized(value)
        return copy(fields = if (number == field.default) fields - field else fields + (field to number))
    }

    fun with(ink: ShapeInk, color: Int): ShapeLayer =
        copy(inks = if (color == ink.argb) inks - ink else inks + (ink to color))

    companion object {
        fun create(kind: ShapeKind) = when (kind) {
            ShapeKind.Line -> ShapeLayer(kind).with(ShapeField.Width, .6f).with(ShapeField.Height, .014f)
            ShapeKind.Arrow -> ShapeLayer(kind).with(ShapeField.Width, .36f).with(ShapeField.Height, .22f)
            else -> ShapeLayer(kind)
        }
    }
}

internal fun VideoClip.shapeAt(timeMs: Long): ShapeLayer? {
    var result = shapeLayer ?: return null
    val time = sourceTimeAt(timeMs)
    for (property in animation.tracks.keys) {
        when (property) {
            is ShapeField -> animation.value(property, time)?.let { result = result.with(property, it) }
            is ShapeInk -> animation.value(property, time)?.let { result = result.with(property, it) }
            else -> Unit
        }
    }
    return result
}
