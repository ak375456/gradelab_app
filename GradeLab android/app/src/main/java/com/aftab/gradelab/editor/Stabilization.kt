package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

internal enum class StabilizationPreset(val label: Int, val strength: Float, val maxCrop: Double) {
    PreserveFrame(R.string.stabilize_preserve, .65f, 1.12),
    Balanced(R.string.stabilize_balanced, .8f, 1.28),
    Strong(R.string.stabilize_strong, 1f, 1.45),
}

internal data class CameraSample(val ms: Long, val x: Double, val y: Double, val roll: Double, val segment: Int)
internal data class CameraCorrection(val x: Float, val y: Float, val roll: Float, val zoom: Float)

internal data class Stabilization(
    val startMs: Long, val endMs: Long, val aspect: Double, val samples: List<CameraSample>,
    val preset: StabilizationPreset = StabilizationPreset.Balanced,
    val strength: Float = preset.strength, val enabled: Boolean = true,
) {
    fun covers(clip: VideoClip) = startMs <= clip.startMs && clip.endMs <= endMs

    private fun requiredCrop(sample: CameraSample, gain: Double): Double {
        val a = sample.roll * gain
        val c = cos(a)
        val s = sin(a)
        val x = sample.x * gain
        val y = sample.y * gain
        val dx = abs(c * x + s * y)
        val dy = abs(-s * x + c * y)
        val w = aspect - 2 * dx
        val h = 1 - 2 * dy
        if (w <= 0 || h <= 0) return Double.POSITIVE_INFINITY
        return maxOf(1.0, (abs(c) * aspect + abs(s)) / w, (abs(s) * aspect + abs(c)) / h)
    }

    private fun crop(gain: Double): Double = samples.maxOf { requiredCrop(it, gain) }

    private val strengthAndCrop by lazy {
        val requested = strength.toDouble()
        val uncapped = crop(requested)
        if (uncapped <= preset.maxCrop) return@lazy requested to uncapped
        var low = 0.0
        var high = requested
        repeat(14) {
            val mid = (low + high) * .5
            if (crop(mid) <= preset.maxCrop) low = mid else high = mid
        }
        low to crop(low)
    }

    val zoom: Float get() = strengthAndCrop.second.toFloat()
    val limitedCorrection: Boolean get() = strengthAndCrop.first < strength.toDouble()

    // A failed motion fit starts a new segment. Saved projects already carry these boundaries.
    val unreliableFrames: Int by lazy {
        (1 until samples.size).count { samples[it].segment != samples[it - 1].segment }
    }

    fun at(time: Long): CameraCorrection {
        val index = samples.binarySearchBy(time) { it.ms }
        val left = samples[(if (index >= 0) index else -index - 2).coerceIn(samples.indices)]
        val right = samples.getOrNull((if (index >= 0) index else -index - 2) + 1) ?: left
        val mix = if (right.segment == left.segment && right.ms > left.ms) {
            ((time - left.ms).toDouble() / (right.ms - left.ms)).coerceIn(0.0, 1.0)
        } else 0.0
        val (gain, crop) = strengthAndCrop
        fun correction(a: Double, b: Double) = ((a + (b - a) * mix) * gain).toFloat()
        return CameraCorrection(correction(left.x, right.x), correction(left.y, right.y),
            correction(left.roll, right.roll), crop.toFloat())
    }
}

/** Symmetric local-linear fit preserves intentional pans, including at the ends of a take. */
internal fun smoothCameraPath(poses: List<CameraSample>): List<CameraSample> {
    var start = 0
    return buildList(poses.size) {
        while (start < poses.size) {
            val end = (start + 1 until poses.size).firstOrNull { poses[it].segment != poses[start].segment } ?: poses.size
            var first = start
            var last = start
            for (index in start until end) {
                val pose = poses[index]
                while (first < index && poses[first].ms < pose.ms - 1350) first++
                while (last < end && poses[last].ms <= pose.ms + 1350) last++
                var sw = 0.0
                var st = 0.0
                var stt = 0.0
                val value = DoubleArray(3)
                val slope = DoubleArray(3)
                for (candidate in first until last) {
                    val sample = poses[candidate]
                    val t = (sample.ms - pose.ms) / 1000.0
                    val weight = exp(-t * t / .405)
                    sw += weight
                    st += weight * t
                    stt += weight * t * t
                    value[0] += sample.x * weight
                    value[1] += sample.y * weight
                    value[2] += sample.roll * weight
                    slope[0] += sample.x * weight * t
                    slope[1] += sample.y * weight * t
                    slope[2] += sample.roll * weight * t
                }
                val det = sw * stt - st * st
                fun fitted(i: Int) = if (det > 1e-9) (value[i] * stt - slope[i] * st) / det else value[i] / sw
                val head = if (start == 0) 1.0 else (pose.ms - poses[start].ms) / 160.0
                val tail = if (end == poses.size) 1.0 else (poses[end - 1].ms - pose.ms) / 160.0
                val fade = minOf(1.0, head, tail)
                val roll = fitted(2) - pose.roll
                val x = fitted(0) - cos(roll) * pose.x + sin(roll) * pose.y
                val y = fitted(1) - sin(roll) * pose.x - cos(roll) * pose.y
                add(pose.copy(x = x * fade, y = y * fade, roll = roll * fade))
            }
            start = end
        }
    }
}

