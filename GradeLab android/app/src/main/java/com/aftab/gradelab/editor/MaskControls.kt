package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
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
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private enum class MaskInspector(val label: Int) {
    Color(R.string.mask_color), Geometry(R.string.mask_geometry),
}

internal enum class MaskField(val label: Int, val limit: ClosedFloatingPointRange<Float>) {
    Feather(R.string.mask_feather, 0f..100f),
    Opacity(R.string.mask_opacity, 0f..100f),
    Rotation(R.string.mask_rotation, -180f..180f),
    CenterX(R.string.mask_center_x, 0f..100f),
    CenterY(R.string.mask_center_y, 0f..100f),
    Width(R.string.mask_width, 1f..200f),
    Height(R.string.mask_height, 1f..200f),
    Scale(R.string.text_scale, 5f..600f),
    Corners(R.string.mask_corners, 0f..100f);

    fun get(mask: LocalMask): Float = when (this) {
        Feather -> mask.feather * 100f
        Opacity -> mask.opacity * 100f
        Rotation -> mask.rotation
        CenterX -> mask.center.x * 100f
        CenterY -> mask.center.y * 100f
        Width -> mask.width * 100f
        Height -> mask.height * 100f
        Scale -> mask.scale * 100f
        Corners -> mask.corners * 100f
    }

