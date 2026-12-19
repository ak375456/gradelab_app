package com.aftab.gradelab.editor

import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sqrt

internal enum class SpeedEase(val label: Int) {
    Linear(R.string.speed_linear),
    EaseIn(R.string.speed_ease_in),
    EaseOut(R.string.speed_ease_out),
    EaseInOut(R.string.speed_ease_in_out),
    Hold(R.string.speed_hold),
    Bezier(R.string.speed_bezier);

    fun fraction(t: Double): Double = when (this) {
        Linear -> t
        EaseIn -> t * t
        EaseOut -> t * (2 - t)
        EaseInOut -> t * t * (3 - 2 * t)
        Hold -> 0.0
        Bezier -> t
    }
}

/** Horizontal handles use a fraction of the segment. Vertical handles use the graph's octave scale. */
internal data class SpeedHandle(val dx: Double = 1.0 / 3, val dy: Double = 0.0) {
    fun normalized() = SpeedHandle(
        if (dx.isFinite()) dx.coerceIn(.02, .98) else 1.0 / 3,
        if (dy.isFinite()) dy.coerceIn(-8.0, 8.0) else 0.0,
    )
}

internal class SpeedBezier(left: SpeedPoint, right: SpeedPoint) {
    private val outgoing = left.outgoing.normalized()
    private val incoming = right.incoming.normalized()
    private val y0 = log2(left.rate.clipRate)
    private val y3 = log2(right.rate.clipRate)
    private val y1 = (y0 + outgoing.dy).coerceIn(-4.0, 4.0)
    private val y2 = (y3 + incoming.dy).coerceIn(-4.0, 4.0)
    val outgoingOctave get() = y1
    val incomingOctave get() = y2

    private fun cubic(a: Double, b: Double, c: Double, d: Double, t: Double): Double {
        val u = 1 - t
        return a * u * u * u + 3 * b * u * u * t + 3 * c * u * t * t + d * t * t * t
    }

    private fun parameter(x: Double): Double {
        if (x <= 0.0 || x >= 1.0) return x.coerceIn(0.0, 1.0)
        var low = 0.0
        var high = 1.0
        repeat(22) {
            val mid = (low + high) / 2
            if (cubic(0.0, outgoing.dx, 1.0 - incoming.dx, 1.0, mid) < x) low = mid else high = mid
        }
        return (low + high) / 2
    }

    private fun octave(t: Double) = cubic(y0, y1, y2, y3, t)

    fun speed(x: Double) = 2.0.pow(octave(parameter(x)))

    fun minimum(first: Double, last: Double): Double {
        val start = parameter(first)
        val end = parameter(last)
        val a = y3 - 3 * y2 + 3 * y1 - y0
        val b = 2 * (y2 - 2 * y1 + y0)
        val c = y1 - y0
        var low = minOf(octave(start), octave(end))
        fun consider(t: Double) {
            if (t in start..end) low = minOf(low, octave(t))
        }
        if (abs(a) < 1e-9) {
            if (abs(b) >= 1e-9) consider(-c / b)
        } else {
            val discriminant = b * b - 4 * a * c
            if (discriminant >= 0) {
                val root = sqrt(discriminant)
                consider((-b - root) / (2 * a))
                consider((-b + root) / (2 * a))
            }
        }
        return 2.0.pow(low)
    }
}

/** Points are attached to absolute source timestamps, so trims never move them. */
internal data class SpeedPoint(
    val sourceMs: Long, val rate: Int, val ease: SpeedEase = SpeedEase.EaseInOut,
    val outgoing: SpeedHandle = SpeedHandle(), val incoming: SpeedHandle = SpeedHandle(),
)

internal const val MaxSpeedPoints = 24

