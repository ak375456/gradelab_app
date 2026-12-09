package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import com.aftab.gradelab.ui.theme.Viewer
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@UnstableApi
@Composable
internal fun SpeedRampControls(model: EditorModel, item: PlacedClip, enabled: Boolean) {
    val clip = item.clip
    val playhead = model.state.playheadMs
    val points = clip.speedPoints
    val visible = points.filter { it.sourceMs in clip.startMs..clip.endMs }
    var editing by remember(clip.id, points) { mutableStateOf<List<SpeedPoint>?>(null) }
    var chosen by rememberSaveable(clip.id) { mutableStateOf<Long?>(null) }
    var showCurve by rememberSaveable(clip.id) { mutableStateOf(false) }
    val shown = editing ?: points
    val selected = shown.find { it.sourceMs == chosen && it.sourceMs in clip.startMs..clip.endMs }
    fun apply(next: List<SpeedPoint>) {
        editing = null
        model.setSpeedRamp(clip.id, next)
    }
    fun add(source: Long, rate: Int) {
        if (points.size >= MaxSpeedPoints) return
        val existing = points.find { it.sourceMs == source }
        chosen = source
        if (existing == null) {
            val anchors = if (points.isEmpty()) listOf(clip.startMs, clip.endMs)
                .filter { it != source }.map { SpeedPoint(it, clip.speed) } else points
            apply(anchors + SpeedPoint(source, rate.coerceIn(ClipSpeedRange)))
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!showCurve) {
            SpeedDuration(stringResource(R.string.clip_speed_duration), clip.durationMs)
            SpeedRampPresetGrid(clip, enabled, onCustom = { showCurve = true }) { preset ->
                chosen = null
                apply(preset?.points(clip).orEmpty())
            }
            return@Column
        }
        TextButton(onClick = { showCurve = false }) {
            WorkspaceGlyph(WorkspaceGlyphKind.Back, Accent, Modifier.size(16.dp))
            Text(stringResource(R.string.speed_ramp_presets), Modifier.padding(start = 6.dp))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.speed_curve), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            EditorIconButton(WorkspaceGlyphKind.Plus, stringResource(R.string.speed_add_point),
                enabled && item.contains(playhead) && points.size < MaxSpeedPoints) {
                val source = clip.sourceTimeAt(playhead - item.timeMs)
                add(source, (points.rateAt(source.toDouble(), clip.speed) * 1_000).roundToInt())
            }
            TextButton(enabled = enabled && points.isNotEmpty(), onClick = { chosen = null; apply(emptyList()) }) {
                Text(stringResource(R.string.reset))
            }
        }
        RampGraph(clip, shown, chosen, clip.sourceTimeAt(playhead - item.timeMs), enabled,
            select = { chosen = it }, add = ::add,
            draft = { next, source -> editing = next; chosen = source },
            finish = { if (it != null) apply(it) else editing = null },
        )
        val duration = if (editing == null) clip.durationMs else clip.copy(speedPoints = shown).durationMs
        SpeedDuration(stringResource(R.string.clip_speed_duration), duration)
        if (selected != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.speed_point_position), color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                    Text(editTime(selected.sourceMs - clip.startMs), style = MaterialTheme.typography.labelMedium)
                }
                TextSelector(SpeedPresets, selected.rate, { clipSpeedLabel(it) }, enabled) { rate ->
                    apply(points.map { if (it.sourceMs == selected.sourceMs) it.copy(rate = rate) else it })
                }
                EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.speed_remove_point), enabled) {
                    apply(points.filterNot { it.sourceMs == selected.sourceMs })
                    chosen = null
                }
            }
            if (shown.any { it.sourceMs > selected.sourceMs }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.speed_segment_easing), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                    Selector(SpeedEase.entries, selected.ease, { it.label }, enabled) { ease ->
                        apply(points.map { if (it.sourceMs == selected.sourceMs) it.copy(ease = ease) else it })
                    }
                }
            }
        } else if (visible.isNotEmpty()) {
            TextSelector(visible, visible.first(), { point ->
                stringResource(R.string.speed_point_format, editTime(point.sourceMs - clip.startMs), clipSpeedLabel(point.rate))
            }, enabled) { chosen = it.sourceMs }
        }
    }
}

internal fun speedFraction(rate: Double) = ((log2(rate) + 3) / 6).toFloat().coerceIn(0f, 1f)

