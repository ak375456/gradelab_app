package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextSecondary

private enum class TrackMenu { Color, Height, Waveform }

private enum class TimelineMenuPage(val label: Int) {
    Actions(R.string.timeline_actions), Add(R.string.timeline_menu_add), Clip(R.string.clip_options),
    Markers(R.string.timeline_markers), Quality(R.string.preview_quality),
}

@UnstableApi
@Composable
internal fun TimelineActionsMenu(
    model: EditorModel,
    media: TimelineMediaActions,
    snap: Boolean,
    enabled: Boolean,
    addText: (String?) -> Unit,
    addShape: (String?) -> Unit,
    addTransition: () -> Unit,
    clipAction: (LayerSelection, ClipAction) -> Unit,
    selectingClips: Boolean = false,
    toggleClipSelection: (() -> Unit)? = null,
    expandedActions: Boolean = false,
) {
    val state = model.state
    val timeline = state.timeline
    val selection = state.selectedClip?.let { timeline?.findClip(it) }
    val asset = selection?.item?.clip?.assetId?.let(state.assets::get)
    val trackRows = remember(timeline) { timeline?.trackRows().orEmpty() }
    val clipCount = trackRows.sumOf { it.items.size }
    val canEdit = enabled && state.ready && state.export == null && state.maskTracking == null && timeline != null
    val actionsLabel = stringResource(R.string.timeline_actions)
    val qualityLabel = stringResource(model.previewQuality.label)
    var expanded by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(TimelineMenuPage.Actions) }
    var editingMarker by remember { mutableStateOf<String?>(null) }
    val dismiss = { expanded = false }
    if (expandedActions && timeline != null) {
        val editable = canEdit && !selectingClips
        val id = selection?.item?.clip?.id
        val selected = editable && id != null && timeline.canEditClip(id)
        var addMenu by remember { mutableStateOf(false) }
        Row(Modifier.background(Raised, RoundedCornerShape(10.dp))) {
            Box {
                EditorIconButton(WorkspaceGlyphKind.Plus, stringResource(R.string.timeline_menu_add), editable) { addMenu = true }
                GradeLabMenu(addMenu && editable, { addMenu = false }) {
                    TimelineAddItems({ addMenu = false }, media, timeline.mainTrack.locked,
                        addText, addShape, { model.addSceneCamera(it) })
                }
            }
            EditorIconButton(WorkspaceGlyphKind.Split, stringResource(R.string.timeline_split_at_playhead),
                editable && model.canSplitAtPlayhead(), model::splitAtPlayhead)
            EditorIconButton(ClipAction.Replace.icon, stringResource(R.string.timeline_replace),
                selected && (selection?.track?.kind?.isPicture == true || selection?.track?.kind == TimelineMedia.Audio)) {
                id?.let(model::openClipReplacement)
            }
            EditorIconButton(WorkspaceGlyphKind.Transition, stringResource(R.string.timeline_add_transition),
                editable && trackRows.canAddTransition(), addTransition)
            EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.timeline_delete_clip),
                selected && clipCount > 1) { id?.let(model::removeClip) }
        }
        val label = if (model.previewQuality == PreviewQuality.Original) stringResource(R.string.preview_quality_full) else qualityLabel
        val qualityDescription = stringResource(R.string.preview_quality)
        Box(Modifier.widthIn(min = 64.dp, max = 88.dp).heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button) {
                page = TimelineMenuPage.Quality
                expanded = true
            }
            .semantics {
                contentDescription = qualityDescription
                stateDescription = qualityLabel
            }, contentAlignment = Alignment.Center) {
            Text(label, Modifier.padding(start = 6.dp).background(Raised, CircleShape)
                .padding(horizontal = 9.dp, vertical = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium, color = TextSecondary)
        }
    }
    Box {
        IconButton(
            onClick = {
                page = TimelineMenuPage.Actions
                expanded = true
            },
            enabled = enabled,
            modifier = Modifier.size(48.dp).semantics {
                contentDescription = actionsLabel
                stateDescription = qualityLabel
            },
        ) {
            val tint = if (expanded && enabled) Accent else LocalContentColor.current
            Canvas(Modifier.size(19.dp)) {
                drawCircle(tint, radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                for (offset in listOf(-.23f, 0f, .23f)) {
                    drawCircle(tint, 1.dp.toPx(), Offset(center.x + size.width * offset, center.y))
                }
            }
        }
        val scroll = key(page) { rememberScrollState() }
        GradeLabMenu(expanded && enabled, dismiss, scrollState = scroll) {
            if (page != TimelineMenuPage.Actions) {
                MenuAction(page.label, WorkspaceGlyphKind.Back) { page = TimelineMenuPage.Actions }
                GradeLabMenuDivider()
            }
            when (page) {
                TimelineMenuPage.Actions -> {
                    if (toggleClipSelection != null) {
                        MenuAction(if (selectingClips) R.string.timeline_finish_selecting else R.string.timeline_select_clips,
                            WorkspaceGlyphKind.Check, enabled = canEdit || selectingClips) {
                            dismiss()
                            toggleClipSelection()
                        }
                        GradeLabMenuDivider()
                    }
                    MenuAction(R.string.timeline_menu_add, WorkspaceGlyphKind.Plus, canEdit && !selectingClips, opensSubmenu = true) {
                        page = TimelineMenuPage.Add
                    }
                    MenuAction(R.string.timeline_split_at_playhead, WorkspaceGlyphKind.Split,
                        canEdit && !selectingClips && model.canSplitAtPlayhead()) {
                        dismiss()
                        model.splitAtPlayhead()
                    }
                    MenuAction(R.string.timeline_add_transition, WorkspaceGlyphKind.Transition,
                        canEdit && !selectingClips && trackRows.canAddTransition()) {
                        dismiss()
                        addTransition()
                    }
                    GradeLabMenuDivider()
                    MenuAction(R.string.timeline_paste, WorkspaceGlyphKind.Paste, canEdit && !selectingClips && state.clipboardReady) {
                        dismiss()
                        model.pasteClipAtPlayhead(snap)
                    }
                    MenuAction(R.string.timeline_add_marker_at_playhead, WorkspaceGlyphKind.Marker, canEdit) {
                        dismiss()
                        model.addMarkerAtPlayhead()
                    }
                    MenuAction(R.string.timeline_show_markers, WorkspaceGlyphKind.Timeline, timeline != null,
                        opensSubmenu = true) { page = TimelineMenuPage.Markers }
                    if (!selectingClips && selection != null && asset != null) {
                        MenuAction(R.string.clip_options, WorkspaceGlyphKind.More, canEdit, opensSubmenu = true) {
                            page = TimelineMenuPage.Clip
                        }
                        MenuAction(R.string.timeline_delete_clip, WorkspaceGlyphKind.Delete,
                            canEdit && clipCount > 1 && timeline?.canEditClip(selection.item.clip.id) == true,
                            destructive = true) {
                            dismiss()
                            model.removeClip(selection.item.clip.id)
                        }
                    }
                    GradeLabMenuDivider()
                    MenuAction(R.string.preview_quality, WorkspaceGlyphKind.Fit, opensSubmenu = true, value = qualityLabel) {
                        page = TimelineMenuPage.Quality
                    }
                }
                TimelineMenuPage.Add -> if (timeline != null) {
                    TimelineAddItems(dismiss, media, timeline.mainTrack.locked, addText, addShape, { model.addSceneCamera(it) })
                }
                TimelineMenuPage.Clip -> if (selection != null && asset != null) {
                    TimelineClipActionItems(selection, asset, state.playheadMs, clipCount) { action ->
                        dismiss()
                        clipAction(selection, action)
                    }
                }
                TimelineMenuPage.Markers -> {
                    val markers = timeline?.markers.orEmpty()
                    MarkerMenuItems(markers) {
                        dismiss()
                        editingMarker = it.id
                    }
                }
                TimelineMenuPage.Quality -> for (quality in PreviewQuality.entries) {
                    GradeLabMenuItem(
                        text = { Text(stringResource(quality.label)) },
                        checked = quality == model.previewQuality,
                        onClick = {
                            dismiss()
                            model.choosePreviewQuality(quality)
                        },
                    )
                }
            }
        }
    }
    timeline?.markers?.firstOrNull { it.id == editingMarker }?.let { marker ->
        MarkerDialog(marker, { editingMarker = null }, go = {
            editingMarker = null
            model.goToMarker(marker.timeMs)
        }, remove = {
            editingMarker = null
            model.removeMarker(marker.id)
        }) { model.setMarkerColor(marker.id, it) }
    }
}

