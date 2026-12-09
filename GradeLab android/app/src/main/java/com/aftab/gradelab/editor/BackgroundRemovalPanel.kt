package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun BackgroundRemovalPanel(model: EditorModel) {
    val cutout = model.state.grade.cutout
    val enabled = model.state.ready && model.state.export == null && model.canEditSelectedVisual()
    val progress = model.cutoutProgress
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.cutout_title), style = MaterialTheme.typography.titleMedium)
        if (progress != null) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = model::cancelCutout) { Text(stringResource(R.string.cancel)) }
            return@Column
        }
        TextSelector(CutoutMode.entries, cutout?.mode, {
            stringResource(when (it) {
                CutoutMode.People -> R.string.cutout_auto
                CutoutMode.Lasso -> R.string.cutout_lasso
                CutoutMode.Chroma, null -> R.string.cutout_chroma
            })
        }, enabled) {
            when (it) {
                CutoutMode.People -> model.analyzeCutout()
                CutoutMode.Lasso -> model.startCutoutOutline()
                CutoutMode.Chroma -> model.chooseKeyColor(1f / 3)
                null -> Unit
            }
        }
        if (model.drawingCutout) {
            Text(stringResource(R.string.mask_draw_hint), color = TextSecondary)
            TextButton(onClick = model::cancelCutout) { Text(stringResource(R.string.cancel)) }
        } else if (cutout == null) {
            Text(stringResource(R.string.cutout_hint), color = TextSecondary)
        } else {
            when (cutout.mode) {
                CutoutMode.Chroma -> {
                    Row {
                        TextButton(enabled = enabled, onClick = { model.chooseKeyColor(1f / 3) }) {
                            Text(stringResource(R.string.cutout_green))
                        }
                        TextButton(enabled = enabled, onClick = { model.chooseKeyColor(2f / 3) }) {
                            Text(stringResource(R.string.cutout_blue))
                        }
                        GradeEyedropper(model, GradeSampleTarget.Cutout, enabled, iconOnly = true)
                    }
                    CutoutSlider(R.string.cutout_tolerance, cutout.tolerance, 0f..1f,
                        BackgroundRemoval().tolerance, enabled, model) { copy(tolerance = it) }
                }
                CutoutMode.Lasso -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = enabled, onClick = model::startCutoutOutline) {
                            Text(stringResource(R.string.cutout_redraw))
                        }
                        if (model.canTrackCutout()) for (direction in TrackDirection.entries) {
                            TextButton(enabled = enabled && model.canTrackCutout(direction), onClick = { model.trackCutout(direction) }) {
                                Text(stringResource(direction.label))
                            }
                        }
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
            val defaults = BackgroundRemoval()
            CutoutSlider(R.string.cutout_feather, cutout.feather, 0f..1f,
                defaults.feather, enabled, model) { copy(feather = it) }
            CutoutSlider(R.string.cutout_refine, cutout.refine, -1f..1f,
                defaults.refine, enabled, model) { copy(refine = it) }
            CutoutBrushControls(model, enabled)
            TextButton(enabled = enabled, onClick = model::removeCutout) {
                Text(stringResource(R.string.reset), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@UnstableApi
@Composable
private fun CutoutBrushControls(model: EditorModel, enabled: Boolean) {
    val brush = model.cutoutBrush
    Text(stringResource(R.string.cutout_refine_brush), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (candidate in CutoutBrush.entries) FilterChip(selected = brush == candidate, enabled = enabled,
            onClick = { model.chooseCutoutBrush(if (brush == candidate) null else candidate) },
            label = { Text(stringResource(candidate.label)) })
        if (brush != null) TextButton(onClick = { model.chooseCutoutBrush(null) }) { Text(stringResource(R.string.done)) }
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
        if (model.canTrackCutout()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = enabled, onClick = { model.stepFrame(-1, 1) }) { Text(stringResource(R.string.workspace_previous_frame)) }
            TextButton(enabled = enabled, onClick = { model.stepFrame(1, 1) }) { Text(stringResource(R.string.workspace_next_frame)) }
        }
    }
    if (model.hasCutoutBrushMarks) TextButton(enabled = enabled, onClick = model::clearCutoutBrushMarks) {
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