internal enum class SpeedRampPreset(val title: Int, val description: Int, private val stops: List<Pair<Double, Int>>) {
    Montage(R.string.speed_ramp_montage, R.string.speed_ramp_montage_description,
        listOf(0.0 to 1_000, .22 to 4_000, .45 to 350, .75 to 850, 1.0 to 850)),
    Hero(R.string.speed_ramp_hero, R.string.speed_ramp_hero_description,
        listOf(0.0 to 1_000, .18 to 3_500, .40 to 250, .60 to 250, .82 to 3_500, 1.0 to 1_000)),
    Bullet(R.string.speed_ramp_bullet, R.string.speed_ramp_bullet_description,
        listOf(0.0 to 1_000, .38 to 1_000, .46 to ClipSpeedRange.first, .54 to ClipSpeedRange.first, .62 to 1_000, 1.0 to 1_000)),
    JumpCut(R.string.speed_ramp_jump_cut, R.string.speed_ramp_jump_cut_description,
        listOf(0.0 to 1_000, .38 to 1_000, .47 to 8_000, .53 to 8_000, .62 to 1_000, 1.0 to 1_000)),
    FlashIn(R.string.speed_ramp_flash_in, R.string.speed_ramp_flash_in_description,
        listOf(0.0 to 4_000, .45 to 4_000, 1.0 to 1_000)),
    FlashOut(R.string.speed_ramp_flash_out, R.string.speed_ramp_flash_out_description,
        listOf(0.0 to 1_000, .55 to 1_000, 1.0 to 4_000));

    fun points(clip: VideoClip): List<SpeedPoint> = buildList {
        add(SpeedPoint(clip.startMs, stops.first().second))
        val interior = stops.subList(1, stops.lastIndex).mapNotNull { (fraction, rate) ->
            val source = clip.startMs + (clip.sourceDurationMs * fraction).roundToLong()
            SpeedPoint(source, rate).takeIf { source > clip.startMs && source < clip.endMs }
        }
        // If a short trim puts several stops at the same time, preserve the strongest speed change.
        for (coincident in interior.groupBy(SpeedPoint::sourceMs).values) {
            add(coincident.maxBy { maxOf(it.rate.clipRate, 1.0 / it.rate.clipRate) })
        }
        add(SpeedPoint(clip.endMs, stops.last().second))
    }

    fun previewRates(clip: VideoClip): List<Double> {
        val ramp = clip.copy(speedPoints = points(clip))
        return List(65) { step ->
            val local = ramp.durationMs * (step / 64.0)
            val offset = ramp.playbackSourceOffset(local)
            val source = if (ramp.reversed) ramp.endMs - offset else ramp.startMs + offset
            ramp.speedPoints.rateAt(source, ramp.speed)
        }
    }
}

internal fun VideoClip.matchingSpeedRampPreset(): SpeedRampPreset? =
    if (speedPoints.isEmpty()) null else SpeedRampPreset.entries.filter { it.points(this) == speedPoints }.singleOrNull()

internal fun List<SpeedPoint>.rateAt(sourceMs: Double, fallback: Int): Double {
    if (isEmpty()) return fallback.clipRate
    val next = indexOfFirst { it.sourceMs > sourceMs }
    if (next < 0) return last().rate.clipRate
    if (next == 0) return first().rate.clipRate
    val left = this[next - 1]
    val right = this[next]
    val t = (sourceMs - left.sourceMs) / (right.sourceMs - left.sourceMs)
    if (left.ease == SpeedEase.Bezier) return SpeedBezier(left, right).speed(t)
    return left.rate.clipRate + (right.rate.clipRate - left.rate.clipRate) * left.ease.fraction(t)
}

internal fun VideoClip.minimumRampRate(): Double {
    var minimum = minOf(speedPoints.rateAt(startMs.toDouble(), speed), speedPoints.rateAt(endMs.toDouble(), speed))
    for ((left, right) in speedPoints.zipWithNext()) {
        val start = maxOf(startMs, left.sourceMs)
        val end = minOf(endMs, right.sourceMs)
        if (start >= end) continue
        // A held speed may still apply just before the trim endpoint.
        val local = when (left.ease) {
            SpeedEase.Hold -> left.rate.clipRate
            SpeedEase.Bezier -> {
                val span = (right.sourceMs - left.sourceMs).toDouble()
                SpeedBezier(left, right).minimum((start - left.sourceMs) / span, (end - left.sourceMs) / span)
            }
            else -> minOf(speedPoints.rateAt(start.toDouble(), speed), speedPoints.rateAt(end.toDouble(), speed))
        }
        minimum = minOf(minimum, local)
    }
    return minimum
}

/** Source and output offset tables use playback order, including for reversed pictures. */
internal class ClipTiming(clip: VideoClip) {
    private val source: LongArray
    private val output: DoubleArray
    val durationMs: Long