@UnstableApi
@Composable
internal fun TrackHeader(
    model: EditorModel,
    row: TimelineTrackLayer,
    rows: List<TimelineTrackLayer>,
    focused: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    focus: () -> Unit,
) {
    val settings = row.settings
    val tint = Color(settings.color.argb)
    val shape = RoundedCornerShape(9.dp)
    val defaultTitle = row.defaultTitle(rows)
    val title = settings.name ?: defaultTitle
    val count = row.items.size
    val clipCount = pluralStringResource(R.plurals.timeline_clips, count, count)
    val summary = stringResource(R.string.timeline_track_summary, clipCount, durationLabel(row.endMs))
    val canCarryAudio = row.kind == TimelineMedia.Audio || row.kind == TimelineMedia.Footage || row.kind == TimelineMedia.Overlay
    var menu by remember { mutableStateOf(false) }
    var submenu by remember { mutableStateOf<TrackMenu?>(null) }
    var rename by remember { mutableStateOf(false) }
    Column(
        modifier.fillMaxHeight().padding(start = 4.dp, end = 5.dp)
            .background(Raised, shape).border(1.dp, if (focused) tint.copy(alpha = .75f) else Outline, shape)
            .clickable(onClick = focus).padding(start = 4.dp, end = 4.dp, top = 3.dp),
    ) {
        val phone = LocalPhoneLandscape.current
        if (!phone) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                val measurer = rememberTextMeasurer()
                val titleStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                val detailStyle = MaterialTheme.typography.labelSmall
                val shortTitle = when {
                    settings.name != null -> title
                    row.id == MainTrackId -> stringResource(R.string.video)
                    row.kind == TimelineMedia.Camera -> title.replace(
                        stringResource(R.string.scene_camera), stringResource(R.string.home_camera))
                    row.kind == TimelineMedia.Shape -> stringResource(R.string.shape_track)
                    else -> title
                }
                val availableWidth = constraints.maxWidth
                val visibleTitle = if (measurer.measure(title, titleStyle).size.width <= availableWidth) title else shortTitle
                Column(Modifier.clearAndSetSemantics { contentDescription = "$title, $summary" }) {
                    Text(visibleTitle, style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!row.compactGraphic) {
                        val clock = timelineClock(row.endMs, tenths = row.endMs % 1000L != 0L)
                        val compact = stringResource(R.string.timeline_track_summary, clipCount, clock)
                        val visibleSummary = listOf(summary, compact, "$count · $clock", clock).firstOrNull {
                            measurer.measure(it, detailStyle).size.width <= availableWidth
                        } ?: count.toString()
                        Text(visibleSummary, style = detailStyle, color = TextSecondary, maxLines = 1)
                    }
                }
            }
        }
        Row(if (phone) Modifier.fillMaxWidth().fillMaxHeight().semantics { contentDescription = "$title, $summary" }
            else Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TrackButton(WorkspaceGlyphKind.Lock.takeIf { settings.locked } ?: WorkspaceGlyphKind.Unlock,
                stringResource(if (settings.locked) R.string.timeline_unlock_track else R.string.timeline_lock_track),
                settings.locked, enabled, Modifier.weight(1f)) {
                focus()
                model.setTrack(row.id) { it.copy(locked = !it.locked) }
            }
            TrackButton(if (settings.hidden) WorkspaceGlyphKind.EyeOff else WorkspaceGlyphKind.Eye,
                stringResource(if (settings.hidden) R.string.timeline_show_track else R.string.timeline_hide_track),
                settings.hidden, enabled && !settings.locked, Modifier.weight(1f)) {
                focus()
                model.setTrack(row.id) { it.copy(hidden = !it.hidden) }
            }
            if (!row.compactGraphic) {
                TrackButton(if (settings.muted) WorkspaceGlyphKind.VolumeOff else WorkspaceGlyphKind.Volume,
                    stringResource(if (settings.muted) R.string.timeline_unmute_track else R.string.timeline_mute_track),
                    settings.muted, enabled && !settings.locked && canCarryAudio, Modifier.weight(1f)) {
                    focus()
                    model.setTrack(row.id) { it.copy(muted = !it.muted) }
                }
            }
            Box(Modifier.weight(1f)) {
                TrackButton(WorkspaceGlyphKind.More, stringResource(R.string.timeline_track_options), false,
                    enabled, Modifier.fillMaxWidth()) {
                    focus()
                    submenu = null
                    menu = true
                }
                val scroll = key(submenu) { rememberScrollState() }
                GradeLabMenu(expanded = menu && enabled, onDismissRequest = { menu = false }, scrollState = scroll) {
                    submenu?.let {
                        MenuAction(it.title, WorkspaceGlyphKind.Back) { submenu = null }
                        GradeLabMenuDivider()
                    }
                    when (submenu) {
                        null -> {
                            MenuAction(R.string.timeline_rename_track, WorkspaceGlyphKind.Title) {
                                menu = false
                                rename = true
                            }
                            for (action in TrackMenu.entries) {
                                if (action != TrackMenu.Waveform || canCarryAudio) {
                                    MenuAction(action.title, action.icon, opensSubmenu = true) { submenu = action }
                                }
                            }
                        }
                        TrackMenu.Color -> TimelineChoiceItems(LayerColor.entries, settings.color, { it.title },
                            swatch = { Color(it.argb) }) { color ->
                            menu = false
                            model.setTrack(row.id) { it.copy(color = color) }
                        }
                        TrackMenu.Height -> TimelineChoiceItems(TrackHeight.entries, settings.height, { it.title }) { height ->
                            menu = false
                            model.setTrack(row.id) { it.copy(height = height) }
                        }
                        TrackMenu.Waveform -> TimelineChoiceItems(WaveformSize.entries, settings.waveform, { it.title }) { waveform ->
                            menu = false
                            model.setTrack(row.id) { it.copy(waveform = waveform) }
                        }
                    }
                }
            }
        }
    }
    if (rename) RenameLayerDialog(row, defaultTitle, { rename = false }) { model.renameTrack(row.id, it) }
}

