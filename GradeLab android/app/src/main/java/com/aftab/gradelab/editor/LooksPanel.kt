package com.aftab.gradelab.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.delay

@UnstableApi
@Composable
internal fun LooksPanel(model: EditorModel, enabled: Boolean, onImport: () -> Unit) {
    var section by rememberSaveable { mutableStateOf(LookSection.Looks) }
    GradeChoiceStrip(LookSection.entries, section, { it.label }) { section = it }
    if (section == LookSection.Presets) GradePresetPanel(model, enabled)
    else LookCatalogPanel(model, enabled, onImport)
    TextButton(onClick = model::openCubeExport, enabled = enabled && model.canEditSelectedVisual(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(R.string.cube_export))
    }
}

private enum class LookSection(val label: Int) {
    Looks(R.string.looks), Presets(R.string.grade_presets),
}

@UnstableApi
@Composable
private fun LookCatalogPanel(model: EditorModel, enabled: Boolean, onImport: () -> Unit) {
    val grade = model.state.grade
    val source = if (model.state.playing) null else model.lookFrameSource()
    val frame by produceState<Pair<LookFrameSource?, LookPreviewFrame>?>(null, source, model.state.playing) {
        if (model.state.playing && value != null) return@produceState
        delay(160)
        val target = source ?: model.lookFrameSource()
        value = target to model.lookFrame(target)
    }
    val looks = remember(model.looks, model.importedLooks) {
        model.looks.bundled + model.importedLooks.map {
            LookEntry(it.look, it.name, LookWorkingSpace, R.string.look_imported_summary)
        }
    }
    val none = stringResource(R.string.no_look)
    val selected = looks.indexOfFirst { it.look == grade.look }
    val imported = grade.look as? ImportedLook
    val archivedName by produceState<String?>(null, imported, selected) {
        value = if (imported != null && selected < 0) model.importedLookName(imported) else null
    }
    var confirmRemoval by remember(grade.look) { mutableStateOf(false) }
    val row = rememberLazyListState()
    LaunchedEffect(selected, grade.look) {
        val index = selected + 1
        if (row.layoutInfo.visibleItemsInfo.none { it.index == index }) row.scrollToItem(index)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(
            state = row,
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "original") {
                LookTile(none, frame?.second?.original, grade.look == Look.None, enabled) {
                    model.selectLook(Look.None)
                }
            }
            items(looks, key = { entry ->
                when (val look = entry.look) {
                    is BundledLook -> look.filename
                    is ImportedLook -> look.id.toString()
                    Look.None -> "none"
                }
            }) { entry ->
                val sample = frame
                val preview by produceState<Bitmap?>(null, sample, entry.look) {
                    value = null
                    if (sample != null) value = model.lookThumbnail(sample.first, sample.second, entry.look)
                }
                LookTile(entry.name, preview, grade.look == entry.look, enabled,
                    premium = proLookRequiresAccess(entry.look)) { model.selectLook(entry.look) }
            }
            item(key = "import") {
                LookTile(
                    stringResource(if (model.importingLook) R.string.look_importing else R.string.look_import),
                    bitmap = null, selected = false, enabled = enabled && !model.importingLook,
                    isImport = true, action = onImport,
                )
            }
        }
        if (grade.look == Look.None) {
            Text(stringResource(R.string.look_none_detail), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        } else {
            val entry = looks.getOrNull(selected)
            Text(entry?.name ?: archivedName ?: stringResource(R.string.look_unavailable), style = MaterialTheme.typography.titleSmall)
            AnimatedGradeSlider(
                model = model,
                property = LookStrength,
                value = grade.intensity / 100f,
                range = 0f..1f,
                format = GradeValueFormat.Percent,
                enabled = enabled,
                onValue = { model.adjustIntensity(it * 100f) },
                neutral = 1f, premium = proLookRequiresAccess(grade.look),
            )
            if (entry != null) {
                entry.summary?.let { summary ->
                    Text(stringResource(summary), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                val input = if (entry.input == LookWorkingSpace) stringResource(R.string.look_working_space) else entry.input
                Text(stringResource(R.string.look_input_space, input), color = TextSecondary,
                    style = MaterialTheme.typography.labelSmall)
            }
            if (imported != null && entry != null) RemovalTextButton(enabled = enabled && !model.importingLook,
                onClick = { confirmRemoval = true }) {
                Text(stringResource(R.string.look_remove_library))
            }
            TextButton(enabled = enabled && grade.intensity != 100, onClick = {
                model.adjustIntensity(100f)
                model.commitGrade()
            }) {
                Text(stringResource(R.string.reset))
            }
        }
    }
    if (confirmRemoval && imported != null) AlertDialog(
        onDismissRequest = { confirmRemoval = false },
        title = { Text(stringResource(R.string.look_remove_library)) },
        text = { Text(stringResource(R.string.look_remove_detail)) },
        confirmButton = {
            RemovalTextButton(onClick = { confirmRemoval = false; model.removeImportedLook(imported) }) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = { confirmRemoval = false }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun LookTile(
    name: String,
    bitmap: Bitmap?,
    selected: Boolean,
    enabled: Boolean,
    isImport: Boolean = false,
    premium: Boolean = false,
    action: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    val interaction = if (isImport) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = action)
        else Modifier.selectable(selected, enabled = enabled, role = Role.Tab, onClick = action)
    Column(
        Modifier.width(72.dp).clip(shape).then(interaction),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.width(60.dp).heightIn(min = 66.dp).clip(shape).background(Panel)
                .border(if (selected) 2.dp else 1.dp, if (selected) TextPrimary else Outline, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                val image = remember(bitmap) { bitmap.asImageBitmap() }
                Image(image, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            } else if (isImport) {
                WorkspaceGlyph(WorkspaceGlyphKind.Folder, TextSecondary, Modifier.size(21.dp))
            }
            if (premium || isImport) ProBadge(Modifier.align(Alignment.TopEnd).padding(3.dp), onImage = true)
        }
        Text(
            name,
            modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) TextPrimary else TextSecondary,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
