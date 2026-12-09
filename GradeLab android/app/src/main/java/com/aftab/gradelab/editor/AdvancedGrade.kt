package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.abs

internal enum class CurveShape { Mapping, Offset, Cyclic }

internal enum class CurveChannel(val label: Int, val shape: CurveShape = CurveShape.Mapping) {
    Master(R.string.curve_master), Red(R.string.curve_red), Green(R.string.curve_green), Blue(R.string.curve_blue),
    HueVsHue(R.string.curve_hue_hue, CurveShape.Cyclic),
    HueVsSaturation(R.string.curve_hue_sat, CurveShape.Cyclic),
    HueVsLuma(R.string.curve_hue_luma, CurveShape.Cyclic),
    LumaVsSaturation(R.string.curve_luma_sat, CurveShape.Offset),
    SaturationVsSaturation(R.string.curve_sat_sat),
    SaturationVsLuma(R.string.curve_sat_luma, CurveShape.Offset);

    val neutral get() = ToneCurve.neutral(shape)
}

internal data class ToneCurvePoint(val x: Float, val y: Float)

@ConsistentCopyVisibility
internal data class ToneCurve private constructor(
    private val anchors: List<ToneCurvePoint>,
    val shape: CurveShape = CurveShape.Mapping,
    private val blend: Blend? = null,
) {
    private data class Blend(val from: ToneCurve, val to: ToneCurve, val fraction: Float) {
        fun sample(input: Float): Float {
            val start = from.sample(input)
            return start + (to.sample(input) - start) * fraction
        }
    }

    val points: List<ToneCurvePoint> by lazy {
        if (blend == null) anchors else (blend.from.points + blend.to.points).map { it.x }.distinct().sorted()
            .map { ToneCurvePoint(it, blend.sample(it)) }
    }
    val isIdentity: Boolean =
        if (blend == null) anchors.all { neutralAt(it.x) == it.y } else blend.from.isIdentity && blend.to.isIdentity

    fun neutralAt(x: Float) = if (shape == CurveShape.Mapping) x else .5f

    fun blend(to: ToneCurve, fraction: Float): ToneCurve =
        if (this == to) this else ToneCurve(emptyList(), shape, Blend(this, to, fraction))

    fun authored(): ToneCurve = if (blend == null) this else fromPoints(points, shape)

    fun addPoint(point: ToneCurvePoint): Pair<ToneCurve, Int> {
        val x = point.x.coerceIn(0f, if (shape == CurveShape.Cyclic) .999999f else 1f)
        val nearest = points.indices.minByOrNull { abs(points[it].x - x) }
        if (nearest != null && abs(points[nearest].x - x) < PointSpacing) return movePoint(nearest, point) to nearest
        val index = points.indexOfFirst { it.x > x }.takeIf { it >= 0 } ?: points.size
        val updated = points.toMutableList().apply { add(index, ToneCurvePoint(x, point.y.coerceIn(0f, 1f))) }
        return ToneCurve(updated, shape) to index
    }

    fun movePoint(index: Int, point: ToneCurvePoint): ToneCurve {
        val x = if (canRemovePoint(index)) {
            val left = points.getOrNull(index - 1)?.x ?: -PointSpacing
            val right = points.getOrNull(index + 1)?.x ?: (1f + PointSpacing)
            val spacing = minOf(PointSpacing, (right - left) * 0.25f)
            point.x.coerceIn(left + spacing, right - spacing).coerceIn(0f, if (shape == CurveShape.Cyclic) .999999f else 1f)
        } else points[index].x
        val updated = points.toMutableList().apply { this[index] = ToneCurvePoint(x, point.y.coerceIn(0f, 1f)) }
        return ToneCurve(updated, shape)
    }

    fun canRemovePoint(index: Int) =
        if (shape == CurveShape.Cyclic) index in points.indices else index in 1 until points.lastIndex

    fun removePoint(index: Int) =
        if (canRemovePoint(index)) ToneCurve(points.toMutableList().apply { removeAt(index) }, shape) else this

    fun sample(input: Float): Float {
        blend?.let { return it.sample(input) }
        if (points.isEmpty()) return neutralAt(input)
        if (points.size == 1) return points.first().y
        if (shape == CurveShape.Cyclic && (input < points.first().x || input > points.last().x)) {
            val first = points.first()
            val last = points.last()
            val query = if (input < first.x) input + 1f else input
            val fraction = ((query - last.x) / (1f + first.x - last.x)).coerceIn(0f, 1f)
            return last.y + (first.y - last.y) * fraction
        }
        if (input <= 0f) return points.first().y
        if (input >= 1f) return points.last().y
        val match = points.binarySearchBy(input) { it.x }
        if (match >= 0) return points[match].y
        val i = -match - 2
        val width = points[i + 1].x - points[i].x
        val t = (input - points[i].x) / width
        val start = points[i].y
        val end = points[i + 1].y
        val delta = end - start
        val slope = delta / width
        val m0 = if (i == 0) delta else tangent(slopeAt(i - 1), slope) * width
        val m1 = if (i + 2 == points.size) delta else tangent(slope, slopeAt(i + 1)) * width
        return (start + t * (m0 + t * ((3 * delta - 2 * m0 - m1) + t * (m0 + m1 - 2 * delta))))
            .coerceIn(minOf(start, end), maxOf(start, end))
    }

    private fun slopeAt(index: Int): Float {
        val start = points[index]
        val end = points[index + 1]
        return (end.y - start.y) / (end.x - start.x)
    }

    private fun tangent(before: Float, after: Float) =
        if (before * after <= 0f) 0f else 2f * before * after / (before + after)

    companion object {
        private const val PointSpacing = 0.01f
        private const val MinimumSegmentWidth = 0.000001f
        val neutral = ToneCurve(listOf(ToneCurvePoint(0f, 0f), ToneCurvePoint(1f, 1f)))
        private val offset = ToneCurve(listOf(ToneCurvePoint(0f, .5f), ToneCurvePoint(1f, .5f)), CurveShape.Offset)
        private val cyclic = ToneCurve(emptyList(), CurveShape.Cyclic)

        fun neutral(shape: CurveShape): ToneCurve = when (shape) {
            CurveShape.Mapping -> neutral
            CurveShape.Offset -> offset
            CurveShape.Cyclic -> cyclic
        }

        fun fromPoints(points: List<ToneCurvePoint>, shape: CurveShape = CurveShape.Mapping): ToneCurve {
            val defaults = neutral(shape)
            val sorted = mutableListOf<ToneCurvePoint>()
            if (shape != CurveShape.Cyclic) sorted += points.firstOrNull { it.x == 0f } ?: defaults.points.first()
            for (point in points.sortedBy { it.x }) {
                if (point.x - (sorted.lastOrNull()?.x ?: -1f) >= MinimumSegmentWidth && 1f - point.x >= MinimumSegmentWidth) {
                    sorted += point
                }
            }
            if (shape != CurveShape.Cyclic) sorted += points.firstOrNull { it.x == 1f } ?: defaults.points.last()
            return ToneCurve(sorted, shape)
        }
    }
}

