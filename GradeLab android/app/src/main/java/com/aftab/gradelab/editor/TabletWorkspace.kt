package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline

private class PanePreference(private val store: android.content.SharedPreferences, private val key: String) {
    var size by mutableFloatStateOf(store.getFloat(key, 0f))
    fun save() = store.edit().putFloat(key, size).apply()
    fun reset() {
        size = 0f
        save()
    }
}

@Composable
private fun PaneDivider(label: Int, pane: PaneSize, preference: PanePreference, side: Boolean = false, reverse: Boolean = false) {
    val density = LocalDensity.current.density
    val direction = if (side && LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val sign = if (reverse) -direction else direction
    val description = stringResource(label)
    val reset = stringResource(R.string.workspace_reset_pane)
    var dragging by remember { mutableStateOf(false) }
    val state = rememberDraggableState { pixels ->
        val current = preference.size.takeIf { it > 0f }?.coerceIn(pane.minimum, pane.maximum) ?: pane.value
        preference.size = (current + pixels * sign / density).coerceIn(pane.minimum, pane.maximum)
    }
    val thickness = DividerDp.dp
    val area = if (side) Modifier.width(thickness).fillMaxHeight() else Modifier.height(thickness).fillMaxWidth()
    Box(area
        .draggable(state, if (side) Orientation.Horizontal else Orientation.Vertical,
            onDragStarted = { dragging = true },
            onDragStopped = { dragging = false; preference.save() })
        .pointerInput(preference) { detectTapGestures(onDoubleTap = { preference.reset() }) }
        .semantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(pane.value, pane.minimum..pane.maximum)
            setProgress {
                preference.size = it.coerceIn(pane.minimum, pane.maximum)
                preference.save()
                true
            }
            onClick(reset) { preference.reset(); true }
        }, contentAlignment = Alignment.Center) {
        Spacer((if (side) Modifier.width(1.dp).fillMaxHeight() else Modifier.height(1.dp).fillMaxWidth())
            .background(Outline.copy(alpha = .55f)))
        Spacer((if (side) Modifier.size(4.dp, 40.dp) else Modifier.size(40.dp, 4.dp))
            .background(if (dragging) Accent else Outline, RoundedCornerShape(2.dp)))
    }
}

/** A wide inspector owns its tool strip, leaving the full height for playback. */
@Composable
internal fun EditorBody(
    modifier: Modifier, footer: @Composable () -> Unit,
    content: @Composable BoxWithConstraintsScope.(TabletLayout?) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (tabletLayout(maxWidth.value, maxHeight.value, landscape) == TabletLayout.Columns) {
            content(TabletLayout.Columns)
        } else {
            Column(Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    content(tabletLayout(maxWidth.value, maxHeight.value, landscape))
                }
                footer()
            }
        }
    }
}

@Composable
internal fun TabletWorkspace(
    layout: TabletLayout, width: Dp, height: Dp,
    video: Boolean, showTimelineInPortrait: Boolean, rowsHeight: Float, scopes: Boolean,
    preview: @Composable (Modifier) -> Unit,
    transport: @Composable (Boolean) -> Unit,
    timeline: @Composable (Dp) -> Unit,
    scope: @Composable () -> Unit,
    inspector: @Composable (Modifier, TabletPanes) -> Unit,
    footer: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val store = remember(context) { context.getSharedPreferences("tablet_workspace", 0) }
    val media = if (video) "video" else "photo"
    val tools = remember(store, media) { PanePreference(store, "${media}_tools") }
    val picture = remember(store, media) { PanePreference(store, "${media}_preview") }
    val tracks = remember(store, layout) { PanePreference(store, "tracks_${layout.name}") }
    val trace = remember(store, layout, media) { PanePreference(store, "${media}_scope_${layout.name}") }
    val panes = layout.panes(width.value, height.value, video, showTimelineInPortrait, scopes, rowsHeight,
        tools.size, picture.size, tracks.size, trace.size)
    val wide = panes.inspector != null
    val docked = panes.tracks != null
    val canvas: @Composable ColumnScope.() -> Unit = {
        preview(Modifier.fillMaxWidth().then(panes.preview?.let { Modifier.height(it.value.dp) } ?: Modifier.weight(1f)))
        if (panes.preview != null) PaneDivider(R.string.workspace_resize_preview, panes.preview, picture)
        if (panes.scope != null) {
            if (wide) PaneDivider(R.string.workspace_resize_scopes, panes.scope, trace, reverse = true)
            Box(Modifier.fillMaxWidth().height((panes.scope.value + ScopeChromeDp).dp).clipToBounds()) { scope() }
            if (!wide) PaneDivider(R.string.workspace_resize_scopes, panes.scope, trace)
        }
        if (wide && panes.tracks != null) {
            PaneDivider(R.string.workspace_resize_timeline, panes.tracks, tracks, reverse = true)
        }
        if (video) transport(!docked)
        if (panes.tracks != null) {
            timeline(panes.tracks.value.dp)
            if (!wide) PaneDivider(R.string.workspace_resize_timeline, panes.tracks, tracks)
        }
    }
    if (panes.inspector != null) {
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f).fillMaxHeight(), content = canvas)
            PaneDivider(R.string.workspace_resize_tools, panes.inspector, tools, side = true, reverse = true)
            Column(Modifier.width(panes.inspector.value.dp).fillMaxHeight()) {
                inspector(Modifier.fillMaxWidth().weight(1f), panes)
                footer()
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            canvas()
            inspector(Modifier.fillMaxWidth().weight(1f), panes)
        }
    }
}
