package com.aftab.gradelab.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt

internal data class ReframeSource(val asset: VideoAsset, val timeMs: Long, val correction: CameraCorrection?)

@UnstableApi
@Composable
internal fun ReframePanel(
    model: EditorModel, showsFrame: Boolean, pickingFocus: Boolean,
    showFrame: (Boolean) -> Unit, pickFocus: (Boolean) -> Unit, graphic: GraphicTrackingWorkspace,
) {
    val state = model.state
    val selection = state.selectedClip?.let { state.timeline?.findClip(it)?.item }
    val asset = selection?.clip?.let { state.assets[it.assetId] }
    val canvas = state.videoCanvas
    val canEdit = state.ready && !state.importing && state.export == null && state.maskTracking == null &&
        model.canEditSelectedVisual()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (selection == null || selection.clip.audioOnly || asset == null ||
            asset.type.isGraphic || asset.type == TimelineMedia.Audio || canvas == null) {
            Text(stringResource(R.string.reframe_choose_clip), color = TextSecondary)
            return@Column
        }
        val clip = selection.clip
        if (clip.reframe == null) {
            FilledTonalButton(
                onClick = {
                    model.setReframeEnabled(clip.id, true)
                    if (!selection.contains(state.playheadMs)) model.selectClip(clip.id)
                    showFrame(true)
                }, enabled = canEdit, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.reframe_add)) }
            return@Column
        }

        var options by remember(clip.id) { mutableStateOf(false) }
        var chooser by remember(clip.id) { mutableStateOf(false) }
        var showFocus by rememberSaveable(clip.id) { mutableStateOf(false) }
        var lane by rememberSaveable(clip.id) { mutableStateOf<ReframeField?>(null) }
        val inside = selection.contains(state.playheadMs)
        val localMs = (state.playheadMs - selection.timeMs).coerceIn(0, clip.durationMs - 1)
        val reframe = clip.reframeAt(localMs) ?: return@Column
        val sourceAspect = asset.width.toFloat() / asset.height
        val canvasAspect = canvas.width.toFloat() / canvas.height
        val enabled = canEdit && inside
        val keyTime = clip.sourceFrameAt(localMs, asset.frameMs)
        val hasFrame = ReframeField.framing(reframe.cropFit).all { field -> clip.animation.frames(field).any { it.sourceMs == keyTime } }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            FilterChip(showsFrame, { model.holdTimelinePlayback(); showFrame(true) },
                { Text(stringResource(R.string.reframe_frame)) })
            FilterChip(!showsFrame, { showFrame(false); pickFocus(false); graphic.picking = null },
                { Text(stringResource(R.string.reframe_result)) })
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Box {
                    EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.graphic_tracking_options), canEdit) {
                        options = true
                    }
                    val targets = state.timeline?.graphicTrackingTargets(clip.id, state.playheadMs).orEmpty()
                    GradeLabMenu(options, { options = false }) {
                        GradeLabMenuItem(text = { Text(stringResource(R.string.graphic_tracking_title)) },
                            enabled = enabled && asset.type != TimelineMedia.Image,
                            onClick = { options = false; chooser = true })
                        GradeLabMenuItem(text = { Text(stringResource(R.string.reframe_remove)) }, destructive = true,
                            onClick = {
                                options = false
                                pickFocus(false)
                                graphic.picking = null
                                graphic.offsetTarget = null
                                model.setReframeEnabled(clip.id, false)
                            })
                    }
                    GradeLabMenu(chooser, { chooser = false }) {
                        if (targets.isEmpty()) {
                            Text(stringResource(R.string.graphic_tracking_no_targets), Modifier.padding(16.dp),
                                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        for (target in targets) {
                            val layer = target.item.clip
                            val tracked = target.graphicPositionFields()?.hasTrackingFor(layer, clip.id) == true
                            val name = graphicTrackingTitle(target, state.assets[layer.assetId])
                            GradeLabMenuItem(text = { Text(name) }, onClick = {
                                chooser = false
                                model.holdTimelinePlayback()
                                pickFocus(false)
                                graphic.picking = layer.id
                                graphic.offsetTarget = null
                                showFrame(true)
                            })
                            if (tracked) GradeLabMenuItem(text = {
                                Text(stringResource(R.string.graphic_tracking_offset_for, name))
                            }, onClick = {
                                chooser = false
                                model.holdTimelinePlayback()
                                pickFocus(false)
                                graphic.picking = null
                                graphic.offsetTarget = layer.id
                                showFrame(false)
                            })
                        }
                    }
                }
            }
        }
        GradeSegmentedSelector(listOf(false, true), reframe.cropFit,
            { if (it) R.string.reframe_fit else R.string.reframe_fill }, enabled) { fit ->
            model.adjustReframe(clip.id) { it.copy(cropFit = fit) }
            model.commitGrade()
            if (fit) showFrame(true)
        }
        if (inside && showsFrame) {
            val hint = when {
                graphic.picking != null -> R.string.graphic_tracking_pick
                pickingFocus -> R.string.reframe_focus_hint
                reframe.cropFit -> R.string.reframe_resize_hint
                else -> R.string.reframe_drag_hint
            }
            Text(stringResource(hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            if (graphic.picking != null) TextButton(onClick = { graphic.picking = null }) {
                Text(stringResource(R.string.cancel))
            }
        } else if (inside && graphic.offsetTarget != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.graphic_tracking_move), Modifier.weight(1f), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { graphic.offsetTarget = null }) { Text(stringResource(R.string.done)) }
            }
        }

        TextButton(
            onClick = { model.toggleReframeKeyframe(clip.id, keyTime) },
            enabled = enabled,
            colors = ButtonDefaults.textButtonColors(contentColor = if (hasFrame) Destructive else Accent),
        ) {
            WorkspaceGlyph(if (hasFrame) WorkspaceGlyphKind.KeyframeSet else WorkspaceGlyphKind.Keyframe,
                if (hasFrame || !enabled) LocalContentColor.current else TextSecondary, Modifier.padding(end = 8.dp).size(24.dp))
            Text(stringResource(if (hasFrame) R.string.reframe_remove_keyframe else R.string.reframe_add_keyframe))
        }
        KeyframeSection(model, canEdit, compact = true, propertyFilter = { it is ReframeField })
        val fields = listOf(ReframeField.Zoom, ReframeField.PanX, ReframeField.PanY, ReframeField.Roll) +
            if (reframe.cropFit) listOf(ReframeField.Width, ReframeField.Height) else emptyList()
        fun set(field: ReframeField, target: Float) = model.adjustReframe(clip.id) {
            it.adjusting(field, target, sourceAspect, canvasAspect)
        }
        for (field in fields) {
            ReframeSlider(model, field, reframe[field], enabled, lane == field, {
                lane = if (lane == field) null else field
            }) { set(field, it) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            FilterChip(showFocus, { showFocus = !showFocus; if (!showFocus) pickFocus(false) },
                { Text(stringResource(R.string.reframe_focus)) })
            TextButton(onClick = {
                model.holdTimelinePlayback()
                graphic.picking = null
                graphic.offsetTarget = null
                showFocus = true
                showFrame(true)
                pickFocus(!pickingFocus)
            }, enabled = enabled) { Text(stringResource(if (pickingFocus) R.string.cancel else R.string.reframe_set_focus)) }
        }
        if (showFocus) {
            for (field in listOf(ReframeField.Blur, ReframeField.Radius, ReframeField.FocusX, ReframeField.FocusY)) {
                ReframeSlider(model, field, reframe[field], enabled, lane == field, {
                    lane = if (lane == field) null else field
                }) { set(field, it) }
            }
        }
    }
}

