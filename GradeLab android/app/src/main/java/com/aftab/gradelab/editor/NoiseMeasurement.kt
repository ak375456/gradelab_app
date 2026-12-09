package com.aftab.gradelab.editor

import kotlin.math.abs
import kotlin.math.sqrt

internal data class NoiseMeasurement(val luma: Float, val chroma: Float) {
    fun suggestion() = listOf(
        FinishControl.NoiseLuma to (luma * 8f - 5f).coerceIn(0f, 70f),
        FinishControl.NoiseChroma to (chroma * 9f - 7f).coerceIn(0f, 86f),
        FinishControl.NoiseRadius to (maxOf(luma, chroma) * 3f + 19f).coerceIn(20f, 55f),
        FinishControl.NoiseDetail to 68f,
    )
}

/** Use quiet patches so an edge or a textured area is unlikely to be mistaken for noise. */
internal fun measureNoise(pixels: IntArray, width: Int, height: Int): NoiseMeasurement? {
    if (width < 12 || height < 12) return null
    val luma = FloatArray(pixels.size) { i ->
        val color = pixels[i]
        .2126f * (color ushr 16 and 255) + .7152f * (color ushr 8 and 255) + .0722f * (color and 255)
    }
    val red = FloatArray(pixels.size) { (pixels[it] ushr 16 and 255) - luma[it] }
    val blue = FloatArray(pixels.size) { (pixels[it] and 255) - luma[it] }
    data class Patch(val structure: Float, val luma: Float, val chroma: Float)
    val patches = ArrayList<Patch>()
    for (y in 1 until height - 9 step 9) for (x in 1 until width - 9 step 9) {
        var mean = 0f
        var structure = 0f
        var lumaEnergy = 0f
        var chromaEnergy = 0f
        for (dy in 0..7) for (dx in 0..7) {
            val i = (y + dy) * width + x + dx
            mean += luma[i]
            structure += abs(luma[i - 1] - luma[i + 1]) + abs(luma[i - width] - luma[i + width])
            fun highPass(c: FloatArray): Float {
                val residual = c[i] - (c[i - 1] + c[i + 1] + c[i - width] + c[i + width]) / 4f
                return residual * residual
            }
            lumaEnergy += highPass(luma)
            chromaEnergy += (highPass(red) + highPass(blue)) / 2f
        }
        if (mean / 64f in 12f..243f) {
            patches += Patch(structure / 128f, sqrt(lumaEnergy / 80f), sqrt(chromaEnergy / 80f))
        }
    }
    if (patches.size < 4) return null
    val quiet = patches.sortedBy { it.structure }.take(maxOf(4, patches.size / 4))
    return NoiseMeasurement(quiet.map { it.luma }.sorted()[quiet.size / 2],
        quiet.map { it.chroma }.sorted()[quiet.size / 2])
}
