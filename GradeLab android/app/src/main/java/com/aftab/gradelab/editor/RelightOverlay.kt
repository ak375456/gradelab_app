package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class LightHandlePart { Light, Reach, Aim, Camera }

private data class LightHandle(val light: SceneLight, val part: LightHandlePart, val point: Offset)

internal fun SceneLight.relightTint(): Color {
    val gain = colorGain()
    val peak = maxOf(1f, gain[0], gain[1], gain[2])
    return Color(swatchChannel(gain[0] / peak), swatchChannel(gain[1] / peak), swatchChannel(gain[2] / peak))
}

@UnstableApi
@Composable
internal fun RelightOverlay(
    model: EditorModel,
    clipId: String,
    layout: MaskPreviewLayout,
    lights: List<SceneLight>,
    selected: SceneLight?,
    enabled: Boolean,
    select: (String) -> Unit,
) {
    val currentLights by rememberUpdatedState(lights)
    val currentSelection by rememberUpdatedState(selected?.id)
    val selectLight by rememberUpdatedState(select)
    fun pointFromCamera(light: SceneLight) {
        val token = model.beginRelightDrag(clipId) ?: return
        model.dragRelight(token, clipId, light.pointFromDisk(MaskUv(0f, 0f)))
        model.endRelightDrag(token, complete = true)
    }
    val label = stringResource(R.string.relight_canvas_label)
    val cameraLabel = stringResource(R.string.relight_camera_direction)
    val actions = lights.mapIndexed { index, light ->
        CustomAccessibilityAction(light.name.ifBlank { stringResource(R.string.relight_adjust_named_light, index + 1) }) {
            select(light.id)
            true
        }
    } + if (enabled && selected?.kind == LightKind.Directional) {
        listOf(CustomAccessibilityAction(cameraLabel) {
            pointFromCamera(selected)
            true
        })
    } else emptyList()
    Canvas(
        Modifier.fillMaxSize().semantics {
            contentDescription = label
            customActions = actions
        }.pointerInput(clipId, layout, enabled) {
            if (!enabled) return@pointerInput
            val hitRadius = 25.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                val image = layout.project(size.width.toFloat(), size.height.toFloat())
                if (image.visible.width < 1f || image.visible.height < 1f) return@awaitEachGesture
                // The selected light is drawn last. In a tie, grab the visible handle on top.
                val hit = lightHandles(currentLights, currentSelection, image).asReversed()
                    .minByOrNull { (it.point - down.position).getDistanceSquared() } ?: return@awaitEachGesture
                if ((hit.point - down.position).getDistanceSquared() > hitRadius * hitRadius) return@awaitEachGesture
                down.consume()
                var token: Long? = null
                var complete = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        if (!pointer.pressed) {
                            pointer.consume()
                            if (token == null && (pointer.position - down.position).getDistance() < viewConfiguration.touchSlop) {
                                selectLight(hit.light.id)
                                if (hit.part == LightHandlePart.Camera) pointFromCamera(hit.light)
                            }
                            complete = true
                            break
                        }
                        val delta = pointer.position - down.position
                        if (hit.part == LightHandlePart.Camera) continue
                        if (token == null) {
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            token = model.beginRelightDrag(clipId) ?: break
                            selectLight(hit.light.id)
                        }
                        pointer.consume()
                        model.dragRelight(token, clipId, moveLightHandle(hit, hit.point + delta, image))
                    }
                } finally {
                    token?.let { model.endRelightDrag(it, complete) }
                }
            }
        },
    ) {
        val image = layout.project(size.width, size.height)
        val visible = image.visible
        if (visible.width < 1f || visible.height < 1f) return@Canvas
        val handles = lightHandles(lights, selected?.id, image)
        clipRect(visible.left, visible.top, visible.left + visible.width, visible.top + visible.height) {
            if (selected != null) drawRelightGuide(selected, image, handles)
        }
        for (handle in handles) {
            if (handle.part == LightHandlePart.Camera) continue
            val isSelected = handle.light.id == selected?.id
            val body = handle.part == LightHandlePart.Light
            val radius = if (body) 10.dp.toPx() else 7.dp.toPx()
            val tint = if (isSelected) Accent else handle.light.relightTint()
            val alpha = if (handle.light.enabled) 1f else .5f
            drawCircle(Background.copy(alpha = .75f), radius + 2.dp.toPx(), handle.point)
            drawCircle(if (body) handle.light.relightTint().copy(alpha = alpha) else Background,
                radius, handle.point)
            drawCircle(tint.copy(alpha = alpha), radius, handle.point,
                style = Stroke(if (isSelected) 2.dp.toPx() else 1.dp.toPx()))
            if (body) {
                drawCircle(Background, 2.4.dp.toPx(), handle.point)
            } else {
                drawCircle(tint, 2.dp.toPx(), handle.point, style = Stroke(1.dp.toPx()))
            }
        }
    }
}

private fun MaskUv.offset() = Offset(x, y)
private fun Offset.uv() = MaskUv(x, y)
private fun MaskRect.center() = Offset(left + width / 2f, top + height / 2f)
private fun MaskRect.diskRadius(): Float = minOf(width, height) * .23f
private fun MaskRect.clamp(point: Offset): Offset =
    Offset(point.x.coerceIn(left, left + width), point.y.coerceIn(top, top + height))

