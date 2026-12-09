package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.Viewer
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val FullTurn = (2.0 * PI).toFloat()
private val WheelSpectrum = List(13) { Color.hsv(((it * 30f) + 90f) % 360f, .9f, .95f) }
private val WarpGraphShape = RoundedCornerShape(14.dp)
private val WarpPlotInset = 17.dp

@Composable
internal fun warpReadout(point: WarpPoint): Pair<String, String> {
    val (source, target) = point.source to point.target
    return if (point.plane == WarpPlane.HueSaturation) {
        stringResource(R.string.warp_hue_value, (source.x * 360f).roundToInt() % 360, (target.x * 360f).roundToInt() % 360) to
            stringResource(R.string.warp_sat_value, (source.y * 100f).roundToInt(), (target.y * 100f).roundToInt())
    } else {
        stringResource(R.string.warp_chroma_value, (source.x * 100f).roundToInt(), (target.x * 100f).roundToInt()) to
            stringResource(R.string.warp_luma_value, (source.y * 100f).roundToInt(), (target.y * 100f).roundToInt())
    }
}

@Composable
internal fun WarpGraph(
    plane: WarpPlane,
    density: WarpDensity,
    points: List<WarpPoint>,
    selected: WarpPoint?,
    strength: Float,
    enabled: Boolean,
    clipId: String?,
    canAdd: Boolean,
    onSelect: (WarpPoint) -> Unit,
    onEdit: (WarpPoint) -> Unit,
    onCommit: () -> Unit,
) {
    var draggingId by remember(plane, clipId) { mutableStateOf<String?>(null) }
    val currentPoints by rememberUpdatedState(points)
    val mayAdd by rememberUpdatedState(canAdd)
    val select by rememberUpdatedState(onSelect)
    val edit by rememberUpdatedState(onEdit)
    val commit by rememberUpdatedState(onCommit)
    val name = stringResource(plane.label)
    val selection = selected?.let { warpReadout(it) }
    val count = pluralStringResource(R.plurals.warp_adjustment_count, points.size, points.size)
    val hint = stringResource(R.string.warp_hint)
    val readout = selection?.let { "${it.first}\n${it.second}" }
    val measurer = rememberTextMeasurer()
    val textStyle = MaterialTheme.typography.labelMedium.copy(
        color = TextPrimary, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center,
    )
    val isWheel = plane == WarpPlane.HueSaturation
    val activePoints = remember(points) { points.filter { it.source != it.target && it.weight > 0f } }

    Canvas(
        Modifier.fillMaxWidth().aspectRatio(if (isWheel) 1.25f else 1.56f)
            .background(Viewer, WarpGraphShape).border(1.dp, Color.White.copy(alpha = .13f), WarpGraphShape)
            .semantics {
                contentDescription = "$name. $hint"
                stateDescription = readout ?: count
            }
            .pointerInput(plane, density, enabled, clipId) {
                if (!enabled) return@pointerInput
                var lastTappedId: String? = null
                var lastTapMillis = 0L
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val plot = WarpPlot(plane, Offset(size.width / 2f, size.height / 2f), WarpPlotInset.toPx())
                    val hitRadius = 22.dp.toPx()
                    val handle = currentPoints.minByOrNull { (plot.screen(it.target) - down.position).getDistanceSquared() }
                        ?.takeIf { (plot.screen(it.target) - down.position).getDistance() <= hitRadius }
                    val movementThreshold = if (handle == null) viewConfiguration.touchSlop
                    else minOf(viewConfiguration.touchSlop, 4.dp.toPx())
                    var moved = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val touch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (touch.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                            val delta = touch.position - down.position
                            if (!moved && delta.getDistance() > movementThreshold) {
                                if (handle == null) break // Give the surrounding inspector its scroll gesture.
                                moved = true
                                lastTappedId = null
                                commit()
                                select(handle)
                                draggingId = handle.id
                            }
                            if (moved && handle != null) {
                                touch.consume()
                                edit(handle.copy(target = plot.value(plot.screen(handle.target) + delta, handle.target.x)))
                            } else if (!touch.pressed) {
                                if (handle != null) {
                                    touch.consume()
                                    select(handle)
                                    val elapsed = touch.uptimeMillis - lastTapMillis
                                    if (lastTappedId == handle.id && elapsed in 40L..viewConfiguration.doubleTapTimeoutMillis) {
                                        if (handle.target != handle.source) {
                                            edit(handle.copy(target = handle.source))
                                            commit()
                                        }
                                        lastTappedId = null
                                    } else {
                                        lastTappedId = handle.id
                                        lastTapMillis = touch.uptimeMillis
                                    }
                                } else if (plot.contains(touch.position, 8.dp.toPx())) {
                                    touch.consume()
                                    lastTappedId = null
                                    val source = plot.snap(plot.value(touch.position), density)
                                    val occupied = plot.pointNearSource(currentPoints, source, density.defaultRadius / 2f)
                                    if (occupied != null) {
                                        select(occupied)
                                    } else if (mayAdd) {
                                        val point = WarpPoint(plane, source, radius = density.defaultRadius)
                                        edit(point)
                                        select(point)
                                        commit()
                                    }
                                }
                            }
                            if (!touch.pressed) break
                        }
                    } finally {
                        if (moved) {
                            draggingId = null
                            commit()
                        }
                    }
                }
            },
    ) {
        val plot = WarpPlot(plane, center, WarpPlotInset.toPx())
        drawWarpBackground(plot, isWheel)
        drawWarpMesh(plot, plane, density, activePoints, strength)
        if (selected != null) {
            val contour = Path()
            for (step in 0..72) {
                val angle = FullTurn * step / 72f
                val coordinate = selected.source + MaskUv(cos(angle) * selected.radius, sin(angle) * selected.radius)
                val pixel = plot.screen(coordinate)
                if (step == 0) contour.moveTo(pixel.x, pixel.y) else contour.lineTo(pixel.x, pixel.y)
            }
            drawPath(contour, Color.White.copy(alpha = .47f),
                style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))))
        }
        for (point in points) {
            if (point.id != selected?.id) drawWarpHandle(plot, point, active = false)
        }
        if (selected != null) drawWarpHandle(plot, selected, active = true)
        if (selected != null && readout != null && selected.id == draggingId) {
            val anchor = plot.screen(selected.target)
            val margin = 6.dp.toPx()
            val padding = Offset(8.dp.toPx(), 5.dp.toPx())
            val layout = measurer.measure(readout, textStyle, constraints = Constraints(
                maxWidth = (size.width - 2f * (margin + padding.x)).roundToInt().coerceAtLeast(0),
            ))
            val bubbleSize = Size(
                layout.size.width + 2f * padding.x, layout.size.height + 2f * padding.y,
            )
            val topLeft = Offset(
                (anchor.x - bubbleSize.width / 2f).coerceIn(margin, (size.width - bubbleSize.width - margin).coerceAtLeast(margin)),
                (anchor.y - bubbleSize.height - 18.dp.toPx()).coerceAtLeast(margin),
            )
            drawRoundRect(Color.Black.copy(alpha = .8f), topLeft, bubbleSize, CornerRadius(6.dp.toPx()))
            drawText(layout, topLeft = topLeft + padding)
        }
    }
}

