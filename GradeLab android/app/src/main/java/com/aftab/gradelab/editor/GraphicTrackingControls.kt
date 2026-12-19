package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent

internal class GraphicTrackingWorkspace {
    var picking by mutableStateOf<String?>(null)
    var offsetTarget by mutableStateOf<String?>(null)
}

@Composable
internal fun graphicTrackingTitle(selection: LayerSelection, asset: VideoAsset?): String {
    val clip = selection.item.clip
    return clip.textLayer?.text?.lineSequence()?.firstOrNull()?.take(40)?.takeIf { it.isNotBlank() }
        ?: clip.shapeLayer?.let { stringResource(it.kind.label) }
        ?: asset?.name ?: stringResource(R.string.untitled_clip)
}

@UnstableApi
@Composable
internal fun TrackedGraphicOverlay(
    model: EditorModel, sourceId: String, targetId: String, canvasAspect: Float, inspectionZoom: PreviewViewport,
) {
    val state = model.state
    val selection = state.timeline?.graphicTrackingTargets(sourceId, state.playheadMs)
        ?.firstOrNull { it.item.clip.id == targetId } ?: return
    val fields = selection.graphicPositionFields()?.takeIf { it.hasTrackingFor(selection.item.clip, sourceId) } ?: return
    val center = fields.center(selection.item, state.playheadMs)
    val current by rememberUpdatedState(center)
    val label = stringResource(R.string.graphic_tracking_offset_handle)
    val zoom = inspectionZoom.scale
    var draft by remember(targetId, state.playheadMs) { mutableStateOf(Offset.Zero) }
    fun handle(center: MaskUv, rect: MaskRect, inset: Float): Offset {
        val screen = rect.toScreen(ClipPlacement.Identity.zoomed(inspectionZoom).toCanvas(center))
        return Offset(screen.x.coerceIn(rect.left + inset, rect.left + rect.width - inset),
            screen.y.coerceIn(rect.top + inset, rect.top + rect.height - inset))
    }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }
        .pointerInput(sourceId, targetId, state.playheadMs, canvasAspect, inspectionZoom) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val rect = MaskRect(0f, 0f, size.width.toFloat(), size.height.toFloat()).fit(canvasAspect)
                val inset = minOf(16.dp.toPx(), rect.width / 2f, rect.height / 2f)
                if ((down.position - handle(current, rect, inset)).getDistance() > 24.dp.toPx()) return@awaitEachGesture
                down.consume()
                draft = Offset.Zero
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (pointer.isConsumed) break
                        draft += pointer.positionChange()
                        pointer.consume()
                        if (!pointer.pressed) {
                            if (draft.getDistance() > viewConfiguration.touchSlop) {
                                model.offsetTrackedGraphic(sourceId, targetId,
                                    MaskUv(draft.x / (rect.width * zoom), draft.y / (rect.height * zoom)))
                            }
                            break
                        }
                    }
                } finally {
                    draft = Offset.Zero
                }
            }
        }) {
        val rect = MaskRect(0f, 0f, size.width, size.height).fit(canvasAspect)
        val inset = minOf(16.dp.toPx(), rect.width / 2f, rect.height / 2f)
        val start = handle(center, rect, inset)
        val active = start + draft
        if (draft != Offset.Zero) drawLine(Accent.copy(alpha = .8f), start, active, 2.dp.toPx())
        val radius = 13.dp.toPx()
        drawCircle(Color.Black.copy(alpha = .74f), radius, active)
        drawCircle(Accent, radius, active, style = Stroke(2.dp.toPx()))
        val mark = Offset(5.dp.toPx(), 0f)
        drawLine(Color.White, active - mark, active + mark, 2.dp.toPx())
        drawLine(Color.White, active - Offset(0f, mark.x), active + Offset(0f, mark.x), 2.dp.toPx())
    }
}
