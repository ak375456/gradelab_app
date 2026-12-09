package com.aftab.gradelab.editor

import kotlin.math.abs
import kotlin.math.roundToInt

/** Estimate motion in both directions on luma, then warp both full-color pictures toward the requested time. */
internal class OpticalFlow(
    first: IntArray, second: IntArray, private val width: Int, private val height: Int,
    quality: OpticalFlowQuality = OpticalFlowQuality.Preview,
    private val localDepthGrid: Boolean = false,
) {
    private val high = quality == OpticalFlowQuality.High
    private val divisor = when {
        localDepthGrid || minOf(width, height) < 32 -> 1
        high -> 2
        else -> 4
    }
    private val forward: Field
    private val backward: Field

    init {
        val a = luma(first)
        val b = luma(second)
        forward = estimate(a, b)
        backward = estimate(b, a)
    }

    val usable = forward.error + backward.error <= 64f
    val fieldWidth get() = forward.columns
    val fieldHeight get() = forward.rows
    val step get() = forward.step

    fun consistentDisplacements(): List<MaskUv?> = List(fieldWidth * fieldHeight) { index ->
        val x = (index % fieldWidth + .5f) * step
        val y = (index / fieldWidth + .5f) * step
        val dx = forward.dx[index]
        val dy = forward.dy[index]
        val bx = ((x + dx) / step).toInt().coerceIn(0, fieldWidth - 1)
        val by = ((y + dy) / step).toInt().coerceIn(0, fieldHeight - 1)
        val inverse = by * fieldWidth + bx
        if (!usable || forward.texture[index] < 5 || forward.confidence[index] < .33f ||
            backward.confidence[inverse] < .33f || abs(dx + backward.dx[inverse]) + abs(dy + backward.dy[inverse]) > 4f) null
        else MaskUv(dx, dy)
    }

    fun reliableMatches(): List<MotionMatch> = buildList {
        for (row in 0 until fieldHeight) for (column in 0 until fieldWidth) {
            val index = row * fieldWidth + column
            if (forward.confidence[index] < .42f || forward.texture[index] < 13) continue
            val x = (column + .5) * step
            val y = (row + .5) * step
            if (x >= width - step * .35 || y >= height - step * .35 || x < step * .35 || y < step * .35) continue
            val dx = forward.dx[index].toDouble()
            val dy = forward.dy[index].toDouble()
            val bx = ((x + dx) / step).toInt().coerceIn(0, fieldWidth - 1)
            val by = ((y + dy) / step).toInt().coerceIn(0, fieldHeight - 1)
            val inverse = by * fieldWidth + bx
            if (x + dx !in 0.0..<width.toDouble() || y + dy !in 0.0..<height.toDouble()) continue
            if (backward.confidence[inverse] < .35f) continue
            val rx = dx + backward.dx[inverse]
            val ry = dy + backward.dy[inverse]
            val tolerance = 4.0 + .12 * kotlin.math.hypot(dx, dy)
            if (rx * rx + ry * ry > tolerance * tolerance) continue
            add(MotionMatch((x - width * .5) / height, (y - height * .5) / height, dx / height, dy / height))
        }
    }

    /** Full-resolution displacement and confidence packed into the RGB channels. */
    fun packedField(reversed: Boolean): IntArray {
        val field = if (reversed) backward else forward
        return IntArray(field.dx.size) {
            val x = (128 + field.dx[it].roundToInt()).coerceIn(0, 255)
            val y = (128 + field.dy[it].roundToInt()).coerceIn(0, 255)
            (255 shl 24) or (x shl 16) or (y shl 8) or (field.confidence[it] * 255).roundToInt()
        }
    }

    private data class Plane(val width: Int, val height: Int, val luma: IntArray) {
        operator fun get(x: Int, y: Int) = luma[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

        fun half(): Plane {
            val w = (width / 2).coerceAtLeast(1)
            val h = (height / 2).coerceAtLeast(1)
            return Plane(w, h, IntArray(w * h) { i ->
                val x = i % w * 2
                val y = i / w * 2
                (get(x, y) + get(x + 1, y) + get(x, y + 1) + get(x + 1, y + 1)) / 4
            })
        }
    }

    private fun luma(pixels: IntArray): Plane {
        val w = (width / divisor).coerceAtLeast(1)
        val h = (height / divisor).coerceAtLeast(1)
        return Plane(w, h, IntArray(w * h) { i ->
            val x = i % w * divisor
            val y = i / w * divisor
            var sum = 0
            for (dy in 0 until divisor) for (dx in 0 until divisor) {
                val color = pixels[(y + dy) * width + x + dx]
                sum += ((color shr 16 and 255) * 54 + (color shr 8 and 255) * 183 + (color and 255) * 19) ushr 8
            }
            sum / (divisor * divisor)
        })
    }

    private class Field(val columns: Int, val rows: Int, val step: Int) {
        val dx = FloatArray(columns * rows)
        val dy = FloatArray(columns * rows)
        val confidence = FloatArray(columns * rows)
        val texture = IntArray(columns * rows)
        var error = 0f
    }

    private fun estimate(first: Plane, second: Plane): Field {
        val step = if (localDepthGrid) 8 else if (divisor == 1) 4 else 10
        val coarseScale = if (high && divisor > 1) 8 else 4
        val midA = first.half()
        val midB = second.half()
        val roughA = midA.half().let { if (coarseScale == 8) it.half() else it }
        val roughB = midB.half().let { if (coarseScale == 8) it.half() else it }
        val field = Field((first.width + step - 1) / step, (first.height + step - 1) / step, step * divisor)
        for (row in 0 until field.rows) for (col in 0 until field.columns) {
            val x = (col * step + step / 2).coerceAtMost(first.width - 1)
            val y = (row * step + step / 2).coerceAtMost(first.height - 1)
            var dx = 0
            var dy = 0
            var best = Int.MAX_VALUE
            if (roughA.width >= 6 && roughA.height >= 6) {
                for (i in -5..5) for (j in -5..5) {
                    val score = match(roughA, roughB, x / coarseScale, y / coarseScale, j, i, 2) + 2 * (abs(i) + abs(j))
                    if (score < best) {
                        best = score
                        dx = j * coarseScale
                        dy = i * coarseScale
                    }
                }
            }
            if (high && divisor > 1) {
                // Resolve the coarse peak at half resolution before the fine search.
                // A large displacement can land outside the fine window otherwise.
                val mx = dx / 2
                val my = dy / 2
                best = Int.MAX_VALUE
                for (i in my - 3..my + 3) for (j in mx - 3..mx + 3) {
                    val error = match(midA, midB, x / 2, y / 2, j, i, 2) + abs(i) + abs(j)
                    if (error < best) {
                        best = error
                        dx = j * 2
                        dy = i * 2
                    }
                }
            }
            val cx = dx
            val cy = dy
            best = Int.MAX_VALUE
            var residual = 0
            val refine = if (high) 5 else 3
            for (i in cy - refine..cy + refine) for (j in cx - refine..cx + refine) {
                val error = match(first, second, x, y, j, i, 2)
                val score = error + 2 * (abs(i) + abs(j))
                if (score < best) {
                    best = score
                    dx = j
                    dy = i
                    residual = error
                }
            }
            val index = row * field.columns + col
            fun subpixel(before: Int, after: Int): Float {
                val curve = before + after - 2 * residual
                return if (curve > 0) ((before - after) / (2f * curve)).coerceIn(-.5f, .5f) else 0f
            }
            val fx = if (high) subpixel(match(first, second, x, y, dx - 1, dy, 2),
                match(first, second, x, y, dx + 1, dy, 2)) else 0f
            val fy = if (high) subpixel(match(first, second, x, y, dx, dy - 1, 2),
                match(first, second, x, y, dx, dy + 1, 2)) else 0f
            field.dx[index] = (dx + fx) * divisor
            field.dy[index] = (dy + fy) * divisor
            field.confidence[index] = 1f / (1f + residual / 150f)
            val center = first[x, y]
            field.texture[index] = (abs(first[x - 2, y] - center) + abs(first[x + 2, y] - center) +
                abs(first[x, y - 2] - center) + abs(first[x, y + 2] - center)) / 4
            field.error += residual / 25f
        }
        field.error /= field.dx.size
        return field
    }

    private fun match(a: Plane, b: Plane, x: Int, y: Int, dx: Int, dy: Int, radius: Int): Int {
        var cost = 0
        for (j in -radius..radius) for (i in -radius..radius) {
            cost += abs(a[x + i, y + j] - b[x + i + dx, y + j + dy])
        }
        return cost
    }
}
