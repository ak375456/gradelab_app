package com.aftab.gradelab.editor

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal data class TrackingLuma(val width: Int, val height: Int, val pixels: ByteArray)

internal data class TrackingShift(
    val x: Int, val y: Int, val widthScale: Float = 1f, val heightScale: Float = 1f,
)

/** Correlates a textured portion of the original mask around the last accepted location. */
internal class MaskMatcher private constructor(
    private val width: Int,
    private val height: Int,
    private val center: MaskUv,
    private val xs: IntArray,
    private val ys: IntArray,
    private val reference: IntArray,
) {
    private val radius = (minOf(width, height) * 0.13f).roundToInt().coerceIn(5, 20)
    private val edge = radius * 2 + 1
    private val scores = FloatArray(edge * edge)

    fun match(frame: TrackingLuma, previous: TrackingShift, refineSize: Boolean = false): TrackingShift? {
        if (frame.width != width || frame.height != height) return null
        var best = -1f
        var bestX = 0
        var bestY = 0
        for (y in -radius..radius) {
            for (x in -radius..radius) {
                val dx = previous.x + x
                val dy = previous.y + y
                val point = MaskUv(center.x + dx.toFloat() / width, center.y + dy.toFloat() / height)
                val score = if (point.x in 0f..1f && point.y in 0f..1f) {
                    correlate(frame.pixels, dx, dy, previous.widthScale, previous.heightScale)
                } else -1f
                scores[(y + radius) * edge + x + radius] = score
                if (score > best) {
                    best = score
                    bestX = x
                    bestY = y
                }
            }
        }
        if (best < 0.78f) return null
        if ((abs(bestX) == radius || abs(bestY) == radius) && best < 0.93f) return null

        // Nearby samples can describe the same peak. A similarly strong peak
        // farther away means repeating texture or an ambiguous match.
        var alternate = -1f
        for (y in -radius..radius) {
            for (x in -radius..radius) {
                if (maxOf(abs(x - bestX), abs(y - bestY)) < 4) continue
                alternate = maxOf(alternate, scores[(y + radius) * edge + x + radius])
            }
        }
        if (best - alternate < 0.035f) return null
        val dx = previous.x + bestX
        val dy = previous.y + bestY
        if (!refineSize) return TrackingShift(dx, dy)
        // Prefer translation on near ties. Searching scale only around the accepted
        // peak keeps dense tracking cheap and avoids pumping on stationary frames.
        var refined = previous.copy(x = dx, y = dy)
        var peak = best + .005f
        for (sy in -2..2) for (sx in -2..2) {
            if (sx == 0 && sy == 0) continue
            val w = previous.widthScale * (1f + sx * .025f)
            val h = previous.heightScale * (1f + sy * .025f)
            for (y in dy - 1..dy + 1) for (x in dx - 1..dx + 1) {
                val score = correlate(frame.pixels, x, y, w, h)
                if (score > peak) {
                    refined = TrackingShift(x, y, w, h)
                    peak = score
                }
            }
        }
        return refined
    }

    fun matchSize(frame: TrackingLuma, previous: TrackingShift): TrackingShift? {
        if (frame.width != width || frame.height != height) return null
        var best = previous
        var score = -1f
        fun scoreAt(x: Int, y: Int, sx: Float, sy: Float): Float {
            if (center.x + x.toFloat() / width !in 0f..1f || center.y + y.toFloat() / height !in 0f..1f) return -1f
            return correlate(frame.pixels, x, y, sx, sy)
        }
        fun consider(x: Int, y: Int, sx: Float, sy: Float): Float {
            val candidate = scoreAt(x, y, sx, sy)
            if (candidate > score) {
                best = TrackingShift(x, y, sx, sy)
                score = candidate
            }
            return candidate
        }
        val scanRadius = radius / 2 * 2
        for (y in -scanRadius..scanRadius step 2) {
            for (x in -scanRadius..scanRadius step 2) {
                var peak = -1f
                for (sy in -1..1) for (sx in -1..1) {
                    peak = maxOf(peak, consider(previous.x + x, previous.y + y,
                        (previous.widthScale * (1f + .12f * sx)).coerceIn(.25f, 4f),
                        (previous.heightScale * (1f + .12f * sy)).coerceIn(.25f, 4f)))
                }
                scores[(y + radius) * edge + x + radius] = peak
            }
        }
        val coarse = best
        var alternate = -1f
        for (y in -scanRadius..scanRadius step 2) for (x in -scanRadius..scanRadius step 2) {
            if (maxOf(abs(previous.x + x - coarse.x), abs(previous.y + y - coarse.y)) >= 5) {
                alternate = maxOf(alternate, scores[(y + radius) * edge + x + radius])
            }
        }
        // Recheck the scale at nearby pixel positions. One pixel of translation can
        // otherwise bias the coarse result toward a different bounding-box size.
        for (y in -2..2) for (x in -2..2) for (sy in -2..2) for (sx in -2..2) {
            consider(coarse.x + x, coarse.y + y,
                (coarse.widthScale * (1f + .06f * sx)).coerceIn(.25f, 4f),
                (coarse.heightScale * (1f + .06f * sy)).coerceIn(.25f, 4f))
        }
        return best.takeIf { score >= .78f && score - alternate >= .035f }
    }

    private fun correlate(frame: ByteArray, dx: Int, dy: Int, sx: Float = 1f, sy: Float = 1f): Float {
        var count = 0
        var a = 0
        var b = 0
        var aa = 0
        var bb = 0
        var ab = 0
        val cx = center.x * width - .5f
        val cy = center.y * height - .5f
        for (index in reference.indices) {
            val x = xs[index] + dx + ((xs[index] - cx) * (sx - 1f)).roundToInt()
            val y = ys[index] + dy + ((ys[index] - cy) * (sy - 1f)).roundToInt()
            if (x < 0 || x >= width || y < 0 || y >= height) continue
            val first = reference[index]
            val second = frame[y * width + x].toInt() and 255
            ++count
            a += first
            b += second
            aa += first * first
            bb += second * second
            ab += first * second
        }
        if (count * 100 < reference.size * 87) return -1f
        val covariance = ab.toDouble() * count - a.toDouble() * b
        val refVariance = aa.toDouble() * count - a.toDouble() * a
        val nowVariance = bb.toDouble() * count - b.toDouble() * b
        if (refVariance <= 0 || nowVariance < 22.0 * count * count) return -1f
        return (covariance / sqrt(refVariance * nowVariance)).toFloat()
    }

    companion object {
        fun create(anchor: TrackingLuma, mask: LocalMask): MaskMatcher? {
            if (mask.shape == MaskShape.Gradient) return null
            val w = anchor.width
            val h = anchor.height
            val freehand = mask.shape == MaskShape.Freehand && mask.vertices.size >= 3
            val outline = if (freehand) mask.path.outline() else emptyList()
            val extent = if (freehand) .5f else .42f
            val rx = mask.scaledWidth * extent
            val ry = mask.scaledHeight * extent
            val corners = if (freehand) outline.map(mask::anchorOnSource) else listOf(
                mask.sourceAt(MaskUv(-rx, -ry)), mask.sourceAt(MaskUv(rx, -ry)),
                mask.sourceAt(MaskUv(-rx, ry)), mask.sourceAt(MaskUv(rx, ry)),
            )
            val left = floor(corners.minOf { it.x } * w).toInt().coerceIn(0, w - 1)
            val right = ceil(corners.maxOf { it.x } * w).toInt().coerceIn(0, w - 1)
            val top = floor(corners.minOf { it.y } * h).toInt().coerceIn(0, h - 1)
            val bottom = ceil(corners.maxOf { it.y } * h).toInt().coerceIn(0, h - 1)
            val step = ceil(sqrt((right - left + 1L) * (bottom - top + 1) / 550.0)).toInt().coerceAtLeast(1)
            val xs = mutableListOf<Int>()
            val ys = mutableListOf<Int>()
            val pixels = mutableListOf<Int>()
            for (y in top..bottom step step) {
                for (x in left..right step step) {
                    val local = mask.localAt(MaskUv((x + 0.5f) / w, (y + 0.5f) / h))
                    val u = abs(local.x / rx)
                    val v = abs(local.y / ry)
                    val inside = when {
                        freehand -> polygonDistance(outline, local.x / mask.scaledWidth + .5f, local.y / mask.scaledHeight + .5f) < 0f
                        mask.shape == MaskShape.Ellipse -> hypot(u, v) <= 1f
                        else -> maxOf(u, v) <= 1f
                    }
                    if (!inside) continue
                    xs.add(x)
                    ys.add(y)
                    pixels.add(anchor.pixels[y * w + x].toInt() and 255)
                }
            }
            if (pixels.size < 25) return null
            val mean = pixels.average()
            val variation = pixels.sumOf { (it - mean) * (it - mean) } / pixels.size
            if (variation < 42.0) return null
            return MaskMatcher(w, h, mask.center, xs.toIntArray(), ys.toIntArray(), pixels.toIntArray())
        }
    }
}
