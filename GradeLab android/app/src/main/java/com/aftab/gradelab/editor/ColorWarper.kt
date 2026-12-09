package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class WarpPlane(val label: Int) {
    HueSaturation(R.string.warp_hue_sat), ChromaLuma(R.string.warp_chroma_luma);

    fun delta(from: Float, to: Float): Float =
        if (this == HueSaturation) ((to - from + 1.5f) % 1f) - .5f else to - from
}

internal data class WarpPoint(
    val plane: WarpPlane,
    val source: MaskUv,
    val target: MaskUv = source,
    val radius: Float = .16f,
    val weight: Float = 1f,
    val id: String = UUID.randomUUID().toString(),
) {
    fun normalized() = copy(
        source = MaskUv(source.x.coerceIn(0f, 1f), source.y.coerceIn(0f, 1f)),
        target = MaskUv(target.x.coerceIn(0f, 1f), target.y.coerceIn(0f, 1f)),
        radius = radius.coerceIn(.025f, 1f), weight = weight.coerceIn(0f, 1f),
    )
}

internal const val MaxWarpPoints = 48
internal const val WarpTextureWidth = 128
internal const val WarpPlaneHeight = 40
internal const val WarpTextureHeight = 2 * WarpPlaneHeight

internal fun warpDisplacement(points: List<WarpPoint>, plane: WarpPlane, x: Float, y: Float): MaskUv {
    var shiftX = 0f
    var shiftY = 0f
    var total = 0f
    for (point in points) {
        if (point.plane != plane || point.weight == 0f || point.target == point.source) continue
        val dx = plane.delta(point.source.x, x) / point.radius
        val dy = (y - point.source.y) / point.radius
        val distanceSquared = dx * dx + dy * dy
        if (distanceSquared >= 1f) continue
        val edge = ((sqrt(distanceSquared) - .7f) / .3f).coerceIn(0f, 1f)
        val falloff = exp(-4f * distanceSquared) * (1f - edge * edge * (3f - 2f * edge)) * point.weight
        shiftX += plane.delta(point.source.x, point.target.x) * falloff
        shiftY += (point.target.y - point.source.y) * falloff
        total += falloff
    }
    return MaskUv(shiftX / total.coerceAtLeast(1f), shiftY / total.coerceAtLeast(1f))
}

internal fun writeWarpField(points: List<WarpPoint>, buffer: ByteBuffer) {
    buffer.clear()
    fun component(offset: Float) {
        val value = (32768 + offset.coerceIn(-1f, 1f) * 32767).roundToInt()
        buffer.put((value ushr 8).toByte()).put(value.toByte())
    }
    for (plane in WarpPlane.entries) {
        for (y in 0 until WarpPlaneHeight) for (x in 0 until WarpTextureWidth) {
            val shift = warpDisplacement(points, plane, x.toFloat() / (WarpTextureWidth - 1), y.toFloat() / (WarpPlaneHeight - 1))
            component(shift.x)
            component(shift.y)
        }
    }
    buffer.rewind()
}
