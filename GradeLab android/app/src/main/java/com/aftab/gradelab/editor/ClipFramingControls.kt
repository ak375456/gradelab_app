package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.NumberFormat
import java.text.ParsePosition
import kotlin.math.abs
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun ClipFramingPanel(model: EditorModel) {
    val state = model.state
    val clipId = state.selectedClip
    val position = state.timeline?.editingPosition(state.playheadMs, clipId)
        ?.takeIf { it.clip.id == clipId && state.assets[it.clip.assetId]?.type.let { type ->
            type != null && type != TimelineMedia.Audio && !type.isGraphic
        } }
    if (position == null) {
        Text(stringResource(R.string.transform_choose_clip), Modifier.padding(16.dp), color = TextSecondary,
            style = MaterialTheme.typography.bodyMedium)
        return
    }

    val clip = position.clip
    val framing = clip.framingAt(position.localMs)
    val enabled = state.ready && !state.importing && state.export == null &&
        state.maskTracking == null && model.canEditSelectedVisual()
    var active by rememberSaveable(clip.id) { mutableStateOf<FramingControl?>(null) }
    var options by rememberSaveable(clip.id) { mutableStateOf(false) }
    var blending by rememberSaveable(clip.id) { mutableStateOf(false) }
    var reset by rememberSaveable(clip.id) { mutableStateOf(false) }
    val hasAnimation = clip.animation.tracks.keys.any { it is FramingControl }

    fun apply(change: (ClipFraming) -> ClipFraming) {
        model.commitGrade()
        model.adjustFraming(clip.id, change)
        model.commitGrade()
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(state.assets[clip.assetId]?.name ?: stringResource(R.string.untitled_clip),
                Modifier.weight(1f), color = TextSecondary, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box {
                EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.transform_framing_options), enabled) {
                    options = true
                }
                GradeLabMenu(expanded = options, onDismissRequest = { options = false }) {
                    FramingMenuItem(R.string.framing_fit, !framing.fill) { options = false; apply { it.copy(fill = false) } }
                    FramingMenuItem(R.string.framing_fill, framing.fill) { options = false; apply { it.copy(fill = true) } }
                    FramingMenuItem(R.string.framing_rotate) {
                        options = false
                        apply { it.rotatedQuarter(clip.animation.frames(FramingControl.Rotation).isNotEmpty()) }
                    }
                    FramingMenuItem(R.string.framing_mirror, framing.mirrored) {
                        options = false
                        apply { it.copy(mirrored = !it.mirrored) }
                    }
                    FramingMenuItem(R.string.transform_flip_vertical, framing.flipped) {
                        options = false
                        apply { it.copy(flipped = !it.flipped) }
                    }
                }
            }
            TextButton(onClick = {
                if (hasAnimation) reset = true else model.resetFraming(clip.id)
            }, enabled = enabled && (framing != ClipFraming.Default || hasAnimation)) {
                Text(stringResource(R.string.reset))
            }
        }
        KeyframeSection(model, enabled, compact = true, propertyFilter = { it is FramingControl }, alwaysShow = true)
        for (property in FramingControl.entries) {
            TransformPropertyRow(model, clip, property, framing, enabled, active == property) {
                active = if (active == property) null else property
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.transform_blend), Modifier.weight(1f).padding(start = 8.dp),
                color = TextPrimary, style = MaterialTheme.typography.labelLarge)
            Box {
                TextButton(onClick = { blending = true }, enabled = enabled) {
                    Text(stringResource(framing.blend.title))
                    WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 4.dp).size(14.dp))
                }
                GradeLabMenu(expanded = blending, onDismissRequest = { blending = false }) {
                    for (mode in VisualBlend.entries) GradeLabMenuItem(
                        text = { Text(stringResource(mode.title)) },
                        checked = mode == framing.blend,
                        onClick = {
                            blending = false
                            model.setFramingBlend(clip.id, mode)
                        },
                    )
                }
            }
        }
        Text(stringResource(R.string.transform_controls_help), Modifier.padding(bottom = 6.dp),
            color = TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text(stringResource(R.string.transform_reset)) },
        text = { Text(stringResource(R.string.transform_reset_message)) },
        confirmButton = { TextButton(onClick = {
            reset = false
            active = null
            model.resetFraming(clip.id)
        }) { Text(stringResource(R.string.reset)) } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun FramingMenuItem(label: Int, checked: Boolean? = null, change: () -> Unit) {
    val state = stringResource(if (checked == true) R.string.audio_on else R.string.audio_off)
    GradeLabMenuItem(text = { Text(stringResource(label)) }, onClick = change, checked = checked,
        modifier = if (checked == null) Modifier else Modifier.semantics {
        stateDescription = state
    })
}

@UnstableApi
@Composable
private fun TransformPropertyRow(
    model: EditorModel, clip: VideoClip, property: FramingControl, framing: ClipFraming,
    enabled: Boolean, expanded: Boolean, toggleLane: () -> Unit,
) {
    val label = stringResource(property.label)
    val amount = property.value(framing)
    val value = property.show(amount)
    val neutral = property.show(property.default)
    val number = formatTransformValue(value)
    val reading = when (property) {
        FramingControl.Zoom, FramingControl.Width, FramingControl.Height -> "$number×"
        FramingControl.Rotation -> "$number°"
        FramingControl.Opacity -> "$number%"
        else -> number
    }
    val animated = clip.animation.frames(property).isNotEmpty()
    var entry by rememberSaveable(clip.id, property) { mutableStateOf(false) }
    fun set(displayed: Float) = model.adjustFraming(clip.id) {
        property.write(it, property.normalized(property.store(displayed)))
    }

    KeyframeControl(model, property, enabled, showLane = expanded) { editable, diamond ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (animated) TextButton(onClick = toggleLane) {
                    Text(label, color = if (expanded) Accent else TextPrimary, style = MaterialTheme.typography.labelLarge)
                    WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 4.dp).size(13.dp))
                } else Text(label, Modifier.padding(start = 8.dp), color = TextPrimary,
                    style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = { model.holdTimelinePlayback(); entry = true }, enabled = editable,
                modifier = Modifier.semantics { contentDescription = "$label, $reading" }) {
                Text(reading, color = if (value == neutral || !editable) TextSecondary else Accent,
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
            }
            diamond?.invoke()
        }
        EditorSlider(value, ::set, property.displayRange, enabled = editable, onValueChangeFinished = model::commitGrade,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = reading
            },
            gradeRail = GradeRail(null, neutral))
    }

    if (entry) {
        var text by rememberSaveable(clip.id, property) { mutableStateOf(number) }
        val candidate = parseTransformValue(text)?.takeIf { it.isFinite() && it in property.displayRange }
        AlertDialog(onDismissRequest = { entry = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.transform_exact_value)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            dismissButton = {
                TextButton(onClick = { set(neutral); model.commitGrade(); entry = false }) { Text(stringResource(R.string.reset)) }
            },
            confirmButton = {
                TextButton(onClick = {
                    candidate?.let { set(it); model.commitGrade(); entry = false }
                }, enabled = candidate != null) { Text(stringResource(R.string.done)) }
            })
    }
}