@Composable
private fun TrackButton(
    glyph: WorkspaceGlyphKind, label: String, active: Boolean, enabled: Boolean, modifier: Modifier = Modifier, action: () -> Unit,
) {
    val tint = if (active) Accent else TextSecondary.copy(alpha = if (enabled) 1f else .38f)
    Box(
        modifier.heightIn(min = 24.dp).clickable(enabled = enabled, role = Role.Button, onClick = action)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { WorkspaceGlyph(glyph, tint, Modifier.size(15.dp)) }
}

private val TrackMenu.title: Int get() = when (this) {
    TrackMenu.Color -> R.string.timeline_layer_color
    TrackMenu.Height -> R.string.timeline_track_height
    TrackMenu.Waveform -> R.string.timeline_waveform_size
}
private val TrackMenu.icon: WorkspaceGlyphKind get() = when (this) {
    TrackMenu.Color -> WorkspaceGlyphKind.Color
    TrackMenu.Height -> WorkspaceGlyphKind.Transform
    TrackMenu.Waveform -> WorkspaceGlyphKind.Audio
}
private val TrackHeight.title: Int get() = when (this) {
    TrackHeight.Compact -> R.string.timeline_compact
    TrackHeight.Standard -> R.string.timeline_medium
    TrackHeight.Tall -> R.string.timeline_tall
}
private val WaveformSize.title: Int get() = when (this) {
    WaveformSize.Off -> R.string.timeline_off
    WaveformSize.Small -> R.string.timeline_compact
    WaveformSize.Medium -> R.string.timeline_medium
    WaveformSize.Large -> R.string.timeline_tall
}
private val LayerColor.title: Int get() = when (this) {
    LayerColor.Teal -> R.string.timeline_teal
    LayerColor.Blue -> R.string.timeline_blue
    LayerColor.Purple -> R.string.timeline_purple
    LayerColor.Pink -> R.string.timeline_pink
    LayerColor.Amber -> R.string.timeline_amber
    LayerColor.Green -> R.string.timeline_green
}

@Composable
internal fun LayerColorDialog(selected: LayerColor, dismiss: () -> Unit, choose: (LayerColor) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.timeline_layer_color)) },
        text = { Column { TimelineChoiceItems(LayerColor.entries, selected, { it.title }, { Color(it.argb) }, choose) } },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun <T> TimelineChoiceItems(
    choices: List<T>, selected: T, label: (T) -> Int, swatch: ((T) -> Color)? = null, choose: (T) -> Unit,
) {
    for (item in choices) {
        GradeLabMenuItem(
            text = { Text(stringResource(label(item))) },
            leadingIcon = swatch?.let {
                { Box(Modifier.size(15.dp).background(it(item), CircleShape)) }
            },
            checked = selected == item,
            onClick = { choose(item) },
        )
    }
}

