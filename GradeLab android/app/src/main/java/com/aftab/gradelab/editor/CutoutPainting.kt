package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class CutoutBrush(val label: Int, val adds: Boolean) {
    Add(R.string.cutout_brush_add, true), Remove(R.string.cutout_brush_remove, false),
}

internal data class CutoutStroke(
    val brush: CutoutBrush, val points: List<MaskUv>, val radius: Float, val aspect: Float,
    val startMs: Long? = null, val endMs: Long? = null,
    val softness: Float = .3f,
) {
    fun appliesAt(sourceMs: Long) = startMs == null || sourceMs in startMs until requireNotNull(endMs)
}

internal const val MaxCutoutCorrections = 48
internal const val MaxCutoutStrokes = 512
internal const val CutoutPaintEdge = 256
internal val CutoutBrushRange = .005f.. .15f

/** R retains the old matte and G adds the new coverage, in gesture order. */
internal fun rasterizeCutoutStrokes(strokes: List<CutoutStroke>, rgba: ByteBuffer, edge: Int = CutoutPaintEdge) {
    val count = edge * edge
    val remaining = FloatArray(count) { 1f }
    val added = FloatArray(count)
    val coverage = FloatArray(count)
    for (stroke in strokes) {
        if (stroke.points.isEmpty()) continue
        coverage.fill(0f)
        val scaleX = stroke.aspect.coerceAtLeast(1f)
        val scaleY = (1f / stroke.aspect).coerceAtLeast(1f)
        var previous = stroke.points.first()
        for (point in stroke.points) {
            val spreadX = stroke.radius / scaleX
            val spreadY = stroke.radius / scaleY
            val minX = floor((minOf(previous.x, point.x) - spreadX) * edge).toInt().coerceIn(0, edge - 1)
            val maxX = ceil((maxOf(previous.x, point.x) + spreadX) * edge).toInt().coerceIn(0, edge - 1)
            val minY = floor((minOf(previous.y, point.y) - spreadY) * edge).toInt().coerceIn(0, edge - 1)
            val maxY = ceil((maxOf(previous.y, point.y) + spreadY) * edge).toInt().coerceIn(0, edge - 1)
            val dx = (point.x - previous.x) * scaleX
            val dy = (point.y - previous.y) * scaleY
            val length = dx * dx + dy * dy
            for (y in minY..maxY) for (x in minX..maxX) {
                val px = ((x + .5f) / edge - previous.x) * scaleX
                val py = ((y + .5f) / edge - previous.y) * scaleY
                val along = if (length == 0f) 0f else ((px * dx + py * dy) / length).coerceIn(0f, 1f)
                val nx = px - along * dx
                val ny = py - along * dy
                val distance = sqrt(nx * nx + ny * ny) / stroke.radius
                val opacity = ((1f - distance) / stroke.softness.coerceAtLeast(.001f)).coerceIn(0f, 1f)
                val index = y * edge + x
                coverage[index] = maxOf(coverage[index], opacity * opacity * (3f - 2f * opacity))
            }
            previous = point
        }
        for (index in 0 until count) {
            val amount = coverage[index]
            val keep = 1f - amount
            remaining[index] *= keep
            added[index] = added[index] * keep + if (stroke.brush.adds) amount else 0f
        }
    }
    rgba.clear()
    for (index in 0 until count) rgba.put((remaining[index] * 255).roundToInt().toByte())
        .put((added[index] * 255).roundToInt().toByte()).put(0).put(0xff.toByte())
    rgba.rewind()
}
