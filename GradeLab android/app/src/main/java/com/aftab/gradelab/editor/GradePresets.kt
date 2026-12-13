package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

internal data class GradePreset(
    val id: String, val name: String, val grade: GradeSettings, val favorite: Boolean, val updated: Long,
)

@UnstableApi
@Composable
internal fun GradePresetPanel(model: EditorModel, enabled: Boolean) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    val presets = model.gradePresets
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (presets.isEmpty()) Text(stringResource(R.string.grade_preset_empty), color = TextSecondary)
        TextButton(enabled = enabled, onClick = { if (model.canSaveGradePreset()) creating = true }) {
            val pro = com.aftab.gradelab.purchases.ProBilling.get(androidx.compose.ui.platform.LocalContext.current)
            Text(stringResource(R.string.grade_preset_save) + if (pro.hasPro) "" else " · Pro")
        }
        for (preset in presets) {
            androidx.compose.runtime.key(preset.id) {
                var menu by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(10.dp)).padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { model.replaceGlobalGrade(preset.grade) }, enabled = enabled,
                        modifier = Modifier.weight(1f)) {
                        Text(if (preset.favorite) "★  ${preset.name}" else preset.name,
                            Modifier.fillMaxWidth(), color = TextPrimary,
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box {
                        EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.project_options), true) { menu = true }
                        GradeLabMenu(menu, { menu = false }) {
                            GradeLabMenuItem(text = { Text(stringResource(R.string.grade_preset_rename)) }, onClick = {
                                menu = false
                                editing = preset.id
                            })
                            GradeLabMenuItem(text = { Text(stringResource(R.string.grade_preset_duplicate)) }, onClick = {
                                menu = false
                                model.duplicatePreset(preset)
                            })
                            GradeLabMenuItem(text = {
                                Text(stringResource(if (preset.favorite) R.string.grade_preset_unfavorite else R.string.grade_preset_favorite))
                            }, onClick = {
                                menu = false
                                model.updatePreset(preset.copy(favorite = !preset.favorite))
                            })
                            GradeLabMenuItem(text = { Text(stringResource(R.string.grade_preset_update)) }, enabled = enabled,
                                onClick = {
                                    menu = false
                                    model.updatePreset(preset.copy(grade = model.state.grade.asGradePreset(),
                                        updated = System.currentTimeMillis()))
                                })
                            GradeLabMenuItem(text = { Text(stringResource(R.string.grade_preset_delete)) }, destructive = true, onClick = {
                                menu = false
                                deleting = preset.id
                            })
                        }
                    }
                }
            }
        }
    }
    val selected = presets.find { it.id == editing }
    if (creating || selected != null) {
        val dismiss = { creating = false; editing = null }
        val save by rememberUpdatedState<(String, Boolean) -> Unit> { name, favorite ->
            if (selected != null) model.updatePreset(selected.copy(name = name, favorite = favorite))
            else model.savePreset(name, favorite)
            dismiss()
        }
        PresetNameDialog(selected, dismiss, save)
    }
    presets.find { it.id == deleting }?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.grade_preset_delete)) },
            text = { Text(preset.name) },
            confirmButton = { TextButton(onClick = { model.removePreset(preset.id); deleting = null }) {
                Text(stringResource(R.string.grade_preset_delete))
            } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
internal fun PresetNameDialog(existing: GradePreset?, dismiss: () -> Unit, save: (String, Boolean) -> Unit) {
    var name by rememberSaveable(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var favorite by rememberSaveable(existing?.id) { mutableStateOf(existing?.favorite == true) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (existing == null) R.string.grade_preset_save else R.string.grade_preset_rename)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it.take(64) }, label = { Text(stringResource(R.string.grade_preset_name)) },
                    singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(favorite, onCheckedChange = { favorite = it })
                    Text(stringResource(R.string.grade_preset_favorite))
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { save(name, favorite) }) {
            Text(stringResource(R.string.done))
        } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

internal fun GradeSettings.asGradePreset() = copy(localMask = null, masks = emptyList(), relight = RelightSettings(), cutout = null)