internal fun List<TimelineTrackLayer>.canAddTransition() = any { row ->
    (row.kind == TimelineMedia.Footage || row.kind == TimelineMedia.Overlay) &&
        !row.settings.hidden && !row.settings.locked && row.items.any { !it.clip.locked }
}

internal enum class ClipAction(val label: Int, val icon: WorkspaceGlyphKind) {
    EditText(R.string.text_edit, WorkspaceGlyphKind.Title),
    Lock(R.string.timeline_lock_clip, WorkspaceGlyphKind.Lock),
    Color(R.string.timeline_layer_color, WorkspaceGlyphKind.Color),
    EditShape(R.string.shape_track, WorkspaceGlyphKind.Shape),
    EditCamera(R.string.scene_camera, WorkspaceGlyphKind.Canvas),
    LayerMask(R.string.layer_mask_title, WorkspaceGlyphKind.Mask),
    TrackMatte(R.string.matte_title, WorkspaceGlyphKind.Matte),
    Replace(R.string.timeline_replace, WorkspaceGlyphKind.Transform),
    Export(R.string.timeline_export_clip, WorkspaceGlyphKind.Share),
    Copy(R.string.timeline_copy, WorkspaceGlyphKind.Copy),
    Cut(R.string.timeline_cut, WorkspaceGlyphKind.Split),
    Duplicate(R.string.timeline_duplicate, WorkspaceGlyphKind.Plus),
    TrimStart(R.string.timeline_trim_start, WorkspaceGlyphKind.PreviousFrame),
    TrimEnd(R.string.timeline_trim_end, WorkspaceGlyphKind.NextFrame),
    Separate(R.string.timeline_separate_audio, WorkspaceGlyphKind.Audio),
}