internal enum class WheelRange(val label: Int) {
    Shadows(R.string.shadows), Midtones(R.string.midtones), Highlights(R.string.highlights), Offset(R.string.offset),
}

internal data class WheelGrade(val hue: Float = 0f, val strength: Float = 0f, val brightness: Float = 0f)

internal enum class HueBand(val label: Int, val center: Float) {
    Red(R.string.curve_red, 0f), Orange(R.string.hue_orange, 30f), Yellow(R.string.hue_yellow, 60f),
    Green(R.string.curve_green, 120f), Cyan(R.string.hue_cyan, 180f), Blue(R.string.curve_blue, 240f),
    Purple(R.string.hue_purple, 270f), Magenta(R.string.hue_magenta, 300f),
}

internal data class HslGrade(val hue: Float = 0f, val saturation: Float = 0f, val luminance: Float = 0f) {
    val isNeutral get() = abs(hue) + abs(saturation) + abs(luminance) == 0f
}

internal data class AdvancedGrade(
    val curves: Map<CurveChannel, ToneCurve> = emptyMap(),
    val wheels: Map<WheelRange, WheelGrade> = emptyMap(),
    val hsl: Map<HueBand, HslGrade> = emptyMap(),
) {
    fun withCurve(channel: CurveChannel, curve: ToneCurve) =
        copy(curves = if (curve == channel.neutral) curves - channel else curves + (channel to curve))

    fun withWheel(range: WheelRange, wheel: WheelGrade) =
        copy(wheels = if (wheel == WheelGrade()) wheels - range else wheels + (range to wheel))

    fun withHsl(band: HueBand, value: HslGrade) =
        copy(hsl = if (value.isNeutral) hsl - band else hsl + (band to value))
}
