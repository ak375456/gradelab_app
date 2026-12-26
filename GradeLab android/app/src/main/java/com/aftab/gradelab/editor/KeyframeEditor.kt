package com.aftab.gradelab.editor

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.abs
import kotlin.math.roundToLong

@UnstableApi
@Composable
internal fun AnimatedGradeSlider(
    model: EditorModel,
    property: AnimationProperty,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: GradeValueFormat,
    enabled: Boolean,
    onValue: (Float) -> Unit,
    spectrum: List<Color>? = null,
    neutral: Float = 0f,
    showReadout: Boolean = true,
    premium: Boolean = false,
    detail: String? = null,
) {
    KeyframeControl(model, property, enabled) { editable, diamond ->
        GradeSlider(
            stringResource(property.label), value, range, format, editable, onValue, model::commitGrade,
            spectrum, neutral, showReadout, premium, detail, accessory = diamond,
        )
    }
}

@UnstableApi
@Composable
internal fun KeyframeControl(
    model: EditorModel, property: AnimationProperty, enabled: Boolean, showLane: Boolean = true,
    content: @Composable (editable: Boolean, diamond: (@Composable () -> Unit)?) -> Unit,
) {
    val state = model.state
    val item = state.selectedClip?.let { state.timeline?.findClip(it)?.item }
    if (item == null) {
        content(enabled, null)
        return
    }
    val clip = item.clip
    val frameMs = state.assets[clip.assetId]?.frameMs
    val local = (state.playheadMs - item.timeMs).coerceIn(0L, clip.durationMs - 1)
    val time = frameMs?.let { clip.sourceFrameAt(local, it) }
    val inside = item.contains(state.playheadMs)
    val track = clip.animation.frames(property)
    val onFrame = inside && track.any { it.sourceMs == time }
    val editable = enabled && (track.isEmpty() || inside)
    Column(Modifier.fillMaxWidth()) {
        content(editable, if (time == null) null else {
            {
                val status = stringResource(when {
                    onFrame -> R.string.keyframe_present
                    track.isNotEmpty() -> R.string.keyframe_animated
                    else -> R.string.keyframe_off
                })
                val icon = when {
                    onFrame -> WorkspaceGlyphKind.KeyframeSet
                    track.isNotEmpty() -> WorkspaceGlyphKind.KeyframeAnimated
                    else -> WorkspaceGlyphKind.Keyframe
                }
                val action = stringResource(if (onFrame) R.string.remove_keyframe else R.string.add_keyframe)
                val label = stringResource(property.label)
                val description = stringResource(R.string.keyframe_action_label, action, label)
                val tint = when {
                    onFrame && enabled && inside -> Destructive
                    track.isEmpty() -> TextSecondary
                    else -> Accent
                }
                val canToggle = enabled && inside && (onFrame || track.size < GradeAnimation.MaxFrames)
                IconButton(
                    onClick = { model.toggleKeyframe(clip.id, property, time) },
                    enabled = canToggle,
                    modifier = Modifier.size(48.dp).semantics {
                        contentDescription = description
                        stateDescription = status
                    },
                ) {
                    WorkspaceGlyph(icon, tint.copy(alpha = if (canToggle) 1f else .35f), Modifier.size(18.dp))
                }
            }
        })
        if (track.isNotEmpty() && showLane) key(clip.id, property) {
            KeyframeLane(model, clip, item.timeMs, property, clip.sourceTimeAt(local), enabled)
        }
    }
}