internal fun Stabilization.toJson() = JSONObject()
    .put("start", startMs).put("end", endMs).put("aspect", aspect)
    .put("preset", preset.name).put("strength", strength.toDouble()).put("enabled", enabled)
    .put("poses", JSONArray().apply {
        for (sample in samples) put(JSONArray(listOf(sample.ms, sample.x, sample.y, sample.roll, sample.segment)))
    })

internal fun readStabilization(json: JSONObject): Stabilization? {
    val start = json.optLong("start", -1)
    val end = json.optLong("end", -1)
    val aspect = json.optDouble("aspect")
    val array = json.optJSONArray("poses") ?: return null
    if (start < 0 || end <= start || aspect !in .05..20.0 || array.length() !in 2..MaxStabilizationSamples) return null
    val samples = (0 until array.length()).mapNotNull { i ->
        val pose = array.optJSONArray(i) ?: return@mapNotNull null
        val sample = CameraSample(pose.optLong(0, -1), pose.optDouble(1), pose.optDouble(2), pose.optDouble(3), pose.optInt(4))
        sample.takeIf { it.ms in start until end && it.x in -4.0..4.0 && it.y in -4.0..4.0 && it.roll in -3.14..3.14 }
    }.distinctBy { it.ms }.sortedBy { it.ms }
    if (samples.size < 2) return null
    val preset = StabilizationPreset.entries.find { it.name == json.optString("preset") } ?: StabilizationPreset.Balanced
    val strength = json.optDouble("strength", preset.strength.toDouble()).toFloat().takeIf { it.isFinite() } ?: preset.strength
    return Stabilization(start, end, aspect, samples, preset, strength.coerceIn(0f, 1f), json.optBoolean("enabled", true))
}

internal const val MaxStabilizationSamples = 120_000

internal data class MotionMatch(val x: Double, val y: Double, val dx: Double, val dy: Double)
internal data class RigidMotion(val x: Double, val y: Double, val roll: Double)

/** Pick a consensus across the image, then refine the translation and roll over all its inliers. */
internal fun estimateGlobalMotion(matches: List<MotionMatch>): RigidMotion? {
    if (matches.size < 8) return null
    val left = matches.minOf { it.x }
    val top = matches.minOf { it.y }
    val width = matches.maxOf { it.x } - left
    val height = matches.maxOf { it.y } - top
    if (width < .3 || height < .32) return null
    val cells = matches.map {
        ((it.y - top) * 4 / height).toInt().coerceIn(0, 3) * 4 +
            ((it.x - left) * 4 / width).toInt().coerceIn(0, 3)
    }
    val population = IntArray(16)
    cells.forEach { population[it]++ }
    val occupied = population.count { it > 0 }
    val sampleStep = (matches.size / 36).coerceAtLeast(1)
    var bestScore = 0.0
    var best = emptyList<MotionMatch>()
    for (i in matches.indices step sampleStep) {
        val a = matches[i]
        for (j in i + 1 until matches.size step (matches.size / 16).coerceAtLeast(1)) {
            val b = matches[j]
            val dx = b.x - a.x
            val dy = b.y - a.y
            if (hypot(dx, dy) < .22) continue
            val roll = atan2(dy + b.dy - a.dy, dx + b.dx - a.dx) - atan2(dy, dx)
            val angle = atan2(sin(roll), cos(roll))
            if (abs(angle) > .22) continue
            val c = cos(angle)
            val s = sin(angle)
            val x = a.x + a.dx - (c * a.x - s * a.y)
            val y = a.y + a.dy - (s * a.x + c * a.y)
            fun inlier(point: MotionMatch): Boolean {
                val ex = point.x + point.dx - (c * point.x - s * point.y + x)
                val ey = point.y + point.dy - (s * point.x + c * point.y + y)
                return ex * ex + ey * ey < .021 * .021
            }
            // Give each area one vote, with extra weight at the edge of the image.
            // A textured object near the center shouldn't dominate camera motion.
            var score = 0.0
            var count = 0
            var area = 0
            for (index in matches.indices) {
                if (!inlier(matches[index])) continue
                val cell = cells[index]
                val border = cell < 4 || cell >= 12 || cell % 4 == 0 || cell % 4 == 3
                score += (if (border) 1.35 else 1.0) / population[cell]
                area = area or (1 shl cell)
                count++
            }
            if (score > bestScore && count >= 8 &&
                area.countOneBits() >= minOf(occupied, maxOf(4, occupied / 2))) {
                bestScore = score
                best = matches.filter(::inlier)
            }
        }
    }
    if (best.size < 8) return null
    if (best.maxOf { it.x } - best.minOf { it.x } < .3 || best.maxOf { it.y } - best.minOf { it.y } < .32) return null
    val x = best.map { it.x }.average()
    val y = best.map { it.y }.average()
    val targetX = best.map { it.x + it.dx }.average()
    val targetY = best.map { it.y + it.dy }.average()
    var dot = 0.0
    var cross = 0.0
    for (pair in best) {
        val a = pair.x - x
        val b = pair.y - y
        val c = pair.x + pair.dx - targetX
        val d = pair.y + pair.dy - targetY
        dot += a * c + b * d
        cross += a * d - b * c
    }
    val roll = atan2(cross, dot)
    return RigidMotion(targetX - cos(roll) * x + sin(roll) * y, targetY - sin(roll) * x - cos(roll) * y, roll)
}
