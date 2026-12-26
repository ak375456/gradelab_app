package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.DecimalFormat
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun StabilizationPanel(model: EditorModel) {
    val state = model.state
    val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val progress = state.stabilizationProgress
        if (progress != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.stabilize_analyzing), Modifier.weight(1f))
                TextButton(onClick = model::cancelStabilization) { Text(stringResource(R.string.cancel)) }
            }
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            return@Column
        }
        if (clip == null || !model.canStabilize(clip.id)) {
            Text(stringResource(R.string.stabilize_select), color = TextSecondary)
            return@Column
        }
        val effect = clip.stabilization
        if (effect == null || !effect.covers(clip)) {
            if (effect != null) Text(stringResource(R.string.stabilize_range), color = TextSecondary)
            TextButton(onClick = { model.stabilize(clip.id) }) { Text(stringResource(R.string.stabilize_analyze)) }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.stabilize), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Switch(checked = effect.enabled, onCheckedChange = { enabled ->
                model.changeStabilization(clip.id) { copy(enabled = enabled) }
            })
        }
        Selector(StabilizationPreset.entries, effect.preset, { it.label }, effect.enabled) { preset ->
            model.changeStabilization(clip.id) { copy(preset = preset, strength = preset.strength) }
        }
        var strength by remember(clip.id, effect) { mutableFloatStateOf(effect.strength) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.stabilize_smoothness), Modifier.weight(1f))
            Text(stringResource(R.string.stabilize_percent, (strength * 100).roundToInt()))
        }
        EditorSlider(strength, { strength = it }, 0f..1f, Modifier.fillMaxWidth(), enabled = effect.enabled,
            onValueChangeFinished = { model.changeStabilization(clip.id) { copy(strength = strength) } },
            resetValue = effect.preset.strength)
        Text(stringResource(R.string.stabilize_crop, DecimalFormat("0.00").format(effect.zoom)), color = TextSecondary)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.stabilize_before), Modifier.weight(1f))
            Switch(checked = model.stabilizationBefore == clip.id, enabled = effect.enabled,
                onCheckedChange = { model.inspectStabilization(clip.id.takeIf { _ -> it }) })
        }
        StabilizationWarnings(effect)
        RemovalTextButton(onClick = { model.removeStabilization(clip.id) }) { Text(stringResource(R.string.stabilize_remove)) }
    }
}

@Composable
internal fun StabilizationWarnings(effect: Stabilization) {
    if (effect.limitedCorrection) {
        Text(stringResource(R.string.stabilize_limited), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
    if (effect.unreliableFrames > 0) {
        Text(stringResource(R.string.stabilize_unreliable), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