private fun formatTransformValue(value: Float): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2; isGroupingUsed = false }.format(value)

private fun parseTransformValue(text: String): Float? {
    val cleaned = text.trim()
    cleaned.replace(',', '.').toFloatOrNull()?.let { return it }
    val position = ParsePosition(0)
    return NumberFormat.getNumberInstance().parse(cleaned, position)?.toFloat()?.takeIf { position.index == cleaned.length }
}

@UnstableApi
@Composable
internal fun FramingDragOverlay(
    model: EditorModel, clipId: String, canvasAspect: Float, sourceAspect: Float, framing: ClipFraming, inspectionZoom: PreviewViewport,
) {
    val current by rememberUpdatedState(framing)
    fun frame(width: Float, height: Float) = MaskRect(0f, 0f, width, height).fit(canvasAspect)
    Canvas(Modifier.fillMaxSize().pointerInput(model, clipId, canvasAspect, sourceAspect, inspectionZoom) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val canvas = frame(size.width.toFloat(), size.height.toFloat())
            if (canvas.width <= 0 || canvas.height <= 0) return@awaitEachGesture
            val camera = current.camera
            val placement = current.placement(sourceAspect, canvasAspect).zoomed(inspectionZoom)
            val projection = MaskPreviewProjection(canvas, placement)
            val origin = MaskUv(down.position.x, down.position.y)
            if (!projection.contains(origin)) return@awaitEachGesture
            var token: Long? = null
            var completed = false
            var delta = Offset.Zero
            var factor = 1f
            var rotation = 0f
            try {
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.any { it.isConsumed }) break
                    delta += event.calculatePan()
                    factor *= event.calculateZoom()
                    rotation += event.calculateRotation()
                    if (token == null && (delta.getDistance() >= viewConfiguration.touchSlop ||
                            abs(factor - 1f) >= .045f || abs(rotation) > 3f)) {
                        token = model.beginFramingDrag(clipId) ?: break
                    }
                    token?.let { drag ->
                        val units = 100f / inspectionZoom.scale
                        val authored = camera.authoredDelta(MaskUv(delta.x * units / canvas.width,
                            delta.y * units / canvas.height), canvasAspect)
                        model.dragFraming(drag, authored.x.roundToInt(), authored.y.roundToInt(), factor, rotation)
                        event.changes.filter { it.position != it.previousPosition }.forEach { it.consume() }
                    }
                    completed = event.changes.none { it.pressed }
                } while (!completed)
            } finally {
                token?.let { model.endFramingDrag(it, completed) }
            }
        }
    }) {
        val canvas = frame(size.width, size.height)
        val placement = framing.placement(sourceAspect, canvasAspect).zoomed(inspectionZoom)
        val points = placement.corners().map { uv -> canvas.toScreen(uv).let { Offset(it.x, it.y) } }
        val outline = Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        clipRect(canvas.left, canvas.top, canvas.left + canvas.width, canvas.top + canvas.height) {
            drawPath(outline, Accent.copy(alpha = .86f), style = Stroke(1.dp.toPx()))
        }
    }
}
