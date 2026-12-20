package com.aftab.gradelab.editor

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** Compact measurements only. The imported image never becomes a project dependency. */
internal data class CinemaDNA(
    val zones: List<List<Float>>,
    val anchors: List<Float>,
    val lift: List<Float>,
    val palette: List<Int>,
    val color: Float = .8f,
    val contrast: Float = .6f,
    val atmosphere: Float = .9f,
    val protectSkin: Float = .75f,
) {
    fun tint(index: Int) = FloatArray(4) { c ->
        val mean = (zones[0][c] + zones[1][c] + zones[2][c]) / 3f
        if (c == 3) zones[index][c] * color else mean * color + (zones[index][c] - mean) * atmosphere
    }

    fun json(): JSONObject = JSONObject()
        .put("zones", JSONArray(zones.flatten())).put("anchors", JSONArray(anchors))
        .put("lift", JSONArray(lift)).put("palette", JSONArray(palette))
        .put("controls", JSONArray(listOf(color, contrast, atmosphere, protectSkin)))

    companion object {
        fun read(json: JSONObject?): CinemaDNA? {
            if (json == null) return null
            fun values(key: String, size: Int, bounds: ClosedFloatingPointRange<Float>): List<Float>? {
                val array = json.optJSONArray(key)?.takeIf { it.length() == size } ?: return null
                return List(size) { array.optDouble(it).toFloat().takeIf { v -> v in bounds } ?: return null }
            }
            val zones = values("zones", 12, -1f..1f) ?: return null
            val anchors = values("anchors", 3, 0f..1f) ?: return null
            val lift = values("lift", 3, -.15f.. .15f) ?: return null
            val palette = values("palette", 5, 0f..16777215f) ?: return null
            val controls = values("controls", 4, 0f..1f) ?: return null
            return CinemaDNA(zones.chunked(4), anchors, lift, palette.map { it.toInt() },
                controls[0], controls[1], controls[2], controls[3])
        }

        fun autoGrade(pixels: IntArray, name: String): AdjustmentLayer? {
            val bands = profile(pixels) ?: return null
            val low = bands.first().y
            val high = bands.last().y
            val (red, green, blue) = List(3) { channel ->
                (1..3).sumOf { bands[it].chroma[channel].toDouble() }.toFloat() / 3f
            }
            val spread = bands.map { it.spread }.average().toFloat()
            val neutral = (1f - spread / .35f).coerceAtLeast(0f)
            val lift = ((.95f - high) * 2).coerceIn(0f, .8f)
            return AdjustmentLayer(name,
                exposure = ((.45f - bands[2].y) * 2.2f).coerceIn(-.65f, lift),
                contrast = ((.62f - (high - low)) * 55).coerceIn(-12f, minOf(24f, low * 100)),
                temperature = (blue - red) * 120 * neutral,
                tint = (green - (red + blue) / 2) * 110 * neutral,
                saturation = ((.22f - spread) * 100).coerceIn(-10f, 18f))
        }

        fun match(source: IntArray, reference: IntArray): CinemaDNA? {
            val a = profile(source) ?: return null
            val b = profile(reference) ?: return null
            val zones = listOf(0, 2, 4).map { i ->
                val chroma = List(3) { c -> (b[i].chroma[c] - a[i].chroma[c]) * .65f }
                val magnitude = chroma.maxOf { abs(it) }.coerceAtLeast(.14f)
                val saturation = (b[i].spread - a[i].spread) / (a[i].spread + .10f)
                chroma.map { it * (.14f / magnitude) } + saturation.coerceIn(-.85f, .65f)
            }
            val mid = a[2].y.coerceIn(.2f, .8f)
            val anchors = listOf(minOf(mid - .12f, a[0].y), mid, maxOf(mid + .12f, a[4].y))
            val bias = (b[2].y - a[2].y) * .70f
            fun shift(i: Int) = (b[i].y - a[i].y - bias).coerceIn(-.14f, .14f)
            val center = shift(2)
            val lift = listOf(minOf(shift(0), center + .8f * (mid - anchors[0])),
                center, maxOf(shift(4), center - .8f * (anchors[2] - mid)))
            return CinemaDNA(zones, anchors, lift, b.map { it.swatch })
        }

        private data class Band(val y: Float, val chroma: List<Float>, val spread: Float, val swatch: Int)

        // As in CinemaDNA.swift, split the luma histogram into equal-population bands.
        private fun profile(pixels: IntArray): List<Band>? {
            val histogram = IntArray(256)
            val sums = Array(256) { FloatArray(4) }
            var count = 0
            for (p in pixels) {
                if (p ushr 24 < 128) continue
                val r = p ushr 16 and 255
                val g = p ushr 8 and 255
                val b = p and 255
                val peak = maxOf(r, g, b)
                if (peak <= 4) continue
                val bin = (.2126f * r + .7152f * g + .0722f * b).toInt().coerceAtMost(255)
                histogram[bin]++
                val sum = sums[bin]
                sum[0] += r.toFloat()
                sum[1] += g.toFloat()
                sum[2] += b.toFloat()
                sum[3] += (peak - minOf(r, g, b)).toFloat()
                count++
            }
            if (count < 5) return null
            var bin = 0
            var used = 0
            return List(5) { index ->
                val size = count * (index + 1) / 5 - count * index / 5
                var remaining = size
                val sum = FloatArray(4)
                while (remaining > 0) {
                    if (used == histogram[bin]) { bin++; used = 0; continue }
                    val take = minOf(remaining, histogram[bin] - used)
                    for (c in sum.indices) sum[c] += sums[bin][c] * (take.toFloat() / histogram[bin])
                    used += take
                    remaining -= take
                }
                val mean = sum.map { it / (size * 255f) }
                val y = mean[0] * .2126f + mean[1] * .7152f + mean[2] * .0722f
                val code = mean.take(3).fold(0) { rgb, v -> (rgb shl 8) or (v * 255).roundToInt() }
                Band(y, mean.take(3).map { it - y }, mean[3], code)
            }
        }
    }
}
