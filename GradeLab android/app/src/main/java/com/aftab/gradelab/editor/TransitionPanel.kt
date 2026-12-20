package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToLong

@UnstableApi
@Composable
internal fun TransitionPanel(model: EditorModel, selected: String?, select: (String) -> Unit) {
    val state = model.state
    val timeline = state.timeline ?: return
    val frame = state.videoCanvas?.frameMs?.coerceAtLeast(1L) ?: 33L
    val preferred = state.selectedClip?.let(timeline::findClip)?.track?.id
    val cut = selected?.let(timeline::transitionCut) ?: timeline.transitionAt(state.playheadMs, frame, preferred)
    val transition = cut?.let { timeline.transitionAfter(it.outgoingId) }
    val effectiveDuration = transition?.let {
        if (it.centered) timeline.findClip(it.outgoingId)?.track?.let(timeline::transitionSpans)
            ?.firstOrNull { span -> span.cut.outgoingId == it.outgoingId }?.let { span -> span.half * 2 }
        else it.durationMs
    }
    val enabled = state.ready && !state.importing && state.export == null && state.maskTracking == null
    val editable = enabled && (cut == null || timeline.canEditTransition(cut))
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.transitions_heading), color = TextSecondary,
                    style = MaterialTheme.typography.labelMedium)
                Text(stringResource(transition?.style?.label ?: if (cut == null)
                    R.string.transition_choose_playhead else R.string.transition_choose_cut),
                    color = if (transition == null) TextSecondary else TextPrimary, style = MaterialTheme.typography.titleSmall)
            }
            if (transition != null) {
                EditorIconButton(WorkspaceGlyphKind.NextFrame, stringResource(R.string.transition_preview),
                    enabled && effectiveDuration != null) {
                    model.replayTransition(transition.outgoingId)
                }
                EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.transition_remove), editable) {
                    model.chooseTransition(TransitionStyle.Cut, transition.outgoingId, select)
                }
            }
        }
        if (cut != null && transition != null) {
            val displayed = transition.copy(durationMs = effectiveDuration ?: transition.durationMs)
            TransitionDurationRow(displayed, timeline.transitionDurationLimits(cut, frame), frame, editable) {
                model.resizeTransition(cut.outgoingId, it)
            }
        }
        for (category in TransitionCategory.entries) {
            if (category != TransitionCategory.Basic) {
                Text(stringResource(category.label), color = TextSecondary, style = MaterialTheme.typography.labelSmall)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Use four columns as a baseline. Longer labels expand into the scrollable row.
                val spacing = 9.dp
                val tileWidth = ((maxWidth - spacing * 3) / 4).coerceIn(72.dp, 82.dp)
                Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    for (style in TransitionStyle.entries.filter { it.category == category }) key(style) {
                        TransitionTile(style, (transition?.style ?: TransitionStyle.Cut) == style, editable, tileWidth) {
                            model.chooseTransition(style, cut?.outgoingId, select)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransitionTile(style: TransitionStyle, selected: Boolean, enabled: Boolean, width: Dp, choose: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    val foreground = if (selected) Color.Black else TextPrimary
    Column(Modifier.widthIn(min = width).heightIn(min = 58.dp).clip(shape)
        .background(if (selected) Accent else Color.White.copy(alpha = .07f))
        .border(1.dp, if (selected) Accent else Color.White.copy(alpha = .08f), shape)
        .selectable(selected, enabled, Role.RadioButton, onClick = choose).padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val tint = foreground.copy(alpha = if (enabled) 1f else .45f)
        TransitionGlyph(style, tint)
        Text(stringResource(style.label), color = tint, maxLines = 1, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun TransitionGlyph(style: TransitionStyle, tint: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val stroke = 1.45.dp.toPx()
        val c = center
        fun line(x: Float, y: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(w * x, w * y), Offset(w * x2, w * y2), stroke, StrokeCap.Round)
        fun ring(radius: Float) = drawCircle(tint, w * radius, c, style = Stroke(stroke))
        fun frame() = drawRect(tint, Offset(w * .1f, w * .22f), Size(w * .8f, w * .56f), style = Stroke(stroke))
        val direction = when (style) {
            TransitionStyle.SlideLeft, TransitionStyle.WipeLeft, TransitionStyle.WhipPanLeft, TransitionStyle.Push -> 180f
            TransitionStyle.SlideRight, TransitionStyle.WipeRight, TransitionStyle.WhipPanRight -> 0f
            TransitionStyle.SlideUp, TransitionStyle.WipeUp -> -90f
            TransitionStyle.SlideDown, TransitionStyle.WipeDown -> 90f
            TransitionStyle.DiagonalWipe -> -45f
            else -> null
        }
        when {
            direction != null -> rotate(direction) {
                line(.14f, .5f, .78f, .5f)
                line(.53f, .25f, .78f, .5f)
                line(.53f, .75f, .78f, .5f)
                if (style.category == TransitionCategory.Wipes) line(.90f, .22f, .90f, .78f)
            }
            style == TransitionStyle.Cut -> { ring(.35f); line(.24f, .24f, .76f, .76f) }
            style == TransitionStyle.CrossDissolve || style.isDip -> {
                ring(.35f)
                if (style != TransitionStyle.Black) {
                    val sweep = if (style == TransitionStyle.White) 360f else 180f
                    drawArc(tint, 90f, sweep, useCenter = true, topLeft = Offset(w * .15f, w * .15f),
                        size = Size(w * .7f, w * .7f))
                }
            }
            style == TransitionStyle.ClockWipe -> { ring(.37f); line(.5f, .29f, .5f, .53f); line(.5f, .53f, .69f, .61f) }
            style == TransitionStyle.Iris -> { ring(.37f); ring(.19f) }
            style == TransitionStyle.ZoomIn || style == TransitionStyle.ZoomOut || style == TransitionStyle.CrossZoom -> {
                ring(.28f); line(.70f, .70f, .94f, .94f); line(.35f, .5f, .65f, .5f)
                if (style != TransitionStyle.ZoomOut) line(.5f, .35f, .5f, .65f)
            }
            style == TransitionStyle.Diamond || style == TransitionStyle.Prism || style == TransitionStyle.Flash -> {
                val path = Path().apply {
                    moveTo(w * .5f, w * .10f)
                    lineTo(w * .91f, w * .50f)
                    lineTo(w * .5f, w * .90f)
                    lineTo(w * .09f, w * .50f)
                    close()
                }
                drawPath(path, tint, style = Stroke(stroke))
            }
            style == TransitionStyle.Pixelate || style == TransitionStyle.Checkerboard -> {
                for (y in 0..2) for (x in 0..2) {
                    if (style == TransitionStyle.Pixelate || (x + y) % 2 == 0) {
                        drawRect(tint, Offset(w * (.12f + x * .27f), w * (.12f + y * .27f)), Size(w * .2f, w * .2f))
                    }
                }
            }
            style == TransitionStyle.SplitHorizontal || style == TransitionStyle.SplitVertical ||
                style == TransitionStyle.HorizontalBlinds || style == TransitionStyle.VerticalBlinds -> {
                frame()
                if (style == TransitionStyle.SplitHorizontal || style == TransitionStyle.HorizontalBlinds)
                    line(.12f, .5f, .89f, .5f)
                else line(.5f, .23f, .5f, .77f)
            }
            style.category == TransitionCategory.Advanced || style == TransitionStyle.Spin -> {
                ring(.37f); line(.37f, .23f, .57f, .50f); line(.57f, .50f, .82f, .56f); line(.57f, .50f, .40f, .78f)
            }
            else -> {
                frame(); line(.25f, .57f, .42f, .43f); line(.42f, .43f, .58f, .57f); line(.58f, .57f, .75f, .43f)
            }
        }
    }
}

@Composable
private fun TransitionDurationRow(
    transition: ClipTransition, limits: LongRange?, frame: Long, enabled: Boolean, commit: (Long) -> Unit,
) {
    val duration = transition.durationMs
    var draft by remember(transition.outgoingId, duration) { mutableStateOf<Long?>(null) }
    var entry by remember(transition.outgoingId) { mutableStateOf(false) }
    val value = draft ?: duration
    val label = stringResource(R.string.transition_duration)
    val adjustable = enabled && limits != null
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = .055f))
        .padding(horizontal = 10.dp, vertical = 3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { entry = true }, enabled = adjustable) {
                Text(durationLabel(value), fontFamily = FontFamily.Monospace)
            }
        }
        if (limits != null && limits.first < limits.last) EditorSlider(
            value.toFloat().coerceIn(limits.first.toFloat(), limits.last.toFloat()),
            { draft = snapTransitionDuration(it.roundToLong(), limits, frame) },
            limits.first.toFloat()..limits.last.toFloat(),
            enabled = adjustable,
            onValueChangeFinished = {
                draft?.let(commit)
                draft = null
            },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            resetValue = ClipTransition.DefaultDuration.toFloat(),
        )
    }
    if (entry && limits != null) {
        var text by remember { mutableStateOf((value / 1000.0).toString()) }
        val ms = text.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }?.let { (it * 1000).roundToLong() }
        AlertDialog(onDismissRequest = { entry = false }, title = { Text(label) }, text = {
            OutlinedTextField(text, { text = it }, label = { Text(stringResource(R.string.transition_adjust_duration)) },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }, confirmButton = {
            TextButton(enabled = ms != null, onClick = { ms?.let(commit); entry = false }) { Text(stringResource(R.string.done)) }
        }, dismissButton = {
            TextButton(onClick = { commit(ClipTransition.DefaultDuration); entry = false }) { Text(stringResource(R.string.reset)) }
        })
    }
}
