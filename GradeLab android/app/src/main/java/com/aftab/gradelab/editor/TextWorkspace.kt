package com.aftab.gradelab.editor

import android.graphics.Color as AndroidColor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val textSelection = Color(0xFF181E23)
private enum class TextTab(val title: Int, val icon: WorkspaceGlyphKind) {
    Style(R.string.ui_style, WorkspaceGlyphKind.Look), Font(R.string.ui_font, WorkspaceGlyphKind.Title),
    Format(R.string.photo_source_format, WorkspaceGlyphKind.Hsl), Transform(R.string.workspace_transform, WorkspaceGlyphKind.Transform),
    Animation(R.string.keyframe_animation, WorkspaceGlyphKind.Keyframe), Appearance(R.string.shape_appearance, WorkspaceGlyphKind.Color)
}
private enum class TextAppearance(val label: Int) {
    Fill(R.string.reframe_fill),
    Gradient(R.string.mask_gradient),
    Stroke(R.string.shape_stroke),
    Background(R.string.canvas_background),
    Shadow(R.string.shape_shadow),
    Glow(R.string.finish_glow),
    Curve(R.string.ui_curve)
}

@UnstableApi
@Composable
internal fun TextWorkspace(model: EditorModel, addText: () -> Unit, editText: (String) -> Unit) {
    val state = model.state
    val timeline = state.timeline ?: return
    val selected = state.selectedClip?.let(timeline::findClip)?.item
    val clips = timeline.trackRows().filter { it.kind == TimelineMedia.Text }.flatMap { it.items }.sortedBy { it.timeMs }
    val canAdd = state.ready && !state.importing && state.export == null
    var legacy by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    val group = model.textSelection.intersect(clips.map { it.clip.id }.toSet())
    LaunchedEffect(group) {
        if (group != model.textSelection) model.selectTextGroup(group)
    }
    var tab by rememberSaveable { mutableStateOf(TextTab.Style) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val editLabel = stringResource(R.string.text_add)
            TextButton(onClick = addText, enabled = canAdd) {
                WorkspaceGlyph(WorkspaceGlyphKind.Plus, Accent, Modifier.size(15.dp))
                Text(editLabel, Modifier.padding(start = 5.dp))
            }
            if (clips.isNotEmpty()) {
                LazyRow(Modifier.weight(1f).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(clips, key = { it.clip.id }) { item ->
                        val label = item.clip.textLayer?.text?.lineSequence()?.firstOrNull().orEmpty().ifBlank { stringResource(R.string.workspace_text) }
                        val id = item.clip.id
                        val checked = if (selecting) id in group else selected?.clip?.id == id
                        TextChoice(label, checked, canAdd && (!selecting || model.canEditText(id)),
                            if (selecting) Role.Checkbox else Role.RadioButton) {
                            if (!selecting) model.selectClip(id)
                            else {
                                val updated = if (id in group) group - id else group + id
                                model.selectTextGroup(updated)
                                if (updated.isNotEmpty() && selected?.clip?.id !in updated) model.selectClip(updated.first())
                            }
                        }
                    }
                }
                if (clips.size > 1 || selecting) TextButton(onClick = {
                    selecting = !selecting
                    model.selectTextGroup(if (selecting) setOfNotNull(selected?.clip?.id) else emptySet())
                }, enabled = canAdd) { Text(if (selecting) stringResource(R.string.done) else stringResource(R.string.ui_select)) }
            }
        }
        if (selected?.clip?.textLayer != null) {
            val clip = selected.clip
            val stylePreviews = rememberTextStylePreviews(model.textFonts)
            val evaluated = clip.textAt(state.playheadMs - selected.timeMs) ?: return
            val enabled = model.canEditText(clip.id)
            val editingGroup = group.size > 1 && clip.id in group
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(textSelection)
                .clickable(enabled = enabled && !editingGroup, role = Role.Button) { editText(clip.id) }
                .padding(horizontal = 12.dp).heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WorkspaceGlyph(WorkspaceGlyphKind.Title, TextSecondary, Modifier.size(18.dp))
                Text(if (editingGroup) stringResource(R.string.ui_selected_text_layers_1_d, group.size) else evaluated.text.ifEmpty { stringResource(R.string.ui_enter_text) },
                    Modifier.weight(1f), color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!editingGroup) Text(stringResource(R.string.ui_edit), color = Accent, style = MaterialTheme.typography.labelLarge)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (tool in TextTab.entries) {
                    val active = tab == tool
                    Column(Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (active) textSelection else Color.Transparent)
                        .selectable(active, role = Role.Tab) { tab = tool }
                        .heightIn(min = 45.dp).padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val tint = if (active) TextPrimary else TextSecondary
                        WorkspaceGlyph(tool.icon, tint, Modifier.size(17.dp))
                        Text(stringResource(tool.title), color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
            val change: ((TextLayer) -> TextLayer) -> Unit = {
                model.editText(clip.id, change = it)
                model.commitGrade()
            }
            key(clip.id, tab) {
                if (tab in listOf(TextTab.Font, TextTab.Format, TextTab.Transform, TextTab.Appearance)) {
                    TextKeyframeHeader(model, clip, enabled)
                }
                when (tab) {
                    TextTab.Style -> TextStyleGrid(stylePreviews, evaluated, enabled) { preset ->
                        change { it.applying(preset.style) }
                    }
                    TextTab.Font -> TextFontPanel(model, clip.id, evaluated, enabled, change)
                    TextTab.Format -> TextFormatPanel(model, clip.id, evaluated, enabled, change)
                    TextTab.Transform -> TextTransformPanel(model, selected, evaluated, enabled, change)
                    TextTab.Animation -> TextAnimationPanel(model, clip.id, evaluated, enabled)
                    TextTab.Appearance -> TextAppearancePanel(model, clip.id, evaluated, enabled, change)
                }
            }
        } else {
            Text(stringResource(R.string.ui_add_a_title_or_select_a_text),
                Modifier.padding(horizontal = 6.dp), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            val clip = selected?.clip
            if (clip?.title != null) {
                TextButton(onClick = { model.holdTimelinePlayback(); legacy = true },
                    enabled = canAdd && timeline.canEditClip(clip.id)) { Text(stringResource(R.string.ui_edit_existing_title)) }
                val asset = state.assets[clip.assetId]
                if (legacy && asset != null) TitleDialog(clip, asset.frameMs, state.playheadMs - selected.timeMs, { legacy = false }) {
                    legacy = false
                    model.setClipTitle(clip.id, it)
                }
            }
        }
    }
}

@UnstableApi
@Composable
internal fun TextInputDock(model: EditorModel, clip: VideoClip, done: () -> Unit, modifier: Modifier = Modifier) {
    val initial = clip.textLayer?.text ?: return
    var input by rememberSaveable(clip.id, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length)))
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(clip.id) {
        focus.requestFocus()
        keyboard?.show()
    }
    val enabled = model.canEditText(clip.id)
    LaunchedEffect(enabled) {
        if (enabled && input.text != initial) model.editText(clip.id, includeSelection = false) { it.copy(text = input.text) }
    }
    BackHandler(onBack = done)
    Column(modifier.fillMaxWidth().background(Background).padding(horizontal = 14.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.text_edit), Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = done) { Text(stringResource(R.string.done)) }
        }
        OutlinedTextField(input, { edited ->
            if (edited.text.length <= TextMaximumLength) {
                input = edited
                model.editText(clip.id, includeSelection = false) { it.copy(text = edited.text) }
            }
        }, Modifier.fillMaxWidth().focusRequester(focus),
            minLines = 1, maxLines = 3, label = { Text(stringResource(R.string.ui_text_content)) })
    }
}