    init {
        val length = clip.sourceDurationMs * 1_000L
        val points = clip.speedPoints
        val freezes = clip.visibleFreezes()
        val knots = (listOf(clip.startMs, clip.endMs) +
            points.map { it.sourceMs }.filter { it in (clip.startMs + 1) until clip.endMs } +
            freezes.flatMap { listOf(it.sourceMs, it.endMs) }).distinct().sorted()
        val bounds = mutableListOf(0L)
        for ((a, b) in knots.zipWithNext()) {
            val first = (a - clip.startMs) * 1_000L
            val span = (b - a) * 1_000L
            val steps = if (points.isEmpty() || points.none { it.sourceMs < b } ||
                points.none { it.sourceMs > a }) 1 else 48
            for (step in 1..steps) bounds += first + span * step / steps
        }
        source = if (clip.reversed) bounds.asReversed().map { length - it }.toLongArray() else bounds.toLongArray()
        output = DoubleArray(source.size)
        for (i in 1 until source.size) {
            val midpoint = (source[i - 1] + source[i]) / 2_000.0
            val time = if (clip.reversed) clip.endMs - midpoint else clip.startMs + midpoint
            val freeze = freezes.firstOrNull { time >= it.sourceMs && time < it.endMs }
            val rate = freeze?.let { it.widthMs.toDouble() / it.durationMs } ?: points.rateAt(time, clip.speed)
            output[i] = output[i - 1] + (source[i] - source[i - 1]) / rate
        }
        durationMs = (output.last() / 1_000.0).roundToLong().coerceAtLeast(1)
        val scale = durationMs * 1_000.0 / output.last()
        for (i in 1 until output.size) output[i] *= scale
    }

    private fun interval(us: Long): Int {
        val hit = source.binarySearch(us)
        return (if (hit >= 0) hit else -hit - 2).coerceIn(0, source.lastIndex - 1)
    }

    private fun outputUs(us: Long): Double {
        val i = interval(us)
        return output[i] + (us - source[i]) * (output[i + 1] - output[i]) / (source[i + 1] - source[i])
    }

    fun timelineOffset(sourceMs: Long): Long = (outputUs(sourceMs * 1_000L) / 1_000).roundToLong()

    fun sourceOffset(timelineMs: Double): Double {
        val us = timelineMs * 1_000
        val hit = output.binarySearch(us)
        val i = (if (hit >= 0) hit else -hit - 2).coerceIn(0, output.lastIndex - 1)
        return (source[i] + (us - output[i]) * (source[i + 1] - source[i]) / (output[i + 1] - output[i])) / 1_000.0
    }

    @UnstableApi
    fun speedProvider(
        scale: Int = 1, leadMs: Long = 0, tailMs: Long = 0, edgeMs: Long = 0, targetMs: Long = durationMs,
    ): SpeedProvider {
        val outputScale = targetMs.toDouble() / durationMs
        if (leadMs == 0L && tailMs == 0L && source.size == 2) {
            return constantSpeedProvider((scale * source.last() / (output.last() * outputScale)).toFloat())
        }
        val head = (edgeMs * 1_000).coerceIn(1, (source.last() / 2).coerceAtLeast(1))
        val tail = source.last() - head
        val offsets = (source.asList() + listOfNotNull(head.takeIf { leadMs > 0 }, tail.takeIf { tailMs > 0 }))
            .distinct().sorted().toLongArray()
        val leadDuration = outputUs(head)
        val tailDuration = output.last() - outputUs(tail)
        fun expanded(us: Long): Double {
            val time = outputUs(us)
            val lead = if (leadMs == 0L) 0.0 else leadMs * 1_000 * (time / leadDuration).coerceAtMost(1.0)
            val end = if (tailMs == 0L) 0.0 else tailMs * 1_000 * ((time - outputUs(tail)) / tailDuration).coerceAtLeast(0.0)
            return time + lead + end
        }
        val rates = FloatArray(offsets.lastIndex) {
            (scale * (offsets[it + 1] - offsets[it]) / ((expanded(offsets[it + 1]) - expanded(offsets[it])) * outputScale)).toFloat()
        }
        return object : SpeedProvider {
            private fun section(timeUs: Long): Int {
                val hit = offsets.binarySearch(timeUs / scale)
                return (if (hit >= 0) hit else -hit - 2).coerceIn(0, rates.lastIndex)
            }

            override fun getSpeed(timeUs: Long): Float = rates[section(timeUs)]

            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long =
                offsets.getOrNull(section(timeUs) + 1)?.takeIf { it < offsets.last() }?.times(scale) ?: C.TIME_UNSET
        }
    }
}