@UnstableApi
@Composable
private fun ReframeSlider(
    model: EditorModel, field: ReframeField, value: Float, enabled: Boolean,
    lane: Boolean, toggleLane: () -> Unit, set: (Float) -> Unit,
) {
    val label = stringResource(field.label)
    KeyframeControl(model, field, enabled, showLane = lane) { editable, diamond ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = toggleLane, modifier = Modifier.weight(1f), enabled = editable) {
                Text(label, Modifier.fillMaxWidth(), color = TextPrimary)
            }
            Text(if (field == ReframeField.Zoom) stringResource(R.string.reframe_zoom_value, value)
                else if (field == ReframeField.Roll) stringResource(R.string.reframe_angle, value)
                else stringResource(R.string.reframe_percent, (value * 100).roundToInt()),
                color = if (value == field.default) TextSecondary else Accent,
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
            diamond?.invoke()
        }
        EditorSlider(value, set, field.range, enabled = editable, onValueChangeFinished = model::commitGrade,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }, gradeRail = GradeRail(null, field.default))
    }
}

@UnstableApi
@Composable
internal fun ReframeViewfinder(
    model: EditorModel, position: ClipPosition, asset: VideoAsset, canvasAspect: Float,
    pickingFocus: Boolean, finishPicking: () -> Unit, trackSubject: ((MaskUv) -> Unit)? = null,
) {
    val reframe = position.clip.reframeAt(position.localMs) ?: return
    val source = model.reframeSource(position, asset)
    val sourceAspect = source.asset.width.toFloat() / source.asset.height
    val clipId = position.clip.id
    val enabled = model.state.ready && model.canEditSelectedVisual() && model.state.export == null && model.state.maskTracking == null
    val frame by produceState<Pair<ReframeSource, Bitmap?>?>(null, source) {
        delay(60L)
        value = source to model.loadReframeSource(source)
    }
    val loaded = frame?.takeIf { it.first == source }
    val bitmap = loaded?.second
    Box(Modifier.fillMaxSize().background(Color(0xFF161718)), contentAlignment = Alignment.Center) {
        if (bitmap == null) {
            if (loaded == null) CircularProgressIndicator(Modifier.size(28.dp))
            else Text(stringResource(R.string.reframe_unavailable), Modifier.padding(16.dp), color = TextSecondary)
            return@Box
        }

        val image = remember(bitmap) { bitmap.asImageBitmap() }
        var draft by remember(clipId, position.localMs) { mutableStateOf<ClipReframe?>(null) }
        val current by rememberUpdatedState(reframe)
        val didPick by rememberUpdatedState(finishPicking)
        val onSubject by rememberUpdatedState(trackSubject)
        val tracking = trackSubject != null
        val pickingPoint = tracking || pickingFocus
        val grips = remember { listOf(MaskUv(0f, .5f), MaskUv(1f, .5f), MaskUv(.5f, 0f), MaskUv(.5f, 1f),
            MaskUv(0f, 0f), MaskUv(1f, 0f), MaskUv(0f, 1f), MaskUv(1f, 1f)) }
        val previewLabel = stringResource(R.string.reframe_source)
        fun apply(target: ClipReframe) {
            model.holdTimelinePlayback()
            model.adjustReframe(clipId) { target }
            model.commitGrade()
        }
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = previewLabel }
            .pointerInput(clipId, position.localMs, source, canvasAspect, pickingFocus, tracking, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val bounds = MaskRect(0f, 0f, size.width.toFloat(), size.height.toFloat()).fit(sourceAspect)
                    val start = current
                    val map = start.frame(sourceAspect, canvasAspect).map
                    val gestureStart = bounds.toSource(MaskUv(down.position.x, down.position.y))
                    fun distance(grip: MaskUv): Float {
                        val at = bounds.toScreen(map.toCanvas(grip))
                        return hypot(at.x - down.position.x, at.y - down.position.y)
                    }
                    fun inside(point: MaskUv) = map.toSource(point).let { it.x in 0f..1f && it.y in 0f..1f }
                    val hit = 22.dp.toPx()
                    val grip = (if (start.cropFit) grips else listOf(grips.last()))
                        .minByOrNull(::distance)?.takeIf { distance(it) <= hit }
                    if (tracking && !bounds.contains(MaskUv(down.position.x, down.position.y))) return@awaitEachGesture
                    if (pickingFocus && !inside(gestureStart)) return@awaitEachGesture
                    if (!pickingPoint && grip == null && !inside(gestureStart)) return@awaitEachGesture
                    down.consume()
                    var pan = Offset.Zero
                    var pinch = 1f
                    var twist = 0f
                    var moved = false
                    var pinched = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.any { it.isConsumed }) break
                            if (event.changes.none { it.pressed }) {
                                if (pickingPoint && !moved && !pinched) {
                                    val up = event.changes.firstOrNull { it.id == down.id }?.position ?: down.position
                                    val point = bounds.toSource(MaskUv(up.x, up.y))
                                    if (tracking && bounds.contains(MaskUv(up.x, up.y))) onSubject?.invoke(point)
                                    else if (pickingFocus && inside(point)) {
                                        apply(start.focusing(point, sourceAspect, canvasAspect))
                                        didPick()
                                    }
                                } else if (!pickingPoint) draft?.let(::apply)
                                event.changes.forEach { it.consume() }
                                break
                            }
                            pan += event.calculatePan()
                            pinch *= event.calculateZoom()
                            twist += event.calculateRotation()
                            pinched = pinched || event.changes.count { it.pressed } > 1
                            moved = moved || pan.getDistance() > viewConfiguration.touchSlop || pinched
                            event.changes.forEach { it.consume() }
                            if (moved && !pickingPoint) {
                                val delta = MaskUv(pan.x / bounds.width, pan.y / bounds.height)
                                draft = if (grip != null && !pinched && start.cropFit) {
                                    start.resized(grip, delta, sourceAspect, canvasAspect)
                                } else if (grip != null && !pinched) {
                                    val rect = start.crop(sourceAspect, canvasAspect)
                                    val rectPixels = Offset(rect.width * bounds.width / 2, rect.height * bounds.height / 2)
                                    val factor = rectPixels.getDistance() / (rectPixels + pan).getDistance().coerceAtLeast(hit)
                                    start.moved(MaskUv(0f, 0f), factor, sourceAspect, canvasAspect)
                                } else start.moved(delta, pinch, sourceAspect, canvasAspect, twist)
                            }
                        }
                    } finally {
                        draft = null
                    }
                }
            }) {
            val bounds = MaskRect(0f, 0f, size.width, size.height).fit(sourceAspect)
            fun MaskUv.offset() = Offset(x, y)
            val imageSize = IntSize(bounds.width.roundToInt().coerceAtLeast(1), bounds.height.roundToInt().coerceAtLeast(1))
            val imageStart = IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt())
            val center = bounds.toScreen(MaskUv(.5f, .5f)).offset()
            clipRect(bounds.left, bounds.top, bounds.left + bounds.width, bounds.top + bounds.height) {
                val motion = source.correction
                if (motion == null) drawImage(image, dstOffset = imageStart, dstSize = imageSize)
                else withTransform({
                    translate(motion.x * motion.zoom * bounds.height, motion.y * motion.zoom * bounds.height)
                    scale(motion.zoom, motion.zoom, center)
                    rotate(motion.roll * 180f / PI.toFloat(), center)
                }) {
                    drawImage(image, dstOffset = imageStart, dstSize = imageSize)
                }
            }
            val editing = draft ?: reframe
            val rect = editing.crop(sourceAspect, canvasAspect)
            val pivot = bounds.toScreen(rect.toScreen(MaskUv(.5f, .5f))).offset()
            val topLeft = bounds.toScreen(rect.toScreen(MaskUv(0f, 0f))).offset()
            val bottomRight = bounds.toScreen(rect.toScreen(MaskUv(1f, 1f))).offset()
            val frameSize = Size(bottomRight.x - topLeft.x, bottomRight.y - topLeft.y)
            clipRect(bounds.left, bounds.top, bounds.left + bounds.width, bounds.top + bounds.height) {
                withTransform({ rotate(editing.roll, pivot) }) {
                    clipRect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y, androidx.compose.ui.graphics.ClipOp.Difference) {
                        val extent = size.maxDimension * 2
                        drawRect(Color.Black.copy(alpha = .55f), Offset(-extent, -extent), Size(extent * 2, extent * 2))
                    }
                }
            }
            withTransform({ rotate(editing.roll, pivot) }) {
                drawRect(Color.Black.copy(alpha = .65f), topLeft, frameSize, style = Stroke(3.dp.toPx()))
                drawRect(Accent, topLeft, frameSize, style = Stroke(1.5.dp.toPx()))
                for (fraction in listOf(1f / 3f, 2f / 3f)) {
                    val grid = Color.White.copy(alpha = .27f)
                    val x = topLeft.x + fraction * frameSize.width
                    val y = topLeft.y + fraction * frameSize.height
                    drawLine(grid, Offset(x, topLeft.y), Offset(x, bottomRight.y))
                    drawLine(grid, Offset(topLeft.x, y), Offset(bottomRight.x, y))
                }
                if (editing.blur > 0f || pickingFocus) {
                    val focus = bounds.toScreen(rect.toScreen(MaskUv(editing.focusX, editing.focusY))).offset()
                    clipRect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y) {
                        drawCircle(Color.White, minOf(frameSize.width, frameSize.height) * editing.radius, focus,
                            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                        drawCircle(Accent, 3.dp.toPx(), focus)
                    }
                }
                if (!pickingPoint) {
                    for (grip in if (editing.cropFit) grips else listOf(grips.last())) {
                        val at = bounds.toScreen(rect.toScreen(grip)).offset()
                        drawCircle(Color.Black, 7.dp.toPx(), at)
                        drawCircle(Accent, 5.dp.toPx(), at)
                    }
                }
            }
        }
    }
}
