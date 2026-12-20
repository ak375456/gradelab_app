package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.TextSecondary

internal enum class WarpDensity(val label: Int, val columns: Int, val rows: Int) {
    Low(R.string.warp_low, 6, 3),
    Medium(R.string.noise_medium, 12, 5),
    High(R.string.warp_high, 24, 8);

    val defaultRadius get() = 1.6f / columns
}

@UnstableApi
@Composable
internal fun ColorWarperPanel(model: EditorModel, enabled: Boolean) {
    var plane by rememberSaveable { mutableStateOf(WarpPlane.HueSaturation) }
    var density by rememberSaveable { mutableStateOf(WarpDensity.Medium) }
    val clipId = model.state.selectedClip
    var selectedId by rememberSaveable(clipId, plane) { mutableStateOf<String?>(null) }
    val grade = model.state.grade
    val points = grade.warps.filter { it.plane == plane }
    val selected = points.firstOrNull { it.id == selectedId }
    val strength = FinishControl.WarperStrength.value(grade) / 100f
    val sampleTarget = GradeSampleTarget.Warp(plane)

    LaunchedEffect(model.pickedWarpId) {
        val id = model.pickedWarpId
        if (points.any { it.id == id }) selectedId = id
    }

    Column(
        Modifier.widthIn(max = 438.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ProPreviewNote(stringResource(R.string.ui_color_warper))
        GradeSegmentedSelector(WarpPlane.entries, plane, { it.label }, enabled) { option ->
            if (option != plane) {
                model.setGradeSampleTarget(null)
                plane = option
            }
        }
        WarpGraph(
            plane, density, points, selected, strength, enabled, clipId,
            canAdd = grade.warps.size < MaxWarpPoints,
            onSelect = { selectedId = it.id },
            onEdit = { point ->
                model.updateWarps { current ->
                    if (current.any { it.id == point.id }) {
                        current.map { if (it.id == point.id) point else it }
                    } else if (current.size < MaxWarpPoints) {
                        current + point
                    } else current
                }
            },
            onCommit = model::commitGrade,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (selected != null) {
                    val values = warpReadout(selected)
                    for (line in listOf(values.first, values.second)) {
                        Text(line, color = TextSecondary, fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    val label = if (points.isEmpty()) stringResource(R.string.warp_pick_hint)
                    else pluralStringResource(R.plurals.warp_adjustment_count, points.size, points.size)
                    Text(label, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
            GradeEyedropper(model, sampleTarget, enabled && grade.warps.size < MaxWarpPoints, iconOnly = true)
            EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.warp_remove_point), enabled && selected != null) {
                model.updateWarps { current -> current.filterNot { it.id == selected?.id } }
                model.commitGrade()
                selectedId = null
            }
        }
        GradeSlider(
            label = stringResource(R.string.warp_radius), value = selected?.radius ?: density.defaultRadius,
            range = .025f..1f, format = GradeValueFormat.Percent, enabled = enabled && selected != null,
            onValue = { radius ->
                model.updateWarps { current ->
                    current.map { if (it.id == selected?.id) it.copy(radius = radius) else it }
                }
            },
            onFinished = model::commitGrade,
            neutral = density.defaultRadius,
        )
        AnimatedGradeSlider(
            model, FinishControl.WarperStrength, strength, 0f..1f, GradeValueFormat.Percent,
            enabled, { model.adjust(FinishControl.WarperStrength, it * 100f) }, neutral = 1f,
        )
        if (plane == WarpPlane.HueSaturation) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.warp_preserve_luma), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall)
                Switch(grade.warpPreservesLuma, onCheckedChange = model::setWarpPreservesLuma, enabled = enabled)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.warp_mesh), Modifier.weight(1f), color = TextSecondary)
            Selector(WarpDensity.entries, density, { it.label }, enabled) { density = it }
        }
        FlowRow {
            TextButton(enabled = enabled && selected != null && selected.target != selected.source, onClick = {
                model.updateWarps { planes ->
                    planes.map { if (it.id == selected?.id) it.copy(target = it.source) else it }
                }
                model.commitGrade()
            }) { Text(stringResource(R.string.warp_reset_point)) }
            TextButton(enabled = enabled && points.isNotEmpty(), onClick = {
                model.updateWarps { current -> current.filterNot { it.plane == plane } }
                model.commitGrade()
                selectedId = null
            }) { Text(stringResource(R.string.warp_reset_plane)) }
            TextButton(enabled = enabled && grade.warps.isNotEmpty(), onClick = {
                model.updateWarps { emptyList() }
                model.commitGrade()
                selectedId = null
            }) { Text(stringResource(R.string.reset)) }
        }
        Text(stringResource(R.string.warp_hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
