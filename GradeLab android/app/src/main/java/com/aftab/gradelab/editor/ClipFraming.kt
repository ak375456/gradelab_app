package com.aftab.gradelab.editor

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val PreviewZoomLevels = listOf(50, 75, 100, 125, 150, 200, 400, 800)

/** Static framing in project canvas space. Source-space grades and masks stay with the clip. */
internal data class ClipFraming(
    val fill: Boolean = false,
    val zoom: Int = 100,
    val x: Int = 0,
    val y: Int = 0,
    val turns: Int = 0,
    val mirrored: Boolean = false,
    val rotation: Float = 0f,
    val widthScale: Float = 1f,
    val heightScale: Float = 1f,
    val opacity: Float = 1f,
    val flipped: Boolean = false,
    val blend: VisualBlend = VisualBlend.Normal,
    val camera: CameraProjection = CameraProjection.Identity,
) {
    fun normalized() = copy(
        zoom = zoom.coerceIn(ZoomRange),
        x = x.coerceIn(PositionRange),
        y = y.coerceIn(PositionRange),
        turns = Math.floorMod(turns, 4),
        rotation = rotation.finiteIn(-900f..900f, 0f),
        widthScale = widthScale.finiteIn(AxisScaleRange, 1f),
        heightScale = heightScale.finiteIn(AxisScaleRange, 1f),
        opacity = opacity.finiteIn(0f..1f, 1f),
    )

    val quarterDegrees: Float get() = if (turns == 3) -90f else (turns * 90).toFloat()
    val degrees: Float get() = quarterDegrees + rotation

    fun rotatedQuarter(animated: Boolean): ClipFraming {
        if (!animated && rotation == 0f) return copy(turns = (turns + 1) % 4)
        val next = (degrees + 90f).let { if (it > 720f) it - 360f else it }
        return copy(rotation = next - quarterDegrees)
    }


    fun placement(sourceAspect: Float, canvasAspect: Float): ClipPlacement {
        val quarterTurn = turns % 2 == 1
        val aspect = if (quarterTurn) 1f / sourceAspect else sourceAspect
        val widthRatio = aspect / canvasAspect
        val fitWidth = if (fill) maxOf(1f, widthRatio) else minOf(1f, widthRatio)
        val width = fitWidth * zoom / 100f
        val height = width / widthRatio
        val direction = if (turns < 2) 1f else -1f
        val mirror = if (mirrored) -1f else 1f
        val right = if (quarterTurn) MaskUv(0f, direction * height) else MaskUv(direction * width * mirror, 0f)
        val down = if (quarterTurn) MaskUv(-direction * width * mirror, 0f) else MaskUv(0f, direction * height)
        val radians = rotation * PI.toFloat() / 180f
        val cosine = cos(radians)
        val sine = sin(radians)
        fun rotate(axis: MaskUv): MaskUv = MaskUv(
            cosine * axis.x - sine * axis.y / canvasAspect,
            sine * axis.x * canvasAspect + cosine * axis.y,
        )
        val scaleY = if (flipped) -1f else 1f
        fun stretch(axis: MaskUv, scale: Float) = MaskUv(axis.x * scale, axis.y * scale * scaleY)
        val placement = ClipPlacement(MaskUv(0.5f + x / 100f, 0.5f + y / 100f),
            rotate(stretch(right, widthScale)), rotate(stretch(down, heightScale)))
        return if (camera == CameraProjection.Identity) placement else camera.placement(placement, canvasAspect)
    }

    companion object {
        val Default = ClipFraming()
        val ZoomRange = 5..600
        val PositionRange = -150..150
        val AxisScaleRange = .1f..6f
    }
}

/** Maps top-left source UVs to top-left canvas UVs for rendering and hit testing. */
internal data class ClipPlacement(val center: MaskUv, val right: MaskUv, val down: MaskUv) {
    fun corners(): List<MaskUv> = listOf(
        toCanvas(MaskUv(0f, 0f)), toCanvas(MaskUv(1f, 0f)),
        toCanvas(MaskUv(1f, 1f)), toCanvas(MaskUv(0f, 1f)),
    )

    fun toCanvas(source: MaskUv): MaskUv {
        val x = source.x - 0.5f
        val y = source.y - 0.5f
        return MaskUv(center.x + right.x * x + down.x * y, center.y + right.y * x + down.y * y)
    }

    fun zoomed(percent: Int) = zoomed(PreviewViewport(percent / 100f))

    fun zoomed(view: PreviewViewport): ClipPlacement {
        val factor = view.scale
        return ClipPlacement(
            MaskUv(.5f + view.x + (center.x - .5f) * factor, .5f + view.y + (center.y - .5f) * factor),
            MaskUv(right.x * factor, right.y * factor),
            MaskUv(down.x * factor, down.y * factor),
        )
    }

    fun toSource(canvas: MaskUv): MaskUv {
        val delta = canvas - center
        val determinant = right.x * down.y - right.y * down.x
        return MaskUv(
            0.5f + (down.y * delta.x - down.x * delta.y) / determinant,
            0.5f + (-right.y * delta.x + right.x * delta.y) / determinant,
        )
    }

    fun glMatrix(): FloatArray = floatArrayOf(
        right.x, -right.y, 0f, 0f,
        -down.x, down.y, 0f, 0f,
        0f, 0f, 1f, 0f,
        center.x * 2f - 1f, 1f - center.y * 2f, 0f, 1f,
    )

    companion object {
        val Identity = ClipPlacement(MaskUv(0.5f, 0.5f), MaskUv(1f, 0f), MaskUv(0f, 1f))
    }
}


private fun Float.finiteIn(range: ClosedFloatingPointRange<Float>, default: Float) =
    if (isFinite()) coerceIn(range) else default