private fun DrawScope.drawWarpBackground(plot: WarpPlot, isWheel: Boolean) {
    val bounds = plot.bounds
    if (isWheel) {
        drawCircle(Brush.sweepGradient(WheelSpectrum, bounds.center), plot.radius, bounds.center)
        drawCircle(Brush.radialGradient(listOf(Background, Background.copy(alpha = 0f)), bounds.center, plot.radius),
            plot.radius, bounds.center)
        drawCircle(Color.White.copy(alpha = .14f), plot.radius, bounds.center, style = Stroke(1.dp.toPx()))
    } else {
        val corner = CornerRadius(6.dp.toPx())
        drawRoundRect(Brush.verticalGradient(listOf(Color.White, Color.Black), bounds.top, bounds.bottom),
            bounds.topLeft, bounds.size, corner)
        drawRoundRect(Brush.horizontalGradient(listOf(Background.copy(alpha = .85f), Color.Transparent), bounds.left, bounds.right),
            bounds.topLeft, bounds.size, corner)
    }
}

private fun DrawScope.drawWarpMesh(
    plot: WarpPlot, plane: WarpPlane, density: WarpDensity, active: List<WarpPoint>, strength: Float,
) {
    val isWheel = plane == WarpPlane.HueSaturation
    val warped = active.isNotEmpty() && strength > 0f
    val path = Path()
    val firstRow = if (isWheel) 1 else 0

    fun addVertex(x: Float, y: Float, first: Boolean) {
        val shift = if (warped) warpDisplacement(active, plane, x, y) else MaskUv(0f, 0f)
        val pixel = plot.screen(MaskUv(x + shift.x * strength, y + shift.y * strength))
        if (first) path.moveTo(pixel.x, pixel.y) else path.lineTo(pixel.x, pixel.y)
    }

    val horizontalSteps = if (warped || isWheel) density.columns * 6 else 1
    for (row in firstRow..density.rows) {
        val y = row.toFloat() / density.rows
        for (step in 0..horizontalSteps) {
            addVertex(step.toFloat() / horizontalSteps, y, step == 0)
        }
    }
    val lastColumn = if (isWheel) density.columns - 1 else density.columns
    val verticalSteps = if (warped) (density.rows - firstRow) * 6 else 1
    for (column in 0..lastColumn) {
        val x = column.toFloat() / density.columns
        for (step in 0..verticalSteps) {
            val y = (firstRow + (density.rows - firstRow) * step.toFloat() / verticalSteps) / density.rows
            addVertex(x, y, step == 0)
        }
    }
    drawPath(path, Color.White.copy(alpha = if (warped) .23f else .14f), style = Stroke(1.dp.toPx()))
}

