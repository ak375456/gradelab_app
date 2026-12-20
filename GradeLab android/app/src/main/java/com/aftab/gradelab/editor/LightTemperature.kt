package com.aftab.gradelab.editor

import kotlin.math.pow

internal fun warmthKelvin(warmth: Float) = 6500f - warmth.coerceIn(-1f, 1f) * (if (warmth < 0f) 8500f else 5000f)

// Planckian locus in CIE xy, transformed to linear Rec.709. Same neutral as iOS.
private fun radiator(kelvin: Float): DoubleArray {
    val t = kelvin.toDouble().coerceIn(1667.0, 15000.0)
    val x = if (t <= 4000) ((-0.2661239e9 / t - 0.2343589e6) / t + 0.8776956e3) / t + 0.179910
        else ((-3.0258469e9 / t + 2.1070379e6) / t + 0.2226347e3) / t + 0.240390
    val y = when {
        t <= 2222 -> ((-1.1063814 * x - 1.34811020) * x + 2.18555832) * x - 0.20219683
        t <= 4000 -> ((-0.9549476 * x - 1.37418593) * x + 2.09137015) * x - 0.16748867
        else -> ((3.0817580 * x - 5.87338670) * x + 3.75112997) * x - 0.37001483
    }
    val xx = x / y
    val z = (1 - x - y) / y
    return doubleArrayOf(
        maxOf(.004, 3.2404542 * xx - 1.5371385 - .4985314 * z),
        maxOf(.004, -.969266 * xx + 1.8760108 + .041556 * z),
        maxOf(.004, .0556434 * xx - .2040259 + 1.0572252 * z),
    )
}

private val neutralRadiator = radiator(6500f)

internal fun lightColor(kelvin: Float, tint: Float = 0f, filter: Int = -1, hdr: Boolean = false): FloatArray {
    val rgb = radiator(kelvin)
    for (i in 0..2) {
        val channel = (filter ushr (16 - i * 8) and 255) / 255.0
        val linear = if (channel <= .04045) channel / 12.92 else ((channel + .055) / 1.055).pow(2.4)
        rgb[i] *= linear * 2.0.pow(tint * (if (i == 1) -.5 else .35)) / neutralRadiator[i]
    }
    val luma = rgb[0] * .2126 + rgb[1] * .7152 + rgb[2] * .0722
    if (luma <= 1e-8) return FloatArray(3)
    val (r, g, b) = FloatArray(3) { minOf(4.0, rgb[it] / luma).toFloat() }
    return if (!hdr) floatArrayOf(r, g, b) else floatArrayOf(
        .627404f * r + .329283f * g + .043313f * b,
        .069097f * r + .919540f * g + .011362f * b,
        .016391f * r + .088013f * g + .895595f * b,
    )
}

internal fun swatchChannel(linear: Float): Float = if (linear <= .0031308f) linear * 12.92f
    else (1.055f * linear.pow(1f / 2.4f) - .055f).coerceIn(0f, 1f)
