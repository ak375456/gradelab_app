package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@UnstableApi
@Composable
internal fun ShapeInteractionOverlay(model: EditorModel, id: String, shape: ShapeLayer, layout: MaskPreviewLayout) {
    val pose = CompositePose(
        MaskUv(shape[ShapeField.X], shape[ShapeField.Y]),
        shape[ShapeField.Width] * shape[ShapeField.ScaleX] * shape[ShapeField.Scale],
        shape[ShapeField.Height] * shape[ShapeField.ScaleY] * shape[ShapeField.Scale],
        shape[ShapeField.Rotation], shape[ShapeField.AnchorX], shape[ShapeField.AnchorY],
    )
    CompositeHandles(model, id, R.string.shape_preview, layout, pose, layout.canvasAspect, null, shape.lockAspect) { previous, modified ->
        val uniform = minOf(modified.width / pose.width, modified.height / pose.height)
        model.setCompositingFields(id, buildList {
            if (modified.center.x != previous.center.x) add(ShapeField.X to modified.center.x)
            if (modified.center.y != previous.center.y) add(ShapeField.Y to modified.center.y)
            if (modified.width != previous.width || modified.height != previous.height) {
                if (shape.lockAspect) add(ShapeField.Scale to shape[ShapeField.Scale] * uniform)
                else {
                    add(ShapeField.Width to shape[ShapeField.Width] * (modified.width / pose.width))
                    add(ShapeField.Height to shape[ShapeField.Height] * (modified.height / pose.height))
                }
            }
            if (modified.rotation != previous.rotation) add(ShapeField.Rotation to modified.rotation)
        })
    }
}

@UnstableApi
@Composable
internal fun LayerMaskInteractionOverlay(model: EditorModel, id: String, mask: LayerMask, layout: MaskPreviewLayout) {
    val pose = CompositePose(
        MaskUv(mask[LayerMaskField.X], mask[LayerMaskField.Y]), mask.width, mask.height,
        mask[LayerMaskField.Rotation],
    )
    CompositeHandles(model, id, R.string.layer_mask_preview, layout, pose, 1f, mask.kind, mask.lockAspect) { previous, modified ->
        val rotation = ((modified.rotation + 180f) % 360f + 360f) % 360f - 180f
        model.setCompositingFields(id, buildList {
            if (modified.center.x != previous.center.x) add(LayerMaskField.X to modified.center.x)
            if (modified.center.y != previous.center.y) add(LayerMaskField.Y to modified.center.y)
            if (mask.kind != LayerMaskKind.Linear && (modified.width != previous.width || modified.height != previous.height)) {
                val scale = mask[LayerMaskField.Scale]
                if (mask.lockAspect) add(LayerMaskField.Scale to scale * (modified.width / pose.width))
                else {
                    if (modified.width != previous.width) add(LayerMaskField.Width to modified.width / scale)
                    if (modified.height != previous.height) add(LayerMaskField.Height to modified.height / scale)
                }
            }
            if (modified.rotation != previous.rotation) add(LayerMaskField.Rotation to rotation)
        })
    }
}

private data class CompositePose(
    val center: MaskUv, val width: Float, val height: Float, val rotation: Float,
    val anchorX: Float = .5f, val anchorY: Float = .5f,
) {
    fun position(local: MaskUv, aspect: Float): MaskUv {
        val offset = local.rotated(rotation)
        return center + MaskUv(offset.x, offset.y * aspect)
    }

    fun local(point: MaskUv, aspect: Float): MaskUv =
        MaskUv(point.x - center.x, (point.y - center.y) / aspect).rotated(-rotation)

    fun corner() = MaskUv(width * (if (anchorX <= .5f) 1f - anchorX else -anchorX),
        height * (if (anchorY <= .5f) 1f - anchorY else -anchorY))

    fun outline(kind: LayerMaskKind?): List<MaskUv> {
        val left = -width * anchorX
        val top = -height * anchorY
        return when (kind) {
            LayerMaskKind.Linear -> listOf(MaskUv(0f, -2f), MaskUv(0f, 2f))
            LayerMaskKind.Ellipse -> List(64) { i ->
                val angle = i * PI / 32
                MaskUv(cos(angle).toFloat() * width * .5f, sin(angle).toFloat() * height * .5f)
            }
            else -> listOf(MaskUv(left, top), MaskUv(left + width, top),
                MaskUv(left + width, top + height), MaskUv(left, top + height))
        }
    }
}

