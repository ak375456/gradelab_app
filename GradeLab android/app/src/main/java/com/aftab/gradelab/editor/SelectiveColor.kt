package com.aftab.gradelab.editor

import org.json.JSONArray
import kotlin.math.abs

internal data class SkinProtection(val amount: Float = 0f, val hue: Float = 22f, val width: Float = 22f) {
    fun json() = JSONArray(listOf(amount, hue, width))

    companion object {
        fun read(array: JSONArray?): SkinProtection? {
            if (array == null || array.length() != 3) return null
            val values = List(3) { array.optDouble(it).toFloat() }
            if (values[0] !in 0f..1f || values[1] !in 5f..45f || values[2] !in 6f..36f) return null
            return SkinProtection(values[0], values[1], values[2])
        }
    }
}

internal data class PaletteColor(
    val source: List<Float>, val hue: Float, val saturation: Float, val brightness: Float, val range: Float = .4f,
) {
    val target: List<Float> get() {
        fun component(offset: Float): Float {
            val k = (offset + hue / 60f) % 6f
            return brightness * (1f - saturation * minOf(k, 4f - k, 1f).coerceAtLeast(0f))
        }
        return listOf(component(5f), component(3f), component(1f))
    }

    fun delta(): FloatArray {
        val output = target
        val change = FloatArray(3) { output[it] - source[it] }
        return if (change.all { abs(it) < .00001f }) FloatArray(3) else change
    }

    fun json() = JSONArray(source + listOf(hue, saturation, brightness, range))

    companion object {
        fun read(array: JSONArray?): List<PaletteColor> {
            if (array == null || array.length() !in 1..5) return emptyList()
            return List(array.length()) { index ->
                val row = array.optJSONArray(index) ?: return emptyList()
                val values = List(7) { i ->
                    val value = row.optDouble(i).toFloat()
                    if (value !in 0f..(if (i == 3) 360f else 1f)) return emptyList()
                    value
                }
                PaletteColor(values.take(3), values[3], values[4], values[5], values[6])
            }
        }

        fun original(rgb: List<Float>): PaletteColor {
            val high = rgb.max()
            val chroma = high - rgb.min()
            val hue = when {
                chroma == 0f -> 0f
                high == rgb[0] -> (60f * (rgb[1] - rgb[2]) / chroma + 360f) % 360f
                high == rgb[1] -> 120f + 60f * (rgb[2] - rgb[0]) / chroma
                else -> 240f + 60f * (rgb[0] - rgb[1]) / chroma
            }
            return PaletteColor(rgb, hue, if (high == 0f) 0f else chroma / high, high)
        }

        private fun distanceSquared(a: FloatArray, b: FloatArray): Float {
            var total = 0f
            for (c in 0..2) {
                val d = a[c] - b[c]
                total += d * d
            }
            return total
        }

        // Weighted clustering over a bounded histogram. Ties use bin order for stable swatches.
        fun extract(pixels: IntArray, photo: Boolean): List<PaletteColor> {
            val bins = Array(4096) { FloatArray(4) }
            for (p in pixels) {
                if (p ushr 24 < 128) continue
                val r = p ushr 16 and 255
                val g = p ushr 8 and 255
                val b = p and 255
                val bin = bins[(r shr 4) * 256 + (g shr 4) * 16 + (b shr 4)]
                bin[0] += if (photo) SrgbTo709[r] else r / 255f
                bin[1] += if (photo) SrgbTo709[g] else g / 255f
                bin[2] += if (photo) SrgbTo709[b] else b / 255f
                bin[3]++
            }
            fun averages(sums: Array<FloatArray>) = sums.filter { it[3] > 0 }.onEach { bin ->
                for (c in 0..2) bin[c] /= bin[3]
            }
            val points = averages(bins)
            var centers = mutableListOf<FloatArray>()
            while (centers.size < 5) {
                var best = 0f
                var next: FloatArray? = null
                for (p in points) {
                    val d = centers.minOfOrNull { distanceSquared(it, p) } ?: 1f
                    if (d > .012f && p[3] * d > best) {
                        best = p[3] * d
                        next = p
                    }
                }
                centers.add(next ?: break)
            }
            if (centers.isEmpty()) return emptyList()
            repeat(5) {
                val sums = Array(centers.size) { FloatArray(4) }
                for (p in points) {
                    val sum = sums[centers.indices.minBy { distanceSquared(centers[it], p) }]
                    for (c in 0..2) sum[c] += p[c] * p[3]
                    sum[3] += p[3]
                }
                centers = averages(sums).toMutableList()
            }
            return centers.sortedBy { .2126f * it[0] + .7152f * it[1] + .0722f * it[2] }.map { original(it.take(3)) }
        }
    }
}
