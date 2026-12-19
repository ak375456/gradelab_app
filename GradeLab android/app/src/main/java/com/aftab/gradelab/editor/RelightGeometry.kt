package com.aftab.gradelab.editor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

private val Degrees = (180.0 / PI).toFloat()
private val QuarterTurn = (PI / 2).toFloat()
internal const val DirectionDiskLimit = 1.8f
internal val RelightReachRange = .025f..1.4f

/** The center is light from the camera. The first ring is perpendicular to the camera. */
internal fun SceneLight.directionOnDisk(): MaskUv {
    val a = azimuth / Degrees
    val e = elevation / Degrees
    val x = sin(a) * cos(e)
    val y = -sin(e)
    val z = cos(a) * cos(e)
    val length = hypot(x, y)
    val distance = (atan2(length, z) / QuarterTurn).coerceAtMost(DirectionDiskLimit)
    return if (length < .00001f) MaskUv(distance, 0f)
    else MaskUv(x * distance / length, y * distance / length)
}

internal fun SceneLight.pointFromDisk(point: MaskUv): SceneLight {
    val length = hypot(point.x, point.y)
    if (length < .00001f) return copy(azimuth = 0f, elevation = 0f)
    val angle = length.coerceAtMost(DirectionDiskLimit) * QuarterTurn
    val spread = sin(angle) / length
    return copy(azimuth = atan2(point.x * spread, cos(angle)) * Degrees,
        elevation = asin((-point.y * spread).coerceIn(-1f, 1f)) * Degrees)
}

private val SceneLight.aimHeight get() = (distance - .15f).coerceAtLeast(.05f)

/** Aim is drawn on the middle depth plane of the same cone the shader uses. */
internal fun SceneLight.aimOnPicture(): MaskUv {
    if (aimX != null && aimY != null) return MaskUv(aimX, aimY)
    val angle = azimuth / Degrees
    val reach = aimHeight / tan(elevation.coerceIn(.25f, 90f) / Degrees).coerceAtLeast(.001f)
    val dx = cos(angle)
    val dy = sin(angle)
    fun distanceToEdge(position: Float, direction: Float): Float =
        if (abs(direction) < .00001f) reach else ((if (direction > 0f) 1f else 0f) - position) / direction
    val length = minOf(reach, distanceToEdge(x, dx), distanceToEdge(y, dy))
    return MaskUv((x + dx * length).coerceIn(0f, 1f), (y + dy * length).coerceIn(0f, 1f))
}

internal val RelightAimRange = -.5f..1.5f

internal fun SceneLight.aimAt(point: MaskUv) =
    copy(aimX = point.x.coerceIn(RelightAimRange), aimY = point.y.coerceIn(RelightAimRange))

internal fun SceneLight.spotAngles(): MaskUv {
    if (kind != LightKind.Spot || aimX == null || aimY == null) return MaskUv(azimuth, elevation)
    val dx = aimX - x
    val dy = aimY - y
    val length = hypot(dx, dy)
    return MaskUv(if (length < .0001f) azimuth else atan2(dy, dx) * Degrees, atan2(aimHeight, length) * Degrees)
}

internal val SceneLight.halfReach get() = radius / sqrt(.6f + 2.4f * falloff)

internal fun SceneLight.dragReach(from: MaskUv, to: MaskUv): SceneLight {
    val before = hypot(from.x - x, from.y - y)
    val after = hypot(to.x - x, to.y - y)
    return copy(radius = (radius + (after - before) * sqrt(.6f + 2.4f * falloff)).coerceIn(RelightReachRange))
}

internal val SceneLight.coneSpread: Float
    get() {
        val edge = .98f - .38f * radius.coerceIn(0f, 1f)
        return sqrt(1f - edge * edge) / edge
    }

/** Compose the inverse of the stabilization shader's source lookup with clip framing. */
internal fun ClipPlacement.relightPlacement(motion: CameraCorrection, aspect: Float): ClipPlacement {
    val cosine = cos(motion.roll)
    val sine = sin(motion.roll)
    fun project(source: MaskUv): MaskUv {
        val x = (source.x - .5f) * aspect
        val y = source.y - .5f
        return toCanvas(MaskUv(
            .5f + (cosine * x - sine * y + motion.x) * motion.zoom / aspect,
            .5f + (sine * x + cosine * y + motion.y) * motion.zoom,
        ))
    }
    val center = project(MaskUv(.5f, .5f))
    return ClipPlacement(center, project(MaskUv(1f, .5f)) - project(MaskUv(0f, .5f)),
        project(MaskUv(.5f, 1f)) - project(MaskUv(.5f, 0f)))
}
