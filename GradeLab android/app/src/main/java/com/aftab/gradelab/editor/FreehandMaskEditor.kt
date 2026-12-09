package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextSecondary

@UnstableApi
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FreehandPathInspector(model: EditorModel, path: FreehandPath, enabled: Boolean, layerId: String? = null) {
    val draft = model.maskOutlineDraft?.takeIf { it.layer == (layerId != null) && (layerId == null || it.clipId == layerId) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MaskAction(
                when {
                    draft != null -> R.string.mask_done_drawing
                    path.points.isEmpty() -> R.string.mask_draw_outline
                    else -> R.string.mask_redraw_outline
                },
                Modifier.weight(1f),
                enabled = enabled && (draft == null || draft.points.size >= 3),
                active = draft != null,
            ) {
                when {
                    draft != null -> model.finishMaskOutline()
                    layerId == null -> model.changeMaskDrawing(true)
                    else -> model.drawLayerMask(layerId)
                }
            }
            if (draft != null) {
                MaskAction(R.string.cancel, Modifier.weight(1f), onClick = model::abortMaskOutline)
            } else {
                MaskAction(R.string.mask_clear_shape, Modifier.weight(1f), enabled = enabled && path.points.isNotEmpty()) {
                    model.editMaskPath(layerId) { FreehandPath() }
                    model.selectMaskAnchor(null)
                }
            }
        }
        val selected = model.selectedMaskAnchor?.takeIf { it in path.points.indices }
        if (draft == null && selected != null) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.mask_point_number, selected + 1), Modifier.weight(1f),
                    color = TextSecondary, style = MaterialTheme.typography.labelLarge)
                var open by remember(selected) { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { open = true }, enabled = enabled) {
                        Text(stringResource(R.string.mask_point_type))
                    }
                    GradeLabMenu(expanded = open, onDismissRequest = { open = false }) {
                        val smooth = selected in path.tangents
                        GradeLabMenuItem(text = { Text(stringResource(R.string.mask_smooth_point)) }, checked = smooth, onClick = {
                            open = false
                            model.editMaskPath(layerId) { it.smooth(selected) }
                        })
                        GradeLabMenuItem(text = { Text(stringResource(R.string.mask_corner_point)) }, checked = !smooth, onClick = {
                            open = false
                            model.editMaskPath(layerId) { it.corner(selected) }
                        })
                        GradeLabMenuItem(text = { Text(stringResource(R.string.mask_add_point)) },
                            enabled = path.points.size < MaxMaskVertices, onClick = {
                                open = false
                                model.editMaskPath(layerId) { it.insertAfter(selected) }
                                model.selectMaskAnchor(selected + 1)
                            })
                    }
                }
                TextButton(onClick = {
                    model.editMaskPath(layerId) { it.delete(selected) }
                    model.selectMaskAnchor(null)
                }, enabled = enabled && path.points.size > 3) {
                    Text(stringResource(R.string.mask_delete_point))
                }
            }
        }
        when {
            draft != null -> MaskHint(R.string.mask_outline_hint)
            path.points.size >= 3 -> Text(pluralStringResource(R.plurals.mask_outline_points, path.points.size, path.points.size),
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@UnstableApi
@Composable
internal fun MaskOutlineOverlay(model: EditorModel, draft: MaskOutlineDraft, layout: MaskPreviewLayout) {
    val latestLayout by rememberUpdatedState(layout)
    val latestDraft by rememberUpdatedState(draft)
    val label = stringResource(R.string.mask_draw)
    var stroke by remember(draft.clipId, draft.stackId, draft.layer) { mutableStateOf(emptyList<MaskUv>()) }
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }
        .pointerInput(model, draft.clipId, draft.stackId, draft.layer) {
            val pointSpacing = 7.dp.toPx()
            val closeDistance = 20.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                val image = latestLayout.project(size.width.toFloat(), size.height.toFloat())
                if (!image.contains(MaskUv(down.position.x, down.position.y))) return@awaitEachGesture
                val points = mutableListOf(down.position)
                fun local(point: Offset) = image.toSource(MaskUv(point.x, point.y)).clamped()
                down.consume()
                stroke = points.map(::local)
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } > 1) break
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        change.consume()
                        if ((change.position - points.last()).getDistance() >= pointSpacing) {
                            points.add(change.position)
                            if (points.size > MaxMaskVertices * 3) {
                                val reduced = points.filterIndexed { index, _ -> index % 2 == 0 || index == points.lastIndex }
                                points.clear()
                                points.addAll(reduced)
                            }
                            stroke = points.map(::local)
                        }
                        if (change.pressed) continue
                        val pending = latestDraft.points
                        val first = pending.firstOrNull()?.let(image::toScreen)
                        val closes = pending.size >= 3 && first != null && points.size == 1 &&
                            (down.position - Offset(first.x, first.y)).getDistance() <= closeDistance
                        when {
                            closes -> model.finishMaskOutline(pending)
                            pending.isEmpty() && points.size >= 3 -> model.finishMaskOutline(stroke)
                            else -> model.appendMaskOutline(stroke)
                        }
                        break
                    }
                } finally {
                    stroke = emptyList()
                }
            }
        }) {
        val image = layout.project(size.width, size.height)
        val points = (draft.points + stroke).map { image.toScreen(it).let { p -> Offset(p.x, p.y) } }
        if (points.size >= 2) {
            val line = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(line, Color.Black, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(line, Accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        for (index in 0 until draft.points.size) {
            val first = index == 0 && draft.points.size >= 3
            val radius = if (first) 7.dp.toPx() else 4.dp.toPx()
            drawCircle(Color.Black, radius + 1.dp.toPx(), points[index])
            drawCircle(if (first) Accent else Color.White, radius, points[index])
        }
    }
}
