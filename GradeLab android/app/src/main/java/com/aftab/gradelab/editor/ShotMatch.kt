package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow

internal enum class MatchMode(val label: Int) {
    Shot(R.string.match_shot), Look(R.string.match_look),
}

internal enum class MatchComponent(val label: Int) {
    Exposure(R.string.exposure), WhiteBalance(R.string.match_white_balance),
    Contrast(R.string.contrast), Tone(R.string.match_tonal_range),
    Saturation(R.string.saturation), Curve(R.string.match_tone_curve),
    ShadowColor(R.string.match_shadow_color), MidtoneColor(R.string.match_midtone_color),
    HighlightColor(R.string.match_highlight_color),
}

internal enum class MatchConfidence(val label: Int, val advice: Int? = null) {
    High(R.string.match_high), Medium(R.string.match_medium, R.string.match_check), Low(R.string.match_low, R.string.match_refine),
}

internal enum class MatchApplication(val label: Int) {
    Replace(R.string.match_replace), Add(R.string.match_add),
}

// Store only controls changed by the match, so removing it preserves unrelated edits.
internal data class SavedMatch(val before: GradeSettings, val after: GradeSettings) {
    fun restored(current: GradeSettings) = applying(current, before)
    fun applied(current: GradeSettings) = applying(current, after)

    private fun applying(current: GradeSettings, target: GradeSettings): GradeSettings {
        var grade = current
        for (key in Adjustment.entries) if (before[key] != after[key]) grade = grade.withAdjustment(key, target[key])
        val curve = CurveProperty(CurveChannel.Master)
        return if (curve.read(before) != curve.read(after)) curve.write(grade, curve.read(target)) else grade
    }

    companion object {
        fun capture(base: GradeSettings, result: GradeSettings): SavedMatch {
            val keys = Adjustment.entries.filter { base[it] != result[it] }
            val curve = CurveChannel.Master
            val changed = base.advanced.curves[curve] != result.advanced.curves[curve]
            fun snapshot(grade: GradeSettings) = GradeSettings(
                adjustments = grade.adjustments.filterKeys { it in keys },
                advanced = AdvancedGrade(curves = grade.advanced.curves.filterKeys { changed && it == curve }))
            return SavedMatch(snapshot(base), snapshot(result))
        }
    }
}

internal data class ShotProfile(
    val shadows: Float, val median: Float, val highlights: Float,
    val warm: Float, val tint: Float, val saturation: Float,
    val balance: Map<Adjustment, Float> = emptyMap(),
)

internal fun shotProfile(frames: List<IntArray>): ShotProfile? {
    if (frames.isEmpty()) return null
    val bins = IntArray(256)
    val sums = Array(3) { DoubleArray(4) }
    var total = 0
    var warm = 0.0
    var tint = 0.0
    var color = 0.0
    var neutralWeight = 0.0
    for (pixels in frames) for (argb in pixels) {
        val r = linearChannel(argb ushr 16 and 255)
        val g = linearChannel(argb ushr 8 and 255)
        val b = linearChannel(argb and 255)
        val luma = .2126f * r + .7152f * g + .0722f * b
        bins[(luma * 255).toInt().coerceIn(0, 255)]++
        val high = maxOf(r, g, b)
        val saturation = (high - minOf(r, g, b)) / high.coerceAtLeast(.015f)
        color += saturation
        // Soft-overlapping shadow, midtone and highlight statistics in stops.
        val level = kotlin.math.sqrt(luma) * 2f
        for (zone in sums.indices) {
            val w = (1f - abs(level - zone)).coerceAtLeast(0f) * (1f - .65f * saturation)
            if (w <= 0f) continue
            val sum = sums[zone]
            sum[0] += (log2((r + .035f) / (luma + .035f)) * w).toDouble()
            sum[1] += (log2((g + .035f) / (luma + .035f)) * w).toDouble()
            sum[2] += (log2((b + .035f) / (luma + .035f)) * w).toDouble()
            sum[3] += w.toDouble()
        }
        if (luma in 0.025f..0.85f) {
            val weight = (1f - saturation).pow(4)
            warm += ln((r + .035f) / (b + .035f)) * weight
            tint += ln((g + .035f) / ((r + b) * .5f + .035f)) * weight
            neutralWeight += weight
        }
        total++
    }
    if (total == 0) return null
    fun quantile(q: Float): Float {
        var accumulated = 0
        val target = (total * q).toInt().coerceAtLeast(1)
        for (bin in bins.indices) {
            accumulated += bins[bin]
            if (accumulated >= target) return (bin + .5f) / 255f
        }
        return 1f
    }
    val neutral = neutralWeight.coerceAtLeast(1.0)
    val balance = mutableMapOf<Adjustment, Float>()
    balanceRanges.values.forEachIndexed { index, axes ->
        val sum = sums[index]
        if (sum[3] > total * .01) axes.forEachIndexed { channel, axis ->
            balance[axis] = (sum[channel] / sum[3]).toFloat()
        }
    }
    return ShotProfile(quantile(.1f), quantile(.5f), quantile(.9f),
        (warm / neutral).toFloat(), (tint / neutral).toFloat(), (color / total).toFloat(), balance)
}