@Composable
internal fun TimelineClipActionItems(
    selection: LayerSelection, asset: VideoAsset, playhead: Long, count: Int, choose: (ClipAction) -> Unit,
) {
    val clip = selection.item.clip
    val locked = selection.track.settings.locked || clip.locked
    val within = playhead - selection.item.timeMs >= asset.frameMs && selection.item.endMs - playhead >= asset.frameMs
    for (action in ClipAction.entries) {
        if (action == ClipAction.Replace && (asset.type.isGraphic || asset.type == TimelineMedia.Camera)) continue
        if (action == ClipAction.Export && asset.type == TimelineMedia.Camera) continue
        if (action == ClipAction.EditCamera && asset.type != TimelineMedia.Camera) continue
        if (action == ClipAction.EditText && asset.type != TimelineMedia.Text) continue
        if (action == ClipAction.EditShape && asset.type != TimelineMedia.Shape) continue
        if (action == ClipAction.LayerMask && (!selection.isVisual() || asset.type.isGraphic)) continue
        if (action == ClipAction.TrackMatte && !selection.isVisual()) continue
        if (action == ClipAction.Separate && (!clip.hasSourceAudio(asset) || clip.audioOnly)) continue
        val enabled = when (action) {
            ClipAction.Lock -> !selection.track.settings.locked
            ClipAction.Copy, ClipAction.Export -> true
            ClipAction.Cut -> !locked && count > 1
            ClipAction.TrimStart, ClipAction.TrimEnd -> !locked && within
            else -> !locked
        }
        val title = if (action == ClipAction.Lock && clip.locked) R.string.timeline_unlock_clip else action.label
        MenuAction(title, action.icon, enabled) { choose(action) }
    }
}

