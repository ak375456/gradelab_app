package com.aftab.gradelab.editor

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private data class TextOutline(
    val anchor: Offset, val angle: Float, val left: Float, val top: Float, val right: Float, val bottom: Float,
) {
    fun map(x: Float, y: Float) = anchor + rotate(Offset(x, y), angle)
    fun contains(point: Offset, slop: Float): Boolean {
        val local = rotate(point - anchor, -angle)
        return local.x in left - slop..right + slop && local.y in top - slop..bottom + slop
    }
}

@UnstableApi
@Composable
internal fun TextPreviewOverlay(
    model: EditorModel, item: PlacedClip, canvas: VideoAsset, zoom: PreviewViewport,
    camera: CameraProjection = CameraProjection.Identity,
) {
    if (camera.opacity <= 0f) return
    val aspect = canvas.width.toFloat() / canvas.height
    val local = model.state.playheadMs - item.timeMs
    val clip = item.clip
    val layer = clip.textAt(local) ?: return
    val pose = layer.motion.pose(local, clip.durationMs, layer[TextField.Size])
    // Use the same layout and pivot as the renderer. Gesture motion itself never needs a new raster.
    val style = TextArtworkStyle.from(layer, TextPose())
    val pivot by produceState<RectF?>(null, style, canvas.width, canvas.height) {
        value = withContext(Dispatchers.Default) {
            val artwork = makeTextArtwork(style, model.textFonts, canvas.width, canvas.height, 384, unit = 1f)
            artwork.bitmap.recycle()
            artwork.pivotFrame
        }
    }
    val latest by rememberUpdatedState(layer)
    val latestPose by rememberUpdatedState(pose)
    val latestPivot by rememberUpdatedState(pivot)
    val inspection = zoom.scale
    fun fitted(width: Float, height: Float) = MaskRect(0f, 0f, width, height).fit(canvas.width.toFloat() / canvas.height)
    val latestCamera by rememberUpdatedState(camera)
    fun outline(frame: MaskRect, bounds: RectF, layer: TextLayer, pose: TextPose, projection: CameraProjection): TextOutline {
        val at = projection.position(MaskUv(layer[TextField.X] + pose.x, layer[TextField.Y] + pose.y), aspect)
        val sx = frame.width / canvas.width * inspection * projection.scale
        val sy = frame.height / canvas.height * inspection * projection.scale
        val x = frame.left + frame.width * (.5f + zoom.x + (at.x - .5f) * inspection)
        val y = frame.top + frame.height * (.5f + zoom.y + (at.y - .5f) * inspection)
        val w = bounds.width() * sx * layer[TextField.Scale] * layer[TextField.ScaleX] * pose.scale
        val h = bounds.height() * sy * layer[TextField.Scale] * layer[TextField.ScaleY] * pose.scale
        val pivotX = layer[TextField.PivotX]
        val pivotY = layer[TextField.PivotY]
        return TextOutline(Offset(x, y), (layer[TextField.Rotation] + pose.rotation + projection.rotation) * PI.toFloat() / 180,
            -pivotX * w, -pivotY * h, (1 - pivotX) * w, (1 - pivotY) * h)
    }
    Canvas(Modifier.fillMaxSize().pointerInput(clip.id, canvas.width, canvas.height, zoom) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val frame = fitted(size.width.toFloat(), size.height.toFloat())
            val before = latest
            val bounds = latestPivot ?: return@awaitEachGesture
            val projection = latestCamera
            val hit = outline(frame, bounds, before, latestPose, projection)
            if (!hit.contains(down.position, 14.dp.toPx())) return@awaitEachGesture
            var gesture: Long? = null
            var moved = Offset.Zero
            var rotation = 0f
            var scale = 1f
            var finished = false
            try {
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.any { it.isConsumed }) break
                    val pan = event.calculatePan()
                    moved += pan
                    rotation += event.calculateRotation()
                    scale *= event.calculateZoom()
                    if (gesture == null && (moved.getDistance() > viewConfiguration.touchSlop ||
                            abs(rotation) > 3f || abs(scale - 1f) > .045f)) {
                        gesture = model.beginTextDrag(clip.id) ?: break
                    }
                    if (gesture != null) {
                        val delta = projection.authoredDelta(MaskUv(moved.x / (frame.width * inspection),
                            moved.y / (frame.height * inspection)), aspect)
                        model.setTextFields(clip.id, listOf(
                            TextField.X to before[TextField.X] + delta.x,
                            TextField.Y to before[TextField.Y] + delta.y,
                            TextField.Scale to before[TextField.Scale] * scale,
                            TextField.Rotation to before[TextField.Rotation] + rotation,
                        ), positionsOnlyForGroup = true)
                        event.changes.filter { it.position != it.previousPosition }.forEach { it.consume() }
                    }
                    finished = event.changes.none { it.pressed }
                } while (!finished)
            } finally {
                gesture?.let { model.endTextDrag(it, finished) }
            }
        }
    }) {
        val bounds = pivot ?: return@Canvas
        val frame = fitted(size.width, size.height)
        if (pose.alpha == 0f) return@Canvas
        val hit = outline(frame, bounds, layer, pose, camera)
        val corners = listOf(hit.map(hit.left, hit.top), hit.map(hit.right, hit.top),
            hit.map(hit.right, hit.bottom), hit.map(hit.left, hit.bottom))
        val path = Path().apply {
            moveTo(corners.first().x, corners.first().y)
            corners.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        clipRect(frame.left, frame.top, frame.left + frame.width, frame.top + frame.height) {
            drawPath(path, Accent, style = Stroke(1.dp.toPx()))
            corners.forEach {
                drawCircle(Accent, 3.dp.toPx(), it)
                drawCircle(TextPrimary, 3.dp.toPx(), it, style = Stroke(.7.dp.toPx()))
            }
        }
    }
}

private fun rotate(offset: Offset, angle: Float): Offset {
    if (angle == 0f) return offset
    val c = cos(angle)
    val s = sin(angle)
    return Offset(offset.x * c - offset.y * s, offset.x * s + offset.y * c)
}