private fun lightHandles(lights: List<SceneLight>, selected: String?, image: MaskPreviewProjection): List<LightHandle> =
    buildList {
        val visible = image.visible
        val center = visible.center()
        // Draw the selected source over its peers, so overlapping lights remain identifiable.
        for (light in lights.sortedBy { it.id == selected }) {
            val position = if (light.kind == LightKind.Directional) center + light.directionOnDisk().offset() * visible.diskRadius()
                else image.toScreen(MaskUv(light.x, light.y)).offset()
            if (visible.contains(position.uv()) || light.id == selected) {
                add(LightHandle(light, LightHandlePart.Light, visible.clamp(position)))
            }
            if (light.id != selected) continue
            when (light.kind) {
                LightKind.Directional -> if ((position - center).getDistance() >= visible.diskRadius() * .22f) {
                    add(LightHandle(light, LightHandlePart.Camera, center))
                }
                LightKind.Point -> {
                    val radius = light.halfReach
                    val options = listOf(MaskUv(light.x + radius, light.y), MaskUv(light.x - radius, light.y),
                        MaskUv(light.x, light.y + radius), MaskUv(light.x, light.y - radius)).map { image.toScreen(it).offset() }
                    val point = options.firstOrNull { visible.contains(it.uv()) }
                        ?: options.map(visible::clamp).maxBy { (it - position).getDistanceSquared() }
                    add(LightHandle(light, LightHandlePart.Reach, point))
                }
                LightKind.Spot -> add(LightHandle(light, LightHandlePart.Aim, visible.clamp(image.toScreen(light.aimOnPicture()).offset())))
            }
        }
    }

private fun moveLightHandle(handle: LightHandle, target: Offset, image: MaskPreviewProjection): SceneLight {
    val light = handle.light
    if (light.kind == LightKind.Directional) {
        val point = (target - image.visible.center()) / image.visible.diskRadius()
        return light.pointFromDisk(point.uv())
    }
    val source = image.toSource(target.uv())
    return when (handle.part) {
        LightHandlePart.Light -> light.copy(x = source.x.coerceIn(0f, 1f), y = source.y.coerceIn(0f, 1f))
        LightHandlePart.Reach -> light.dragReach(image.toSource(handle.point.uv()), source)
        LightHandlePart.Aim -> light.aimAt(source)
        LightHandlePart.Camera -> light
    }
}

private fun DrawScope.drawRelightGuide(light: SceneLight, image: MaskPreviewProjection, handles: List<LightHandle>) {
    val visible = image.visible
    val tint = Accent.copy(alpha = if (light.enabled) .78f else .4f)
    val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
    val stroke = Stroke(1.3.dp.toPx(), pathEffect = dash)
    val source = handles.firstOrNull { it.light.id == light.id && it.part == LightHandlePart.Light }?.point ?: return
    when (light.kind) {
        LightKind.Directional -> {
            val center = visible.center()
            val radius = visible.diskRadius()
            drawCircle(tint.copy(alpha = .35f), radius * DirectionDiskLimit, center, style = stroke)
            drawCircle(tint, radius, center, style = stroke)
            drawLine(tint, source, center, 1.5.dp.toPx(), StrokeCap.Round)
            val edge = 11.dp.toPx()
            drawRoundRect(Background.copy(alpha = .82f), center - Offset(edge, edge * .75f),
                Size(edge * 2, edge * 1.5f), CornerRadius(4.dp.toPx()))
            val inset = edge * .62f
            drawRoundRect(tint, center - Offset(inset, inset * .6f), Size(inset * 2, inset * 1.2f),
                CornerRadius(1.dp.toPx()), style = Stroke(1.dp.toPx()))
            drawCircle(tint, 2.dp.toPx(), center, style = Stroke(1.dp.toPx()))
        }
        LightKind.Point -> {
            val path = Path()
            repeat(40) { index ->
                val angle = (index / 40f * 2 * PI).toFloat()
                val point = image.toScreen(MaskUv(light.x + cos(angle) * light.halfReach, light.y + sin(angle) * light.halfReach))
                if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
            }
            path.close()
            drawPath(path, tint, style = stroke)
        }
        LightKind.Spot -> {
            val target = light.aimOnPicture()
            val aim = image.toScreen(target).offset()
            val dx = target.x - light.x
            val dy = target.y - light.y
            val spread = light.coneSpread
            val near = image.toScreen(MaskUv(target.x - dy * spread, target.y + dx * spread)).offset()
            val far = image.toScreen(MaskUv(target.x + dy * spread, target.y - dx * spread)).offset()
            val cone = Path().apply {
                moveTo(source.x, source.y)
                lineTo(near.x, near.y)
                lineTo(far.x, far.y)
                close()
            }
            drawPath(cone, tint.copy(alpha = .10f))
            drawPath(cone, tint, style = stroke)
            drawLine(tint, source, aim, 1.dp.toPx())
        }
    }
}
