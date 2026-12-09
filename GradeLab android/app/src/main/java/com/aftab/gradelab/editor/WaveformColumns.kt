package com.aftab.gradelab.editor

import kotlin.math.ceil
import kotlin.math.floor

internal data class WaveformColumns(val peaks: FloatArray, val bodies: FloatArray)

/** Pool every bin covered by a screen column, or interpolate when zoomed past the bin density. */
internal fun waveformColumns(
    chunks: List<FloatArray?>,
    firstChunk: Long,
    sourceStartMs: Double,
    sourceEndMs: Double,
    columns: Int,
    sourceAtFraction: ((Double) -> Double)? = null,
): WaveformColumns {
    val peaks = FloatArray(columns)
    val bodies = FloatArray(columns)
    val start = sourceStartMs / WaveformBucketMs
    val end = sourceEndMs / WaveformBucketMs
    val span = end - start
    if (columns == 0 || span <= 0) return WaveformColumns(peaks, bodies)

    val binsPerChunk = WaveformChunkMs / WaveformBucketMs
    val firstBin = floor(start).toLong()
    val lastBin = ceil(end).toLong() - 1
    fun boundary(column: Int): Double = sourceAtFraction?.invoke(column.toDouble() / columns)?.div(WaveformBucketMs)
        ?: (start + column * span / columns)

    fun amplitude(bin: Long): Float {
        val clipped = bin.coerceIn(firstBin, lastBin)
        val chunkIndex = (clipped / binsPerChunk - firstChunk).toInt()
        val chunk = chunks.getOrNull(chunkIndex) ?: return 0f
        return chunk.getOrElse((clipped % binsPerChunk).toInt()) { 0f }
    }

    for (column in 0 until columns) {
        val left = boundary(column)
        val right = boundary(column + 1)
        val binsPerColumn = right - left
        if (binsPerColumn <= 1) {
            val exact = (left + right) / 2 - .5
            val first = floor(exact).toLong()
            val value = amplitude(first)
            val interpolated = value + (amplitude(first + 1) - value) * (exact - first).toFloat()
            peaks[column] = interpolated
            bodies[column] = interpolated
        } else {
            var sum = 0.0
            var peak = 0f
            for (bin in floor(left).toLong() until ceil(right).toLong()) {
                val amount = minOf(right, bin + 1.0) - maxOf(left, bin.toDouble())
                val value = amplitude(bin)
                peak = maxOf(peak, value)
                sum += value * amount
            }
            peaks[column] = peak
            bodies[column] = (sum / binsPerColumn).toFloat()
        }
    }
    return WaveformColumns(peaks, bodies)
}
