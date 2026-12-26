package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun BackgroundRemovalPanel(model: EditorModel) {
    val cutout = model.state.grade.cutout
    val enabled = model.state.ready && model.state.export == null && model.canEditSelectedVisual()
    val progress = model.cutoutProgress
    var direction by rememberSaveable(model.state.selectedClip) { mutableStateOf<TrackDirection?>(null) }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CutoutHeading(R.string.cutout_title)
        Text(stringResource(R.string.cutout_subtitle), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        val mode = if (model.drawingCutout) CutoutMode.Lasso else cutout?.mode
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CutoutModeButton(R.string.cutout_auto, WorkspaceGlyphKind.Photo, mode == CutoutMode.People,
                enabled && progress == null, Modifier.weight(1f), model::analyzeCutout)
            CutoutModeButton(R.string.cutout_lasso, WorkspaceGlyphKind.Mask, mode == CutoutMode.Lasso,
                enabled && progress == null, Modifier.weight(1f), model::startCutoutOutline)
            CutoutModeButton(R.string.color, WorkspaceGlyphKind.Eyedropper, mode == CutoutMode.Chroma,
                enabled && progress == null, Modifier.weight(1f)) {
                if (cutout?.mode == CutoutMode.Chroma) model.leaveCutoutTool()
                else model.chooseKeyColor(1f / 3, 0x00ff00)
            }
        }
        if (progress != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(if (model.trackingCutout) R.string.cutout_tracking else R.string.cutout_analyzing))
                Text(stringResource(R.string.intensity_percent, progress), fontFamily = FontFamily.Monospace)
            }
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = model::cancelCutout) { Text(stringResource(R.string.cancel)) }
            return@Column
        }
        if (model.drawingCutout) {
            Text(stringResource(R.string.cutout_draw_hint), color = TextSecondary)
            TextButton(onClick = model::cancelCutout) { Text(stringResource(R.string.cancel)) }
        } else if (cutout == null) {
            Text(stringResource(R.string.cutout_hint), color = TextSecondary)
        } else {
            when (cutout.mode) {
                CutoutMode.Chroma -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val swatch = cutout.keyRgb?.let { androidx.compose.ui.graphics.Color(it or 0xff000000.toInt()) }
                            ?: androidx.compose.ui.graphics.Color.hsv(cutout.hue * 360f, 1f, 1f)
                        Box(Modifier.size(22.dp).background(swatch, androidx.compose.foundation.shape.CircleShape))
                        TextButton(enabled = enabled, onClick = { model.chooseKeyColor(1f / 3, 0x00ff00) }) {
                            Text(stringResource(R.string.cutout_green))
                        }
                        TextButton(enabled = enabled, onClick = { model.chooseKeyColor(2f / 3, 0x0000ff) }) {
                            Text(stringResource(R.string.cutout_blue))
                        }
                        GradeEyedropper(model, GradeSampleTarget.Cutout, enabled, iconOnly = true)
                    }
                    CutoutSlider(R.string.cutout_tolerance, cutout.tolerance, 0f..1f,
                        BackgroundRemoval().tolerance, enabled, model) { copy(tolerance = it) }
                    CutoutSlider(R.string.cutout_smoothness, cutout.smoothness, 0f..1f,
                        BackgroundRemoval().smoothness, enabled, model) { copy(smoothness = it) }
                    CutoutSlider(R.string.cutout_spill, cutout.spill, 0f..1f,
                        BackgroundRemoval().spill, enabled, model) { copy(spill = it) }
                }
                CutoutMode.Lasso -> {
                    CutoutHeading(R.string.cutout_outline)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CutoutAction(R.string.cutout_redraw, enabled, Modifier.weight(1f), WorkspaceGlyphKind.Mask,
                            action = model::startCutoutOutline)
                        CutoutAction(R.string.cutout_clear, enabled, Modifier.weight(1f), WorkspaceGlyphKind.Delete,
                            action = model::removeCutout)
                    }
                    Text(stringResource(R.string.cutout_outline_hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                    if (model.canTrackCutout()) {
                        CutoutTrackingControls(model, enabled, cutout.hasTracking, direction) { direction = it }
                    }
                    if (cutout.trackingLostMs != null) {
                        Text(stringResource(R.string.cutout_track_lost), color = TextSecondary)
                        TextButton(enabled = enabled, onClick = model::jumpToCutoutTrackingLoss) {
                            Text(stringResource(R.string.cutout_go_to_lost))
                        }
                    }
                }
                CutoutMode.People -> Unit
            }
            CutoutBrushControls(model, enabled)
            CutoutHeading(R.string.cutout_edge)
            val defaults = BackgroundRemoval()
            CutoutSlider(R.string.cutout_feather, cutout.feather, 0f..1f,
                defaults.feather, enabled, model) { copy(feather = it) }
            CutoutSlider(R.string.cutout_refine, cutout.refine, -1f..1f,
                defaults.refine, enabled, model) { copy(refine = it) }
            SwitchRow(R.string.cutout_show_matte, model.showCutoutMatte, enabled) { model.toggleCutoutMatte() }
            SwitchRow(R.string.cutout_invert, cutout.inverted, enabled) { invert ->
                model.adjustCutout { it.copy(inverted = invert) }
                model.commitGrade()
            }
            TextButton(enabled = enabled, onClick = model::removeCutout) {
                Text(stringResource(R.string.reset), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun CutoutModeButton(
    label: Int, icon: WorkspaceGlyphKind, active: Boolean, enabled: Boolean, modifier: Modifier, action: () -> Unit,
) {
    Button(onClick = action, enabled = enabled, modifier = modifier.heightIn(min = 66.dp).semantics { selected = active },
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) Accent.copy(alpha = .18f) else Raised,
            contentColor = if (active) Accent else TextPrimary,
        ), shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(4.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            WorkspaceGlyph(icon, LocalContentColor.current, Modifier.size(18.dp))
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun CutoutHeading(label: Int) {
    Text(stringResource(label).uppercase(), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
}

@Composable
private fun CutoutAction(
    label: Int, enabled: Boolean, modifier: Modifier, icon: WorkspaceGlyphKind? = null,
    prominent: Boolean = false, action: () -> Unit,
) {
    Button(onClick = action, enabled = enabled, modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (prominent) Accent.copy(alpha = .18f) else Raised,
            contentColor = when {
                icon == WorkspaceGlyphKind.Delete -> Destructive
                prominent -> Accent
                else -> TextPrimary
            },
        ), shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)) {
        if (icon != null) WorkspaceGlyph(icon, LocalContentColor.current, Modifier.padding(end = 6.dp).size(16.dp))
        Text(stringResource(label))
    }
}

@UnstableApi
@Composable
private fun CutoutTrackingControls(
    model: EditorModel, enabled: Boolean, tracked: Boolean,
    direction: TrackDirection?, onDirection: (TrackDirection?) -> Unit,
) {
    val available = direction?.let { model.canTrackCutout(it) }
        ?: TrackDirection.entries.any { model.canTrackCutout(it) }
    CutoutHeading(R.string.cutout_track)
    GradeSegmentedSelector(listOf(null, TrackDirection.Forward, TrackDirection.Backward), direction, {
        when (it) {
            null -> R.string.cutout_both
            TrackDirection.Forward -> R.string.mask_forward
            TrackDirection.Backward -> R.string.mask_backward
        }
    }, enabled, compact = LocalPhoneLandscape.current, choose = onDirection)
    CutoutAction(R.string.cutout_track, enabled && available, Modifier.fillMaxWidth(), prominent = true) {
        model.trackCutout(direction)
    }
    CutoutFrameControls(model, enabled)
    if (tracked) CutoutAction(R.string.cutout_clear_tracking, enabled, Modifier.fillMaxWidth(),
        action = model::clearCutoutTracking)
    Text(stringResource(if (tracked) R.string.cutout_review else R.string.cutout_start_hint),
        color = TextSecondary, style = MaterialTheme.typography.bodySmall)
}

@UnstableApi
@Composable
private fun CutoutFrameControls(model: EditorModel, enabled: Boolean) {
    val state = model.state
    val fps = state.videoCanvas?.exportFps
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        CutoutHeading(R.string.cutout_current_frame)
        Text(editorTimecode(state.playheadMs, fps), fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CutoutAction(R.string.cutout_previous, enabled && state.playheadMs > 0, Modifier.weight(1f),
            WorkspaceGlyphKind.PreviousFrame) { model.stepFrame(-1) }
        CutoutAction(R.string.cutout_next, enabled && fps != null &&
            steppedTimelineTime(state.playheadMs, 1, fps, state.durationMs) > state.playheadMs,
            Modifier.weight(1f), WorkspaceGlyphKind.NextFrame) { model.stepFrame(1) }
    }
}

@UnstableApi
@Composable
private fun CutoutBrushControls(model: EditorModel, enabled: Boolean) {
    val brush = model.cutoutBrush
    CutoutHeading(R.string.cutout_refine_brush)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (candidate in CutoutBrush.entries) {
            val active = brush == candidate
            CutoutAction(candidate.label, enabled, Modifier.weight(1f).semantics { selected = active },
                if (candidate.adds) WorkspaceGlyphKind.Plus else WorkspaceGlyphKind.Minus, prominent = active) {
                model.chooseCutoutBrush(if (active) null else candidate)
            }
        }
    }
    if (brush != null) {
        Text(stringResource(if (model.canTrackCutout()) R.string.cutout_brush_frame_hint else R.string.cutout_brush_hint),
            color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        val radius = model.cutoutBrushRadius
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.cutout_brush_size))
            Text(stringResource(R.string.intensity_percent, (radius * 200).roundToInt()), color = TextSecondary)
        }
        EditorSlider(radius, { model.cutoutBrushRadius = it }, CutoutBrushRange,
            Modifier.fillMaxWidth(), enabled = enabled, resetValue = .035f)
        GradeSlider(stringResource(R.string.cutout_brush_softness), model.cutoutBrushSoftness, 0f..1f,
            GradeValueFormat.Percent, enabled, { model.cutoutBrushSoftness = it }, {}, neutral = .3f)
        if (model.canTrackCutout() && model.state.grade.cutout?.mode != CutoutMode.Lasso) CutoutFrameControls(model, enabled)
    }
    if (!model.state.grade.cutout?.strokes.isNullOrEmpty()) {
        TextButton(enabled = enabled, onClick = model::resetCutoutRefinement) {
            Text(stringResource(R.string.cutout_reset_refinement))
        }
    }
    if (model.canTrackCutout() && model.hasCutoutBrushMarks) TextButton(enabled = enabled, onClick = model::clearCutoutBrushMarks) {
        Text(stringResource(R.string.cutout_clear_brush))
    }
}

@UnstableApi
@Composable
private fun CutoutSlider(
    label: Int, value: Float, range: ClosedFloatingPointRange<Float>, reset: Float, enabled: Boolean,
    model: EditorModel, set: BackgroundRemoval.(Float) -> BackgroundRemoval,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label))
        Text("${(value * 100f).toInt()}%", color = TextSecondary)
    }
    EditorSlider(value, { next -> model.adjustCutout { set(it, next) } }, range, Modifier.fillMaxWidth(),
        enabled = enabled, onValueChangeFinished = model::commitGrade, resetValue = reset)
}