private val LinearSrgb = FloatArray(256) {
    val value = it / 255f
    if (value <= .04045f) value / 12.92f else ((value + .055f) / 1.055f).pow(2.4f)
}

internal fun linearChannel(value: Int) = LinearSrgb[value]

internal data class ShotMatchResult(
    val adjustments: Map<Adjustment, Float>,
    val tone: List<ToneCurvePoint>,
    val mode: MatchMode,
    val confidence: MatchConfidence = MatchConfidence.High,
) {
    fun applied(base: GradeSettings, components: Set<MatchComponent>, strength: Float): GradeSettings {
        var grade = base
        for ((control, delta) in adjustments) {
            val group = when (control) {
                Adjustment.Exposure -> MatchComponent.Exposure
                Adjustment.Temperature, Adjustment.Tint -> MatchComponent.WhiteBalance
                Adjustment.Contrast -> MatchComponent.Contrast
                Adjustment.Saturation -> MatchComponent.Saturation
                in balanceRanges.getValue(WheelRange.Shadows) -> MatchComponent.ShadowColor
                in balanceRanges.getValue(WheelRange.Midtones) -> MatchComponent.MidtoneColor
                in balanceRanges.getValue(WheelRange.Highlights) -> MatchComponent.HighlightColor
                else -> MatchComponent.Tone
            }
            if (group in components) grade = grade.withAdjustment(control, base[control] + delta * strength)
        }
        if (MatchComponent.Curve in components && tone.isNotEmpty()) {
            val original = base.advanced.curves[CurveChannel.Master] ?: ToneCurve.neutral
            val residual = ToneCurve.fromPoints(tone)
            val xValues = (original.points.map { it.x } + tone.map { it.x }).distinct().sorted()
            val blended = ToneCurve.fromPoints(xValues.map { x ->
                val signal = original.sample(x)
                ToneCurvePoint(x, (signal + (residual.sample(signal) - signal) * strength).coerceIn(0f, 1f))
            })
            grade = grade.copy(advanced = grade.advanced.withCurve(CurveChannel.Master, blended))
        }
        return grade
    }
}

internal fun solveShotMatch(current: ShotProfile, reference: ShotProfile, mode: MatchMode): ShotMatchResult {
    fun change(target: Float, input: Float) = log2((target + .012f) / (input + .012f))
    val exposure = change(reference.median, current.median)
    val authority = if (mode == MatchMode.Shot) 1f else .35f
    val shift = (exposure * authority).coerceIn(if (mode == MatchMode.Shot) -2f else -.6f,
        if (mode == MatchMode.Shot) 2f else .6f)
    val scale = 2f.pow(shift)
    val contrast = change(reference.highlights - reference.shadows, (current.highlights - current.shadows) * scale)
    val values = mutableMapOf(
        Adjustment.Exposure to shift,
        Adjustment.Temperature to ((reference.warm - current.warm) * 160f).coerceIn(-65f, 65f),
        Adjustment.Tint to ((current.tint - reference.tint) * 170f).coerceIn(-65f, 65f),
        Adjustment.Contrast to (contrast * 68f).coerceIn(-55f, 55f),
        Adjustment.Shadows to (change(reference.shadows, current.shadows * scale) * 27f).coerceIn(-45f, 45f),
        Adjustment.Highlights to (change(reference.highlights, current.highlights * scale) * 24f).coerceIn(-40f, 40f),
        Adjustment.Saturation to (((reference.saturation + .08f) / (current.saturation + .08f) - 1f) * 85f)
            .coerceIn(-55f, 60f),
    )
    val common = reference.balance.keys.intersect(current.balance.keys)
    for (axis in common) {
        val delta = reference.balance.getValue(axis) - current.balance.getValue(axis)
        values[axis] = (delta * 40f).coerceIn(-35f, 35f)
    }
    val divergence = maxOf(abs(exposure) / 4f, abs(contrast) / 5f,
        abs(current.saturation - reference.saturation), abs(current.warm - reference.warm) * .5f,
        abs(current.tint - reference.tint) * .5f)
    val confidence = when {
        current == reference -> MatchConfidence.High
        divergence >= .55f || current.highlights - current.shadows < .015f -> MatchConfidence.Low
        divergence >= .25f || common.size < 6 -> MatchConfidence.Medium
        else -> MatchConfidence.High
    }
    fun encoded(y: Float): Float = if (y < .018f) 4.5f * y else 1.099f * y.pow(.45f) - .099f
    val tone = listOf(current.shadows to reference.shadows, current.median to reference.median, current.highlights to reference.highlights)
        .mapNotNull { (source, target) ->
            val x = encoded((source * scale).coerceIn(0f, 1f))
            val desired = encoded(target.coerceIn(0f, 1f))
            if (x !in 0.02f..0.98f || abs(x - desired) < .003f) null
            else ToneCurvePoint(x, (x + (desired - x) * .55f).coerceIn(0f, 1f))
        }
    return ShotMatchResult(values, tone, mode, confidence)
}