@Composable
internal fun MarkerDialog(
    marker: TimelineMarker, dismiss: () -> Unit, go: () -> Unit, remove: () -> Unit, setColor: (MarkerColor) -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.timeline_edit_marker)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceGlyph(WorkspaceGlyphKind.Marker, Color(marker.color.argb), Modifier.size(18.dp))
                    Text(marker.name.ifBlank { timelineClock(marker.timeMs, tenths = true) }, color = TextSecondary)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (color in MarkerColor.entries) {
                        val label = stringResource(when (color) {
                            MarkerColor.Yellow -> R.string.timeline_yellow
                            MarkerColor.Red -> R.string.timeline_red
                            MarkerColor.Green -> R.string.timeline_green
                            MarkerColor.Blue -> R.string.timeline_blue
                            MarkerColor.Purple -> R.string.timeline_purple
                        })
                        Box(Modifier.weight(1f).heightIn(min = 48.dp).selectable(color == marker.color, role = Role.RadioButton) {
                            setColor(color)
                        }.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(26.dp).background(Color(color.argb), CircleShape), contentAlignment = Alignment.Center) {
                                if (color == marker.color) WorkspaceGlyph(WorkspaceGlyphKind.Check, Color.Black, Modifier.size(15.dp))
                            }
                        }
                    }
                }
                TextButton(onClick = go) { Text(stringResource(R.string.timeline_go_to_marker)) }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.done)) } },
        dismissButton = { RemovalTextButton(onClick = remove) { Text(stringResource(R.string.timeline_remove_marker)) } },
    )
}

@Composable
internal fun MarkerMenuItems(markers: List<TimelineMarker>, select: (TimelineMarker) -> Unit) {
    if (markers.isEmpty()) {
        Text(stringResource(R.string.timeline_no_markers), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
    }
    for (marker in markers) key(marker.id) {
        val time = timelineClock(marker.timeMs, tenths = true)
        val label = marker.name.ifBlank { time }
        GradeLabMenuItem(
            text = {
                Column {
                    Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (marker.name.isNotBlank()) Text(time, color = TextSecondary,
                        style = MaterialTheme.typography.labelSmall)
                }
            },
            leadingIcon = { WorkspaceGlyph(WorkspaceGlyphKind.Marker, Color(marker.color.argb), Modifier.size(18.dp)) },
            onClick = { select(marker) },
        )
    }
}