private data class RampTangent(val point: SpeedPoint, val neighbor: SpeedPoint, val outgoing: Boolean) {
    val source: Double get() {
        val direction = neighbor.sourceMs - point.sourceMs
        val handle = if (outgoing) point.outgoing else point.incoming
        return point.sourceMs + direction * handle.dx
    }
    val octave: Double get() = if (outgoing) SpeedBezier(point, neighbor).outgoingOctave
        else SpeedBezier(neighbor, point).incomingOctave

    fun moved(source: Double, octave: Double): SpeedPoint {
        val handle = SpeedHandle((source - point.sourceMs) / (neighbor.sourceMs - point.sourceMs),
            octave - log2(point.rate / 1_000.0)).normalized()
        return if (outgoing) point.copy(outgoing = handle) else point.copy(incoming = handle)
    }
}

private fun rampTangents(points: List<SpeedPoint>, selected: Long?): List<RampTangent> {
    val index = points.indexOfFirst { it.sourceMs == selected }
    if (index < 0) return emptyList()
    val point = points[index]
    val previous = points.getOrNull(index - 1)
    val next = points.getOrNull(index + 1)
    return buildList(2) {
        if (previous?.ease == SpeedEase.Bezier) add(RampTangent(point, previous, outgoing = false))
        if (point.ease == SpeedEase.Bezier && next != null) add(RampTangent(point, next, outgoing = true))
    }
}

