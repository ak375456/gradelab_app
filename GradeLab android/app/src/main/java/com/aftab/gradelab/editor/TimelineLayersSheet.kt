package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.*

@Composable
internal fun TimelineTrackLayer.defaultTitle(rows: List<TimelineTrackLayer>): String {
    val first = items.firstOrNull()?.clip
    if (kind == TimelineMedia.Text) trackName(first?.textLayer?.text.orEmpty())?.let { return it }
    if (kind == TimelineMedia.Shape) first?.shapeLayer?.let { return stringResource(it.kind.label) }
    val base = stringResource(kind.trackLabel)
    if (id == MainTrackId) return base
    val peers = rows.filter { it.kind == kind }
    val numbered = if (kind == TimelineMedia.Audio) peers else peers.asReversed()
    return stringResource(R.string.timeline_numbered_track, base, numbered.indexOfFirst { it.id == id } + 1)
}

@Composable
internal fun RenameLayerDialog(
    row: TimelineTrackLayer, defaultTitle: String, dismiss: () -> Unit, save: (String) -> Unit,
) {
    var draft by rememberSaveable(row.id) { mutableStateOf(row.settings.name.orEmpty()) }
    val focus = remember { FocusRequester() }
    val submit = {
        save(draft)
        dismiss()
    }
    val compact = LocalConfiguration.current.screenHeightDp < 500
    val hint: (@Composable () -> Unit)? = if (compact) null else {
        { Text(stringResource(if (row.kind == TimelineMedia.Text) R.string.timeline_text_layer_hint
            else R.string.timeline_track_name_hint)) }
    }
    val input: @Composable () -> Unit = {
        OutlinedTextField(
            draft, { draft = it.take(TrackNameLimit) },
            Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
            label = { Text(stringResource(R.string.timeline_layer_name)) }, placeholder = { Text(defaultTitle, maxLines = 1) },
            supportingText = hint,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words,
                autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        LaunchedEffect(focus) { focus.requestFocus() }
    }
    if (compact) {
        Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(shape = RoundedCornerShape(18.dp), color = Raised) {
                Row(Modifier.widthIn(max = 530.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
                    Box(Modifier.weight(1f)) { input() }
                    TextButton(onClick = submit) { Text(stringResource(R.string.timeline_save_track_name)) }
                }
            }
        }
    } else AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.timeline_rename_layer)) },
        text = input,
        confirmButton = { TextButton(onClick = submit) { Text(stringResource(R.string.timeline_save_track_name)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
internal fun TimelineLayersSheet(
    model: EditorModel, focused: String, barWidth: Dp, onSelect: (String) -> Unit, dismiss: () -> Unit,
) {
    val state = model.state
    val timeline = state.timeline ?: return
    val rows = remember(timeline) { timeline.trackRows().filter { it.items.isNotEmpty() } }
    val selected = rows.firstOrNull { it.id == focused } ?: state.selectedClip?.let(timeline::findClip)?.track ?: rows.firstOrNull()
    val enabled = state.ready && !state.importing && state.export == null && state.maskTracking == null
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    val title = stringResource(R.string.grade_layers)
    val list = rememberLazyListState()
    fun move(index: Int, direction: Int) {
        val row = rows[index]
        val target = index + direction
        val visible = list.layoutInfo.visibleItemsInfo
        val destination = visible.firstOrNull { it.index == target }
        // LazyColumn follows the old first key by default, which can scroll a raised
        // layer off the top. Keep the destination visible when it crosses an edge.
        when {
            target <= list.firstVisibleItemIndex -> list.requestScrollToItem(target)
            destination == null || destination.offset + destination.size > list.layoutInfo.viewportEndOffset ->
                list.requestScrollToItem(target, -(list.layoutInfo.viewportEndOffset -
                    (visible.firstOrNull { it.index == index }?.size ?: 0)).coerceAtLeast(0))
            index == list.firstVisibleItemIndex -> list.requestScrollToItem(index)
        }
        model.moveLayer(row.id, direction)
    }
    val content: @Composable () -> Unit = {
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).semantics { paneTitle = title }) {
            Text(title, Modifier.align(Alignment.Center).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = dismiss, modifier = Modifier.align(Alignment.CenterEnd)) {
                Text(stringResource(R.string.done), color = Accent)
            }
        }
        LazyColumn(Modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp)) {
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                val settings = row.settings
                val name = settings.name ?: row.defaultTitle(rows)
                val selectLabel = stringResource(R.string.timeline_select_named_layer, name)
                val renameLabel = stringResource(R.string.timeline_rename_named_layer, name)
                val isSelected = selected?.id == row.id
                val audio = row.kind == TimelineMedia.Audio
                val top = if (index == 0) 14.dp else 0.dp
                val bottom = if (index == rows.lastIndex) 14.dp else 0.dp
                Column(Modifier.animateItem().fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
                    .background(Raised).padding(horizontal = 12.dp)) {
                    if (index > 0) HorizontalDivider(color = Outline.copy(alpha = .65f))
                    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).selectable(isSelected, enabled, Role.RadioButton) { onSelect(row.id) }
                            .semantics { contentDescription = selectLabel }, contentAlignment = Alignment.Center) {
                            if (isSelected) {
                                Box(Modifier.size(21.dp).background(Accent, RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
                                    WorkspaceGlyph(WorkspaceGlyphKind.Check, Color.White, Modifier.size(15.dp))
                                }
                            } else RadioButton(false, onClick = null, enabled = enabled)
                        }
                        Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(enabled, role = Role.Button) { renaming = row.id }
                            .clearAndSetSemantics { contentDescription = renameLabel }.padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text(name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyLarge)
                            Icon(Icons.Default.Edit, null, Modifier.size(15.dp), tint = TextSecondary)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (audio) {
                            LayerAction(if (settings.audioEnabled) WorkspaceGlyphKind.Volume else WorkspaceGlyphKind.VolumeOff,
                                if (settings.audioEnabled) R.string.timeline_mute_track else R.string.timeline_unmute_track,
                                name, enabled && !settings.locked) {
                                model.setTrack(row.id) { it.copy(hidden = false, muted = it.audioEnabled) }
                            }
                        } else {
                            LayerAction(if (settings.hidden) WorkspaceGlyphKind.EyeOff else WorkspaceGlyphKind.Eye,
                                if (settings.hidden) R.string.timeline_show_track else R.string.timeline_hide_track,
                                name, enabled && !settings.locked) {
                                model.setTrack(row.id) { it.copy(hidden = !it.hidden) }
                            }
                        }
                        LayerAction(if (settings.locked) WorkspaceGlyphKind.Lock else WorkspaceGlyphKind.Unlock,
                            if (settings.locked) R.string.timeline_unlock_track else R.string.timeline_lock_track,
                            name, enabled) { model.setTrack(row.id) { it.copy(locked = !it.locked) } }
                        Spacer(Modifier.weight(1f))
                        LayerAction(WorkspaceGlyphKind.Raise, R.string.adjustment_up, name,
                            enabled && rows.canMoveLayer(index, -1)) { move(index, -1) }
                        LayerAction(WorkspaceGlyphKind.Lower, R.string.adjustment_down, name,
                            enabled && rows.canMoveLayer(index, 1)) { move(index, 1) }
                    }
                }
            }
            item {
                Text(stringResource(R.string.timeline_layers_hint),
                    Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val config = LocalConfiguration.current
    when {
        config.screenHeightDp < 600 && config.screenWidthDp > config.screenHeightDp -> {
            // Keep the video visible as layers change on short landscape screens.
            Popup(alignment = Alignment.BottomEnd, onDismissRequest = dismiss,
                properties = PopupProperties(focusable = true)) {
                Surface(Modifier.width(barWidth.coerceIn(264.dp, 440.dp)).fillMaxHeight().padding(4.dp),
                    color = Panel, contentColor = TextPrimary, shape = RoundedCornerShape(20.dp),
                    shadowElevation = 12.dp, border = androidx.compose.foundation.BorderStroke(1.dp, Outline)) {
                    Column { content() }
                }
            }
        }
        config.screenWidthDp >= 600 && config.screenHeightDp >= 600 -> {
            Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.width(510.dp).heightIn(max = (config.screenHeightDp * .82f).dp),
                    color = Panel, contentColor = TextPrimary, shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(top = 8.dp)) { content() }
                }
            }
        }
        else -> {
            val sheet = rememberBottomSheetState(SheetValue.Hidden,
                setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded))
            ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet, sheetMaxWidth = 560.dp,
                containerColor = Panel, contentColor = TextPrimary,
                dragHandle = { BottomSheetDefaults.DragHandle(color = TextSecondary) }) {
                content()
            }
        }
    }
    rows.firstOrNull { it.id == renaming }?.let { row ->
        RenameLayerDialog(row, row.defaultTitle(rows), { renaming = null }) { model.renameTrack(row.id, it) }
    }
}

@Composable
private fun LayerAction(icon: WorkspaceGlyphKind, label: Int, name: String, enabled: Boolean, action: () -> Unit) {
    val description = stringResource(label) + ", " + name
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        WorkspaceGlyph(icon, if (enabled) TextSecondary else TextSecondary.copy(alpha = .3f), Modifier.size(22.dp))
    }
}