    fun set(mask: LocalMask, value: Float, quantize: Boolean = true): LocalMask {
        val amount = (if (quantize) value.roundToInt().toFloat() else value).coerceIn(limit)
        return when (this) {
            Feather -> mask.copy(feather = amount / 100f)
            Opacity -> mask.copy(opacity = amount / 100f)
            Rotation -> mask.copy(rotation = amount)
            CenterX -> mask.copy(center = mask.center.copy(x = amount / 100f))
            CenterY -> mask.copy(center = mask.center.copy(y = amount / 100f))
            Width -> mask.copy(width = amount / 100f)
            Height -> mask.copy(height = amount / 100f)
            Scale -> mask.copy(scale = amount / 100f)
            Corners -> mask.copy(corners = amount / 100f)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@UnstableApi
@Composable
internal fun MaskPanel(model: EditorModel, mask: LocalMask?, enabled: Boolean) {
    var mode by rememberSaveable { mutableStateOf(MaskInspector.Color) }
    var parameter by rememberSaveable { mutableStateOf(Adjustment.Exposure) }
    var field by rememberSaveable { mutableStateOf(MaskField.Feather) }

    if (mask == null) {
        Text(
            stringResource(R.string.mask_empty_detail),
            color = TextSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        FilledTonalButton(onClick = model::addMask, enabled = enabled) {
            Text(stringResource(R.string.mask_add))
        }
        return
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Selector(MaskShape.entries, mask.shape, { it.label }, enabled) { shape ->
            if (shape == MaskShape.Freehand && mask.vertices.isEmpty()) model.changeMaskDrawing(true)
            else {
                model.resetMaskDrawing()
                model.commitGrade()
                model.adjustMask { it.copy(shape = shape) }
                model.commitGrade()
            }
        }
        FilterChip(
            selected = mask.inverted,
            onClick = {
                model.commitGrade()
                model.adjustMask { it.copy(inverted = !it.inverted) }
                model.commitGrade()
            },
            label = { Text(stringResource(R.string.mask_invert)) },
            enabled = enabled,
        )
        FilterChip(
            selected = model.state.maskMatte,
            onClick = { model.setMaskMatte(!model.state.maskMatte) },
            label = { Text(stringResource(R.string.mask_show)) },
            enabled = enabled && !model.state.comparing,
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in MaskInspector.entries) {
            FilterChip(
                selected = option == mode,
                onClick = { model.commitGrade(); mode = option },
                label = { Text(stringResource(option.label)) },
            )
        }
    }
    val position = model.state.timeline?.editingPosition(model.state.playheadMs, model.state.selectedClip)
    if (mask.shape == MaskShape.Freehand || model.drawingMask) {
        FreehandPathInspector(model, mask.path, enabled)
    }
    val sourceMs = position?.sourceMs ?: 0
    val effective = mask.resolvedAt(sourceMs)
    when (mode) {
        MaskInspector.Color -> {
            Selector(Adjustment.entries.filter { it.tool != GradeTool.Balance }, parameter, { it.label }, enabled) {
                model.commitGrade()
                parameter = it
            }
            val property = MaskProperty(parameter)
            val value = (mask.adjustments[parameter] ?: 0f) * parameter.displaySign
            AnimatedGradeSlider(
                model = model,
                property = property,
                value = value,
                range = -parameter.limit..parameter.limit,
                format = parameter.valueFormat,
                enabled = enabled,
                onValue = { displayed -> model.adjust(property, displayed * parameter.displaySign) },
                spectrum = GradeSpectra.forAdjustment(parameter),
            )
            if (mask.adjustments.isEmpty()) {
                Text(stringResource(R.string.mask_neutral_detail), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
            }
            if (value != 0f && position?.clip?.animation?.frames(property).isNullOrEmpty()) {
                TextButton(onClick = {
                    model.adjust(property, 0f)
                    model.commitGrade()
                }, enabled = enabled) {
                    Text(stringResource(R.string.reset))
                }
            }
        }
        MaskInspector.Geometry -> {
            val options = if (mask.shape == MaskShape.Gradient) {
                MaskField.entries.filter { it != MaskField.Width && it != MaskField.Height && it != MaskField.Scale && it != MaskField.Corners }
            } else MaskField.entries.filter { it != MaskField.Corners || mask.shape == MaskShape.Rectangle }
            val current = field.takeIf { it in options } ?: MaskField.Feather
            Selector(options, current, { it.label }, enabled) {
                model.commitGrade()
                field = it
            }
            val value = current.get(effective)
            val text = stringResource(
                if (current == MaskField.Rotation) R.string.degrees else R.string.intensity_percent,
                value.roundToInt(),
            )
            ReadoutSlider(
                current.label, value, current.limit, text, enabled,
                { number -> model.adjustMask { current.set(it, number) } },
                model::commitGrade,
                resetValue = current.get(LocalMask()),
            )
            Text(
                stringResource(if (mask.shape == MaskShape.Gradient) R.string.mask_gradient_handle_detail else R.string.mask_handle_detail),
                color = TextSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }

    if (position != null) {
        val asset = model.state.assets[position.clip.assetId]
        if (asset != null && (mask.shape != MaskShape.Gradient || mask.motion.points.isNotEmpty())) {
            MaskTrackingControls(model, position, asset.frameMs, mask, enabled)
        }
    }

    TextButton(onClick = model::removeMask, enabled = enabled) {
        Text(stringResource(R.string.mask_remove), color = MaterialTheme.colorScheme.error)
    }
}

internal data class MaskPreviewLayout(
    val canvasAspect: Float,
    val surface: MaskRect? = null,
    val placement: ClipPlacement = ClipPlacement.Identity,
) {
    fun project(w: Float, h: Float): MaskPreviewProjection =
        MaskPreviewProjection(surface ?: MaskRect(0f, 0f, w, h).fit(canvasAspect), placement)
}

internal class MaskPreviewProjection(private val canvas: MaskRect, private val placement: ClipPlacement) {
    fun toScreen(source: MaskUv): MaskUv = canvas.toScreen(placement.toCanvas(source))

    fun toSource(screen: MaskUv): MaskUv = placement.toSource(canvas.toSource(screen))

    fun contains(screen: MaskUv): Boolean {
        if (!canvas.contains(screen)) return false
        val source = toSource(screen)
        return source.x in -.0001f..1.0001f && source.y in -.0001f..1.0001f
    }

    val visible: MaskRect = run {
        val corners = placement.corners().map(canvas::toScreen)
        val left = maxOf(canvas.left, corners.minOf { it.x })
        val top = maxOf(canvas.top, corners.minOf { it.y })
        val right = minOf(canvas.left + canvas.width, corners.maxOf { it.x })
        val bottom = minOf(canvas.top + canvas.height, corners.maxOf { it.y })
        MaskRect(left, top, (right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f))
    }
}

private enum class MaskHandle { Move, Resize, Rotate, Vertex, Incoming, Outgoing }

private data class Handle(val type: MaskHandle, val point: MaskUv, val anchor: MaskUv? = null, val vertex: Int = -1)

private fun handles(mask: LocalMask, image: MaskPreviewProjection, margin: Float, selected: Int?): List<Handle> = buildList {
    val center = image.toScreen(mask.center)
    if (image.visible.contains(center)) add(Handle(MaskHandle.Move, center))
    if (mask.shape != MaskShape.Gradient) {
        val corner = image.toScreen(mask.sourceAt(MaskUv(mask.scaledWidth * 0.5f, mask.scaledHeight * 0.5f)))
        val point = if (mask.shape == MaskShape.Freehand) {
            val edge = corner - center
            val length = kotlin.math.hypot(edge.x, edge.y).coerceAtLeast(1f)
            corner + edge * (margin / (2f * length))
        } else corner
        if (image.visible.contains(point)) add(Handle(MaskHandle.Resize, point))
    }

    if (mask.shape == MaskShape.Freehand) {
        mask.vertices.forEachIndexed { index, uv ->
            val point = image.toScreen(mask.anchorOnSource(uv))
            if (image.visible.contains(point)) add(Handle(MaskHandle.Vertex, point, vertex = index))
        }
        if (selected != null && selected in mask.vertices.indices) {
            val knot = mask.vertices[selected]
            val centerOfPoint = image.toScreen(mask.anchorOnSource(knot))
            val tangent = mask.path.suggested(selected)
            listOf(MaskHandle.Incoming to tangent.incoming, MaskHandle.Outgoing to tangent.outgoing).forEach { (type, offset) ->
                if (offset != null) {
                    val point = image.toScreen(mask.anchorOnSource(knot + offset))
                    if (image.visible.contains(point)) add(Handle(type, point, centerOfPoint, selected))
                }
            }
        }
    }
    val guideY = if (mask.shape == MaskShape.Gradient) minOf(mask.feather * 0.5f, 0.12f) else mask.scaledHeight * 0.5f
    for (direction in listOf(-1f, 1f)) {
        val edge = image.toScreen(mask.sourceAt(MaskUv(0f, guideY * direction)))
        val axis = image.toScreen(mask.sourceAt(MaskUv(0f, direction))) - center
        val length = sqrt(axis.x * axis.x + axis.y * axis.y).coerceAtLeast(1f)
        val point = edge + MaskUv(axis.x / length * margin, axis.y / length * margin)
        if (image.visible.contains(point)) {
            add(Handle(MaskHandle.Rotate, point, edge))
            break
        }
    }
}

private fun MaskUv.offset() = Offset(x, y)

private fun Offset.uv() = MaskUv(x, y)

// Approximate the feather guide in normalized mask space, where the shader measures distance.
private fun List<MaskUv>.offsetContour(distance: Float): List<MaskUv> = mapIndexed { index, point ->
    fun normal(edge: MaskUv): MaskUv {
        val length = kotlin.math.hypot(edge.x, edge.y).coerceAtLeast(.0001f)
        return MaskUv(-edge.y / length, edge.x / length)
    }
    val incoming = normal(point - this[(index + size - 1) % size])
    val outgoing = normal(this[(index + 1) % size] - point)
    val cosine = incoming.x * outgoing.x + incoming.y * outgoing.y
    point + (incoming + outgoing) * (distance / (1f + cosine).coerceAtLeast(.5f))
}

@UnstableApi
@Composable
internal fun MaskPreviewOverlay(
    model: EditorModel, mask: LocalMask, layout: MaskPreviewLayout, layerId: String? = null, lockAspect: Boolean = false,
) {
    if (mask.shape == MaskShape.Freehand && mask.vertices.size < 3) return
    val clip = model.state.selectedClip
    val source = model.state.source?.uri
    val latestMask by rememberUpdatedState(mask)
    val latestLayout by rememberUpdatedState(layout)
    val label = stringResource(R.string.mask_geometry)

    Canvas(
        Modifier.fillMaxSize()
            .semantics { contentDescription = label }
            .pointerInput(model, source, clip, layerId, lockAspect) {
                val hit = 24.dp.toPx()
                val vertexHit = 16.dp.toPx()
                val rotationMargin = 26.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val image = latestLayout.project(size.width.toFloat(), size.height.toFloat())
                    if (image.visible.width <= 0f || image.visible.height <= 0f) return@awaitEachGesture
                    val original = latestMask
                    val origin = image.toSource(down.position.uv())
                    val local = original.anchorFromSource(origin)
                    val inside = original.shape == MaskShape.Freehand && image.contains(down.position.uv()) &&
                        polygonDistance(original.path.outline(), local.x, local.y) < 0f
                    val handle = handles(original, image, rotationMargin, model.selectedMaskAnchor)
                        .filter { (it.point.offset() - down.position).getDistance() <=
                            if (it.vertex >= 0) vertexHit else hit }
                        .minByOrNull { (it.point.offset() - down.position).getDistance() }
                        ?: (if (inside) Handle(MaskHandle.Move, down.position.uv()) else null)
                        ?: return@awaitEachGesture
                    if (down.isConsumed) return@awaitEachGesture
                    down.consume()
                    var token: Long? = null
                    var finished = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.count { it.pressed } > 1) break
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if (!change.pressed) {
                                finished = true
                                if (handle.vertex >= 0) model.selectMaskAnchor(handle.vertex)
                                change.consume()
                                break
                            }
                            if (token == null) {
                                if ((change.position - down.position).getDistance() < viewConfiguration.touchSlop) continue
                                token = model.beginMaskDrag(clip, layerId) ?: break
                                if (handle.vertex >= 0) model.selectMaskAnchor(handle.vertex)
                            }
                            val current = image.toSource(change.position.uv())
                            val target = original.anchorFromSource(current)
                            val updated = when (handle.type) {
                                MaskHandle.Move -> original.moved(origin, current)
                                MaskHandle.Resize -> if (!lockAspect) original.resized(origin, current) else {
                                    val a = original.localAt(origin)
                                    val b = original.localAt(current)
                                    val ratio = kotlin.math.hypot(b.x, b.y) / kotlin.math.hypot(a.x, a.y).coerceAtLeast(.001f)
                                    original.copy(scale = (original.scale * ratio).coerceIn(.05f, 6f))
                                }
                                MaskHandle.Rotate -> original.turned(origin, current)
                                MaskHandle.Vertex -> original.withPath(original.path.move(handle.vertex, target))
                                MaskHandle.Incoming, MaskHandle.Outgoing -> original.withPath(original.path.handle(
                                    handle.vertex, handle.type == MaskHandle.Incoming, target,
                                ))
                            }
                            change.consume()
                            model.dragMask(requireNotNull(token), updated)
                        }
                    } finally {
                        token?.let { model.endMaskDrag(it, finished) }
                    }
                }
            },
    ) {
        val image = layout.project(size.width, size.height)
        val visible = image.visible
        if (visible.width <= 0f || visible.height <= 0f) return@Canvas
        val margin = 26.dp.toPx()
        val shadow = Color.Black.copy(alpha = 0.85f)
        val guide = if (model.state.maskMatte || mask.shape == MaskShape.Freehand || layerId != null) Accent else Color.White

        fun sourcePoint(x: Float, y: Float) = image.toScreen(mask.sourceAt(MaskUv(x, y))).offset()

        fun freehandOutline(offset: Float): List<Offset> {
            val points = mask.path.outline()
            return (if (offset == 0f) points else points.offsetContour(offset))
                .map { image.toScreen(mask.anchorOnSource(it)).offset() }
        }

        fun outline(scale: Float, offset: Float = 0f): Path {
            val x = mask.scaledWidth * 0.5f * scale
            val y = mask.scaledHeight * 0.5f * scale
            val points = if (mask.shape == MaskShape.Freehand && mask.vertices.isNotEmpty()) {
                freehandOutline(offset)
            } else if (mask.shape == MaskShape.Rectangle) {
                val corner = mask.corners * minOf(x, y) * .85f
                val centers = listOf(MaskUv(x - corner, y - corner), MaskUv(-x + corner, y - corner),
                    MaskUv(-x + corner, -y + corner), MaskUv(x - corner, -y + corner))
                centers.flatMapIndexed { quadrant, center ->
                    (0..8).map { step ->
                        val angle = (quadrant + step / 8f) * PI.toFloat() / 2
                        sourcePoint(center.x + cos(angle) * corner, center.y + sin(angle) * corner)
                    }
                }
            } else {
                (0 until 64).map {
                    val angle = it * PI.toFloat() / 32f
                    sourcePoint(x * cos(angle), y * sin(angle))
                }
            }
            return Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
        }

        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        fun guideLine(from: Offset, to: Offset, dashed: Boolean = false) {
            val effect = if (dashed) dash else null
            drawLine(shadow, from, to, 3.dp.toPx(), pathEffect = effect)
            drawLine(guide, from, to, 1.2.dp.toPx(), pathEffect = effect)
        }

        clipRect(visible.left, visible.top, visible.left + visible.width, visible.top + visible.height) {
            if (mask.shape == MaskShape.Gradient) {
                guideLine(sourcePoint(-3f, 0f), sourcePoint(3f, 0f))
                if (mask.feather > 0.001f) {
                    val edge = mask.feather * 0.5f
                    guideLine(sourcePoint(-3f, -edge), sourcePoint(3f, -edge), true)
                    guideLine(sourcePoint(-3f, edge), sourcePoint(3f, edge), true)
                }
            } else {
                val outer = outline(1f)
                val freehand = mask.shape == MaskShape.Freehand
                drawPath(outer, shadow, style = Stroke(if (freehand) 4.dp.toPx() else 3.dp.toPx()))
                drawPath(outer, guide, style = Stroke(if (freehand) 1.8.dp.toPx() else 1.2.dp.toPx()))
                if (freehand && mask.feather > .001f) {
                    val feather = maxOf(.008f, mask.feather * .22f)
                    val style = Stroke(1.dp.toPx(), pathEffect = dash)
                    drawPath(outline(1f, -feather), guide.copy(alpha = .55f), style = style)
                    drawPath(outline(1f, feather), guide.copy(alpha = .55f), style = style)
                } else if (!freehand && mask.feather in 0.001f..0.985f) {
                    val edge = outline(1f - mask.feather)
                    drawPath(edge, shadow, style = Stroke(3.dp.toPx(), pathEffect = dash))
                    drawPath(edge, guide, style = Stroke(1.1.dp.toPx(), pathEffect = dash))
                }
            }
        }
        val controls = handles(mask, image, margin, model.selectedMaskAnchor)
        controls.filter { it.type == MaskHandle.Incoming || it.type == MaskHandle.Outgoing }.forEach { handle ->
            handle.anchor?.let { guideLine(it.offset(), handle.point.offset()) }
        }
        for (handle in controls) {
            val point = handle.point.offset()
            when (handle.type) {
                MaskHandle.Vertex -> {
                    val active = handle.vertex == model.selectedMaskAnchor
                    drawCircle(shadow, (if (active) 8.dp else 7.dp).toPx(), point)
                    drawCircle(if (active) Accent else Color.White, (if (active) 6.4.dp else 5.4.dp).toPx(), point)
                }
                MaskHandle.Incoming, MaskHandle.Outgoing -> {
                    drawCircle(shadow, 6.dp.toPx(), point)
                    drawCircle(Accent, 4.5.dp.toPx(), point)
                }
                MaskHandle.Move -> {
                    drawCircle(shadow, 8.dp.toPx(), point)
                    drawCircle(guide, 6.dp.toPx(), point)
                    drawCircle(shadow, 2.dp.toPx(), point)
                }
                MaskHandle.Resize -> {
                    if (mask.shape == MaskShape.Freehand) {
                        drawCircle(shadow, 8.dp.toPx(), point)
                        drawCircle(guide, 6.dp.toPx(), point)
                    } else {
                        val edge = 12.dp.toPx()
                        val topLeft = point - Offset(edge / 2, edge / 2)
                        drawRect(shadow, topLeft - Offset(1.dp.toPx(), 1.dp.toPx()), Size(edge + 2.dp.toPx(), edge + 2.dp.toPx()))
                        drawRect(guide, topLeft, Size(edge, edge))
                    }
                }
                MaskHandle.Rotate -> {
                    handle.anchor?.let { guideLine(it.offset(), point) }
                    drawCircle(shadow, 8.dp.toPx(), point)
                    drawCircle(guide, 5.5.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
                }
            }
        }
    }
}
