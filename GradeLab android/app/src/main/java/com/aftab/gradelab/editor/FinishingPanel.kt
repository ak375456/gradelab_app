package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun FinishingPanel(model: EditorModel, tool: GradeTool, enabled: Boolean) {
    val grade = model.state.grade
    val allControls = remember(tool) { FinishControl.entries.filter { it.tool == tool } }
    val temporal = listOf(FinishControl.TemporalLuma, FinishControl.TemporalChroma, FinishControl.TemporalMotion, FinishControl.TemporalDetail)
    val controls = allControls - (temporal + FinishControl.TemporalFrames + FinishControl.TemporalCompensation).toSet()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (tool == GradeTool.Noise) ProPreviewNote(stringResource(R.string.ui_noise_reduction))
        if (tool == GradeTool.Effects) {
            FilmTextureNotice(grade.filmPrint, enabled, model::setFilmPrint, model::commitGrade)
        }
        if (tool == GradeTool.Noise) {
            LaunchedEffect(model.state.selectedClip, model.state.source) { model.clearNoiseMeasurement() }
            Row(verticalAlignment = Alignment.CenterVertically) {
                NoisePresets(model, enabled)
                TextButton(enabled = enabled && !model.measuringNoise, onClick = model::measureSelectedNoise) {
                    Text(stringResource(if (model.measuringNoise) R.string.noise_measuring else R.string.noise_measure_suggest))
                }
            }
            model.measuredNoise?.let { measurement ->
                Text(stringResource(R.string.noise_measured, measurement.luma, measurement.chroma),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            if (model.state.timeline != null) {
                Text(stringResource(R.string.noise_temporal_title), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
                val frameCount = grade.historyFrames() + 1
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.noise_frames), Modifier.weight(1f), color = TextSecondary)
                    TextSelector(listOf(2, 3, 5), frameCount, { it.toString() }, enabled) {
                        model.adjust(FinishControl.TemporalFrames, it.toFloat())
                        model.commitGrade()
                    }
                }
                val hint = if (!grade.usesTemporalNoise()) R.string.noise_temporal_strength_hint else when (frameCount) {
                    2 -> R.string.noise_temporal_two_hint
                    5 -> R.string.noise_temporal_five_hint
                    else -> R.string.noise_temporal_three_hint
                }
                Text(stringResource(hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.noise_compensate), Modifier.weight(1f), color = TextSecondary)
                    Switch(FinishControl.TemporalCompensation.value(grade) > 0f, onCheckedChange = {
                        model.adjust(FinishControl.TemporalCompensation, if (it) 100f else 0f)
                        model.commitGrade()
                    }, enabled = enabled)
                }
                for (control in temporal) FinishSlider(control, model, enabled)
            }
            Text(stringResource(R.string.noise_spatial_title), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
        }
        for (control in controls) FinishSlider(control, model, enabled)
        if (tool == GradeTool.Noise) {
            NoiseQualitySelector(grade.noiseQuality, enabled, model::setNoiseQuality)
        }
    }
}

@Composable
internal fun NoiseQualitySelector(quality: NoiseQuality, enabled: Boolean, choose: (NoiseQuality) -> Unit) {
    Text(stringResource(R.string.export_quality_section), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in NoiseQuality.entries) {
            val selected = option == quality
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                .background(if (selected) Accent.copy(alpha = .18f) else Raised)
                .selectable(selected, enabled = enabled, role = Role.RadioButton) { choose(option) }
                .padding(8.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(option.title), style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center, color = (if (selected) Accent else TextPrimary)
                        .copy(alpha = if (enabled) 1f else .45f))
            }
        }
    }
    Text(stringResource(quality.hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
}

@UnstableApi
@Composable
private fun FinishSlider(control: FinishControl, model: EditorModel, enabled: Boolean) {
    val grade = model.state.grade
    val film = grade.filmPrint
    val filmAmount = film?.contribution(control) ?: 0f
    val filmDetail = if (film != null && filmAmount > 0f) {
        val amount = if (filmAmount < 1f) "<1" else filmAmount.roundToInt().toString()
        stringResource(R.string.ui_film_lab_1_s_adds_2_s, film.stock.title, amount)
    } else null
    AnimatedGradeSlider(
        model, control, control.value(grade), control.range, GradeValueFormat.Signed,
        enabled, { model.adjust(control, it) }, neutral = control.default,
        premium = control in proEffects || control.tool == GradeTool.Noise, detail = filmDetail,
    )
}

@UnstableApi
@Composable
private fun NoisePresets(model: EditorModel, enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = enabled, onClick = { open = true }) {
            Text(stringResource(R.string.noise_presets))
        }
        GradeLabMenu(open, { open = false }) {
            for (preset in DenoisePreset.entries) {
                GradeLabMenuItem(text = { Text(stringResource(preset.label)) }, onClick = {
                    open = false
                    model.applyNoisePreset(preset)
                })
            }
        }
    }
}
