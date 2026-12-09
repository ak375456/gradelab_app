package com.aftab.gradelab.editor

import com.aftab.gradelab.R

internal enum class CameraDepth(val label: Int, val distance: Float?) {
    Screen(R.string.camera_depth_screen, null),
    Foreground(R.string.camera_depth_foreground, 1f),
    Middle(R.string.camera_depth_middle, 2f),
    Background(R.string.camera_depth_background, 4f),
}

internal enum class SceneCameraField(
    override val label: Int,
    val range: ClosedFloatingPointRange<Float>,
    override val default: Float = 0f,
) : NumericAnimationProperty {
    X(R.string.scene_camera_x, -2f..2f),
    Y(R.string.scene_camera_y, -2f..2f),
    Z(R.string.scene_camera_z, -4f..4f),
    Zoom(R.string.reframe_zoom, .25f..8f, 1f),
    Rotation(R.string.text_rotation, -180f..180f),
    Width(R.string.scene_camera_width, .05f..1f, 1f),
    Height(R.string.scene_camera_height, .05f..1f, 1f);

    override val key get() = "SceneCamera.$name"
    override fun normalized(value: Float) = if (value.isFinite()) value.coerceIn(range) else default
}

internal data class SceneCamera(val fields: Map<SceneCameraField, Float> = emptyMap()) {
    operator fun get(field: SceneCameraField) = fields[field] ?: field.default

    fun with(field: SceneCameraField, value: Float): SceneCamera {
        val valid = field.normalized(value)
        return copy(fields = if (valid == field.default) fields - field else fields + (field to valid))
    }

    fun project(depth: CameraDepth): CameraProjection {
        val distance = depth.distance ?: return CameraProjection.Identity
        val remaining = distance - this[SceneCameraField.Z]
        val near = distance / 12f
        val zoom = this[SceneCameraField.Zoom]
        val factor = zoom / maxOf(remaining, near)
        return CameraProjection(
            factor * distance, MaskUv(-this[SceneCameraField.X] * factor, -this[SceneCameraField.Y] * factor),
            this[SceneCameraField.Rotation], (remaining / near).coerceIn(0f, 1f),
            this[SceneCameraField.Width], this[SceneCameraField.Height],
        )
    }

    companion object {
        val Default = SceneCamera()
    }
}

internal data class CameraProjection(
    val scale: Float = 1f,
    val offset: MaskUv = MaskUv(0f, 0f),
    val rotation: Float = 0f,
    val opacity: Float = 1f,
    val frameWidth: Float = 1f,
    val frameHeight: Float = 1f,
) {
    private fun axis(point: MaskUv, aspect: Float): MaskUv {
        val rotated = MaskUv(point.x * aspect, point.y).rotated(rotation)
        return MaskUv(rotated.x / aspect, rotated.y)
    }

    fun position(point: MaskUv, aspect: Float): MaskUv {
        val center = MaskUv(.5f, .5f)
        val delta = point - center
        return center + axis(MaskUv(delta.x * scale, delta.y * scale) + offset, aspect)
    }

    fun authoredDelta(delta: MaskUv, aspect: Float): MaskUv {
        val unrotated = MaskUv(delta.x * aspect, delta.y).rotated(-rotation)
        return MaskUv(unrotated.x / (scale * aspect), unrotated.y / scale)
    }

    fun placement(picture: ClipPlacement, aspect: Float): ClipPlacement =
        ClipPlacement(position(picture.center, aspect),
            axis(MaskUv(picture.right.x * scale, picture.right.y * scale), aspect),
            axis(MaskUv(picture.down.x * scale, picture.down.y * scale), aspect))

    fun aperture(): LayerMask? = if (frameWidth == 1f && frameHeight == 1f) null else
        LayerMask(kind = LayerMaskKind.Rectangle, fields = mapOf(
            LayerMaskField.Width to frameWidth, LayerMaskField.Height to frameHeight, LayerMaskField.Feather to 0f,
        ))

    companion object {
        val Identity = CameraProjection()
    }
}

internal fun VideoClip.sceneCameraAt(localMs: Long): SceneCamera? {
    val camera = sceneCamera ?: return null
    val source = sourceTimeAt(localMs)
    return SceneCameraField.entries.fold(camera) { resolved, field ->
        animation.value(field, source)?.let { resolved.with(field, it) } ?: resolved
    }
}

internal fun VideoTimeline.sceneCameraAt(timeMs: Long): SceneCamera =
    cameraRows.firstNotNullOfOrNull { row ->
        if (row.settings.hidden) null else
            row.items.firstOrNull { it.contains(timeMs) }?.let { it.clip.sceneCameraAt(timeMs - it.timeMs) }
    } ?: SceneCamera.Default

internal fun VideoTimeline.sceneCameraState() = cameraRows to trackRows().flatMap { row ->
    row.items.mapNotNull { item ->
        item.clip.cameraDepth.takeUnless { it == CameraDepth.Screen }?.let { item.clip.id to it }
    }
}