@UnstableApi
@Composable
private fun KeyframeLane(
    model: EditorModel, clip: VideoClip, placementMs: Long, property: AnimationProperty, playhead: Long, enabled: Boolean,
) {
    val frames = remember(clip.animation, clip.startMs, clip.endMs) { clip.visibleKeyframes(property) }
    val currentFrames by rememberUpdatedState(frames)
    var selection by remember { mutableStateOf<Long?>(null) }
    var curveMenu by remember { mutableStateOf(false) }
    var animationMenu by remember { mutableStateOf(false) }
    val selected = frames.find { it.sourceMs == selection }
    val propertyName = stringResource(property.label)
    val laneLabel = stringResource(R.string.keyframe_lane, propertyName)
    val actions = frames.take(24).map { frame ->
        val stamp = editTime(clip.timelineOffsetAt(frame.sourceMs - clip.startMs))
        CustomAccessibilityAction(stringResource(R.string.keyframe_select, stamp)) {
            selection = frame.sourceMs
            model.seekClipSource(clip.id, frame.sourceMs)
            true
        }
    }
    val inset = 8.dp
    fun fraction(time: Long) = clip.timelineOffsetAt(time - clip.startMs).coerceIn(0, clip.durationMs - 1).toFloat() /
        (clip.durationMs - 1).coerceAtLeast(1)
    Canvas(
        Modifier.fillMaxWidth().height(40.dp).semantics {
            contentDescription = laneLabel
            customActions = actions
        }
            .pointerInput(clip.id, clip.startMs, clip.endMs, clip.speed, clip.speedPoints, clip.reversed) {
                val pad = inset.toPx()
                val width = (size.width - pad * 2f).coerceAtLeast(1f)
                val hitRadius = 20.dp.toPx()
                detectTapGestures { tap ->
                    val hit = currentFrames.minByOrNull { abs(pad + width * fraction(it.sourceMs) - tap.x) }
                    if (hit != null && abs(pad + width * fraction(hit.sourceMs) - tap.x) <= hitRadius) {
                        selection = hit.sourceMs
                        model.seekClipSource(clip.id, hit.sourceMs)
                    }
                }
            }
            .pointerInput(clip.id, clip.startMs, clip.endMs, clip.speed, clip.speedPoints, clip.reversed, placementMs, enabled) {
                val pad = inset.toPx()
                val width = (size.width - pad * 2f).coerceAtLeast(1f)
                val hitRadius = 20.dp.toPx()
                var token: Long? = null
                var scrubbing = false
                var fingerOffset = 0f
                var original: Long? = null
                fun finish(complete: Boolean) {
                    token?.let { model.endKeyframeDrag(it, complete) }
                    if (!complete && token != null) selection = original
                    if (scrubbing) model.finishActiveScrub()
                    token = null
                    scrubbing = false
                    fingerOffset = 0f
                }
                try {
                    detectDragGestures(
                        orientationLock = Orientation.Horizontal,
                        onDragStart = { down, _, _ ->
                            val x = down.position.x
                            val near = currentFrames.minByOrNull { abs(pad + width * fraction(it.sourceMs) - x) }
                                ?.takeIf { abs(pad + width * fraction(it.sourceMs) - x) <= hitRadius }
                            original = near?.sourceMs
                            token = if (enabled && near != null) model.beginKeyframeDrag(clip.id, property, near.sourceMs) else null
                            if (near != null) {
                                selection = near.sourceMs
                                if (token != null) fingerOffset = x - (pad + width * fraction(near.sourceMs))
                            } else {
                                model.beginScrub()
                                scrubbing = true
                            }
                        },
                        onDragEnd = { finish(true) },
                        onDragCancel = { finish(false) },
                    ) { change, _ ->
                        val x = change.position.x - fingerOffset
                        val local = (((x - pad) / width).coerceIn(0f, 1f) * (clip.durationMs - 1)).roundToLong()
                        token?.let { selection = model.moveKeyframe(it, clip.sourceTimeAt(local)) }
                        if (scrubbing) model.scrubTo(placementMs + local)
                    }
                } finally {
                    finish(false)
                }
            },
    ) {
        val pad = inset.toPx()
        val width = (size.width - pad * 2f).coerceAtLeast(1f)
        val line = center.y
        drawLine(Outline, Offset(pad, line), Offset(pad + width, line), 3.dp.toPx(), StrokeCap.Round)
        val dragTime = model.scrubPosition?.let { clip.sourceTimeAt(it - placementMs) }
        val x = pad + width * fraction(dragTime ?: playhead)
        drawLine(TextPrimary.copy(alpha = .85f), Offset(x, line - 11.dp.toPx()), Offset(x, line + 11.dp.toPx()), 1.5.dp.toPx())
        frames.forEach { frame ->
            val chosen = frame.sourceMs == selection
            val point = pad + width * fraction(frame.sourceMs)
            val diamond = keyframeDiamond(point, line, if (chosen) 6.5.dp.toPx() else 5.dp.toPx())
            drawPath(diamond, if (chosen) Accent else TextPrimary)
            drawPath(diamond, Background, style = Stroke(.5.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.keyframes_count, frames.size), Modifier.weight(1f), color = TextSecondary,
            style = MaterialTheme.typography.labelSmall)
        if (selected != null) {
            Column {
                val curveLabel = stringResource(R.string.keyframe_curve)
                TextButton(enabled = enabled, onClick = { curveMenu = true },
                    modifier = Modifier.semantics { contentDescription = curveLabel }) {
                    Text(stringResource(selected.interpolation.label))
                }
                GradeLabMenu(curveMenu, { curveMenu = false }) {
                    for (mode in KeyframeInterpolation.entries) {
                        GradeLabMenuItem(text = { Text(stringResource(mode.label)) },
                            checked = mode == selected.interpolation, onClick = {
                            curveMenu = false
                            model.setKeyframeInterpolation(clip.id, property, selected.sourceMs, mode)
                        })
                    }
                }
            }
            EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.remove_keyframe), enabled) {
                model.deleteKeyframe(clip.id, property, selected.sourceMs)
                selection = null
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val previous = frames.lastOrNull { it.sourceMs < playhead }
        val next = frames.firstOrNull { it.sourceMs > playhead }
        EditorIconButton(WorkspaceGlyphKind.PreviousFrame, stringResource(R.string.previous_keyframe), previous != null) {
            previous?.let { selection = it.sourceMs; model.seekClipSource(clip.id, it.sourceMs) }
        }
        EditorIconButton(WorkspaceGlyphKind.NextFrame, stringResource(R.string.next_keyframe), next != null) {
            next?.let { selection = it.sourceMs; model.seekClipSource(clip.id, it.sourceMs) }
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
            Column {
                TextButton(onClick = { animationMenu = true }, enabled = enabled) {
                    Text(stringResource(R.string.keyframe_animation))
                }
                GradeLabMenu(animationMenu, { animationMenu = false }) {
                    GradeLabMenuItem(text = { Text(stringResource(R.string.keyframe_remove_animation)) }, destructive = true, onClick = {
                        animationMenu = false
                        model.clearAnimation(clip.id, property)
                    })
                    GradeLabMenuItem(text = { Text(stringResource(R.string.reset)) }, onClick = {
                        animationMenu = false
                        model.clearAnimation(clip.id, property, reset = true)
                    })
                }
            }
        }
    }
}

internal fun keyframeDiamond(x: Float, y: Float, radius: Float) = Path().apply {
    moveTo(x, y - radius)
    lineTo(x + radius, y)
    lineTo(x, y + radius)
    lineTo(x - radius, y)
    close()
}

@UnstableApi
@Composable
internal fun KeyframeSection(
    model: EditorModel, enabled: Boolean, compact: Boolean = false,
    propertyFilter: ((AnimationProperty) -> Boolean)? = null, alwaysShow: Boolean = false,
) {
    val state = model.state
    val item = state.selectedClip?.let { state.timeline?.findClip(it)?.item } ?: return
    val clip = item.clip
    val animated = clip.animation.tracks.keys.any { propertyFilter?.invoke(it) != false }
    val inside = item.contains(state.playheadMs)
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("editor_tips", Context.MODE_PRIVATE) }
    var tipDismissed by remember(preferences, KeyframeTipReset.intValue) {
        mutableStateOf(preferences.getBoolean("keyframe_tip_dismissed", false))
    }
    var help by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    if (!compact && !tipDismissed) {
        Row(
            Modifier.fillMaxWidth().background(Accent.copy(alpha = .10f), RoundedCornerShape(8.dp)).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WorkspaceGlyph(WorkspaceGlyphKind.Keyframe, Accent, Modifier.size(17.dp))
            Text(stringResource(R.string.keyframe_tip), Modifier.weight(1f).padding(start = 8.dp),
                color = TextSecondary, style = MaterialTheme.typography.labelSmall)
            val dismiss = stringResource(R.string.keyframe_dismiss_tip)
            IconButton(
                onClick = {
                    tipDismissed = true
                    preferences.edit { putBoolean("keyframe_tip_dismissed", true) }
                },
                modifier = Modifier.semantics { contentDescription = dismiss },
            ) { Text("×", style = MaterialTheme.typography.titleMedium) }
        }
    }
    if (!inside) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.keyframe_outside_clip), Modifier.weight(1f), color = TextSecondary,
                style = MaterialTheme.typography.labelSmall)
            TextButton(onClick = { model.selectClip(clip.id) }) { Text(stringResource(R.string.keyframe_go_to_clip)) }
        }
    }
    if (compact && !animated && !alwaysShow) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.keyframe_animation), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
        val helpLabel = stringResource(R.string.keyframe_help)
        IconButton(onClick = { help = true }, modifier = Modifier.semantics { contentDescription = helpLabel }) {
            Text("?", style = MaterialTheme.typography.labelLarge)
        }
        if (animated) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                RemovalTextButton(enabled = enabled, onClick = { remove = true }) {
                    Text(stringResource(R.string.keyframe_remove_all))
                }
            }
        }
    }
    if (help) KeyframeHelpDialog { help = false }
    if (remove) AlertDialog(
        onDismissRequest = { remove = false },
        title = { Text(stringResource(R.string.keyframe_remove_all_title)) },
        text = { Text(stringResource(R.string.keyframe_remove_all_message)) },
        confirmButton = {
            RemovalTextButton(onClick = { remove = false; model.clearAnimation(clip.id, include = propertyFilter) }) {
                Text(stringResource(R.string.keyframe_remove_all))
            }
        },
        dismissButton = { TextButton(onClick = { remove = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private val KeyframeTipReset = androidx.compose.runtime.mutableIntStateOf(0)

@Composable
internal fun KeyframeHelpDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.keyframe_help)) },
        text = { KeyframeGuide() },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            TextButton(onClick = {
                context.getSharedPreferences("editor_tips", Context.MODE_PRIVATE).edit {
                    remove("keyframe_tip_dismissed")
                }
                KeyframeTipReset.intValue++
                dismiss()
            }) { Text(stringResource(R.string.keyframe_show_tip)) }
        },
    )
}