@Composable
private fun RampGraph(
    clip: VideoClip, points: List<SpeedPoint>, selected: Long?, playhead: Long, enabled: Boolean,
    select: (Long) -> Unit, add: (Long, Int) -> Unit,
    draft: (List<SpeedPoint>, Long) -> Unit, finish: (List<SpeedPoint>?) -> Unit,
) {
    val current by rememberUpdatedState(points)
    val currentSelection by rememberUpdatedState(selected)
    val onSelect by rememberUpdatedState(select)
    val onAdd by rememberUpdatedState(add)
    val onDraft by rememberUpdatedState(draft)
    val onFinish by rememberUpdatedState(finish)
    val label = stringResource(R.string.speed_curve)
    val actions = points.filter { it.sourceMs in clip.startMs..clip.endMs }.map {
        CustomAccessibilityAction(
            stringResource(R.string.speed_point_format, editTime(it.sourceMs - clip.startMs), clipSpeedLabel(it.rate)),
        ) { onSelect(it.sourceMs); true }
    }
    val shape = RoundedCornerShape(12.dp)

    Canvas(Modifier.fillMaxWidth().height(158.dp).background(Viewer, shape).border(1.dp, Outline, shape)
        .semantics {
            contentDescription = label
            customActions = actions
        }
        .pointerInput(clip.id, clip.startMs, clip.endMs, enabled) {
            if (!enabled) return@pointerInput
            val inset = 13.dp.toPx()
            val w = (size.width - 2 * inset).coerceAtLeast(1f)
            val h = (size.height - 2 * inset).coerceAtLeast(1f)
            fun point(p: SpeedPoint) = Offset(inset + w * ((p.sourceMs - clip.startMs).toFloat() / clip.sourceDurationMs),
                inset + h * (1 - speedFraction(p.rate / 1_000.0)))
            fun sourceAt(x: Float) = clip.startMs + clip.sourceDurationMs * ((x - inset) / w).coerceIn(0f, 1f).toDouble()
            fun octaveAt(y: Float) = ((1 - ((y - inset) / h).coerceIn(0f, 1f)) * 6 - 3).toDouble()
            fun rate(y: Float) = (2.0.pow(octaveAt(y)) * 1_000).roundToInt().coerceIn(ClipSpeedRange)
            fun tangentPosition(tangent: RampTangent) = Offset(
                inset + w * ((tangent.source - clip.startMs) / clip.sourceDurationMs).toFloat(),
                inset + h * ((3 - tangent.octave) / 6).toFloat(),
            )
            awaitEachGesture {
                val down = awaitFirstDown()
                val original = current
                val nearest = original.filter { it.sourceMs in clip.startMs..clip.endMs }
                    .minByOrNull { (point(it) - down.position).getDistanceSquared() }
                    ?.takeIf { (point(it) - down.position).getDistance() <= 23.dp.toPx() }
                val tangent = rampTangents(original, currentSelection)
                    .filter { it.source in clip.startMs.toDouble()..clip.endMs.toDouble() }
                    .minByOrNull { (tangentPosition(it) - down.position).getDistanceSquared() }
                    ?.takeIf { (tangentPosition(it) - down.position).getDistance() <= 18.dp.toPx() &&
                        (nearest == null || (tangentPosition(it) - down.position).getDistanceSquared() <
                            (point(nearest) - down.position).getDistanceSquared()) }
                val handle = tangent?.point ?: nearest
                var moved: List<SpeedPoint>? = null
                var complete = false
                var lastSource = handle?.sourceMs
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val touch = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (touch.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                        val delta = touch.position - down.position
                        if (moved != null || delta.getDistance() > minOf(viewConfiguration.touchSlop, 5.dp.toPx())) {
                            if (handle == null) break
                            val replacement = if (tangent != null) {
                                val origin = tangentPosition(tangent)
                                tangent.moved(sourceAt(origin.x + delta.x), octaveAt(origin.y + delta.y))
                            } else {
                                val origin = point(handle)
                                val source = sourceAt(origin.x + delta.x).roundToLong()
                                val duplicate = original.any { it.sourceMs == source && it != handle }
                                handle.copy(sourceMs = if (duplicate) lastSource ?: handle.sourceMs else source,
                                    rate = rate(origin.y + delta.y))
                            }
                            lastSource = replacement.sourceMs
                            val next = original.map { if (it == handle) replacement else it }.sortedBy(SpeedPoint::sourceMs)
                            moved = next
                            onDraft(next, replacement.sourceMs)
                            touch.consume()
                        } else if (!touch.pressed) {
                            touch.consume()
                            if (handle != null) onSelect(handle.sourceMs)
                            else onAdd(sourceAt(touch.position.x).roundToLong(), rate(touch.position.y))
                        }
                        if (!touch.pressed) {
                            complete = true
                            break
                        }
                    }
                } finally {
                    if (moved != null) onFinish(moved.takeIf { complete && it != original })
                }
            }
        },
    ) {
        val inset = 13.dp.toPx()
        val width = (size.width - 2 * inset).coerceAtLeast(1f)
        val height = (size.height - 2 * inset).coerceAtLeast(1f)
        fun x(source: Double) = inset + width * ((source - clip.startMs) / clip.sourceDurationMs).toFloat()
        fun y(rate: Double) = inset + height * (1 - speedFraction(rate))

        for (tick in 0..6) {
            val row = inset + height * tick / 6
            drawLine(Outline.copy(alpha = if (tick == 3) .9f else .4f), Offset(inset, row), Offset(inset + width, row), 1.dp.toPx())
        }
        for (tick in 0..4) {
            val col = inset + width * tick / 4
            drawLine(Outline.copy(alpha = .4f), Offset(col, inset), Offset(col, inset + height), 1.dp.toPx())
        }
        val cursor = x(playhead.toDouble())
        drawLine(TextSecondary, Offset(cursor, inset), Offset(cursor, inset + height), 1.dp.toPx())

        val curve = Path()
        val times = (List(121) { clip.startMs + clip.sourceDurationMs * it / 120.0 } +
            points.filter { it.sourceMs in clip.startMs..clip.endMs }.flatMap {
                listOf((it.sourceMs - .0001).coerceAtLeast(clip.startMs.toDouble()), it.sourceMs.toDouble())
            }).distinct().sorted()
        times.forEachIndexed { i, source ->
            val rate = points.rateAt(source, clip.speed)
            if (i == 0) curve.moveTo(x(source), y(rate)) else curve.lineTo(x(source), y(rate))
        }
        drawPath(curve, Accent, style = Stroke(2.dp.toPx()))
        for (tangent in rampTangents(points, selected)) {
            if (tangent.source !in clip.startMs.toDouble()..clip.endMs.toDouble()) continue
            val anchor = Offset(x(tangent.point.sourceMs.toDouble()), y(tangent.point.rate / 1_000.0))
            val end = Offset(x(tangent.source), y(2.0.pow(tangent.octave)))
            drawLine(Accent.copy(alpha = .8f), anchor, end, 1.dp.toPx())
            drawCircle(Accent, 5.dp.toPx(), end, style = Stroke(1.5.dp.toPx()))
        }
        for (point in points) {
            if (point.sourceMs !in clip.startMs..clip.endMs) continue
            val at = Offset(x(point.sourceMs.toDouble()), y(point.rate / 1_000.0))
            drawCircle(TextPrimary, (if (point.sourceMs == selected) 7 else 5).dp.toPx(), at)
            drawCircle(if (point.sourceMs == selected) Accent else Viewer, 3.dp.toPx(), at)
        }
    }
}