@Composable
private fun TextChoice(
    label: String, selected: Boolean, enabled: Boolean, role: Role = Role.RadioButton, action: () -> Unit,
) {
    Box(Modifier.clip(RoundedCornerShape(13.dp)).background(if (selected) textSelection else Color.Transparent)
        .selectable(selected, enabled, role, onClick = action).heightIn(min = 44.dp).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = (if (selected) TextPrimary else TextSecondary).copy(alpha = if (enabled) 1f else .48f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun <T> TextChoices(options: List<T>, selected: T, enabled: Boolean, label: (T) -> Int, choose: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (option in options) TextChoice(stringResource(label(option)), option == selected, enabled) { choose(option) }
    }
}

@UnstableApi
@Composable
private fun TextFontPanel(model: EditorModel, id: String, layer: TextLayer, enabled: Boolean, change: ((TextLayer) -> TextLayer) -> Unit) {
    var browsing by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    val fonts by produceState(emptyList<TextFontFace>(), revision) {
        value = withContext(Dispatchers.IO) { model.textFonts.faces() }
    }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            importing = true
            try {
                model.importTextFont(uri)?.let { imported ->
                    revision++
                    change { it.copy(font = imported.id, bold = false, italic = false) }
                    browsing = false
                }
            } finally { importing = false }
        }
    }
    val face = fonts.firstOrNull { it.id == layer.font }
    val faces = remember(fonts, face) { fonts.filter { it.family == face?.family }.sortedWith(textFaceOrder) }
    val families = remember(fonts) {
        listOf<TextFontFace?>(null) + fonts.groupBy(TextFontFace::family).toSortedMap(String.CASE_INSENSITIVE_ORDER)
            .values.map { it.minWith(textFaceOrder) }
    }
    val index = families.indexOfFirst { it?.family == face?.family }.coerceAtLeast(0)
    fun advance(offset: Int) {
        val next = families[(index + offset + families.size) % families.size]
        change { it.copy(font = next?.id, bold = false, italic = false) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { browsing = true }, enabled = enabled, modifier = Modifier.weight(1f)) {
            Text(face?.family ?: if (layer.font == null) stringResource(R.string.ui_system) else stringResource(R.string.ui_font_unavailable), Modifier.weight(1f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.size(15.dp))
        }
        EditorIconButton(WorkspaceGlyphKind.Back, stringResource(R.string.ui_previous_font), enabled && families.size > 1) { advance(-1) }
        EditorIconButton(WorkspaceGlyphKind.NextFrame, stringResource(R.string.ui_next_font), enabled && families.size > 1) { advance(1) }
    }
    TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = enabled && !importing) {
        Text(stringResource(R.string.ui_import_font))
    }
    if (face != null) {
        var chooseFace by rememberSaveable { mutableStateOf(false) }
        Box {
            TextButton(onClick = { chooseFace = true }, enabled = enabled && faces.size > 1) {
                Text(faceLabel(face, faces), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
                if (faces.size > 1) WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 5.dp).size(14.dp))
            }
            GradeLabMenu(expanded = chooseFace, onDismissRequest = { chooseFace = false }) {
                for (typeface in faces) GradeLabMenuItem(
                    text = { Text(faceLabel(typeface, faces)) },
                    checked = typeface.id == face.id,
                    onClick = {
                        change { it.copy(font = typeface.id, bold = false, italic = false) }
                        chooseFace = false
                    },
                )
            }
        }
    }
    TextSetting(model, id, layer, TextField.Size, enabled)
    if (browsing) TextFontPicker(fonts, model.textFonts, layer.font, { browsing = false }) {
        change { text -> text.copy(font = it, bold = false, italic = false) }
        browsing = false
    }
}

