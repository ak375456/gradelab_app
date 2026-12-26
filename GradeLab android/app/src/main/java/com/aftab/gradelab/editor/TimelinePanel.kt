package com.aftab.gradelab.editor

import android.graphics.Bitmap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

private val TrackAccent = Color(0xFF47D1C9)
private val TimelineFileTint = Color(0xFFF9C74F)
private val TimelinePasteTint = Color(0xFF88C5FF)
private val TrackBackground = Color(0xFF101114)
internal const val DefaultTimelineZoom = 2.0
private val TimelineZoomRange = 0.0..4.0
private val RulerHeight = 36.dp

@UnstableApi
@Composable
internal fun TimelinePanel(
    model: EditorModel, media: TimelineMediaActions, zoom: Double, onZoom: (Double) -> Unit, snap: Boolean, onSnap: (Boolean) -> Unit,
    compactAudio: Boolean = false,
    liveInspector: Boolean = true,
    showTransitionZoom: Boolean = false,
    labels: TimelinePreferences,
    clipSelection: Set<String>?,
    onSelectClip: (String) -> Unit,
    focusedTrack: String, onFocus: (String) -> Unit,
    dockHeight: Dp?,
    onAddText: (String?) -> Unit = {},
    onAddShape: (String?) -> Unit = {},
    onClipAction: (LayerSelection, ClipAction) -> Unit,
    selectedTransition: String? = null,
    onTransition: (TransitionCut) -> Unit = {},
    clearTransitionSelection: () -> Unit = {},
) {
    val state = model.state
    val timeline = state.timeline ?: return
    val rows = remember(timeline) { timeline.trackRows().filter { it.items.isNotEmpty() } }
    val enabled = state.ready && !state.importing && state.export == null && state.maskTracking == null
    var observedImport by remember { mutableStateOf(false) }
    LaunchedEffect(state.importing) {
        if (state.importing) observedImport = true
        else if (observedImport) {
            observedImport = false
            val current = model.state
            current.selectedClip?.let { current.timeline?.findClip(it)?.track?.id }?.let(onFocus)
        }
    }
    val scope = rows.firstOrNull { it.id == focusedTrack }
        ?: rows.firstOrNull { it.id == MainTrackId } ?: rows.firstOrNull() ?: return
    var showAddTrack by remember { mutableStateOf(false) }
    var editingMarker by rememberSaveable { mutableStateOf<String?>(null) }
    val canSplit = enabled && clipSelection == null && model.canSplitAtPlayhead()
    Column(Modifier.background(TrackBackground)) {
        TimelineTrack(
            model, timeline, rows, scope.id, zoom, onZoom, enabled, snap, compactAudio,
            clipSelection = clipSelection, labels = labels, onTrack = onFocus, dockHeight = dockHeight, liveInspector = liveInspector,
            onClip = { row, clip ->
                onFocus(row)
                clearTransitionSelection()
                if (clipSelection != null) onSelectClip(clip) else model.selectClip(clip)
            },
            onClipAction = onClipAction,
            onMarker = { editingMarker = it.id },
            selectedTransition = selectedTransition,
            onTransition = { cut -> onFocus(cut.trackId); onTransition(cut) },
        )
        HorizontalDivider(color = Outline.copy(alpha = .6f))
        if (!compactAudio) {
            val docked = dockHeight != null
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = docked && maxWidth >= 520.dp
                Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    val actionWidth = if (wide) Modifier.width(74.dp) else Modifier.weight(1f)
                    Box(actionWidth) {
                        TimelineAction(stringResource(R.string.timeline_add_track), WorkspaceGlyphKind.Plus, enabled && clipSelection == null,
                            Modifier.fillMaxWidth(), docked = docked) { showAddTrack = true }
                        TimelineAddMenu(showAddTrack, { showAddTrack = false }, media, timeline.mainTrack.locked,
                            onText = onAddText, onShape = onAddShape, onCamera = { model.addSceneCamera(it) },
                            focused = scope.takeIf { docked && it.id != MainTrackId && !it.settings.locked })
                    }
                    TimelineAction(stringResource(R.string.split_clip), WorkspaceGlyphKind.Split, canSplit,
                        if (docked) actionWidth else Modifier.weight(.8f), docked = docked, action = model::splitAtPlayhead)
                    TimelineAction(stringResource(R.string.timeline_snap), WorkspaceGlyphKind.Snap, true,
                        if (docked) actionWidth else Modifier.weight(.8f), active = snap, iconOnly = !docked, docked = docked) { onSnap(!snap) }
                    if (docked) {
                        if (wide) Spacer(Modifier.weight(1f))
                        val slider = if (wide) Modifier.width(252.dp) else Modifier.weight(2.6f)
                        Row(slider.background(Raised, RoundedCornerShape(11.dp)),
                            verticalAlignment = Alignment.CenterVertically) {
                            TimelineZoomButtons(zoom, onZoom) {
                                val label = stringResource(R.string.framing_zoom)
                                EditorSlider(zoom.toFloat(), { onZoom(it.toDouble()) },
                                    TimelineZoomRange.start.toFloat()..TimelineZoomRange.endInclusive.toFloat(),
                                    Modifier.weight(1f).semantics { contentDescription = label })
                            }
                        }
                    } else TimelineZoomButtons(zoom, onZoom)
                }
            }
        }
        if (showTransitionZoom) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), horizontalArrangement = Arrangement.End) {
                TimelineZoomButtons(zoom, onZoom)
            }
        }
    }
    timeline.markers.firstOrNull { it.id == editingMarker }?.let { marker ->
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
internal fun TimelineClipTools(
    model: EditorModel, media: TimelineMediaActions, snap: Boolean, focusedTrack: String,
    clipSelection: Set<String>?, onSelectionMode: (() -> Unit)?,
    onAddText: (String?) -> Unit, onAddShape: (String?) -> Unit,
    onClipAction: (LayerSelection, ClipAction) -> Unit, tablet: Boolean,
) {
    val state = model.state
    val timeline = state.timeline ?: return
    val rows = remember(timeline) { timeline.trackRows().filter { it.items.isNotEmpty() } }
    val selected = state.selectedClip?.let(timeline::findClip)
    val enabled = state.ready && !state.importing && state.export == null && state.maskTracking == null
    val scope = rows.firstOrNull { it.id == focusedTrack }
        ?: rows.firstOrNull { it.id == MainTrackId } ?: rows.firstOrNull() ?: return
    val pasteTrack = timeline.trackRows().firstOrNull { it.id == focusedTrack }
    var menu by remember { mutableStateOf(false) }
    var trimClip by remember { mutableStateOf<String?>(null) }
    val phone = LocalPhoneLandscape.current
    var mediaMenu by remember { mutableStateOf(false) }
    val selectedId = selected?.item?.clip?.id
    val editable = selectedId != null && enabled && timeline.canEditClip(selectedId)
    val canRemove = editable && rows.sumOf { it.items.size } > 1
    val groupHint = remember(timeline, clipSelection) {
        val ids = clipSelection.orEmpty()
        val footage = timeline.clips.mapIndexedNotNull { index, clip -> index.takeIf { clip.id in ids } }
        when {
            ids.isEmpty() -> R.string.timeline_select_hint
            ids.any { !timeline.canEditClip(it) } -> R.string.timeline_group_locked_hint
            !timeline.hasMainGaps && footage.zipWithNext().any { (left, right) -> right - left != 1 } ->
                R.string.timeline_group_consecutive_hint
            else -> R.string.timeline_group_move_hint
        }
    }
    Column(Modifier.fillMaxWidth()) {
        if (clipSelection != null) {
            val count = clipSelection.size
            HorizontalDivider(color = Outline.copy(alpha = .6f))
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(pluralStringResource(R.plurals.timeline_selected_clips, count, count),
                        color = Accent, style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(groupHint),
                        color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { onSelectionMode?.invoke() }) { Text(stringResource(R.string.done)) }
            }
        } else {
            val asset = selected?.item?.clip?.assetId?.let(state.assets::get)
            val commands: @Composable () -> Unit = {
                if (selected != null && asset != null && enabled) {
                    if (onSelectionMode != null) {
                        MenuAction(R.string.timeline_select_clips, WorkspaceGlyphKind.Check) {
                            menu = false
                            onSelectionMode()
                        }
                    }
                    MenuAction(R.string.trim_clip, WorkspaceGlyphKind.Trim, editable) {
                        menu = false
                        trimClip = selectedId
                    }
                    GradeLabMenuDivider()
                    TimelineClipActionItems(selected, asset, state.playheadMs, rows.sumOf { it.items.size }) { action ->
                        menu = false
                        onClipAction(selected, action)
                    }
                }
            }
            if (tablet && selected != null && asset != null) {
                val clip = selected.item.clip
                val title = if (clip.sceneCamera != null) stringResource(R.string.scene_camera)
                    else clip.shapeLayer?.let { stringResource(it.kind.label) }
                    ?: clip.textLayer?.text?.lineSequence()?.firstOrNull().orEmpty().ifBlank { asset.name }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(title, Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(durationLabel(clip.durationMs), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
                }
            }
            if (!phone) HorizontalDivider(color = Outline.copy(alpha = .6f))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = if (phone) 12.dp else 5.dp, vertical = if (phone) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!phone) Box(Modifier.weight(1f)) {
                    TimelineAction(stringResource(R.string.timeline_add_media), WorkspaceGlyphKind.Folder,
                        enabled, Modifier.fillMaxWidth(), iconOnly = true, tint = TimelineFileTint) { mediaMenu = true }
                    TimelineAddMenu(mediaMenu, { mediaMenu = false }, media, timeline.mainTrack.locked, onText = onAddText, onShape = onAddShape, onCamera = { model.addSceneCamera(it) },
                        focused = scope.takeIf { it.id != MainTrackId && !it.settings.locked })
                }
                TimelineAction(
                    stringResource(R.string.timeline_paste), WorkspaceGlyphKind.Paste,
                    enabled && state.clipboardReady && pasteTrack?.settings?.locked != true, Modifier.weight(.8f), iconOnly = true,
                    tint = TimelinePasteTint,
                ) {
                    val target = snapTimeline(state.playheadMs, 0, timeline.snapPoints(), if (snap) 180 else 0).timeMs
                    model.pasteClip(focusedTrack, target)
                }
                if (!tablet) TimelineAction(stringResource(R.string.remove_clip), WorkspaceGlyphKind.Delete, canRemove,
                    Modifier.weight(.8f), iconOnly = true, tint = Destructive) { selectedId?.let(model::removeClip) }
                Box(Modifier.weight(.75f), contentAlignment = Alignment.Center) {
                    val current = timeline.markers.firstOrNull { it.timeMs == state.playheadMs }
                    var list by remember { mutableStateOf(false) }
                    var editing by rememberSaveable { mutableStateOf<String?>(null) }
                    val label = stringResource(if (current == null) R.string.timeline_add_marker_at_playhead else R.string.timeline_markers)
                    Box(Modifier.fillMaxWidth().height(48.dp).combinedClickable(
                        enabled = enabled, role = Role.Button,
                        onLongClickLabel = stringResource(R.string.timeline_show_markers),
                        onLongClick = { list = true },
                        onClick = { if (current == null) model.addMarkerAtPlayhead() else editing = current.id },
                    ).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                        val tint = current?.let { Color(it.color.argb) } ?: TextPrimary
                        WorkspaceGlyph(if (current == null) WorkspaceGlyphKind.AddMarker else WorkspaceGlyphKind.FilledMarker,
                            if (enabled) tint else TextSecondary, Modifier.size(21.dp))
                    }
                    GradeLabMenu(list, { list = false }) {
                        MarkerMenuItems(timeline.markers) { list = false; editing = it.id }
                    }
                    timeline.markers.find { it.id == editing }?.let { marker ->
                        MarkerDialog(marker, { editing = null }, go = {
                            editing = null
                            model.goToMarker(marker.timeMs)
                        }, remove = {
                            editing = null
                            model.removeMarker(marker.id)
                        }) { model.setMarkerColor(marker.id, it) }
                    }
                }
                if (!tablet) {
                    Box(Modifier.weight(.7f)) {
                        TimelineAction(stringResource(R.string.clip_options), WorkspaceGlyphKind.More, enabled && selectedId != null,
                            Modifier.fillMaxWidth(), iconOnly = true) { menu = true }
                        GradeLabMenu(expanded = menu && enabled && asset != null, onDismissRequest = { menu = false }) { commands() }
                    }
                }
            }
            if (tablet) {
                HorizontalDivider(color = Outline.copy(alpha = .6f))
                commands()
            }
            Text(stringResource(R.string.timeline_gesture_hint), Modifier.padding(start = 14.dp, end = 14.dp, top = 7.dp, bottom = 10.dp),
                style = if (phone) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
    trimClip?.let { id ->
        val hit = timeline.findClip(id)
        val clip = hit?.item?.clip
        val asset = clip?.assetId?.let(state.assets::get)
        if (clip != null && asset != null) {
            val source = clip.sourceBoundaryAt(state.playheadMs - hit.item.timeMs).coerceIn(clip.startMs, clip.endMs)
            TrimDialog(clip, asset, source, { trimClip = null }) { start, end ->
                trimClip = null
                model.trimClip(id, start, end)
            }
        }
    }
}

@Composable
private fun TimelineZoomButtons(zoom: Double, onZoom: (Double) -> Unit, slider: (@Composable () -> Unit)? = null) {
    EditorIconButton(WorkspaceGlyphKind.Minus, stringResource(R.string.timeline_clip_zoom_out),
        zoom > TimelineZoomRange.start) { onZoom((zoom - 1).coerceIn(TimelineZoomRange)) }
    slider?.invoke()
    EditorIconButton(WorkspaceGlyphKind.Plus, stringResource(R.string.timeline_clip_zoom_in),
        zoom < TimelineZoomRange.endInclusive) { onZoom((zoom + 1).coerceIn(TimelineZoomRange)) }
}

@Composable
private fun TimelineAddMenu(
    expanded: Boolean, dismiss: () -> Unit, media: TimelineMediaActions, mainLocked: Boolean,
    onText: (String?) -> Unit, onShape: (String?) -> Unit, onCamera: (String?) -> Unit, focused: TimelineTrackLayer? = null,
) {
    GradeLabMenu(expanded = expanded, onDismissRequest = dismiss) {
        TimelineAddItems(dismiss, media, mainLocked, onText, onShape, onCamera, focused)
    }
}

@Composable
internal fun TimelineAddItems(
    dismiss: () -> Unit, media: TimelineMediaActions, mainLocked: Boolean,
    onText: (String?) -> Unit, onShape: (String?) -> Unit, onCamera: (String?) -> Unit, focused: TimelineTrackLayer? = null,
) {
    if (focused != null) {
        GradeLabMenuItem(text = { Text(stringResource(R.string.timeline_add_to_selected_track)) }, onClick = {
            dismiss()
            when (focused.kind) {
                TimelineMedia.Text -> onText(focused.id)
                TimelineMedia.Shape -> onShape(focused.id)
                TimelineMedia.Camera -> onCamera(focused.id)
                else -> media.choose(focused.kind, focused.id, focused.kind == TimelineMedia.Audio)
            }
        })
        GradeLabMenuDivider()
    }
    GradeLabMenuItem(text = { Text(stringResource(R.string.text_add)) },
        leadingIcon = { WorkspaceGlyph(WorkspaceGlyphKind.Title, TextSecondary, Modifier.size(16.dp)) },
        onClick = { dismiss(); onText(null) })
    GradeLabMenuItem(text = { Text(stringResource(R.string.shape_add)) },
        leadingIcon = { WorkspaceGlyph(WorkspaceGlyphKind.Shape, TextSecondary, Modifier.size(16.dp)) },
        onClick = { dismiss(); onShape(null) })
    GradeLabMenuItem(text = { Text(stringResource(R.string.scene_camera_add)) },
        leadingIcon = { WorkspaceGlyph(WorkspaceGlyphKind.Canvas, TextSecondary, Modifier.size(16.dp)) },
        onClick = { dismiss(); onCamera(null) })
    val entries = listOf(
        Triple(R.string.timeline_video_clip, TimelineMedia.Footage, false),
        Triple(R.string.timeline_video_overlay, TimelineMedia.Overlay, false),
        Triple(R.string.timeline_image_overlay, TimelineMedia.Image, false),
        Triple(R.string.timeline_video_from_files, TimelineMedia.Footage, true),
        Triple(R.string.timeline_overlay_from_files, TimelineMedia.Overlay, true),
        Triple(R.string.timeline_image_from_files, TimelineMedia.Image, true),
    )
    for ((label, kind, files) in entries) {
        val icon = when {
            files -> WorkspaceGlyphKind.Folder
            kind == TimelineMedia.Image -> WorkspaceGlyphKind.Photo
            else -> WorkspaceGlyphKind.Timeline
        }
        GradeLabMenuItem(text = { Text(stringResource(label)) },
            leadingIcon = { WorkspaceGlyph(icon, TextSecondary, Modifier.size(16.dp)) },
            enabled = kind != TimelineMedia.Footage || !mainLocked, onClick = {
                dismiss()
                media.choose(kind, null, files)
            })
    }
    GradeLabMenuDivider()
    GradeLabMenuItem(text = { Text(stringResource(R.string.sound_effects)) },
        leadingIcon = { WorkspaceGlyph(WorkspaceGlyphKind.Audio, TextSecondary, Modifier.size(16.dp)) },
        onClick = { dismiss(); media.sounds() })
    GradeLabMenuItem(text = { Text(stringResource(R.string.audio_from_files)) },
        leadingIcon = { WorkspaceGlyph(WorkspaceGlyphKind.Folder, TextSecondary, Modifier.size(16.dp)) },
        onClick = { dismiss(); media.choose(TimelineMedia.Audio, null, true) })
}

internal val TimelineMedia.trackLabel: Int get() = when (this) {
    TimelineMedia.Footage -> R.string.timeline_main_video
    TimelineMedia.Overlay -> R.string.timeline_overlay
    TimelineMedia.Image -> R.string.timeline_image
    TimelineMedia.Audio -> R.string.clip_audio
    TimelineMedia.Text -> R.string.text_track
    TimelineMedia.Shape -> R.string.shape_track
    TimelineMedia.Camera -> R.string.scene_camera
}

@Composable
private fun TimelineAction(
    label: String,
    glyph: WorkspaceGlyphKind,
    enabled: Boolean,
    modifier: Modifier,
    active: Boolean = false,
    docked: Boolean = false,
    iconOnly: Boolean = false,
    tint: Color? = null,
    action: () -> Unit,
) {
    val phone = LocalPhoneLandscape.current
    val iconTint = when {
        !enabled -> TextSecondary.copy(alpha = .36f)
        active -> TrackAccent
        phone && iconOnly -> TextPrimary
        else -> tint ?: TextSecondary
    }
    Column(
        modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = action)
            .padding(horizontal = 1.dp, vertical = 4.dp)
            .semantics {
                if (iconOnly) contentDescription = label
                if (glyph == WorkspaceGlyphKind.Snap) selected = active
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        WorkspaceGlyph(glyph, iconTint, Modifier.size(if (phone || docked) 19.dp else if (iconOnly) 15.dp else 17.dp))
        if (!iconOnly) Text(label, color = iconTint, style = MaterialTheme.typography.labelSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

private data class ClipDrag(
    val id: String, val timeMs: Long, val endMs: Long, val rowId: String, val snapMs: Long?, val valid: Boolean,
    val sourceIn: Long? = null, val sourceOut: Long? = null, val placementMs: Long = timeMs,
    val group: Set<String> = emptySet(), val groupDeltaMs: Long = 0, val newLayerIndex: Int? = null,
) {
    fun carries(clipId: String): Boolean = clipId == id || clipId in group
}

private const val LayerDragThresholdDp = 12f

private data class DragCursor(
    val row: TimelineTrackLayer, val item: PlacedClip, val asset: VideoAsset,
    val origin: Offset, val delta: Offset, val edge: Int,
) {
    val keepsStartTime get() = edge == 0 && abs(delta.y) >= LayerDragThresholdDp && abs(delta.x) < 8f
}

@UnstableApi
@Composable
private fun TimelineTrack(
    model: EditorModel, timeline: VideoTimeline, rows: List<TimelineTrackLayer>, focused: String,
    zoom: Double, onZoom: (Double) -> Unit,
    enabled: Boolean, snap: Boolean, compactAudio: Boolean, liveInspector: Boolean, clipSelection: Set<String>?, labels: TimelinePreferences,
    onTrack: (String) -> Unit, onClip: (String, String) -> Unit,
    onClipAction: (LayerSelection, ClipAction) -> Unit, onMarker: (TimelineMarker) -> Unit,
    selectedTransition: String?, onTransition: (TransitionCut) -> Unit, dockHeight: Dp?,
) {
    var pinchZoom by remember { mutableStateOf<Double?>(null) }
    val currentZoom by rememberUpdatedState(zoom)
    val commitZoom by rememberUpdatedState(onZoom)
    val scale = .0075 * 2.0.pow(pinchZoom ?: zoom)
    // Lay out a little extra filmstrip on either side. Move the existing layers
    // between anchors instead of measuring every clip on every pointer event.
    val anchorStep = (64 / scale).roundToLong()
    val anchor by remember(model, anchorStep) {
        derivedStateOf { model.scrubPosition?.let { (it + anchorStep / 2) / anchorStep * anchorStep } }
    }
    val playhead = anchor ?: model.state.playheadMs
    val margin = if (anchor != null) 34f else 0f
    val assets = model.state.assets
    val clipCount = remember(rows) { rows.sumOf { it.items.size } }
    val dragScroll = rememberScrollState()
    val density = LocalDensity.current.density
    val haptic = LocalHapticFeedback.current
    val threshold = if (snap) (11 / scale).roundToLong().coerceAtMost(450) else 0L
    val selectedClip = model.state.selectedClip
    val points = remember(timeline, selectedClip) {
        val selection = selectedClip?.let(timeline::findClip)?.item
        timeline.snapPoints() + selection?.let { item ->
            item.clip.visibleKeyframeTimes().map { item.timeMs + item.clip.timelineOffsetAt(it - item.clip.startMs) }
        }.orEmpty()
    }
    val selectedItems = remember(timeline, clipSelection) {
        clipSelection.orEmpty().mapNotNull(timeline::findClip)
    }
    val groupSnapPoints = remember(timeline, clipSelection) {
        if (clipSelection.isNullOrEmpty()) emptyList() else {
            listOf(0L, timeline.durationMs) + timeline.markers.map { it.timeMs } + rows.flatMap { row ->
                row.items.filterNot { it.clip.id in clipSelection }.flatMap { listOf(it.timeMs, it.endMs) }
            }
        }
    }
    var scrubTime by remember { mutableDoubleStateOf(0.0) }
    var snapLine by remember { mutableStateOf<Long?>(null) }
    var clipDrag by remember { mutableStateOf<ClipDrag?>(null) }
    var cursor by remember { mutableStateOf<DragCursor?>(null) }
    var panMs by remember { mutableDoubleStateOf(0.0) }
    val visibleTime = playhead + panMs
    val snapTarget = clipDrag?.snapMs ?: snapLine
    val newLayerTarget = clipDrag?.newLayerIndex?.takeIf { clipDrag?.valid == true }
    LaunchedEffect(newLayerTarget) {
        if (newLayerTarget != null) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }
    LaunchedEffect(snapTarget) {
        if (snapTarget != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val scrub = rememberDraggableState { dx ->
        scrubTime = (scrubTime - dx / density / scale).coerceIn(0.0, timeline.durationMs.toDouble())
        val next = snapScrub(scrubTime.roundToLong(), points, threshold, model.state.videoCanvas?.frameMs ?: 33L)
        snapLine = next.targetMs
        model.scrubTo(next.timeMs.coerceIn(0, timeline.durationMs))
    }
    var draggingTimeline by remember(model) { mutableStateOf(false) }
    DisposableEffect(model) {
        onDispose {
            if (draggingTimeline) model.finishActiveScrub()
        }
    }
    val scrubGesture = Modifier.draggable(scrub, Orientation.Horizontal, enabled = enabled,
        onDragStarted = {
            scrubTime = model.state.playheadMs.toDouble()
            draggingTimeline = true
            model.beginScrub(liveInspector)
        },
        onDragStopped = {
            draggingTimeline = false
            snapLine = null
            model.finishActiveScrub()
        },
    )
    val seek: (Double) -> Unit = { raw ->
        val next = snapTimeline(raw.roundToLong(), 0, points, threshold).timeMs.coerceIn(0, timeline.durationMs)
        model.beginScrub(liveInspector)
        model.scrubTo(next)
        model.finishActiveScrub()
    }
    val label = stringResource(R.string.scrub)
    // Use the same on-screen row bounds for drawing, autoscroll and drag hit testing.
    // The saved track heights still apply when the phone rotates back to portrait.
    val phone = LocalPhoneLandscape.current
    val starts = remember(rows, phone) {
        rows.runningFold(0) { y, row -> y + (if (phone) PhoneTrackDp else row.heightDp) + 4 }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val header = if (phone) minOf(140.dp, maxWidth * .32f) else if (dockHeight != null && maxWidth >= 600.dp) 148.dp else if (maxWidth >= 350.dp) 115.dp else 99.dp
        val earlier = stringResource(R.string.move_clip_earlier)
        val later = stringResource(R.string.move_clip_later)
        val width = (maxWidth - header).value
        val center = (maxWidth.value / 2 - header.value).coerceAtLeast(width * .25f)
        val windowStart = visibleTime - (center + margin) / scale
        val windowEnd = visibleTime + (width - center + margin) / scale
        val stripWidth = width + 2 * margin
        val stripCenter = center + margin
        val strip = Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(stripWidth.dp)
            .fillMaxHeight().graphicsLayer {
                translationX = (((playhead - (model.scrubPosition ?: playhead)) * scale).toFloat() - margin).dp.toPx()
            }
        val height = starts.last().dp
        val viewport = dockHeight ?: if (compactAudio) height.coerceIn(82.dp, 148.dp) else height.coerceIn(98.dp, 212.dp)
        fun proposal(event: DragCursor): ClipDrag {
            val dx = event.delta.x / scale + panMs
            val group = clipSelection
            if (!group.isNullOrEmpty() && event.item.clip.id in group && event.edge == 0) {
                val requested = event.item.timeMs + dx.roundToLong()
                val earliest = selectedItems.minOf { it.item.timeMs }
                val snapped = snapTimeline(requested, event.item.clip.durationMs, groupSnapPoints + playhead, threshold)
                val requestedDelta = (snapped.timeMs - event.item.timeMs).coerceAtLeast(-earliest)
                val move = timeline.moveClipGroup(group, requestedDelta)
                val delta = move?.deltaMs ?: requestedDelta
                return ClipDrag(event.item.clip.id, event.item.timeMs + delta, event.item.endMs + delta,
                    event.row.id, snapped.targetMs.takeIf { delta == snapped.timeMs - event.item.timeMs },
                    valid = move != null, group = group, groupDeltaMs = delta)
            }
            return timeline.dragClip(
                event.row, event.item, event.asset, rows, starts, dx,
                event.origin.y + event.delta.y + dragScroll.value / density, event.delta.y,
                playhead, threshold, event.edge, event.keepsStartTime,
            )
        }
        val recalculate by rememberUpdatedState<(DragCursor) -> ClipDrag> { proposal(it) }
        val focusedIndex = rows.indexOfFirst { it.id == focused }
        LaunchedEffect(focused, focusedIndex, starts, viewport) {
            val index = focusedIndex
            if (index >= 0) {
                val top = (starts[index] * density).roundToInt()
                val bottom = top + ((starts[index + 1] - starts[index] - 4) * density).roundToInt()
                val viewportPx = (viewport.value * density).roundToInt()
                if (top < dragScroll.value || bottom > dragScroll.value + viewportPx) {
                    dragScroll.scrollTo(top.coerceAtMost(dragScroll.maxValue))
                }
            }
        }
        LaunchedEffect(cursor?.item?.clip?.id, width, viewport) {
            while (cursor != null) {
                delay(16)
                val event = cursor ?: break
                val x = event.origin.x + event.delta.x
                val y = event.origin.y + event.delta.y
                val horizontal = if (clipSelection == null && event.keepsStartTime) 0f else edgeSpeed(x, width)
                val vertical = if (clipSelection == null && event.edge == 0) edgeSpeed(y, viewport.value) else 0f
                if (horizontal != 0f || vertical != 0f) {
                    val nextPan = (panMs + horizontal * 4 / scale)
                        .coerceIn(-playhead.toDouble(), timeline.durationMs - playhead.toDouble())
                    val previousScroll = dragScroll.value
                    if (vertical != 0f) dragScroll.scrollBy(vertical * 3 * density)
                    if (nextPan != panMs || previousScroll != dragScroll.value) {
                        panMs = nextPan
                        clipDrag = recalculate(event)
                    }
                }
            }
        }

        Column(Modifier.pointerInput(enabled, header) {
            if (!enabled) return@pointerInput
            val contentLeft = header.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.position.x < contentLeft) return@awaitEachGesture
                var pinching = false
                var scaleBeforeSlop = 1f
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (!pinching) {
                            val pressed = event.changes.filter { it.pressed }
                            pinching = pressed.size >= 2 && pressed.all { it.position.x >= contentLeft }
                        }
                        if (pinching) {
                            // Claim both fingers before the ruler, trim and scroll handlers process the event.
                            event.changes.forEach { it.consume() }
                            val factor = event.calculateZoom()
                            if (factor.isFinite() && factor > 0f) {
                                val live = pinchZoom
                                if (live != null) {
                                    pinchZoom = (live + log2(factor.toDouble())).coerceIn(TimelineZoomRange)
                                } else {
                                    scaleBeforeSlop *= factor
                                    val travel = abs(1f - scaleBeforeSlop) * event.calculateCentroidSize(useCurrent = false)
                                    if (travel > viewConfiguration.touchSlop) {
                                        pinchZoom = (currentZoom + log2(scaleBeforeSlop.toDouble())).coerceIn(TimelineZoomRange)
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    pinchZoom?.let(commitZoom)
                } finally {
                    pinchZoom = null
                }
            }
        }) {
            Row(Modifier.height(RulerHeight)) {
                Spacer(Modifier.width(header))
                Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                    TimelineRuler({ model.scrubPosition ?: visibleTime.roundToLong() }, timeline.durationMs, scale, center, Modifier.fillMaxWidth().fillMaxHeight()
                        .then(scrubGesture)
                        .pointerInput(scale, timeline, enabled, snap) {
                            if (enabled) detectTapGestures { seek(model.state.playheadMs + (it.x / density - center) / scale) }
                        }.semantics {
                            contentDescription = label
                            val time = model.scrubPosition ?: playhead
                            stateDescription = timelineClock(time)
                            progressBarRangeInfo = ProgressBarRangeInfo(time.toFloat(), 0f..timeline.durationMs.toFloat())
                            if (enabled) setProgress { seek(it.toDouble()); true }
                        })
                    for (mark in timeline.markers) {
                        val x = center + ((mark.timeMs - visibleTime) * scale).toFloat()
                        if (x in -margin..(width + margin)) {
                            val text = mark.name.ifBlank { stringResource(R.string.timeline_marker_at, timelineClock(mark.timeMs, tenths = true)) }
                            Box(
                                Modifier.offset {
                                    val delta = ((playhead - (model.scrubPosition ?: playhead)) * scale).toFloat()
                                    IntOffset((x - 12 + delta).dp.roundToPx(), 15.dp.roundToPx())
                                }.size(24.dp, 21.dp)
                                    .clickable(enabled = enabled, role = Role.Button) { onMarker(mark) }
                                    .semantics { contentDescription = text },
                                contentAlignment = Alignment.Center,
                            ) { WorkspaceGlyph(WorkspaceGlyphKind.Marker, Color(mark.color.argb), Modifier.size(14.dp)) }
                        }
                    }
                }
            }
            Column(Modifier.height(viewport).verticalScroll(dragScroll)) {
                rows.forEachIndexed { index, row ->
                    key(row.id) {
                        val rowHeight = (starts[index + 1] - starts[index] - 4).dp
                        Row(Modifier.height(rowHeight).fillMaxWidth()) {
                            TrackHeader(model, row, rows, row.id == focused, enabled, Modifier.width(header)) { onTrack(row.id) }
                            Box(
                                Modifier.weight(1f).fillMaxHeight().clipToBounds().background(Panel, RoundedCornerShape(7.dp))
                                    .then(scrubGesture).then(strip),
                            ) {
                                val indices = row.visibleIndices(windowStart, windowEnd)
                                val dragged = cursor?.takeIf { it.row.id == row.id }?.item
                                val draggedIndex = remember(row, dragged) { dragged?.let(row.items::indexOf) ?: -1 }
                                val visibleIndices: Iterable<Int> = if (draggedIndex >= 0 && draggedIndex !in indices) {
                                    indices + draggedIndex
                                } else indices
                                for (indexInTrack in visibleIndices) {
                                    val item = row.items[indexInTrack]
                                    val clip = item.clip
                                    val left = stripCenter + ((item.timeMs - visibleTime) * scale).toFloat()
                                    val right = stripCenter + ((item.endMs - visibleTime) * scale).toFloat()
                                    val visibleLeft = left.coerceIn(0f, (stripWidth - 1f).coerceAtLeast(0f))
                                    val visibleRight = right.coerceAtMost(stripWidth)
                                    if (visibleRight <= visibleLeft && cursor?.item?.clip?.id != clip.id) continue
                                    val visibleWidth = (visibleRight - visibleLeft).coerceAtLeast(1f)
                                    val asset = assets[clip.assetId] ?: continue
                                    val selected = clipSelection?.contains(clip.id) ?: (clip.id == selectedClip)
                                    val locked = row.settings.locked || clip.locked
                                    val canTrim = selected && clipSelection == null
                                    val canDrag = !locked && (clipSelection == null || selected)
                                    val accessibleMoves = if (enabled && canDrag && clipSelection == null && row.id == MainTrackId) {
                                        buildList {
                                            row.items.getOrNull(indexInTrack - 1)?.let { previous ->
                                                add(CustomAccessibilityAction(earlier) {
                                                    model.moveClip(clip.id, row.id, previous.timeMs)
                                                    true
                                                })
                                            }
                                            row.items.getOrNull(indexInTrack + 1)?.let { next ->
                                                add(CustomAccessibilityAction(later) {
                                                    model.moveClip(clip.id, row.id, next.endMs)
                                                    true
                                                })
                                            }
                                        }
                                    } else emptyList()
                                    key(clip.id) {
                                        var clipMenu by remember { mutableStateOf(false) }
                                        TimelineClip(
                                            model, clip, asset, selected, scale, (visibleLeft - left).coerceAtLeast(0f), visibleWidth,
                                            timeline.transitionAfter(clip.id)?.style, row, rowHeight, item, left >= 0, right <= stripWidth,
                                            Modifier.offset(x = visibleLeft.dp).alpha(if (clipDrag?.carries(clip.id) == true) .38f else 1f)
                                                .clipInteraction(
                                                    enabled, selected, canTrim, canDrag, left >= 0, right <= stripWidth, accessibleMoves,
                                                    horizontalOnly = clipSelection != null,
                                                    onTap = { onClip(row.id, clip.id) },
                                                    onMenu = {
                                                        if (clipSelection == null) {
                                                            model.holdTimelinePlayback()
                                                            onTrack(row.id)
                                                            clipMenu = true
                                                        }
                                                    },
                                                    onGrab = model::holdTimelinePlayback,
                                                    onMove = { down, delta, edge ->
                                                        val ongoing = cursor
                                                        val event = if (ongoing?.item?.clip?.id == clip.id) {
                                                            ongoing.copy(delta = delta / density)
                                                        } else DragCursor(
                                                            row, item, asset,
                                                            Offset(visibleLeft + down.x / density,
                                                                starts[index] + (down.y - dragScroll.value) / density),
                                                            delta / density, edge,
                                                        )
                                                        cursor = event
                                                        clipDrag = proposal(event)
                                                    },
                                                    onFinish = { commit ->
                                                        val result = clipDrag
                                                        clipDrag = null
                                                        cursor = null
                                                        panMs = 0.0
                                                        if (commit && result?.valid == true) {
                                                            if (result.group.isNotEmpty()) {
                                                                model.moveSelectedClips(result.group, clip.id, result.groupDeltaMs)
                                                            } else if (result.sourceIn != null && result.sourceOut != null) {
                                                                model.trimClip(clip.id, result.sourceIn, result.sourceOut)
                                                            } else {
                                                                val layerId = if (result.newLayerIndex == null) result.rowId else UUID.randomUUID().toString()
                                                                if (model.moveClip(clip.id, layerId, result.placementMs, result.newLayerIndex)) onTrack(layerId)
                                                            }
                                                        }
                                                    },
                                                ),
                                            labels = labels, selectionMode = clipSelection != null,
                                            menu = {
                                                if (clipMenu && enabled && clipSelection == null) {
                                                    GradeLabMenu(true, { clipMenu = false }) {
                                                        val selection = LayerSelection(row, item)
                                                        TimelineClipActionItems(selection, asset, playhead, clipCount) { action ->
                                                            clipMenu = false
                                                            onClipAction(selection, action)
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                                if (clipDrag == null) {
                                    val frameMs = model.state.videoCanvas?.frameMs ?: 33L
                                    val spans = remember(timeline, row.id) { timeline.transitionSpans(row).associateBy { it.cut.outgoingId } }
                                    val cuts = remember(timeline, row.id, frameMs) {
                                        row.transitionCuts().mapNotNull { cut ->
                                            val limits = timeline.transitionDurationLimits(cut, frameMs)
                                            val transition = timeline.transitionAfter(cut.outgoingId)
                                            if (transition == null && (limits == null || !timeline.canEditTransition(cut))) null
                                            else Triple(cut, transition, limits)
                                        }
                                    }
                                    for ((cut, transition, limits) in cuts) key(cut.outgoingId) {
                                        val at = stripCenter + ((cut.timeMs - visibleTime) * scale).toFloat()
                                        val half = spans[cut.outgoingId]?.half ?: transition?.takeUnless { it.centered }
                                            ?.spanOnEachClip(cut.outgoing.clip, cut.incoming.clip) ?: 0L
                                        if (at in -20f..(stripWidth + 20f)) TimelineTransitionMarker(
                                            at, stripWidth, scale, cut, transition, half, limits, frameMs,
                                            selected = selectedTransition == cut.outgoingId,
                                            enabled = enabled && clipSelection == null && !row.settings.hidden,
                                            resizable = enabled && clipSelection == null && timeline.canEditTransition(cut),
                                            onOpen = { onTransition(cut) },
                                            onGrab = model::holdTimelinePlayback,
                                            onResize = { model.resizeTransition(cut.outgoingId, it) },
                                        )
                                    }
                                }
                                val draft = clipDrag
                                if (draft != null) {
                                    if (draft.group.isEmpty() && draft.rowId == row.id && draft.newLayerIndex == null) {
                                        TimelineDragOutline(draft.timeMs, draft.endMs, visibleTime, scale, center, width,
                                            Color(row.settings.color.argb), draft.valid)
                                    } else if (draft.group.isNotEmpty()) {
                                        for (selected in selectedItems) {
                                            if (selected.track.id != row.id) continue
                                            val item = selected.item
                                            TimelineDragOutline(item.timeMs + draft.groupDeltaMs, item.endMs + draft.groupDeltaMs,
                                                visibleTime, scale, center, width, Color((item.clip.color ?: row.settings.color).argb),
                                                draft.valid)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
        clipDrag?.let { draft ->
            draft.newLayerIndex?.let { index ->
                val boundary = starts.getOrNull(index)?.toFloat() ?: height.value
                val y = (boundary - dragScroll.value / density).coerceIn(0f, viewport.value)
                val color = Color(TrackSettings.defaults(cursor?.row?.kind?.detachedLayerKind ?: TimelineMedia.Overlay).color.argb)
                val tint = if (draft.valid) color else Destructive
                Row(Modifier.offset(y = RulerHeight + (y - 11).dp).height(22.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(header).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                        Text(stringResource(R.string.timeline_new_layer_drop), Modifier.background(Panel, RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp), color = tint, maxLines = 1,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(1.dp).background(tint))
                        TimelineDragOutline(draft.timeMs, draft.endMs, visibleTime, scale, center, width, color, draft.valid)
                    }
                }
            }
        }
        Canvas(Modifier.offset(x = header).size((maxWidth - header), RulerHeight + viewport)) {
            val lineX = (center + ((playhead - visibleTime) * scale).toFloat()).dp.toPx()
            drawLine(TextPrimary, Offset(lineX, 22.dp.toPx()), Offset(lineX, size.height), 1.5.dp.toPx())
            drawCircle(Outline, 5.5.dp.toPx(), Offset(lineX, RulerHeight.toPx()))
            drawCircle(TextPrimary, 4.dp.toPx(), Offset(lineX, RulerHeight.toPx()))
            if (snapTarget != null) {
                val x = center.dp.toPx() + ((snapTarget - (model.scrubPosition?.toDouble() ?: visibleTime)) * scale).dp.toPx()
                drawLine(TrackAccent, Offset(x, 22.dp.toPx()), Offset(x, size.height), 1.dp.toPx())
            }
        }
        Box(Modifier.align(Alignment.TopCenter).height(25.dp), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.padding(top = 2.dp).background(Accent, RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 3.dp)) {
                val tenths = (model.scrubPosition ?: visibleTime.roundToLong()) / 100
                val text = remember(tenths, Locale.getDefault()) { timelineClock(tenths * 100, tenths = true) }
                Text(text, color = TextPrimary,
                    style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun TimelineDragOutline(
    startMs: Long, endMs: Long, visibleTime: Double, scale: Double, center: Float, width: Float,
    color: Color, valid: Boolean,
) {
    val left = (center + ((startMs - visibleTime) * scale).toFloat()).coerceIn(0f, width)
    val right = (center + ((endMs - visibleTime) * scale).toFloat()).coerceIn(0f, width)
    if (right > left) {
        val tint = if (valid) color else Color(0xFFF38383)
        val shape = RoundedCornerShape(6.dp)
        Box(Modifier.offset(x = left.dp).width((right - left).dp).fillMaxHeight()
            .background(tint.copy(alpha = .22f), shape).border(2.dp, tint, shape))
    }
}

private fun edgeSpeed(position: Float, limit: Float): Float {
    val edge = minOf(limit / 3, 34f).coerceAtLeast(1f)
    return when {
        position < edge -> ((position - edge) / edge).coerceAtLeast(-1f)
        position > limit - edge -> ((position - (limit - edge)) / edge).coerceAtMost(1f)
        else -> 0f
    }
}

private fun VideoTimeline.dragClip(
    row: TimelineTrackLayer, item: PlacedClip, asset: VideoAsset, rows: List<TimelineTrackLayer>, starts: List<Int>,
    dx: Double, y: Float, dy: Float, playhead: Long, tolerance: Long, edge: Int, keepsStartTime: Boolean,
): ClipDrag {
    val clip = item.clip
    val targets = snapPoints(clip.id) + playhead
    if (edge != 0) {
        val base = if (edge < 0) item.timeMs else item.endMs
        val frame = (asset.frameMs / clip.playbackRate).roundToLong().coerceAtLeast(1)
        val snapped = snapTimeline(base + dx.roundToLong(), 0, targets, tolerance, frame)
        val trimLow = (edge < 0) != clip.reversed
        val source = clip.sourceBoundaryAt(snapped.timeMs - item.timeMs)
        val low = clip.retimedPicture?.startMs ?: 0L
        val high = clip.retimedPicture?.endMs ?: asset.durationMs
        val start = if (trimLow) source.coerceIn(low, clip.endMs - asset.frameMs) else clip.startMs
        val end = if (!trimLow) source.coerceIn(clip.startMs + asset.frameMs, high) else clip.endMs
        val left = item.timeMs + clip.trimPlacementOffset(start, end)
        val right = left + clip.copy(startMs = start, endMs = end).durationMs
        val valid = (start == clip.startMs && end == clip.endMs) || trimPlaced(clip.id, start, end, asset) != this
        return ClipDrag(clip.id, left, right, row.id, snapped.targetMs, valid, start, end)
    }
    val proposed = if (keepsStartTime) SnapResult(item.timeMs)
        else snapTimeline(item.timeMs + dx.roundToLong(), clip.durationMs, targets + item.timeMs, tolerance, asset.frameMs)
    val target = if (abs(dy) < LayerDragThresholdDp) row else rows.indices.firstOrNull { i ->
        val height = starts[i + 1] - starts[i] - 4
        val inset = minOf(14f, height * .24f)
        y >= starts[i] + inset && y <= starts[i] + height - inset
    }?.let(rows::get)
    val moved = target?.let { placeClip(clip, asset, it.id, proposed.timeMs, true) } ?: this
    if (abs(dy) >= LayerDragThresholdDp && (target == null || (target.id != row.id && moved == this))) {
        val insertion = rows.indices.firstOrNull { i -> y < (starts[i] + starts[i + 1] - 4) / 2f } ?: rows.size
        val boundary = if (layerOrder.isEmpty()) rows.layerBoundary(row.kind.detachedLayerKind, insertion) else insertion
        val candidate = moveClipToNewLayer(clip.id, asset, boundary, proposed.timeMs, "timeline-drag-layer")
        return ClipDrag(clip.id, proposed.timeMs, proposed.timeMs + clip.durationMs, row.id, proposed.targetMs,
            candidate !== this, placementMs = proposed.timeMs, newLayerIndex = boundary)
    }
    requireNotNull(target)
    val staysInFootageSlot = !hasMainGaps && target.id == MainTrackId && row.id == MainTrackId &&
        mainInsertionIndex(clip.id, proposed.timeMs) == clips.indexOfFirst { it.id == clip.id }
    val valid = moved !== this || staysInFootageSlot || (target.id == row.id && proposed.timeMs == item.timeMs)
    val time = moved.findClip(clip.id)?.item?.timeMs?.takeIf { valid } ?: proposed.timeMs
    return ClipDrag(clip.id, time, time + clip.durationMs, target.id,
        proposed.targetMs.takeIf { time == proposed.timeMs || target.id == MainTrackId }, valid, placementMs = proposed.timeMs)
}

@Composable
private fun Modifier.clipInteraction(
    enabled: Boolean, selected: Boolean, canTrim: Boolean, canDrag: Boolean, left: Boolean, right: Boolean,
    moves: List<CustomAccessibilityAction>,
    horizontalOnly: Boolean,
    onTap: () -> Unit, onMenu: () -> Unit, onGrab: () -> Unit,
    onMove: (Offset, Offset, Int) -> Unit, onFinish: (Boolean) -> Unit,
): Modifier {
    val tap by rememberUpdatedState(onTap)
    val open by rememberUpdatedState(onMenu)
    val grab by rememberUpdatedState(onGrab)
    val move by rememberUpdatedState(onMove)
    val finish by rememberUpdatedState(onFinish)
    val canTrimLeft by rememberUpdatedState(canTrim && canDrag && left)
    val canTrimRight by rememberUpdatedState(canTrim && canDrag && right)
    return semantics {
        this.selected = selected
        role = Role.Button
        if (moves.isNotEmpty()) customActions = moves
        if (enabled) {
            onClick { tap(); true }
            onLongClick { open(); true }
        }
    }.pointerInput(enabled, canDrag, horizontalOnly) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val edgeWidth = minOf(12.dp.toPx(), size.width * .28f)
            val edge = when {
                canTrimLeft && down.position.x <= edgeWidth -> -1
                canTrimRight && down.position.x >= size.width - edgeWidth -> 1
                else -> 0
            }
            val holdMillis = minOf(300L, viewConfiguration.longPressTimeoutMillis)
            var editing = false
            var committed = false
            var delta = Offset.Zero
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    val held = change.uptimeMillis - down.uptimeMillis >= holdMillis
                    if (!change.pressed) {
                        change.consume()
                        if (!editing) {
                            if (edge == 0 && held) open() else tap()
                        }
                        committed = true
                        break
                    }
                    delta += change.positionChange()
                    if (!editing) {
                        if (delta.getDistance() < viewConfiguration.touchSlop) continue
                        // A quick swipe belongs to the parent timeline. After a hold, the clip
                        // owns movement even when the finger leaves the row.
                        if ((edge == 0 && !held) || (horizontalOnly && abs(delta.y) > abs(delta.x))) break
                        if (!canDrag) continue
                        grab()
                        editing = true
                    }
                    change.consume()
                    move(down.position, delta, edge)
                }
            } finally {
                if (editing) finish(committed)
            }
        }
    }
}

@Composable
private fun TimelineRuler(position: () -> Long, durationMs: Long, scale: Double, centerDp: Float, modifier: Modifier) {
    val intervalMs = when {
        scale < .01 -> 5_000L
        scale < .025 -> 2_000L
        scale > .08 -> 250L
        scale > .04 -> 500L
        else -> 1_000L
    }
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = TextSecondary)
    Canvas(modifier) {
        val playheadMs = position()
        val center = centerDp.dp.toPx()
        val pxPerMs = (1.dp.toPx() * scale).toFloat()
        val start = ((playheadMs - center / pxPerMs.toDouble()).toLong() / intervalMs).coerceAtLeast(0)
        val end = ((playheadMs + (size.width - center) / pxPerMs.toDouble()).toLong().coerceAtMost(durationMs)) / intervalMs
        for (tick in start..end) {
            val x = center + (tick * intervalMs - playheadMs) * pxPerMs
            val major = tick % 5 == 0L
            val length = if (major) 10.dp.toPx() else 5.dp.toPx()
            drawLine(TextSecondary.copy(alpha = .45f), Offset(x, size.height - length), Offset(x, size.height), 1.dp.toPx())
            if (major && kotlin.math.abs(x - center) >= 48.dp.toPx()) {
                val label = measurer.measure(timelineClock(tick * intervalMs), style = labelStyle)
                val left = x - label.size.width / 2
                if (left >= 0f && left + label.size.width <= size.width) {
                    drawText(label, topLeft = Offset(left, size.height - length - label.size.height - 2.dp.toPx()))
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun TimelineClip(
    model: EditorModel,
    clip: VideoClip,
    asset: VideoAsset,
    selected: Boolean,
    scale: Double,
    hiddenStart: Float,
    visibleWidth: Float,
    transition: TransitionStyle?,
    row: TimelineTrackLayer,
    rowHeight: Dp,
    item: PlacedClip,
    showLeft: Boolean,
    showRight: Boolean,
    modifier: Modifier,
    labels: TimelinePreferences,
    selectionMode: Boolean,
    menu: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(5.dp)
    val shapeName = clip.shapeLayer?.let { stringResource(it.kind.label) }
    val name = if (clip.sceneCamera != null) stringResource(R.string.scene_camera)
        else shapeName ?: clip.textLayer?.text?.lineSequence()?.firstOrNull().orEmpty().ifBlank { asset.name }
    val tint = Color((clip.color ?: row.settings.color).argb)
    val audioOnly = row.kind == TimelineMedia.Audio
    val waveformFraction = row.settings.waveform.fraction
    val startLabel = remember(clip.startMs, Locale.getDefault()) { editTime(clip.startMs) }
    val endLabel = remember(clip.endMs, Locale.getDefault()) { editTime(clip.endMs) }
    val range = stringResource(R.string.clip_range, startLabel, endLabel)
    val title = if (clip.title != null) stringResource(R.string.clip_title) else null
    val transitionName = transition?.let { stringResource(it.label) }
    val features = if (title != null && transitionName != null) {
        stringResource(R.string.clip_features, title, transitionName)
    } else title ?: transitionName
    val speed = when {
        clip.reversed -> stringResource(R.string.speed_reverse)
        clip.speedPoints.isNotEmpty() -> stringResource(R.string.speed_ramp)
        else -> clip.speed.takeIf { it != NormalClipSpeed }?.let(::clipSpeedLabel)
    }
    val detail = listOfNotNull(name, range, speed, features).joinToString(", ")
    Box(
        modifier.width(visibleWidth.dp).height(rowHeight)
            .clip(shape).background(tint.copy(alpha = if (row.settings.hidden) .09f else .19f))
            .semantics { contentDescription = detail },
    ) {
        Box(Modifier.align(Alignment.CenterEnd)) { menu() }
        val showWaveform = clip.hasSourceAudio(asset) && waveformFraction > 0 && visibleWidth >= 12f
        val waveformHeight = if (audioOnly) rowHeight - 21.dp else rowHeight * waveformFraction
        val pictureHeight = if (showWaveform) rowHeight - waveformHeight else rowHeight
        if (row.kind.isPicture) {
            val tileWidth = 55f
            val firstTile = floor(hiddenStart / tileWidth).toInt()
            val lastTile = ceil((hiddenStart + visibleWidth) / tileWidth).toInt() - 1
            val finalTile = ceil(clip.durationMs * scale / tileWidth).toInt() - 1
            val cachedTiles = (firstTile - 1).coerceAtLeast(0)..minOf(lastTile + 1, finalTile)
            for (tile in cachedTiles) key(tile) {
                val sampleMs = remember(clip, scale) {
                    clip.sourceTimeAt(((tile + .5) * tileWidth / scale).roundToLong())
                }
                val thumbnail by produceState<Bitmap?>(null, asset.id, sampleMs) {
                    value = null
                    value = model.clipThumbnail(asset, sampleMs)
                    if (value == null && asset.type != TimelineMedia.Image) value = model.clipThumbnail(asset, 0)
                }
                // Slide a fixed-size tile behind the clip bounds. Resizing both
                // edge thumbnails on each drag step makes their contents swim.
                thumbnail?.let { bitmap ->
                    val tileStart = tile * tileWidth
                    val width = minOf(tileWidth, (clip.durationMs * scale - tileStart).toFloat())
                    Image(
                        remember(bitmap) { bitmap.asImageBitmap() }, null,
                        Modifier.offset { IntOffset((tileStart - hiddenStart).dp.roundToPx(), 0) }
                            .wrapContentWidth(Alignment.Start, unbounded = true)
                            .width(width.dp).height(pictureHeight),
                        contentScale = if (asset.type == TimelineMedia.Image || clip.durationMs * scale < tileWidth)
                            ContentScale.Fit else ContentScale.Crop,
                    )
                }
            }
        }
        val compactGraphic = row.kind.isGraphic && rowHeight < 56.dp
        val style = MaterialTheme.typography.labelSmall
        val caption = when {
            !labels.showClipNames || visibleWidth < (if (compactGraphic) 64f else 32f) -> null
            clip.sceneCamera != null || shapeName != null -> {
                val measurer = rememberTextMeasurer()
                // Inline captions share the row with the glyph and both trim handles.
                val inset = if (compactGraphic) 40.dp else 12.dp
                val available = with(LocalDensity.current) { (visibleWidth.dp - inset).roundToPx() }
                val shortName = stringResource(if (clip.sceneCamera != null) R.string.home_camera else R.string.shape_track)
                listOf(name, shortName).firstOrNull { measurer.measure(it, style).size.width <= available }
            }
            else -> name
        }
        if ((row.kind.isGraphic || row.kind == TimelineMedia.Camera) && visibleWidth >= 21f) {
            val glyph = when (row.kind) {
                TimelineMedia.Shape -> WorkspaceGlyphKind.Shape
                TimelineMedia.Camera -> WorkspaceGlyphKind.Canvas
                else -> WorkspaceGlyphKind.Title
            }
            if (compactGraphic && caption != null) {
                Row(Modifier.align(Alignment.CenterStart).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    WorkspaceGlyph(glyph, tint, Modifier.size(16.dp))
                    Text(caption, style = style, color = TextPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else {
                WorkspaceGlyph(glyph, tint, Modifier.align(Alignment.Center).size(21.dp))
            }
        }
        if (!compactGraphic && caption != null) {
            Text(caption, Modifier.align(Alignment.TopStart).fillMaxWidth().background(Color.Black.copy(alpha = .68f))
                .padding(horizontal = 6.dp, vertical = 3.dp), style = style,
                color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showWaveform) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(waveformHeight)
                .background(TrackBackground)) {
                ClipWaveform(model, asset, clip, scale, hiddenStart, visibleWidth, waveformHeight, tint, !row.settings.audioEnabled)
            }
        }
        // Keep the chip on one line and leave the trim handles and thumbnail visible.
        val scaleFactor = LocalDensity.current.fontScale
        val duration = if (labels.showClipDurations && visibleWidth > 60f + 48f * scaleFactor) {
            remember(item.clip.durationMs, Locale.getDefault()) {
                timelineClock(item.clip.durationMs, tenths = item.clip.durationMs < 1000L)
            }
        } else null
        val badge = when {
            speed != null && duration != null && visibleWidth > 60f + 112f * scaleFactor -> "$speed · $duration"
            speed != null && visibleWidth > 100f -> speed
            else -> duration
        }
        if (rowHeight >= 56.dp && badge != null) {
            Text(
                badge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = rowHeight - pictureHeight + 3.dp, end = 4.dp)
                    .background(Color.Black.copy(alpha = .7f), CircleShape).padding(horizontal = 5.dp, vertical = 1.dp),
                color = TextPrimary, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
            )
        }
        if (row.settings.hidden) Box(Modifier.matchParentSize().background(Background.copy(alpha = .56f)))
        if (!audioOnly) {
            val times = remember(clip.animation, clip.startMs, clip.endMs) { clip.visibleKeyframeTimes() }
            if (times.isNotEmpty()) Canvas(Modifier.matchParentSize()) {
                val y = size.height - 7.dp.toPx()
                for (time in times) {
                    val x = ((clip.timelineOffsetAt(time - clip.startMs) * scale).toFloat() - hiddenStart).dp.toPx()
                    if (x < 0f || x > size.width) continue
                    val marker = keyframeDiamond(x, y, 4.dp.toPx())
                    drawPath(marker, TextPrimary)
                    drawPath(marker, Background, style = Stroke(.65.dp.toPx()))
                }
            }
        }
        Box(Modifier.matchParentSize().border(if (selected) 2.dp else 1.dp, if (selected) tint else tint.copy(alpha = .48f), shape))
        if (selectionMode && selected && visibleWidth >= 28f) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp)
                .size(16.dp).background(TrackAccent, CircleShape), contentAlignment = Alignment.Center) {
                WorkspaceGlyph(WorkspaceGlyphKind.Check, Background, Modifier.size(12.dp))
            }
        }
        if (!selectionMode && selected && !clip.locked && !row.settings.locked && visibleWidth >= 22f) {
            if (showLeft) Spacer(Modifier.align(Alignment.CenterStart).padding(start = 3.dp)
                .size(3.dp, 22.dp).background(tint, CircleShape))
            if (showRight) Spacer(Modifier.align(Alignment.CenterEnd).padding(end = 3.dp)
                .size(3.dp, 22.dp).background(tint, CircleShape))
        }
    }
}

private const val WaveformTileWidthDp = 144.0
private const val WaveformTileMarginDp = 2.0

private data class WaveformTile(
    val left: Double, val right: Double, val peaks: Path, val body: Path,
)

@UnstableApi
@Composable
private fun ClipWaveform(
    model: EditorModel,
    asset: VideoAsset,
    clip: VideoClip,
    scale: Double,
    hiddenStart: Float,
    visibleWidth: Float,
    height: Dp,
    color: Color,
    trackMute: Boolean,
) {
    val width = clip.durationMs * scale
    val visibleEnd = minOf(width, hiddenStart + visibleWidth.toDouble())
    if (hiddenStart >= visibleEnd) return

    fun source(positionDp: Double) =
        (clip.startMs + clip.playbackSourceOffset(positionDp / scale)).coerceIn(clip.startMs.toDouble(), clip.endMs.toDouble())

    val firstTile = floor(hiddenStart / WaveformTileWidthDp).toLong()
    val lastTile = ceil(visibleEnd / WaveformTileWidthDp).toLong() - 1
    val sampleStart = (firstTile * WaveformTileWidthDp - WaveformTileMarginDp).coerceAtLeast(0.0)
    val sampleEnd = minOf(width, (lastTile + 1) * WaveformTileWidthDp + WaveformTileMarginDp)
    val firstChunk = source(sampleStart).toLong() / WaveformChunkMs
    val lastChunk = ceil(source(sampleEnd) / WaveformChunkMs).toLong() - 1
    val chunks = ArrayList<FloatArray?>((lastChunk - firstChunk + 1).toInt())
    for (chunk in firstChunk..lastChunk) key(chunk) {
        val chunkMs = chunk * WaveformChunkMs
        val peaks by produceState<FloatArray?>(null, asset.id, chunkMs) {
            value = null
            value = model.clipWaveform(asset, chunkMs)
        }
        chunks.add(peaks)
    }

    val density = LocalDensity.current
    val center = with(density) { height.roundToPx() / 2f }
    val amplitude = (center - with(density) { 2.dp.toPx() }).coerceAtLeast(0f)
    val minimum = minOf(with(density) { .3.dp.toPx() }, amplitude)
    val tiles = buildList {
        for (index in firstTile..lastTile) key(index) {
            val left = index * WaveformTileWidthDp
            val right = minOf(width, left + WaveformTileWidthDp)
            // The sample margin lets the strokes meet across tile boundaries without drawing vertical seams.
            val start = maxOf(0.0, left - WaveformTileMarginDp)
            val end = minOf(width, right + WaveformTileMarginDp)
            val sourceStart = source(start)
            val sourceEnd = source(end)
            val first = sourceStart.toLong() / WaveformChunkMs
            val last = ceil(sourceEnd / WaveformChunkMs).toLong() - 1
            if (first <= last) {
                val samples = chunks.subList((first - firstChunk).toInt(), (last - firstChunk + 1).toInt())
                if (samples.any { it != null }) {
                    val geometry = remember(clip.startMs, clip.endMs, clip.speed, clip.speedPoints, scale,
                        sourceStart, sourceEnd, samples, center, density.density) {
                        val sliceWidth = ((end - start) * density.density).toFloat()
                        val columns = ceil(sliceWidth).toInt().coerceIn(2, 1024)
                        val data = waveformColumns(samples, first, sourceStart, sourceEnd, columns,
                            if (clip.speedPoints.isEmpty()) null else { fraction -> source(start + (end - start) * fraction) })
                        val offset = ((start - left) * density.density).toFloat()
                        WaveformTile(left, right,
                            waveformPath(data.peaks, offset, sliceWidth, center, amplitude, minimum),
                            waveformPath(data.bodies, offset, sliceWidth, center, amplitude, minimum))
                    }
                    add(geometry)
                }
            }
        }
    }

    val muted = trackMute || clip.audio.muted
    val fill = color.copy(alpha = if (muted) .14f else .34f)
    val body = color.copy(alpha = if (muted) .22f else .72f)
    val outline = lerp(color, Color.White, .16f)
    val edge = outline.copy(alpha = if (muted) .35f else .85f)
    Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
        drawLine(Outline.copy(alpha = .65f), Offset.Zero, Offset(size.width, 0f), .5.dp.toPx())
        for (tile in tiles) {
            val left = ((tile.left - hiddenStart) * density.density).toFloat()
            val right = ((tile.right - hiddenStart) * density.density).toFloat()
            clipRect(left = left.coerceAtLeast(0f), right = right.coerceAtMost(size.width)) {
                translate(left = left) {
                    drawPath(tile.peaks, fill)
                    drawPath(tile.body, body)
                    drawPath(tile.peaks, edge, style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round))
                }
            }
        }
        val mid = size.height / 2f
        drawLine(if (tiles.isEmpty()) Outline else outline.copy(alpha = .28f),
            Offset(0f, mid), Offset(size.width, mid), .5.dp.toPx())
    }
}

private fun waveformPath(
    values: FloatArray, left: Float, width: Float, center: Float, amplitude: Float, minimum: Float,
): Path = Path().apply {
    val step = width / values.lastIndex
    val heights = FloatArray(values.size) { index ->
        (sqrt(values[index].coerceIn(0f, 1f)) * amplitude).coerceAtLeast(minimum)
    }
    moveTo(left, center - heights[0])
    for (i in 1..heights.lastIndex) lineTo(left + i * step, center - heights[i])
    for (i in heights.lastIndex downTo 0) lineTo(left + i * step, center + heights[i])
    close()
}

internal fun timelineClock(ms: Long, tenths: Boolean = false): String {
    val base = String.format(Locale.getDefault(), "%02d:%02d", ms / 60_000, (ms / 1000) % 60)
    return if (tenths) "$base.${ms / 100 % 10}" else base
}

internal fun editorTimecode(ms: Long, fps: Double?): String {
    if (fps == null) return editTime(ms)
    val rate = fps.roundToInt().coerceAtLeast(1)
    val frame = timelineFrameAt(ms, fps)
    val seconds = frame / rate
    return String.format(Locale.getDefault(), "%02d:%02d:%02d:%02d",
        seconds / 3_600, seconds / 60 % 60, seconds % 60, frame % rate)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun TrimDialog(
    clip: VideoClip,
    asset: VideoAsset,
    playheadSource: Long?,
    dismiss: () -> Unit,
    save: (Long, Long) -> Unit,
) {
    var start by rememberSaveable(clip.id) { mutableFloatStateOf(clip.startMs.toFloat()) }
    var end by rememberSaveable(clip.id) { mutableFloatStateOf(clip.endMs.toFloat()) }
    val startMs = start.roundToLong()
    val endMs = end.roundToLong()
    val changed = clip.startMs != startMs || clip.endMs != endMs
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.trim_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TrimReadout(R.string.trim_in, startMs)
                TrimReadout(R.string.trim_out, endMs)
                TrimReadout(R.string.trim_length, endMs - startMs)
                EditorRangeSlider(
                    value = start..end,
                    valueRange = 0f..asset.durationMs.toFloat(),
                    onValueChange = { range ->
                        if (range.endInclusive - range.start >= asset.frameMs) {
                            start = range.start
                            end = range.endInclusive
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (playheadSource != null) {
                    FlowRow {
                        TextButton(
                            enabled = playheadSource <= endMs - asset.frameMs,
                            onClick = { start = playheadSource.toFloat() },
                        ) { Text(stringResource(R.string.trim_in_here)) }
                        TextButton(
                            enabled = playheadSource >= startMs + asset.frameMs,
                            onClick = { end = playheadSource.toFloat() },
                        ) { Text(stringResource(R.string.trim_out_here)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = changed && endMs - startMs >= asset.frameMs, onClick = { save(startMs, endMs) }) {
                Text(stringResource(R.string.apply))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun TrimReadout(label: Int, ms: Long) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label))
        Text(editTime(ms), color = Accent, fontFamily = FontFamily.Monospace)
    }
}

internal fun editTime(ms: Long): String =
    String.format(Locale.getDefault(), "%d:%02d.%03d", ms / 60_000, (ms / 1000) % 60, ms % 1000)
