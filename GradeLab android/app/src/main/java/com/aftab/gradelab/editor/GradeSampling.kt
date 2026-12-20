package com.aftab.gradelab.editor

import kotlin.math.abs

internal sealed interface GradeSampleTarget {
    data object Cutout : GradeSampleTarget
    data class Curve(val channel: CurveChannel, val maskId: String? = null) : GradeSampleTarget
    data class Warp(val plane: WarpPlane) : GradeSampleTarget
    data class Qualifier(val maskId: String) : GradeSampleTarget
}

internal data class GradeColorSample(val hue: Float, val saturation: Float, val luma: Float, val rgb: Int? = null) {
    fun inPlane(plane: WarpPlane) = when (plane) {
        WarpPlane.HueSaturation -> MaskUv(hue, saturation)
        WarpPlane.ChromaLuma -> MaskUv(saturation, luma)
    }

    companion object {
        fun fromColor(red: Float, green: Float, blue: Float): GradeColorSample {
            val maximum = maxOf(red, green, blue)
            val minimum = minOf(red, green, blue)
            val chroma = maximum - minimum
            val lightness = (maximum + minimum) / 2
            val sector = if (chroma <= .0001f) 0f else when (maximum) {
                red -> (green - blue) / chroma
                green -> (blue - red) / chroma + 2f
                else -> (red - green) / chroma + 4f
            }
            fun channel(v: Float) = (v.coerceIn(0f, 1f) * 255 + .5f).toInt()
            return GradeColorSample(
                (sector / 6f + 1f) % 1f,
                if (chroma <= .0001f) 0f else (chroma / (1f - abs(2f * lightness - 1f))).coerceIn(0f, 1f),
                .2126f * red + .7152f * green + .0722f * blue,
                (channel(red) shl 16) or (channel(green) shl 8) or channel(blue),
            )
        }
    }
}

internal fun ToneCurve.anchorHue(hue: Float): ToneCurve {
    val anchors = listOf(-.055f, 0f, .055f).map { offset ->
        val x = (hue + offset + 1f) % 1f
        ToneCurvePoint(x, sample(x))
    }.filter { candidate ->
        points.none { abs(it.x - candidate.x) < .018f || abs(it.x - candidate.x) > .982f }
    }
    if (anchors.isEmpty()) return this
    return ToneCurve.fromPoints(points + anchors, shape)
}
