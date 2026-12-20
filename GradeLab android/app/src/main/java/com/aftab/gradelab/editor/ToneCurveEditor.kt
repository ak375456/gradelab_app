package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextSecondary
import com.aftab.gradelab.ui.theme.Viewer
import kotlin.math.roundToInt

internal val LocalCompactCurveHeight = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.ui.unit.Dp?> { null }

@Composable
internal fun ToneCurveEditor(
    curve: ToneCurve,
    color: Color,
    enabled: Boolean,
    change: (ToneCurve) -> Unit,
    commit: () -> Unit,
    channel: CurveChannel,
) {
    var selection by remember { mutableStateOf<ToneCurvePoint?>(null) }
    val selected = curve.points.indexOf(selection)
    val currentCurve by rememberUpdatedState(curve)
    val currentSelection by rememberUpdatedState(selected)
    val onChange by rememberUpdatedState(change)
    val onCommit by rememberUpdatedState(commit)

    fun add(point: ToneCurvePoint) {
        val (updated, index) = currentCurve.addPoint(point)
        selection = updated.points[index]
        onChange(updated)
        onCommit()
    }

    fun move(index: Int, point: ToneCurvePoint) {
        val latest = currentCurve
        if (index !in latest.points.indices) return
        val updated = latest.movePoint(index, point)
        selection = updated.points[index]
        onChange(updated)
    }

    fun remove(index: Int) {
        selection = null
        onChange(currentCurve.removePoint(index))
        onCommit()
    }

    val label = stringResource(R.string.curves)
    val addLabel = stringResource(R.string.curve_add_point)
    val removeLabel = stringResource(R.string.curve_remove_point)
    val shape = RoundedCornerShape(10.dp)
    Canvas(
        Modifier.fillMaxWidth().height(LocalCompactCurveHeight.current ?: 160.dp).background(Viewer, shape).border(1.dp, Outline, shape)
            .semantics {
                contentDescription = label
                if (enabled) {
                    onClick(addLabel) {
                        val points = currentCurve.points
                        val knots = (listOf(0f, 1f) + points.map { it.x }).distinct().sorted()
                        val gap = knots.zipWithNext().maxBy { (a, b) -> b - a }
                        val x = (gap.first + gap.second) / 2f
                        add(ToneCurvePoint(x, currentCurve.sample(x)))
                        true
                    }
                    if (curve.canRemovePoint(selected)) {
                        customActions = listOf(CustomAccessibilityAction(removeLabel) {
                            remove(selected)
                            true
                        })
                    }
                } else {
                    disabled()
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val plot = CurvePlot(size.width.toFloat(), size.height.toFloat(), 12.dp.toPx())
                    val start = currentCurve
                    val handle = start.points.indices
                        .filter { start.showsHandle(it, currentSelection) }
                        .minByOrNull { (plot.position(start.points[it]) - down.position).getDistanceSquared() }
                        ?.takeIf { (plot.position(start.points[it]) - down.position).getDistance() <= 20.dp.toPx() }
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.any { it.id != down.id && it.pressed }) break
                            val touch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (touch.isConsumed) break
                            val delta = touch.position - down.position
                            val moved = delta.getDistance() >= viewConfiguration.touchSlop
                            if (!touch.pressed) {
                                if (!dragging && !moved) {
                                    touch.consume()
                                    if (handle == null) {
                                        add(plot.point(touch.position))
                                    } else if (handle == currentSelection && start.canRemovePoint(handle)) {
                                        remove(handle)
                                    } else {
                                        selection = start.points[handle]
                                    }
                                }
                                break
                            }
                            if (!dragging && !moved) continue
                            // A drag that starts on empty graph space can scroll the panel.
                            if (handle == null) break
                            dragging = true
                            touch.consume()
                            move(handle, plot.point(plot.position(start.points[handle]) + delta))
                        }
                    } finally {
                        if (dragging) onCommit()
                    }
                }
            },
    ) {
        val plot = CurvePlot(size.width, size.height, 12.dp.toPx())
        for (i in 0..4) {
            val t = i / 4f
            drawLine(Outline, plot.position(t, 0f), plot.position(t, 1f))
            drawLine(Outline, plot.position(0f, t), plot.position(1f, t))
        }
        drawLine(TextSecondary.copy(alpha = .32f), plot.position(0f, curve.neutralAt(0f)), plot.position(1f, curve.neutralAt(1f)))
        if (curve.shape == CurveShape.Cyclic) {
            val start = plot.position(0f, 0f)
            val end = plot.position(1f, 0f)
            drawLine(Brush.horizontalGradient(HueAxisColors, start.x, end.x),
                start + Offset(0f, 6.dp.toPx()), end + Offset(0f, 6.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        }
        val path = Path()
        for (i in 0..96) {
            val x = i / 96f
            val p = plot.position(x, curve.sample(x))
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        curve.points.forEachIndexed { index, point ->
            if (curve.showsHandle(index, selected)) {
                val active = index == selected
                val radius = if (active) 6.dp.toPx() else 4.dp.toPx()
                val center = plot.position(point)
                drawCircle(if (active) color else Viewer, radius, center)
                drawCircle(if (active) Color.White else color, radius, center, style = Stroke(1.5.dp.toPx()))
            }
        }
    }

    val point = curve.points.getOrNull(selected)
    if (point != null) {
        Text(stringResource(R.string.curve_input, (point.x * 100).roundToInt()),
            color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        GradeSlider(
            label = stringResource(R.string.curve_output),
            value = if (curve.shape == CurveShape.Mapping) point.y else (point.y - .5f) * 200f,
            range = if (curve.shape == CurveShape.Mapping) 0f..1f else -100f..100f,
            format = if (curve.shape == CurveShape.Mapping) GradeValueFormat.Percent else GradeValueFormat.Signed,
            enabled = enabled,
            onValue = { move(selected, point.copy(y = if (curve.shape == CurveShape.Mapping) it else .5f + it / 200f)) },
            onFinished = commit,
            neutral = if (curve.shape == CurveShape.Mapping) point.x else 0f,
        )
    }
    ResetAdvanced(enabled && curve != ToneCurve.neutral(curve.shape)) {
        selection = null
        change(ToneCurve.neutral(curve.shape))
        commit()
    }
    CurvesGuide(channel)
}

private fun ToneCurve.showsHandle(index: Int, selected: Int): Boolean {
    val point = points[index]
    return index == selected || canRemovePoint(index) || point.y != neutralAt(point.x)
}

private val HueAxisColors = GradeSpectra.hue(0f, 360f)

private class CurvePlot(width: Float, height: Float, pad: Float) {
    private val inset = minOf(pad, width / 4f, height / 4f)
    private val plotWidth = (width - 2f * inset).coerceAtLeast(1f)
    private val plotHeight = (height - 2f * inset).coerceAtLeast(1f)

    fun position(x: Float, y: Float) = Offset(inset + x * plotWidth, inset + (1f - y) * plotHeight)
    fun position(point: ToneCurvePoint) = position(point.x, point.y)

    fun point(position: Offset) = ToneCurvePoint(
        (position.x - inset) / plotWidth,
        1f - (position.y - inset) / plotHeight,
    )
}