private fun TextFontFace.displayFace(variableLabel: String) = if (variable) "$face ($variableLabel)" else face

@Composable
private fun faceLabel(face: TextFontFace, group: List<TextFontFace>): String =
    if (group.count { it.face == face.face && it.variable == face.variable } > 1) face.postScript
    else face.displayFace(stringResource(R.string.style_variable))

private val textFaceOrder = compareBy<TextFontFace>({ it.face.lowercase() != "regular" }, { it.variable }, { it.face }, { it.id })

@Composable
private fun TextFontPicker(
    faces: List<TextFontFace>, library: TextFontLibrary, selected: String?, dismiss: () -> Unit, choose: (String?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var family by rememberSaveable { mutableStateOf<String?>(null) }
    val variableLabel = stringResource(R.string.style_variable)
    val filtered = remember(faces, query, family, variableLabel) {
        when (val group = family) {
            null -> faces.filter {
                it.family.contains(query, ignoreCase = true) || it.postScript.contains(query, ignoreCase = true) ||
                    it.displayFace(variableLabel).contains(query, ignoreCase = true)
            }.groupBy { it.family }.toSortedMap(String.CASE_INSENSITIVE_ORDER)
            else -> mapOf(group to faces.filter { it.family == group })
        }
    }
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = RoundedCornerShape(20.dp), color = Background, tonalElevation = 5.dp) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (family != null) EditorIconButton(WorkspaceGlyphKind.Back, stringResource(R.string.ui_font_families), true) { family = null }
                    Text(family ?: stringResource(R.string.ui_fonts), Modifier.weight(1f).padding(8.dp), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = dismiss) { Text(stringResource(R.string.done)) }
                }
                if (family == null) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ui_search_fonts)) }, singleLine = true)
                val systemFont = stringResource(R.string.ui_system)
                key(family) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                        if (family == null) {
                            if (query.isBlank() || systemFont.contains(query, ignoreCase = true)) {
                                item { TextFontRow(systemFont, null, selected == null, library) { choose(null) } }
                            }
                            items(filtered.entries.toList(), key = { it.key }) { (name, group) ->
                                TextFontRow(name, group.minWith(textFaceOrder), group.any { it.id == selected }, library) {
                                    if (group.size == 1) choose(group.first().id) else family = name
                                }
                            }
                        } else {
                            val group = filtered.values.firstOrNull().orEmpty().sortedWith(textFaceOrder)
                            items(group, key = TextFontFace::id) { face ->
                                TextFontRow(faceLabel(face, group), face, selected == face.id, library) { choose(face.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextFontRow(label: String, face: TextFontFace?, selected: Boolean, fonts: TextFontLibrary, choose: () -> Unit) {
    val font by produceState<FontFamily?>(null, face) {
        if (face != null) value = withContext(Dispatchers.IO) { FontFamily(fonts.typeface(face.id)) }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 49.dp).selectable(selected, role = Role.RadioButton, onClick = choose)
        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Aa", color = if (selected) Accent else TextPrimary, fontFamily = font, style = MaterialTheme.typography.titleLarge)
        Text(label, Modifier.weight(1f), color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (proFontRequiresAccess(face?.id) || proFontRequiresAccess(face?.family)) {
            ProBadge()
        }
        if (selected) WorkspaceGlyph(WorkspaceGlyphKind.Check, Accent, Modifier.size(17.dp))
    }
}

@UnstableApi
@Composable
private fun TextFormatPanel(model: EditorModel, id: String, layer: TextLayer, enabled: Boolean, change: ((TextLayer) -> TextLayer) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        TextChoice(stringResource(R.string.ui_bold), layer.bold, enabled, Role.Checkbox) { change { it.copy(bold = !it.bold) } }
        TextChoice(stringResource(R.string.ui_italic), layer.italic, enabled, Role.Checkbox) { change { it.copy(italic = !it.italic) } }
        TextChoice(stringResource(R.string.ui_underline), layer.underline, enabled, Role.Checkbox) { change { it.copy(underline = !it.underline) } }
    }
    TextChoices(TextCase.entries, layer.letterCase, enabled, TextCase::title) { selected -> change { it.copy(letterCase = selected) } }
    TextChoices(TextAlignment.entries, layer.alignment, enabled, TextAlignment::label) { align -> change { it.copy(alignment = align) } }
    for (property in listOf(TextField.Tracking, TextField.LineSpacing, TextField.Width)) TextSetting(model, id, layer, property, enabled)
}

@UnstableApi
@Composable
private fun TextTransformPanel(model: EditorModel, item: PlacedClip, layer: TextLayer, enabled: Boolean, change: ((TextLayer) -> TextLayer) -> Unit) {
    val id = item.clip.id
    var resize by rememberSaveable { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { model.holdTimelinePlayback(); resize = true }, enabled = enabled) {
            Text(stringResource(R.string.ui_duration_1_s, durationLabel(item.clip.durationMs)))
        }
        TextChoice(stringResource(R.string.ui_lock_aspect), layer.lockAspect, enabled, Role.Checkbox) {
            change { it.copy(lockAspect = !it.lockAspect) }
        }
    }
    Text(stringResource(R.string.ui_align_to_canvas), color = TextSecondary, style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(start = 8.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (target in TextCanvasAlignment.entries) TextChoice(stringResource(target.label), false, enabled, Role.Button) {
            model.alignText(id, target)
        }
    }
    val fields = buildList {
        addAll(listOf(TextField.X, TextField.Y, TextField.Scale))
        if (!layer.lockAspect) addAll(listOf(TextField.ScaleX, TextField.ScaleY))
        addAll(listOf(TextField.Rotation, TextField.PivotX, TextField.PivotY, TextField.Opacity))
    }
    fields.forEach { TextSetting(model, id, layer, it, enabled) }
    TextChoices(VisualBlend.entries, layer.blend, enabled, VisualBlend::title) { mode -> change { it.copy(blend = mode) } }
    if (resize) {
        var duration by rememberSaveable { mutableStateOf((item.clip.durationMs / 1000.0).toString()) }
        val parsed = duration.replace(',', '.').toDoubleOrNull()?.takeIf { it in .1..600.0 }
        AlertDialog(onDismissRequest = { resize = false }, title = { Text(stringResource(R.string.clip_speed_duration)) }, text = {
            OutlinedTextField(duration, { duration = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.ui_seconds)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
        }, confirmButton = { TextButton(enabled = parsed != null, onClick = {
            resize = false
            parsed?.let { model.resizeText(id, (it * 1000).roundToLong()) }
        }) { Text(stringResource(R.string.done)) } }, dismissButton = { TextButton(onClick = { resize = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@UnstableApi
@Composable
private fun TextAnimationPanel(model: EditorModel, id: String, layer: TextLayer, enabled: Boolean) {
    var slot by rememberSaveable { mutableStateOf(TextMotionSlot.In) }
    TextChoices(TextMotionSlot.entries, slot, enabled, TextMotionSlot::title) { slot = it }
    val presets = listOf(null) + TextMotionPreset.entries.filter { slot in it.slots }
    LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(presets) { preset ->
            TextChoice(stringResource(preset?.title ?: R.string.transition_none), layer.motion[slot] == preset, enabled) {
                model.editText(id) { it.copy(motion = it.motion.with(slot, preset)) }
                model.commitGrade()
                if (preset != null) model.replayText(id, slot)
            }
        }
    }
    if (layer.motion[slot] != null) {
        val timing = when (slot) {
            TextMotionSlot.In -> layer.motion.incomingMs / 1_000f
            TextMotionSlot.Out -> layer.motion.outgoingMs / 1_000f
            TextMotionSlot.Loop -> layer.motion.speed
        }
        val isLoop = slot == TextMotionSlot.Loop
        val defaults = TextMotion()
        val resetTiming = when (slot) {
            TextMotionSlot.In -> defaults.incomingMs / 1_000f
            TextMotionSlot.Out -> defaults.outgoingMs / 1_000f
            TextMotionSlot.Loop -> defaults.speed
        }
        PlainTextSlider(if (isLoop) stringResource(R.string.clip_speed) else stringResource(R.string.clip_speed_duration), timing, if (isLoop) .25f..3f else .1f..5f,
            if (isLoop) "%.1f×".format(timing) else durationLabel((timing * 1_000).toLong()), enabled, {
                model.editText(id) { layer ->
                    val duration = (it * 1_000).roundToLong()
                    val current = layer.motion
                    layer.copy(motion = when (slot) {
                        TextMotionSlot.In -> current.copy(incomingMs = duration)
                        TextMotionSlot.Out -> current.copy(outgoingMs = duration)
                        TextMotionSlot.Loop -> current.copy(speed = it)
                    })
                }
            }, model::commitGrade, resetValue = resetTiming)
        PlainTextSlider(stringResource(R.string.mask_strength), layer.motion.strength, 0f..1f,
            "${(layer.motion.strength * 100).roundToInt()}%", enabled, { strength ->
                model.editText(id) { it.copy(motion = it.motion.copy(strength = strength)) }
            }, model::commitGrade, resetValue = defaults.strength)
        TextButton(onClick = { model.replayText(id, slot) }, enabled = enabled) { Text(stringResource(R.string.ui_replay)) }
    }
}

@UnstableApi
@Composable
private fun TextAppearancePanel(model: EditorModel, id: String, layer: TextLayer, enabled: Boolean, change: ((TextLayer) -> TextLayer) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(TextAppearance.Fill) }
    var color by rememberSaveable { mutableStateOf<TextInk?>(null) }
    TextChoices(TextAppearance.entries, tab, enabled, TextAppearance::label) { tab = it }
    val (inks, controls) = when (tab) {
        TextAppearance.Fill -> listOf(TextInk.Fill) to listOf(TextField.FillOpacity)
        TextAppearance.Gradient -> listOf(TextInk.GradientStart, TextInk.GradientEnd) to listOf(TextField.GradientAngle)
        TextAppearance.Stroke -> listOf(TextInk.Stroke) to listOf(TextField.Stroke)
        TextAppearance.Background -> listOf(TextInk.Background) to listOf(TextField.BackgroundOpacity, TextField.Padding, TextField.Corner)
        TextAppearance.Shadow -> listOf(TextInk.Shadow) to listOf(TextField.ShadowOpacity, TextField.ShadowRadius, TextField.ShadowX, TextField.ShadowY)
        TextAppearance.Glow -> listOf(TextInk.Glow) to listOf(TextField.GlowOpacity, TextField.GlowRadius)
        TextAppearance.Curve -> emptyList<TextInk>() to listOf(TextField.Curve)
    }
    if (tab == TextAppearance.Gradient) TextChoice(stringResource(R.string.ui_gradient_fill), layer.gradient, enabled, Role.Checkbox) {
        change { it.copy(gradient = !it.gradient) }
    }
    for (ink in inks) KeyframeControl(model, ink, enabled) { editable, diamond ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(enabled = editable, role = Role.Button) { color = ink }
                .heightIn(min = 44.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(ink.label), Modifier.weight(1f), color = TextPrimary)
                Box(Modifier.size(24.dp).background(Color(layer[ink]), CircleShape).border(1.dp, Outline, CircleShape))
            }
            diamond?.invoke()
        }
    }
    controls.forEach { TextSetting(model, id, layer, it, enabled) }
    color?.let { ink ->
        EditorColorDialog(stringResource(ink.label), layer[ink], { color = null }) { value ->
            color = null
            model.setTextColor(id, ink, value)
        }
    }
}

@UnstableApi
@Composable
private fun TextKeyframeHeader(model: EditorModel, clip: VideoClip, enabled: Boolean) {
    var help by rememberSaveable { mutableStateOf(false) }
    var clear by rememberSaveable { mutableStateOf(false) }
    val animated = clip.animation.tracks.keys.any { it is TextField || it is TextInk }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { help = true }) { Text(stringResource(R.string.ui_keyframes)) }
        Box(Modifier.weight(1f))
        if (animated) RemovalTextButton(onClick = { clear = true }, enabled = enabled) { Text(stringResource(R.string.keyframe_remove_all)) }
    }
    if (help) AlertDialog(onDismissRequest = { help = false }, title = { Text(stringResource(R.string.ui_text_keyframes)) }, text = {
        Text(stringResource(R.string.ui_tap_the_diamond_to_add_a_keyframe))
    }, confirmButton = { TextButton(onClick = { help = false }) { Text(stringResource(R.string.done)) } })
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text(stringResource(R.string.ui_remove_text_keyframes)) }, text = {
        Text(stringResource(R.string.ui_the_title_keeps_the_values_at_the))
    }, confirmButton = { RemovalTextButton(onClick = { model.clearAnimation(clip.id); clear = false }) { Text(stringResource(R.string.keyframe_remove_all)) } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text(stringResource(R.string.cancel)) } })
}

@UnstableApi
@Composable
private fun TextSetting(model: EditorModel, id: String, layer: TextLayer, field: TextField, enabled: Boolean) {
    val value = layer[field]
    val reading = when (field) {
        TextField.Opacity, TextField.FillOpacity, TextField.BackgroundOpacity, TextField.GlowOpacity, TextField.ShadowOpacity,
        TextField.Width -> "${(value * 100).roundToInt()}%"
        TextField.X, TextField.Y, TextField.PivotX, TextField.PivotY, TextField.Curve -> "%.2f".format(value)
        TextField.Scale, TextField.ScaleX, TextField.ScaleY -> "%.2f×".format(value)
        TextField.Rotation, TextField.GradientAngle -> "${value.roundToInt()}°"
        else -> "${value.roundToInt()} px"
    }
    val label = stringResource(field.label)
    var exact by rememberSaveable(field) { mutableStateOf(false) }
    KeyframeControl(model, field, enabled) { editable, diamond ->
        PlainTextSlider(label, value, field.range, reading, editable,
            { model.setTextFields(id, listOf(field to it)) }, model::commitGrade, diamond,
            editReadout = { exact = true }, resetValue = field.default)
    }
    if (exact) {
        val asPercent = field in listOf(TextField.Opacity, TextField.FillOpacity, TextField.BackgroundOpacity,
            TextField.GlowOpacity, TextField.ShadowOpacity, TextField.Width)
        val factor = if (asPercent) 100f else 1f
        var input by rememberSaveable(field) { mutableStateOf((value * factor).toString()) }
        val exactValue = input.replace(',', '.').toFloatOrNull()?.div(factor)?.takeIf { it.isFinite() && it in field.range }
        AlertDialog(onDismissRequest = { exact = false }, title = { Text(label) }, text = {
            OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(),
                label = { Text(if (asPercent) stringResource(R.string.ui_percent) else stringResource(R.string.ui_value)) }, singleLine = true)
        }, confirmButton = { TextButton(enabled = exactValue != null, onClick = {
            exactValue?.let { model.setTextFields(id, listOf(field to it)); model.commitGrade() }
            exact = false
        }) { Text(stringResource(R.string.done)) } }, dismissButton = { TextButton(onClick = { exact = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun PlainTextSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, reading: String, enabled: Boolean,
    change: (Float) -> Unit, finished: () -> Unit = {}, accessory: (@Composable () -> Unit)? = null,
    spectrum: List<Color>? = null, editReadout: (() -> Unit)? = null,
    resetValue: Float,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.titleSmall)
            if (editReadout == null) {
                Text(reading, color = TextSecondary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
            } else TextButton(onClick = editReadout, enabled = enabled) {
                Text(reading, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
            }
            accessory?.invoke()
        }
        EditorSlider(value, change, range, enabled = enabled, onValueChangeFinished = finished,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            gradeRail = GradeRail(spectrum, range.start), resetValue = resetValue)
    }
}

@Composable
internal fun EditorColorDialog(
    title: String, initial: Int, dismiss: () -> Unit, supportsOpacity: Boolean = true, save: (Int) -> Unit,
) {
    val hsv = remember(initial) { FloatArray(3).also { AndroidColor.colorToHSV(initial, it) } }
    var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(hsv[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(hsv[2]) }
    var alpha by rememberSaveable { mutableFloatStateOf(AndroidColor.alpha(initial) / 255f) }
    fun current() = AndroidColor.HSVToColor((alpha * 255).roundToInt(), floatArrayOf(hue, saturation, brightness))
    fun hex(color: Int) = if (supportsOpacity) String.format(Locale.ROOT, "%08X", color)
        else String.format(Locale.ROOT, "%06X", color and 0xFFFFFF)
    fun parse(text: String): Int? = text.removePrefix("#").let { digits ->
        if (digits.length != 6 && !(supportsOpacity && digits.length == 8)) null
        else digits.toLongOrNull(16)?.let { (if (digits.length == 6) it or 0xFF000000 else it).toInt() }
    }
    var input by rememberSaveable { mutableStateOf(hex(initial)) }
    val parsed = parse(input)
    val choices = listOf(-1, 0xFF000000, 0xFFF52B47, 0xFFFFA942, 0xFFF4E34B, 0xFF53DC7C, 0xFF24CDEA, 0xFF519BFF, 0xFFC886FF)
    fun useColor(argb: Int) {
        val color = FloatArray(3).also { AndroidColor.colorToHSV(argb, it) }
        hue = color[0]
        saturation = color[1]
        brightness = color[2]
        alpha = AndroidColor.alpha(argb) / 255f
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                choices.forEach { entry ->
                    Box(Modifier.size(44.dp).clickable(role = Role.Button) {
                        useColor(entry.toInt())
                        input = hex(entry.toInt())
                    }.semantics { contentDescription = "#${hex(entry.toInt())}" }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(26.dp).background(Color(entry.toInt()), CircleShape).border(1.dp, Outline, CircleShape))
                    }
                }
            }
            PlainTextSlider(stringResource(R.string.hue), hue, 0f..360f, "${hue.roundToInt()}°", true,
                { hue = it; input = hex(current()) }, spectrum = GradeSpectra.hue(0f, 360f), resetValue = hsv[0])
            val vivid = Color.hsv(hue % 360, 1f, 1f)
            PlainTextSlider(stringResource(R.string.saturation), saturation, 0f..1f, "${(saturation * 100).roundToInt()}%", true,
                { saturation = it; input = hex(current()) }, spectrum = listOf(Color.White, vivid), resetValue = hsv[1])
            PlainTextSlider(stringResource(R.string.brightness), brightness, 0f..1f, "${(brightness * 100).roundToInt()}%", true,
                { brightness = it; input = hex(current()) }, spectrum = listOf(Color.Black, vivid), resetValue = hsv[2])
            if (supportsOpacity) {
                PlainTextSlider(stringResource(R.string.mask_opacity), alpha, 0f..1f, "${(alpha * 100).roundToInt()}%", true,
                    { alpha = it; input = hex(current()) },
                    spectrum = listOf(Color.Transparent, Color(current()).copy(alpha = 1f)),
                    resetValue = AndroidColor.alpha(initial) / 255f)
            }
            OutlinedTextField(input, { value ->
                if (value.length <= if (supportsOpacity) 9 else 7) {
                    input = value.uppercase()
                    parse(input)?.let(::useColor)
                }
            }, Modifier.fillMaxWidth(), label = { Text(if (supportsOpacity) stringResource(R.string.ui_hex_color_rrggbb_or_aarrggbb)
                else stringResource(R.string.canvas_hex_color)) }, singleLine = true)
        }
    }, confirmButton = { TextButton(enabled = parsed != null, onClick = { parsed?.let(save) }) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } })
}