private fun DrawScope.drawWarpHandle(plot: WarpPlot, point: WarpPoint, active: Boolean) {
    val source = plot.screen(point.source)
    val target = plot.screen(point.target)
    val shadow = Color.Black.copy(alpha = .62f)
    val edge = Color.White.copy(alpha = .9f)
    if ((target - source).getDistanceSquared() > .25f) {
        drawLine(shadow, source, target, 3.5.dp.toPx(), cap = StrokeCap.Round)
        drawLine(edge, source, target, 1.5.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(shadow, 3.5.dp.toPx(), source, style = Stroke(3.dp.toPx()))
        drawCircle(edge, 3.5.dp.toPx(), source, style = Stroke(1.5.dp.toPx()))
    }
    val radius = if (active) 7.dp.toPx() else 5.dp.toPx()
    drawCircle(shadow, radius + 2.dp.toPx(), target)
    drawCircle(if (active) Accent else Color.Black.copy(alpha = .65f), radius, target)
    drawCircle(if (active) Color.White else edge, radius, target, style = Stroke(2.dp.toPx()))
}

internal class WarpPlot(private val plane: WarpPlane, private val center: Offset, inset: Float) {
    val radius = (minOf(center.x, center.y) - inset).coerceAtLeast(1f)
    val bounds = if (plane == WarpPlane.HueSaturation) Rect(center, radius) else Rect(
        left = inset, top = inset, right = (2f * center.x - inset).coerceAtLeast(inset + 1f),
        bottom = (2f * center.y - inset).coerceAtLeast(inset + 1f),
    )

    fun screen(p: MaskUv): Offset {
        if (plane == WarpPlane.HueSaturation) {
            val angle = (p.x - .25f) * FullTurn
            return center + Offset(cos(angle), sin(angle)) * (radius * p.y.coerceIn(0f, 1f))
        }
        return Offset(
            bounds.left + p.x.coerceIn(0f, 1f) * bounds.width,
            bounds.bottom - p.y.coerceIn(0f, 1f) * bounds.height,
        )
    }

    fun value(pixel: Offset, neutralHue: Float = 0f): MaskUv {
        if (plane == WarpPlane.HueSaturation) {
            val relative = pixel - center
            val distance = relative.getDistance()
            val hue = if (distance < .001f) neutralHue else wrapHue(atan2(relative.y, relative.x) / FullTurn + .25f)
            return MaskUv(hue, (distance / radius).coerceIn(0f, 1f))
        }
        return MaskUv(((pixel.x - bounds.left) / bounds.width).coerceIn(0f, 1f),
            ((bounds.bottom - pixel.y) / bounds.height).coerceIn(0f, 1f))
    }

    fun contains(pixel: Offset, tolerance: Float): Boolean =
        if (plane == WarpPlane.HueSaturation) (pixel - center).getDistance() <= radius + tolerance
        else bounds.inflate(tolerance).contains(pixel)

    fun snap(p: MaskUv, density: WarpDensity): MaskUv {
        val x = (p.x * density.columns).roundToInt().toFloat() / density.columns
        val row = (p.y * density.rows).roundToInt()
        return if (plane == WarpPlane.HueSaturation) {
            MaskUv(wrapHue(x), row.coerceAtLeast(1).toFloat() / density.rows)
        } else MaskUv(x, row.toFloat() / density.rows)
    }

    fun pointNearSource(points: List<WarpPoint>, coordinate: MaskUv, limit: Float): WarpPoint? =
        points.minByOrNull { sourceDistanceSquared(it, coordinate) }
            ?.takeIf { sourceDistanceSquared(it, coordinate) <= limit * limit }

    private fun sourceDistanceSquared(point: WarpPoint, coordinate: MaskUv): Float {
        val dx = plane.delta(point.source.x, coordinate.x)
        val dy = coordinate.y - point.source.y
        return dx * dx + dy * dy
    }

    private fun wrapHue(hue: Float): Float = if (hue < 0f) hue + 1f else hue % 1f
}