@UnstableApi
@Composable
private fun CompositeHandles(
    model: EditorModel, id: String, labelId: Int, layout: MaskPreviewLayout, pose: CompositePose, aspect: Float,
    kind: LayerMaskKind?, uniformResize: Boolean, edit: (CompositePose, CompositePose) -> Unit,
) {
    val label = stringResource(labelId)
    val latestPose by rememberUpdatedState(pose)
    val latestLayout by rememberUpdatedState(layout)
    val latestEdit by rememberUpdatedState(edit)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }.pointerInput(id, kind, aspect, uniformResize) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val image = latestLayout.project(size.width.toFloat(), size.height.toFloat())
            val start = latestPose
            fun source(at: Offset) = image.toSource(MaskUv(at.x, at.y))
            fun screen(at: MaskUv) = image.toScreen(at).let { Offset(it.x, it.y) }
            val center = screen(start.center)
            val corner = screen(start.position(start.corner(), aspect))
            val radius = 22.dp.toPx()
            val resize = kind != LayerMaskKind.Linear && (down.position - corner).getDistance() <= radius &&
                (down.position - corner).getDistance() < (down.position - center).getDistance()
            val hit = start.local(source(down.position), aspect)
            val inside = kind == null && image.visible.contains(MaskUv(down.position.x, down.position.y)) &&
                hit.x >= -start.width * start.anchorX && hit.x <= start.width * (1f - start.anchorX) &&
                hit.y >= -start.height * start.anchorY && hit.y <= start.height * (1f - start.anchorY)
            if (!resize && !inside && (down.position - center).getDistance() > radius) return@awaitEachGesture

            val update = latestEdit
            var current = start
            var moved = false
            var completed = false
            var traveled = Offset.Zero
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.any { it.isConsumed }) break
                    val active = event.changes.filter { it.pressed }
                    if (active.isEmpty()) {
                        completed = true
                        break
                    }
                    val zoom = event.calculateZoom()
                    val turn = event.calculateRotation()
                    val pan = event.calculatePan()
                    if (!moved) {
                        traveled += pan
                        if (traveled.getDistance() < viewConfiguration.touchSlop && zoom == 1f && turn == 0f) continue
                    }
                    if (pan == Offset.Zero && zoom == 1f && turn == 0f) continue
                    moved = true
                    val origin = event.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified }
                        ?: active.first().position
                    val delta = source(origin + pan) - source(origin)
                    val previous = current
                    current = if (resize && active.size == 1) {
                        val offset = current.local(current.center + delta, aspect)
                        val edge = current.corner()
                        val widthRatio = (1f + offset.x / edge.x).coerceAtLeast(.05f)
                        val heightRatio = (1f + offset.y / edge.y).coerceAtLeast(.05f)
                        val ratio = (hypot(edge.x + offset.x, edge.y + offset.y) / hypot(edge.x, edge.y)).coerceAtLeast(.05f)
                        current.copy(width = current.width * if (uniformResize) ratio else widthRatio,
                            height = current.height * if (uniformResize) ratio else heightRatio)
                    } else {
                        current.copy(center = current.center + delta, width = current.width * zoom,
                            height = current.height * zoom, rotation = current.rotation + turn)
                    }
                    update(previous, current)
                    event.changes.forEach { if (it.pressed) it.consume() }
                }
            } finally {
                if (moved) {
                    if (completed) model.commitGrade() else model.discardCompositingGesture()
                }
            }
        }
    }) {
        val image = layout.project(size.width, size.height)
        fun screen(at: MaskUv) = image.toScreen(pose.position(at, aspect)).let { Offset(it.x, it.y) }
        val bounds = image.visible
        val points = pose.outline(kind).map(::screen)
        val stroke = 1.5.dp.toPx()
        val outline = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
            if (kind != LayerMaskKind.Linear) close()
        }
        clipRect(bounds.left, bounds.top, bounds.left + bounds.width, bounds.top + bounds.height) {
            drawPath(outline, Background.copy(alpha = .8f), style = Stroke(stroke * 2f))
            drawPath(outline, Accent, style = Stroke(stroke))
        }
        val handles = if (kind == LayerMaskKind.Linear) listOf(MaskUv(0f, 0f)) else listOf(MaskUv(0f, 0f), pose.corner())
        for (handle in handles) {
            val at = screen(handle)
            if (!bounds.contains(MaskUv(at.x, at.y))) continue
            drawCircle(Background, 6.dp.toPx(), at)
            drawCircle(Accent, 4.5.dp.toPx(), at)
        }
    }
}
