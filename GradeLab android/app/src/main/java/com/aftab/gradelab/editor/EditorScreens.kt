package com.aftab.gradelab.editor

import android.annotation.SuppressLint
import android.os.Build
import android.view.LayoutInflater
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.Viewer
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val PreviewSurround = Color(0xFF212121)

@UnstableApi
@Composable
internal fun EditorScreen(
    source: EditorSource,
    model: EditorModel,
    onImport: () -> Unit,
    compactColor: Boolean,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    timelinePreferences: TimelinePreferences = TimelinePreferences(),
    initialTool: GradeTool? = null,
    canShowIntroduction: Boolean = true,
) {
    val state = model.state
    val hasVideo = source.kind == MediaKind.Video
    state.cubeExport?.let { CubeExportDialog(it, model.looks, hasVideo, model::closeCubeExport) }
    var mode by rememberSaveable(source.uri) { mutableStateOf(if (initialTool == null) WorkspaceMode.Timeline else WorkspaceMode.Color) }
    var clipSelection by remember(source.uri, mode) { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(state.timeline) {
        clipSelection = clipSelection?.filterTo(linkedSetOf()) { state.timeline?.findClip(it) != null }
    }
    val toggleClipSelection: (() -> Unit)? = if (mode == WorkspaceMode.Timeline && hasVideo) {
        {
            model.finishActiveScrub()
            model.holdTimelinePlayback()
            clipSelection = if (clipSelection == null) emptySet() else null
        }
    } else null
    BackHandler(enabled = clipSelection != null && state.export == null && state.maskTracking == null) {
        clipSelection = null
    }
    var typingClip by rememberSaveable(source.uri) { mutableStateOf<String?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val typing = typingClip?.takeIf { mode == WorkspaceMode.Text && state.selectedClip == it }
        ?.let { state.timeline?.findClip(it)?.item?.clip }
    val finishTyping: () -> Unit = {
        model.finishTextEditing()
        typingClip = null
        keyboard?.hide()
    }
    LaunchedEffect(mode, state.selectedClip) {
        if (typingClip != null && typing == null) finishTyping()
        if (mode != WorkspaceMode.Text) model.selectTextGroup(emptySet())
    }
    val addText: (String?) -> Unit = { trackId ->
        model.selectTextGroup(emptySet())
        model.addText(trackId) { id ->
            mode = WorkspaceMode.Text
            typingClip = id
        }
    }
    val addShape: (String?) -> Unit = {
        model.addShape(trackId = it)
        mode = WorkspaceMode.Shape
    }
    val editText: (String) -> Unit = { id ->
        model.holdTimelinePlayback()
        if (state.selectedClip != id) model.selectClip(id)
        mode = WorkspaceMode.Text
        typingClip = id
    }
    var tool by rememberSaveable(source.uri) { mutableStateOf(initialTool ?: GradeTool.Light) }
    var light by rememberSaveable(source.uri) { mutableStateOf(Adjustment.Exposure) }
    var color by rememberSaveable(source.uri) { mutableStateOf(Adjustment.Temperature) }
    val gradeStates = key(source.uri) { rememberSaveableStateHolder() }
    val shortGradeOffsets = rememberSaveable(source.uri) { IntArray(GradeTool.entries.size) }
    var timelineZoom by key("timelineZoomLevel") {
        rememberSaveable(source.uri) { mutableDoubleStateOf(DefaultTimelineZoom) }
    }
    var timelineSnap by rememberSaveable(source.uri) { mutableStateOf(true) }
    var transitionCut by rememberSaveable(source.uri) { mutableStateOf<String?>(null) }
    val openTransition: (TransitionCut) -> Unit = {
        transitionCut = it.outgoingId
        mode = WorkspaceMode.Transition
        model.revealTransitionCut(it.outgoingId)
    }
    val timelineMedia = if (hasVideo) rememberTimelineMediaActions(model, timelineSnap) else null
    var colorClip by remember(source.uri) { mutableStateOf<String?>(null) }
    val clipAction: (LayerSelection, ClipAction) -> Unit = { selection, action ->
        val id = selection.item.clip.id
        when (action) {
            ClipAction.Lock -> model.toggleClipLock(id)
            ClipAction.Color -> colorClip = id
            ClipAction.EditText -> editText(id)
            ClipAction.EditShape, ClipAction.LayerMask, ClipAction.TrackMatte -> {
                model.holdTimelinePlayback()
                if (model.state.selectedClip != id) model.selectClip(id)
                mode = when (action) {
                    ClipAction.EditShape -> WorkspaceMode.Shape
                    ClipAction.LayerMask -> WorkspaceMode.LayerMask
                    else -> WorkspaceMode.Matte
                }
            }
            ClipAction.Replace -> model.openClipReplacement(id)
            ClipAction.Export -> model.exportTimelineClip(id)
            ClipAction.Copy -> model.copyClip(id)
            ClipAction.Cut -> model.copyClip(id, cut = true)
            ClipAction.Duplicate -> model.duplicateClip(id)
            ClipAction.TrimStart -> model.trimToPlayhead(id, startEdge = true)
            ClipAction.TrimEnd -> model.trimToPlayhead(id, startEdge = false)
            ClipAction.Separate -> model.separateAudio(id)
            ClipAction.EditCamera -> {
                model.selectClip(id)
                mode = WorkspaceMode.SceneCamera
            }
        }
    }
    state.replacement?.let { draft ->
        state.timeline?.let { ClipReplacementSheet(model, draft, it, state.assets.values.toList(), state.appleLogImport) }
    }
    colorClip?.let { id ->
        state.timeline?.findClip(id)?.let { clip ->
            LayerColorDialog(clip.item.clip.color ?: clip.track.settings.color, { colorClip = null }) {
                colorClip = null
                model.setClipColor(id, it)
            }
        }
    }
    val openTransitionsFromTransport: () -> Unit = {
        model.holdTimelinePlayback()
        transitionCut = null
        mode = WorkspaceMode.Transition
    }
    val parameter = if (tool == GradeTool.Light) light else color
    val lutPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importLook)
    }
    // File providers commonly report .cube documents as either text or binary.
    val chooseLut: () -> Unit = { lutPicker.launch(arrayOf("*/*")) }
    var photoCutout by rememberSaveable(source.uri) { mutableStateOf(false) }
    val editingCutout = if (hasVideo) mode == WorkspaceMode.BackgroundRemoval else photoCutout
    var cutoutClip by rememberSaveable(source.uri) { mutableStateOf(state.selectedClip) }
    LaunchedEffect(editingCutout, state.selectedClip) {
        if (!editingCutout || cutoutClip != state.selectedClip) model.leaveCutoutTool()
        cutoutClip = state.selectedClip
    }
    val colorMode = !editingCutout && (!hasVideo || mode == WorkspaceMode.Color)
    val relight = remember(source.uri) { RelightWorkspace() }
    val relightCanvas = relight.takeIf { hasVideo && colorMode && tool == GradeTool.Relight && it.guides }
    val maskWorkspace = colorMode && tool == GradeTool.Masks
    val maskId = model.stackMaskId.takeIf { maskWorkspace }
    var maskTool by rememberSaveable(source.uri, state.selectedClip, maskId) { mutableStateOf(GradeTool.Masks) }
    val activeTool = if (maskId != null) maskTool else tool
    // Expansion belongs to the open inspector. Only the divider proportions persist.
    var expandedColor by remember(source.uri, colorMode, compactColor, tool, maskId) { mutableStateOf(false) }
    val match = model.shotMatchSession(state.selectedClip)
    var gradeDialog by rememberSaveable(source.uri, state.selectedClip) { mutableStateOf<GradeDialog?>(null) }
    val colorActions: @Composable () -> Unit = {
        ColorActions(model, activeTool, maskId, match) { gradeDialog = it }
    }
    gradeDialog?.let { dialog ->
        GradeActionDialog(model, activeTool, dialog, match) { gradeDialog = it }
    }
    val editingMask = colorMode && (tool == GradeTool.Local || maskWorkspace && model.stackMaskId != null)
    val adjustingFrame = hasVideo && mode == WorkspaceMode.Transform
    val editingReframe = hasVideo && mode == WorkspaceMode.Reframe
    val editingSceneCamera = hasVideo && mode == WorkspaceMode.SceneCamera
    var showsReframeSource by rememberSaveable(source.uri, state.selectedClip) { mutableStateOf(true) }
    var pickingReframeFocus by remember(source.uri, state.selectedClip, mode) { mutableStateOf(false) }
    val graphicTracking = remember(source.uri, state.selectedClip, mode) { GraphicTrackingWorkspace() }
    val editingStabilization = hasVideo && mode == WorkspaceMode.Stabilize
    LaunchedEffect(editingStabilization, state.selectedClip) { model.inspectStabilization(null) }
    val editingCanvas = hasVideo && mode == WorkspaceMode.Canvas
    val editingShape = hasVideo && mode == WorkspaceMode.Shape
    val transformingShape = adjustingFrame &&
        state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip?.shapeLayer } != null
    val editingLayerMask = hasVideo && mode == WorkspaceMode.LayerMask
    LaunchedEffect(editingLayerMask, colorMode, state.selectedClip, tool) { model.resetMaskDrawing() }
    val editingMatte = hasVideo && mode == WorkspaceMode.Matte
    val editingComposite = editingShape || editingMatte
    LaunchedEffect(editingMatte, state.selectedClip) { model.inspectTrackMatte(null) }
    LaunchedEffect(tool, colorMode, state.selectedClip) {
        model.setGradeSampleTarget(null)
        if (!editingMask) model.setMaskMatte(false)
        if (tool != GradeTool.Masks || !colorMode) model.selectStackMask(null)
    }
    val selectAdjustment: (Adjustment) -> Unit = {
        if (it.tool == GradeTool.Light) light = it else color = it
    }
    var focusedTrack by rememberSaveable(source.uri) { mutableStateOf(MainTrackId) }
    var showLayers by rememberSaveable(source.uri) { mutableStateOf(false) }
    val selectedTrack = state.selectedClip?.let { state.timeline?.findClip(it)?.track?.id }
    LaunchedEffect(selectedTrack) {
        if (!showLayers && selectedTrack != null) focusedTrack = selectedTrack
    }
    val timelinePanel: @Composable (Dp?) -> Unit = { dockHeight ->
        val media = requireNotNull(timelineMedia)
        val transition = mode == WorkspaceMode.Transition
        TimelinePanel(model, media, timelineZoom, { timelineZoom = it }, timelineSnap, { timelineSnap = it },
            liveInspector = mode != WorkspaceMode.Timeline,
            compactAudio = dockHeight == null && mode != WorkspaceMode.Timeline,
            showTransitionZoom = dockHeight == null && transition,
            labels = timelinePreferences, clipSelection = clipSelection,
            onSelectClip = { id ->
                clipSelection = clipSelection?.let { if (id in it) it - id else it + id }
            },
            focusedTrack = focusedTrack, onFocus = { focusedTrack = it },
            dockHeight = dockHeight,
            onAddText = addText, onAddShape = addShape, onClipAction = clipAction,
            selectedTransition = transitionCut.takeIf { transition }, onTransition = openTransition,
            clearTransitionSelection = { transitionCut = null })
    }
    val preview: @Composable (Modifier) -> Unit = { bounds ->
        ClipPreview(model, onImport, editingMask, adjustingFrame, hasVideo && mode == WorkspaceMode.Text && typing == null,
            bounds, showCanvasEdge = editingCanvas || timelinePreferences.showCanvasOutline,
            showCameraFrame = editingSceneCamera,
            editingShape = editingShape || transformingShape, editingLayerMask = editingLayerMask,
            editingCutout = editingCutout, relight = relightCanvas,
            showingReframeSource = editingReframe && showsReframeSource,
            graphicTracking = graphicTracking.takeIf { editingReframe },
            showReframeResult = { showsReframeSource = false },
            pickingReframeFocus = pickingReframeFocus, finishReframeFocus = {
                pickingReframeFocus = false
                showsReframeSource = false
            })
        ViewerOptions(model, showScopes = colorMode, maskDrawing = editingMask || editingLayerMask,
            expandedColor = expandedColor, restoreColor = { expandedColor = false })
    }
    val transport: @Composable (Boolean) -> Unit = { scrubber ->
        if (timelineMedia != null) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val expanded = !scrubber && !LocalPhoneLandscape.current && maxWidth >= 700.dp
            Column {
                Transport(model, scrubber, timelineMedia, timelineSnap,
                    addText, addShape, openTransitionsFromTransport, clipAction,
                    timelinePreferences.frameStep, clipSelection != null, toggleClipSelection,
                    collapseScrubber = maskWorkspace || editingLayerMask || LocalPhoneLandscape.current,
                    expandedActions = expanded)
            }
        }
    }
    @Composable
    fun Scopes(docked: Boolean, compact: Boolean = false) {
        gradeStates.SaveableStateProvider("scopes") {
            ScopePanel(state.scopeFrame, state.scopeDisplay, model::updateViewerAssist, docked, compact)
        }
    }
    @Composable
    fun Inspector(
        layout: Modifier, panes: TabletPanes? = null, compact: Boolean = false, scrollable: Boolean = true,
        colorLayout: CompactColorLayout? = null,
    ) {
        val inlineScopes = state.scopes && !expandedColor && panes?.scope == null && colorLayout?.dockScope != true
        if (colorMode) {
            val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
            val curveHeight = if (compact) compactCurveHeight(expandedColor).dp else null
            CompositionLocalProvider(LocalCompactCurveHeight provides curveHeight) {
                Column(layout) {
                    if (compact && maskId == null) {
                        val tracks = clip?.animation?.tracks
                        val animated = remember(tracks) { tracks?.keys.orEmpty().mapNotNullTo(mutableSetOf()) { it.gradeTool } }
                        CompactColorBar(tool, parameter, hasVideo, state.ready && !state.importing && model.canEditSelectedVisual(),
                            animated, expandedColor, if (colorLayout != null) ({ expandedColor = !expandedColor }) else null,
                            { model.commitGrade(); tool = it }, { model.commitGrade(); selectAdjustment(it) })
                    }
                    val panel = if (scrollable) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth()
                    if (maskWorkspace) {
                        gradeStates.SaveableStateProvider(GradeTool.Masks.name) {
                            MaskGradeWorkspace(model, panel, scrollable, { tool = it }, maskTool, { maskTool = it }, compact) {
                                if (inlineScopes) Scopes(false)
                            }
                        }
                    } else {
                        GradeToolPage(gradeStates, tool, panel, scrollable) {
                            if (inlineScopes) Scopes(false)
                            GradePanel(model, tool, parameter, { tool = it }, selectAdjustment, chooseLut, compact, relight, match)
                        }
                    }
                }
            }
        } else {
            val scroll = key(mode) { rememberScrollState() }
            Column(if (scrollable) layout.verticalScroll(scroll) else layout) {
                when {
                    transformingShape -> ShapeWorkspace(model, transformOnly = true)
                    adjustingFrame -> ClipFramingPanel(model)
                    editingSceneCamera -> SceneCameraPanel(model)
                    editingReframe -> ReframePanel(model, showsReframeSource, pickingReframeFocus,
                        { showsReframeSource = it }, { pickingReframeFocus = it }, graphicTracking)
                    editingCanvas -> CanvasWorkspace(model)
                    editingStabilization -> StabilizationPanel(model)
                    editingCutout -> BackgroundRemovalPanel(model)
                    editingLayerMask -> LayerMaskWorkspace(model)
                    mode == WorkspaceMode.Text -> TextWorkspace(model, { addText(null) }, editText)
                    else -> {
                        val audio = mode == WorkspaceMode.Audio
                        val transition = mode == WorkspaceMode.Transition
                        val speed = mode == WorkspaceMode.Speed
                        val media = requireNotNull(timelineMedia)
                        if (panes == null) timelinePanel(null)
                        if (mode == WorkspaceMode.Timeline) {
                            TimelineClipTools(model, media, timelineSnap, focusedTrack, clipSelection,
                                toggleClipSelection, addText, addShape, clipAction, tablet = panes != null && !LocalPhoneLandscape.current)
                        }
                        if (audio) AudioWorkspace(model, media) { mode = WorkspaceMode.Timeline }
                        if (transition) TransitionPanel(model, transitionCut) { transitionCut = it }
                        if (speed) SpeedPanel(model)
                        if (editingShape) ShapeWorkspace(model)
                        if (editingMatte) TrackMatteWorkspace(model)
                    }
                }
            }
        }
    }
    val showsTimeline = hasVideo && (editingComposite || mode in setOf(WorkspaceMode.Timeline, WorkspaceMode.Audio, WorkspaceMode.Transition, WorkspaceMode.Speed))
    val inspectorTool = tool.takeIf { colorMode }
    LaunchedEffect(model.player) {
        if (model.player == null) return@LaunchedEffect
        while (true) {
            model.refreshPlayhead()
            delay(50)
        }
    }
    val footer: @Composable () -> Unit = {
        val retiming = state.retimingProgress
        if (retiming != null) RetimingProgress(retiming, model::cancelRetiming)
        if (hasVideo) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                WorkspaceModeBar(mode, colorActions, openLayers = {
                    model.finishActiveScrub()
                    model.holdTimelinePlayback()
                    showLayers = true
                }) {
                    if (mode != it) {
                        model.commitGrade()
                        model.finishActiveScrub()
                        if (it in setOf(WorkspaceMode.Transform, WorkspaceMode.Reframe, WorkspaceMode.SceneCamera, WorkspaceMode.Speed, WorkspaceMode.Transition, WorkspaceMode.Canvas, WorkspaceMode.Stabilize,
                                WorkspaceMode.Shape, WorkspaceMode.LayerMask, WorkspaceMode.Matte, WorkspaceMode.BackgroundRemoval)) {
                            model.holdTimelinePlayback()
                        }
                        if (it == WorkspaceMode.Transition) transitionCut = null
                    }
                    mode = it
                }
                if (showLayers && state.timeline != null) {
                    TimelineLayersSheet(model, focusedTrack, maxWidth, onSelect = { id ->
                        focusedTrack = id
                        clipSelection = null
                        model.selectLayer(id)
                    }, dismiss = { showLayers = false })
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    TextSelector(listOf(false, true), photoCutout,
                        { stringResource(if (it) R.string.cutout_title else R.string.color) }, true) {
                        model.commitGrade()
                        photoCutout = it
                    }
                }
                if (colorMode) colorActions()
            }
        }
    }
    Box(modifier.background(Background)) {
        Column(Modifier.fillMaxSize().then(if (editingCanvas) Modifier.imePadding() else Modifier)) {
            EditorHeader(source, model, onSettings, { gradeDialog = it }, openCanvas = if (hasVideo) {
                {
                    model.holdTimelinePlayback()
                    mode = WorkspaceMode.Canvas
                }
            } else null)
            EditorBody(Modifier.weight(1f).fillMaxWidth(), footer) { tablet ->
                val compact = compactColor && (maxWidth < 600.dp || LocalPhoneLandscape.current)
                if (compact && colorMode && canShowIntroduction && maskId == null && gradeDialog == null &&
                    state.ready && !state.playing && !state.importing && state.message == null && state.export == null &&
                    state.cubeExport == null && state.replacement == null && state.maskTracking == null && !showLayers &&
                    (!hasVideo || state.frameVisible) && model.canEditSelectedVisual()) {
                    CompactColorIntroduction(onSettings)
                }
                if (tablet != null) {
                    val rowsHeight = remember(state.timeline) {
                        state.timeline?.trackRows()?.filter { it.items.isNotEmpty() }
                            ?.sumOf { it.heightDp + 4 }?.toFloat() ?: 0f
                    }
                    TabletWorkspace(
                        tablet, maxWidth, maxHeight, video = hasVideo,
                        showTimelineForTool = (showsTimeline && mode != WorkspaceMode.Speed) ||
                            mode == WorkspaceMode.Text || editingLayerMask || editingSceneCamera,
                        rowsHeight = rowsHeight, scopes = colorMode && state.scopes,
                        preview = preview, transport = transport, timeline = { timelinePanel(it) },
                        scope = { Scopes(true) },
                        inspector = { bounds, panes -> Inspector(bounds, panes, compact = compact) }, footer = footer,
                    )
                } else {
                    var previewFraction by rememberSaveable(source.uri) { mutableFloatStateOf(.34f) }
                    val available = with(LocalDensity.current) { maxHeight.toPx() }.coerceAtLeast(1f)
                    val shortWindow = maxHeight < CompactColorMinimumHeight.dp
                    val reserve = if (showsTimeline) 256.dp else 225.dp
                    val maxPreview = if (shortWindow) 320.dp else (maxHeight - reserve).coerceAtLeast(108.dp)
                    val colorLayout = if (compact && colorMode && !shortWindow && !LocalPhoneLandscape.current) {
                        CompactColorLayout(maxHeight.value, hasVideo, state.scopes, expandedColor, tool == GradeTool.Curves)
                    } else null
                    val colorSize = colorLayout?.let { rememberColorSize(it) }
                    val picture = if (colorLayout != null && colorSize != null) colorLayout.preview(colorSize.size / colorLayout.available) else null
                    val previewHeight = picture?.value?.dp ?: (maxHeight * previewFraction).coerceIn(108.dp, minOf(maxPreview, 580.dp))
                    val resizeLabel = stringResource(R.string.workspace_resize_preview)
                    val shortScroll = key(source.uri, mode, inspectorTool, shortWindow) {
                        rememberScrollState(if (shortWindow && colorMode) shortGradeOffsets[tool.ordinal] else 0)
                    }
                    if (shortWindow && inspectorTool != null) {
                        LaunchedEffect(shortScroll, inspectorTool) {
                            snapshotFlow { shortScroll.value }.collect { shortGradeOffsets[inspectorTool.ordinal] = it }
                        }
                    }
                    val layout = if (shortWindow) Modifier.fillMaxSize().verticalScroll(shortScroll) else Modifier.fillMaxSize()
                    Column(layout) {
                        preview(Modifier.fillMaxWidth().height(previewHeight))
                        if (colorLayout != null && picture != null && colorSize != null) {
                            PaneDivider(R.string.color_resize, picture, colorSize)
                            if (colorLayout.dockScope) {
                                Box(Modifier.fillMaxWidth().height((ScopeChromeDp + CompactTraceHeight).dp)) {
                                    Scopes(true, compact = true)
                                }
                            }
                        } else Box(
                            Modifier.fillMaxWidth().height(14.dp)
                                .draggable(
                                    state = rememberDraggableState { delta ->
                                        previewFraction = (previewFraction + delta / available).coerceIn(.22f, .62f)
                                    },
                                    orientation = Orientation.Vertical,
                                )
                                .semantics {
                                    contentDescription = resizeLabel
                                    onClick {
                                        previewFraction = if (previewFraction < .44f) .48f else .34f
                                        true
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            HorizontalDivider(color = Outline.copy(alpha = .55f))
                            Spacer(Modifier.size(36.dp, 4.dp).background(Outline, RoundedCornerShape(2.dp)))
                        }
                        transport(!showsTimeline)
                        val controls = if (shortWindow) Modifier else Modifier.weight(1f)
                        Inspector(controls.fillMaxWidth(), compact = compact, scrollable = !shortWindow, colorLayout = colorLayout)
                    }
                }
            }
        }
        if (typing != null) {
            // Only the dock follows the IME. Changing the viewer bounds can leave a paused
            // SurfaceView showing a frame laid out for the old size.
            TextInputDock(model, typing, finishTyping, Modifier.align(Alignment.BottomCenter).imePadding())
        }
    }
}

@Composable
internal fun GradeToolPage(
    state: SaveableStateHolder, tool: GradeTool, modifier: Modifier, scrollable: Boolean, content: @Composable () -> Unit,
) {
    state.SaveableStateProvider(tool.name) {
        val scroll = rememberScrollState()
        Column(if (scrollable) modifier.verticalScroll(scroll) else modifier) { content() }
    }
}

@UnstableApi
@Composable
private fun EditorHeader(
    source: EditorSource, model: EditorModel, onSettings: () -> Unit,
    showGradeDialog: (GradeDialog) -> Unit, openCanvas: (() -> Unit)?,
) {
    val state = model.state
    val ready = state.ready && !state.importing
    var options by remember { mutableStateOf(false) }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    val undo = stringResource(R.string.undo)
    val redo = stringResource(R.string.redo)
    Row(
        Modifier.fillMaxWidth().padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EditorIconButton(
            WorkspaceGlyphKind.Back, stringResource(R.string.back_home), !state.importing, model::closeClip,
        )
        Text(
            source.name,
            Modifier.weight(1f).padding(end = 2.dp),
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            style = MaterialTheme.typography.titleSmall,
        )
        EditorIconButton(WorkspaceGlyphKind.Undo, undo, ready && state.canUndo, model::undoGrade)
        EditorIconButton(WorkspaceGlyphKind.Redo, redo, ready && state.canRedo, model::redoGrade)
        Box {
            EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.project_options), true, { options = true })
            GradeLabMenu(expanded = options, onDismissRequest = { options = false }) {
                GradeLabMenuItem(text = { Text(stringResource(R.string.settings)) },
                    onClick = { options = false; onSettings() })
                if (openCanvas != null) {
                    GradeLabMenuItem(text = { Text(stringResource(R.string.canvas_tool)) }, enabled = ready,
                        onClick = {
                            options = false
                            openCanvas()
                        })
                }
                GradeLabMenuItem(text = { Text(stringResource(R.string.workspace_source_info)) },
                    onClick = {
                        options = false
                        if (source.kind == MediaKind.Video) model.holdTimelinePlayback()
                        showInfo = true
                    })
                GradeLabMenuDivider()
                GradeActionItems(model, { options = false }, showGradeDialog)
            }
        }
        val canExport = state.canExportProject
        Box(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                .clickable(enabled = canExport, role = Role.Button, onClick = model::showExportOptions),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.export),
                Modifier.background(if (canExport) Accent else Panel, RoundedCornerShape(9.dp))
                    .padding(horizontal = 13.dp, vertical = 7.dp),
                color = if (canExport) Background else TextSecondary,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
    if (showInfo && source.kind == MediaKind.Photo) {
        PhotoSourceInfo(source, state.photoSize) { showInfo = false }
    } else if (showInfo) {
        val timeline = state.timeline
        val selected = state.selectedClip?.let { timeline?.findClip(it)?.item?.clip }
        val clip = selected ?: timeline?.editingPosition(state.playheadMs, null)?.clip
        val asset = clip?.assetId?.let(state.assets::get)
        if (asset != null && asset.type in setOf(TimelineMedia.Footage, TimelineMedia.Overlay)) {
            VideoSourceInfo(asset, state.previewToneMapped, model::videoMetadata,
                timeline?.decodeAppleLog != false, model::setAppleLogDecoding) { showInfo = false }
        } else {
            val size = asset?.let { ExportDimensions(it.width, it.height) } ?: state.photoSize
            AlertDialog(
                onDismissRequest = { showInfo = false },
                title = { Text(stringResource(R.string.workspace_source_info)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(asset?.name ?: source.name)
                        size?.let { Text(stringResource(R.string.export_dimensions, it.width, it.height)) }
                        asset?.let { Text(stringResource(R.string.timeline_duration, durationLabel(it.durationMs))) }
                    }
                },
                confirmButton = { TextButton(onClick = { showInfo = false }) { Text(stringResource(R.string.done)) } },
            )
        }
    }
}

@SuppressLint("InflateParams") // Compose measures and lays out the PlayerView root.
@UnstableApi
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ClipPreview(
    model: EditorModel,
    onImport: () -> Unit,
    editingMask: Boolean,
    adjustingFrame: Boolean,
    editingText: Boolean,
    modifier: Modifier,
    showCanvasEdge: Boolean = false,
    showCameraFrame: Boolean = false,
    editingShape: Boolean = false,
    editingLayerMask: Boolean = false,
    editingCutout: Boolean = false,
    relight: RelightWorkspace? = null,
    showingReframeSource: Boolean = false,
    pickingReframeFocus: Boolean = false,
    finishReframeFocus: () -> Unit = {},
    graphicTracking: GraphicTrackingWorkspace? = null,
    showReframeResult: () -> Unit = {},
) {
    val state = model.state
    val player = model.player
    val photo = model.photoPreview
    val scopes = model.scopeFeed
    val label = stringResource(R.string.preview)
    val canvas = state.videoCanvas
    val canvasAspect = canvas?.let { it.width.toFloat() / it.height }
    val camera = state.timeline?.sceneCameraAt(state.playheadMs) ?: SceneCamera.Default
    val scrubSource = remember(state.timeline, state.videoCanvas, state.assets, state.viewport, state.scopeDisplay, state.maskMatte) {
        state.scrubSource()
    }
    val prepare = state.frameVisible && !state.playing && state.export == null && !state.importing && !state.playbackFailed
    LaunchedEffect(model, scrubSource, prepare, if (prepare) state.playheadMs / 4_000L else null) {
        if (prepare || scrubSource == null) model.prepareScrubFrames(scrubSource)
    }
    BoxWithConstraints(
        modifier.background(PreviewSurround)
            .inspectPicture(model, canvasAspect ?: photo?.let { it.width.toFloat() / it.height },
                state.ready && !adjustingFrame && !editingText && !editingShape && !showingReframeSource &&
                    !editingLayerMask && !showCameraFrame && state.export == null)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (player != null && !state.playbackFailed) {
            val aspect = canvasAspect ?: 16f / 9f
            val fitted = MaskRect(0f, 0f, maxWidth.value, maxHeight.value).fit(aspect)
            // A paused composition may have no frame to replay after SurfaceView reallocates
            // its buffers. Keep the buffer stable across phone tool changes and divider drags.
            val buffer = if (LocalPhoneLandscape.current && canvas != null) {
                val window = LocalConfiguration.current
                val bounds = MaskRect(0f, 0f, window.screenWidthDp * .7f, window.screenHeightDp.toFloat()).fit(aspect)
                val limit = with(LocalDensity.current) { maxOf(bounds.width, bounds.height).dp.roundToPx() }
                previewDimensions(canvas.width, canvas.height, limit)
            } else null
            key(canvas?.width, canvas?.height, buffer) {
                // A paused player's last frame belongs to the previous SurfaceView. On a
                // new view (including rotation), render the playhead again. Capture this
                // only at attachment so the first frame of a new player cannot restart it.
                val reattaching = remember(player) {
                    state.frameVisible && (!state.playing || state.timelineVideoColor?.composite == true ||
                        (state.durationMs > 0 && state.playheadMs >= state.durationMs - 1))
                }
                if (reattaching) {
                    LaunchedEffect(player) { model.reattachVideoPreview(player) }
                } else if (buffer == null) {
                    // A fresh multi-input player is already rendering its first frame.
                    // Seeking again during startup can leave a secondary input buffering.
                    var previousSize by remember(player) { mutableStateOf(fitted) }
                    LaunchedEffect(player, fitted.width, fitted.height) {
                        val resized = previousSize.width != fitted.width || previousSize.height != fitted.height
                        previousSize = fitted
                        if (!resized && state.timelineVideoColor?.composite == true) return@LaunchedEffect
                        delay(120)
                        model.redrawResizedPreview(player)
                    }
                }
                AndroidView(
                    modifier = Modifier.size(fitted.width.dp, fitted.height.dp),
                    factory = { context ->
                        (LayoutInflater.from(context).inflate(R.layout.video_preview, null) as PlayerView).also {
                            if (buffer != null) {
                                (it.videoSurfaceView as? SurfaceView)?.holder?.setFixedSize(buffer.width, buffer.height)
                            }
                            if (Build.VERSION.SDK_INT == 34) it.setEnableComposeSurfaceSyncWorkaround(true)
                        }
                    },
                    update = { if (it.player !== player) it.player = player },
                    onRelease = { it.player = null },
                )
            }
            if (scrubSource != null && !state.playing && state.frameVisible) {
                Canvas(Modifier.size(fitted.width.dp, fitted.height.dp)) {
                    model.scrubImage?.let { image ->
                        drawImage(image, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    }
                }
            }
            if (showCameraFrame && state.frameVisible) {
                val width = camera[SceneCameraField.Width]
                val height = camera[SceneCameraField.Height]
                if (width < 1f || height < 1f) {
                    Box(Modifier.size((fitted.width * width).dp, (fitted.height * height).dp)
                        .border(1.dp, Accent.copy(alpha = .8f)))
                }
            }
            if (showCanvasEdge && state.frameVisible) {
                Box(Modifier.size(fitted.width.dp, fitted.height.dp).border(1.dp, TextSecondary.copy(alpha = .65f)))
            }
        }
        if (photo != null && scopes != null && !state.playbackFailed) {
            key(photo) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        PhotoPreviewView(context, model.looks, photo, scopes) { model.photoFrame(photo, it) }
                    },
                    update = {
                        it.show(
                            if (state.comparing) GradeSettings() else state.grade.withCutoutMatte(model.showCutoutMatte),
                            state.scopes,
                            editingMask && state.maskMatte && !state.comparing,
                            state.viewport,
                            state.scopeDisplay,
                            model.stackMaskId,
                        )
                    },
                    onRelease = { it.onPause() },
                )
            }
        }
        val position = state.timeline?.editingPosition(state.playheadMs, state.selectedClip)
        val clip = position?.clip
        val mask = state.grade.maskAt(model.stackMaskId)?.resolvedAt(position?.sourceMs ?: 0)
        val sampling = model.sampleTarget
        val brush = model.cutoutBrush
        val painting = editingCutout && brush != null && !state.playing
        if ((sampling != null || (editingMask && mask != null) || (editingCutout && model.drawingCutout) || painting) && state.frameVisible &&
            !state.comparing && !state.playbackFailed && !state.importing) {
            val asset = clip?.let { state.assets[it.assetId] }
            val layout = when {
                photo != null -> MaskPreviewLayout(
                    photo.width.toFloat() / photo.height,
                    placement = ClipPlacement.Identity.zoomed(state.viewport),
                )
                canvasAspect != null && clip != null && asset != null -> {
                    val aspect = asset.width.toFloat() / asset.height
                    val framing = camera.project(clip.cameraDepth)
                        .placement(clip.picturePlacement(position.localMs, aspect, canvasAspect), canvasAspect)
                    val stabilization = clip.stabilization?.takeIf { it.enabled && it.covers(clip) && model.stabilizationBefore != clip.id }
                    val correction = stabilization?.at(position.sourceMs)
                    val placement = correction?.let { framing.relightPlacement(it, aspect) } ?: framing
                    MaskPreviewLayout(canvasAspect, placement = placement.zoomed(state.viewport))
                }
                else -> null
            }
            if (layout != null) {
                if (sampling != null) {
                    val hint = stringResource(R.string.grade_sample_hint)
                    Box(Modifier.fillMaxSize().semantics { contentDescription = hint }.pointerInput(sampling, layout) {
                        detectTapGestures { tap ->
                            val image = layout.project(size.width.toFloat(), size.height.toFloat())
                            val screen = MaskUv(tap.x, tap.y)
                            if (image.contains(screen)) model.sampleGradeColor(image.toSource(screen))
                        }
                    }, contentAlignment = Alignment.TopCenter) {
                        Text(hint, Modifier.padding(8.dp).background(Viewer, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                            color = TextPrimary, style = MaterialTheme.typography.labelMedium)
                    }
                } else if (editingCutout && model.drawingCutout) {
                    FreehandMaskOverlay(state.selectedClip, layout, model::finishCutoutOutline)
                } else if (painting) {
                    val tint = if (brush == CutoutBrush.Add) Accent else MaterialTheme.colorScheme.error
                    FreehandMaskOverlay(Triple(state.selectedClip, state.playheadMs, brush), layout, model::paintCutout,
                        brushRadius = model.cutoutBrushRadius, tint = tint, labelId = brush.label)
                } else if (editingMask) {
                    val draft = model.maskOutlineDraft?.takeIf { !it.layer && it.clipId == state.selectedClip }
                    if (draft != null) MaskOutlineOverlay(model, draft, layout)
                    else if (mask != null && model.showMaskOverlay) MaskPreviewOverlay(model, mask, layout)
                }
            }
        }
        if (relight != null && position != null && canvasAspect != null && state.frameVisible &&
            state.ready && !state.playing && !state.comparing && !state.importing && !state.playbackFailed &&
            clip != null && clip.id == state.selectedClip && state.grade.relight.lights.isNotEmpty()) {
            val asset = state.assets[clip.assetId]
            if (asset != null && (asset.type == TimelineMedia.Footage || asset.type == TimelineMedia.Overlay)) {
                val aspect = asset.width.toFloat() / asset.height
                val framing = camera.project(clip.cameraDepth)
                        .placement(clip.picturePlacement(position.localMs, aspect, canvasAspect), canvasAspect)
                val correction = clip.stabilization?.takeIf { it.enabled && it.covers(clip) }?.at(position.sourceMs)
                val placement = (correction?.let { framing.relightPlacement(it, aspect) } ?: framing)
                    .zoomed(state.viewport)
                RelightOverlay(model, clip.id, MaskPreviewLayout(canvasAspect, placement = placement),
                    state.grade.relight.lights, relight.selected(state.grade.relight),
                    enabled = state.export == null && state.maskTracking == null && model.relightProgress == null &&
                        model.canEditSelectedVisual(), select = relight::adjust)
            }
        }
        if (adjustingFrame && state.frameVisible && state.ready && !state.importing && !state.playing && !state.comparing &&
            position != null && canvasAspect != null && model.canEditSelectedVisual()) {
            val asset = state.assets[position.clip.assetId]
            if (asset != null && state.selectedClip == position.clip.id) {
                val projection = camera.project(position.clip.cameraDepth)
                val framing = position.clip.framingAt(position.localMs).copy(camera = projection)
                val inputAspect = if (position.clip.reframe == null) asset.width.toFloat() / asset.height else canvasAspect
                if (projection.opacity > 0f) {
                    FramingDragOverlay(model, position.clip.id, canvasAspect, inputAspect, framing, state.viewport)
                }
            }
        }
        if (editingText && state.frameVisible && !state.playing && !state.comparing && !state.playbackFailed) {
            val selected = state.selectedClip?.let { state.timeline?.findClip(it)?.item }
            if (selected?.clip?.textLayer != null && selected.contains(state.playheadMs) &&
                canvas != null && model.canEditText(selected.clip.id)) {
                TextPreviewOverlay(model, selected, canvas, state.viewport, camera.project(selected.clip.cameraDepth))
            }
        }
        if ((editingShape || editingLayerMask) && state.ready && state.frameVisible &&
            !state.playing && !state.importing && !state.comparing && !state.playbackFailed && canvasAspect != null) {
            val selected = state.selectedClip?.let { state.timeline?.findClip(it)?.item }
            if (selected != null && selected.contains(state.playheadMs) && model.canEditCompositing(selected.clip.id)) {
                val local = state.playheadMs - selected.timeMs
                val selectedClip = selected.clip
                if (editingShape) selectedClip.shapeAt(local)?.let { shape ->
                    val projection = camera.project(selectedClip.cameraDepth)
                    val layout = MaskPreviewLayout(canvasAspect,
                        placement = projection.placement(ClipPlacement.Identity, canvasAspect).zoomed(state.viewport))
                    if (projection.opacity > 0f) ShapeInteractionOverlay(model, selectedClip.id, shape, layout)
                }
                if (editingLayerMask) {
                    val asset = state.assets[selectedClip.assetId]
                    val layerMask = selectedClip.layerMaskAt(local)
                    val draft = model.maskOutlineDraft?.takeIf { it.layer && it.clipId == selectedClip.id }
                    if ((layerMask?.enabled == true || draft != null) && asset != null) {
                        val aspect = asset.width.toFloat() / asset.height
                        val framing = camera.project(selectedClip.cameraDepth)
                            .placement(selectedClip.picturePlacement(local, aspect, canvasAspect), canvasAspect)
                        val correction = selectedClip.stabilization?.takeIf { it.enabled && it.covers(selectedClip) }
                            ?.at(selectedClip.sourceTimeAt(local))
                        val layout = MaskPreviewLayout(canvasAspect,
                            placement = (correction?.let { framing.relightPlacement(it, aspect) } ?: framing)
                                .zoomed(state.viewport))
                        if (draft != null) MaskOutlineOverlay(model, draft, layout)
                        else if (layerMask?.kind == LayerMaskKind.Freehand) MaskPreviewOverlay(
                            model, layerMask.geometry(), layout, selectedClip.id, layerMask.lockAspect,
                        ) else if (layerMask != null) LayerMaskInteractionOverlay(model, selectedClip.id, layerMask, layout)
                    }
                }
            }
        }
        val sourceAsset = clip?.let { state.assets[it.assetId] }
        val sourceVisible = showingReframeSource && !state.playing && !state.comparing && !state.importing &&
            !state.playbackFailed && position != null && position.clip.id == state.selectedClip &&
            position.clip.reframe != null && sourceAsset != null && canvasAspect != null
        if (sourceVisible) {
            val tracking = graphicTracking?.picking?.let { target ->
                val request: (MaskUv) -> Unit = { point ->
                    graphicTracking.picking = null
                    model.trackGraphic(position.clip.id, target, point) {
                        graphicTracking.offsetTarget = target
                        showReframeResult()
                    }
                }
                request
            }
            ReframeViewfinder(model, position, sourceAsset, canvasAspect, pickingReframeFocus, finishReframeFocus, tracking)
        } else if (!showingReframeSource && canvasAspect != null && state.frameVisible && state.ready &&
            !state.comparing && !state.playing && state.export == null && !state.importing && state.maskTracking == null) {
            val sourceId = state.selectedClip
            val targetId = graphicTracking?.offsetTarget
            if (sourceId != null && targetId != null) {
                TrackedGraphicOverlay(model, sourceId, targetId, canvasAspect, state.viewport)
            }
        }
        when {
            state.playbackFailed -> Column(
                Modifier.padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(if (photo != null) R.string.photo_preview_failed else R.string.playback_failed), textAlign = TextAlign.Center)
                if (state.timeline != null) {
                    TextButton(onClick = model::retryVideoPreview, enabled = !state.importing) {
                        Text(stringResource(R.string.retry_video_preview))
                    }
                }
                TextButton(onClick = onImport, enabled = !state.importing) {
                    Text(stringResource(R.string.choose_another))
                }
            }
            !state.frameVisible && !sourceVisible -> LoadingIndicator(Modifier.size(42.dp))
        }
    }
}

@Composable
internal fun EditorIconButton(kind: WorkspaceGlyphKind, label: String, enabled: Boolean, action: () -> Unit) {
    IconButton(
        onClick = action, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = label },
    ) {
        val tint = if (enabled && kind == WorkspaceGlyphKind.Delete) Destructive else LocalContentColor.current
        WorkspaceGlyph(kind, tint, Modifier.size(19.dp))
    }
}

@UnstableApi
@Composable
private fun Transport(
    model: EditorModel,
    showScrubber: Boolean,
    media: TimelineMediaActions,
    snap: Boolean,
    addText: (String?) -> Unit,
    addShape: (String?) -> Unit,
    addTransition: () -> Unit,
    clipAction: (LayerSelection, ClipAction) -> Unit,
    frameStep: Int,
    selectingClips: Boolean,
    toggleClipSelection: (() -> Unit)?,
    collapseScrubber: Boolean = false,
    expandedActions: Boolean = false,
) {
    val state = model.state
    val enabled = state.ready && !state.importing
    val positionLabel = stringResource(R.string.scrub)
    var scrubberExpanded by rememberSaveable(collapseScrubber) { mutableStateOf(false) }
    val scrubberVisible = showScrubber && (!collapseScrubber || scrubberExpanded)
    var drag by remember(model.player) { mutableStateOf(false) }
    DisposableEffect(model.player, scrubberVisible) {
        onDispose {
            if (drag) {
                model.finishActiveScrub()
                drag = false
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val previousLabel = if (frameStep == 1) stringResource(R.string.workspace_previous_frame)
            else stringResource(R.string.timeline_step_back, frameStep)
        EditorIconButton(WorkspaceGlyphKind.PreviousFrame, previousLabel, enabled && !drag) {
            model.stepFrame(-1, frameStep)
        }
        IconButton(onClick = model::togglePlayback, enabled = enabled && !drag, modifier = Modifier.size(48.dp)) {
            if (state.playing) {
                val label = stringResource(R.string.pause)
                val tint = LocalContentColor.current
                Canvas(Modifier.size(18.dp).semantics { contentDescription = label }) {
                    val inset = size.width * .22f
                    val width = size.width * .17f
                    val bar = Size(width, size.height * .66f)
                    drawRoundRect(tint, Offset(inset, size.height * .17f), bar, CornerRadius(1.dp.toPx()))
                    drawRoundRect(tint, Offset(size.width - inset - width, size.height * .17f), bar, CornerRadius(1.dp.toPx()))
                }
            } else {
                Icon(Icons.Default.PlayArrow, stringResource(R.string.play), Modifier.size(23.dp))
            }
        }
        val nextLabel = if (frameStep == 1) stringResource(R.string.workspace_next_frame)
            else stringResource(R.string.timeline_step_forward, frameStep)
        EditorIconButton(WorkspaceGlyphKind.NextFrame, nextLabel, enabled && !drag) {
            model.stepFrame(1, frameStep)
        }
        val fps = state.videoCanvas?.exportFps
        val duration = remember(state.durationMs, fps, java.util.Locale.getDefault()) {
            editorTimecode(state.durationMs, fps)
        }
        val toggleScrubber = if (showScrubber && collapseScrubber) {
            val action = stringResource(if (scrubberExpanded) R.string.mask_hide_scrubber else R.string.mask_show_scrubber)
            Modifier.heightIn(min = 48.dp)
                .clickable(enabled = enabled, onClickLabel = action, role = Role.Button) { scrubberExpanded = !scrubberExpanded }
        } else Modifier
        BoxWithConstraints(Modifier.weight(1f).then(toggleScrubber).padding(start = 5.dp),
            contentAlignment = Alignment.CenterStart) {
            val time = editorTimecode(model.scrubPosition ?: state.playheadMs, fps)
            val stackTimecodes = maxWidth < (128 * LocalDensity.current.fontScale).dp
            Text(
                buildAnnotatedString {
                    append(time)
                    withStyle(SpanStyle(color = TextSecondary)) { append(if (stackTimecodes) "\n$duration" else " / $duration") }
                },
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = if (stackTimecodes) 2 else 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp, stepSize = .5.sp),
            )
        }
        TimelineActionsMenu(model, media, snap, enabled = !drag && !state.importing,
            addText = addText, addShape = addShape, addTransition = addTransition, clipAction = clipAction,
            selectingClips = selectingClips, toggleClipSelection = toggleClipSelection,
            expandedActions = expandedActions)
    }
    if (scrubberVisible) {
        EditorSlider(
            value = (model.scrubPosition ?: state.playheadMs).toFloat(),
            onValueChange = {
                if (!drag) {
                    drag = true
                    model.beginScrub()
                }
                model.scrubTo(it.roundToLong())
            },
            onValueChangeFinished = {
                model.finishActiveScrub()
                drag = false
            },
            valueRange = 0f..state.durationMs.coerceAtLeast(1).toFloat(),
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).semantics { contentDescription = positionLabel },
        )
    }
}

@UnstableApi
@Composable
private fun ViewerOptions(
    model: EditorModel, showScopes: Boolean, maskDrawing: Boolean, expandedColor: Boolean, restoreColor: () -> Unit,
) {
    val outline = model.maskOutlineDraft.takeIf { maskDrawing }
    if (outline != null) {
        Row(
            Modifier.fillMaxWidth().background(Viewer).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.mask_draw_outline), Modifier.weight(1f).padding(start = 8.dp),
                color = TextSecondary, style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = model::abortMaskOutline) { Text(stringResource(R.string.cancel)) }
            TextButton(onClick = { model.finishMaskOutline() }, enabled = outline.points.size >= 3) {
                Text(stringResource(R.string.done))
            }
        }
        return
    }
    val state = model.state
    val enabled = state.ready && !state.importing
    val hasAppleLog = remember(state.assets) { state.assets.values.any { it.appleLog != null } }
    val log = if (hasAppleLog && state.timeline?.decodeAppleLog != false) {
        state.timeline?.editingPosition(state.playheadMs, null)?.clip?.assetId?.let { state.assets[it]?.appleLog }
    } else null
    var zoomMenu by remember { mutableStateOf(false) }
    val compareLabel = stringResource(if (state.comparing) R.string.original else R.string.compare)
    val compareStatus = stringResource(if (state.comparing) R.string.original else R.string.graded_preview)
    val zoomLabel = stringResource(R.string.workspace_preview_zoom, state.viewport.percent)
    val zoomDescription = stringResource(R.string.workspace_preview_zoom_description, zoomLabel)
    val comparePress = remember { MutableInteractionSource() }
    val comparePressed by comparePress.collectIsPressedAsState()
    LaunchedEffect(comparePressed, enabled) {
        if (!comparePressed || !enabled) model.setCompareHeld(false)
    }
    DisposableEffect(model) { onDispose { model.setCompareHeld(false) } }
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color(0xFF060708))) {
        val fontScale = LocalDensity.current.fontScale
        val labelsFit = maxWidth >= 332.dp && fontScale <= 1.35f
        val rangeFits = maxWidth >= 300.dp && fontScale <= 1.35f
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                ViewerAction(
                    WorkspaceGlyphKind.Fit, zoomLabel,
                    Modifier.clickable(enabled = enabled, role = Role.Button) { zoomMenu = true }
                        .semantics { contentDescription = zoomDescription },
                    enabled = enabled, showLabel = labelsFit, dropdown = labelsFit,
                )
                GradeLabMenu(expanded = zoomMenu, onDismissRequest = { zoomMenu = false }) {
                    for (percent in PreviewZoomLevels) {
                        GradeLabMenuItem(
                            text = { Text(stringResource(if (percent == 100) R.string.workspace_preview_fit
                                else R.string.workspace_preview_zoom, percent)) },
                            checked = percent == state.viewport.percent,
                            onClick = {
                                zoomMenu = false
                                model.setInspectionZoom(percent)
                            },
                        )
                    }
                }
            }
            val previewLabel = if (log != null) log.label else if (state.timelineVideoColor?.containsHdr == true) {
                if (state.previewToneMapped) R.string.video_preview_sdr else R.string.video_preview_hdr
            } else null
            if (previewLabel != null && state.frameVisible && rangeFits) {
                Text(
                    stringResource(previewLabel),
                    Modifier.weight(1f).padding(start = 4.dp), color = if (log != null) Accent else TextSecondary,
                    style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            } else Spacer(Modifier.weight(1f))
            if (showScopes) {
                ViewerAction(
                    WorkspaceGlyphKind.Scopes, stringResource(R.string.scopes),
                    Modifier.toggleable(state.scopes && !expandedColor, enabled = enabled, role = Role.Switch) {
                        if (expandedColor) {
                            restoreColor()
                            if (!state.scopes) model.toggleScopes()
                        } else model.toggleScopes()
                    },
                    enabled = enabled, active = state.scopes && !expandedColor, showLabel = labelsFit,
                )
            }
            ViewerAction(
                WorkspaceGlyphKind.Compare, compareLabel,
                Modifier.combinedClickable(
                    interactionSource = comparePress,
                    enabled = enabled,
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.workspace_hold_compare),
                    onLongClick = {
                        if (comparePressed) model.setCompareHeld(true) else model.toggleCompare()
                    },
                    onClick = model::toggleCompare,
                ).semantics {
                    selected = state.comparing
                    stateDescription = compareStatus
                },
                enabled = enabled, active = state.comparing, showLabel = labelsFit,
            )
        }
    }
}

@Composable
private fun ViewerAction(
    glyph: WorkspaceGlyphKind,
    label: String,
    modifier: Modifier,
    enabled: Boolean,
    active: Boolean = false,
    showLabel: Boolean = true,
    dropdown: Boolean = false,
) {
    val tint = when {
        !enabled -> TextSecondary.copy(alpha = .4f)
        active -> Accent
        else -> TextSecondary
    }
    Row(
        Modifier.widthIn(min = 48.dp).heightIn(min = if (LocalPhoneLandscape.current) PhoneViewerDp.dp else 48.dp).then(modifier)
            .then(if (showLabel) Modifier else Modifier.semantics { contentDescription = label })
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        WorkspaceGlyph(glyph, tint, Modifier.size(17.dp))
        if (showLabel) Text(label, color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        if (dropdown) WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, tint, Modifier.size(12.dp))
    }
}

@UnstableApi
@Composable
private fun GradePanel(
    model: EditorModel,
    tool: GradeTool,
    adjustment: Adjustment,
    onTool: (GradeTool) -> Unit,
    onAdjustment: (Adjustment) -> Unit,
    onImportLook: () -> Unit,
    compact: Boolean,
    relight: RelightWorkspace,
    match: ShotMatchSession,
) {
    val state = model.state
    val enabled = state.ready && !state.importing && model.canEditSelectedVisual()
    val grade = state.grade
    val usesParameter = tool == GradeTool.Light || tool == GradeTool.Color
    val tools = GradeTool.entries.filter { !it.timelineOnly || state.source?.kind == MediaKind.Video }
    val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
    val tracks = clip?.animation?.tracks.orEmpty()
    val parameterValue = grade[adjustment]
    val chooseTool = { option: GradeTool ->
        model.commitGrade()
        onTool(option)
    }
    val parameters = Adjustment.entries.filter { it.tool == tool }
    val chooseParameter = { option: Adjustment ->
        model.commitGrade()
        onAdjustment(option)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (!compact) {
            GradeChoiceStrip(tools, tool, { it.label }, icon = { it.icon },
                animated = { group -> tracks.keys.any { it.gradeTool == group } }, choose = chooseTool)
        }
        if (tool != GradeTool.CinemaDNA && tool != GradeTool.Skin && tool != GradeTool.Palette &&
            tool != GradeTool.Layers && tool != GradeTool.Scene && tool != GradeTool.FilmLab) KeyframeSection(model, enabled, compact)
        if (!compact && usesParameter) {
            key(tool) {
                GradeChoiceStrip(parameters, adjustment, { it.label }, enabled,
                    animated = { it in tracks }, choose = chooseParameter)
            }
        }

        if (tool == GradeTool.Layers || tool == GradeTool.Scene || tool == GradeTool.FilmLab) {
            key(state.source?.uri, state.selectedClip, tool) {
                when (tool) {
                    GradeTool.Layers -> AdjustmentLayersPanel(model, enabled)
                    GradeTool.Scene -> SceneConsistencyPanel(model, enabled)
                    else -> FilmLabPanel(model, enabled)
                }
            }
        } else if (tool == GradeTool.Skin) {
            SkinProtectionPanel(grade.skinProtection, enabled, model::setSkinProtection, model::commitGrade)
        } else if (tool == GradeTool.Palette) {
            key(state.source?.uri, state.selectedClip) {
                PalettePanel(grade.palette, enabled, model::samplePalette, model::setPalette, model::commitGrade)
            }
        } else if (tool == GradeTool.CinemaDNA) {
            key(state.source?.uri, state.selectedClip) { CinemaDNAPanel(model, enabled) }
        } else if (tool == GradeTool.Balance) {
            BalancePanel(model, grade.adjustments, enabled) { it }
        } else if (tool == GradeTool.Relight) {
            RelightPanel(model, enabled, relight)
        } else if (tool == GradeTool.Match) {
            ShotMatchPanel(model, enabled, match)
        } else if (tool == GradeTool.Warper) {
            ColorWarperPanel(model, enabled)
        } else if (tool == GradeTool.Effects || tool == GradeTool.Noise || tool == GradeTool.Vignette) {
            FinishingPanel(model, tool, enabled)
        } else if (tool == GradeTool.Local) {
            MaskPanel(model, grade.localMask, enabled)
        } else if (tool.advanced != null) {
            AdvancedPanel(model, grade.advanced, tool.advanced, enabled)
        } else if (tool == GradeTool.Looks) {
            LooksPanel(model, enabled, onImportLook)
        } else {
            AnimatedGradeSlider(
                model = model,
                property = adjustment,
                value = parameterValue,
                range = -adjustment.limit..adjustment.limit,
                format = adjustment.valueFormat,
                enabled = enabled,
                onValue = { model.adjust(adjustment, it) },
                spectrum = GradeSpectra.forAdjustment(adjustment),
            )
        }
    }
}

@Composable
internal fun <T> Selector(options: List<T>, selected: T, label: (T) -> Int, enabled: Boolean, choose: (T) -> Unit) {
    TextSelector(options, selected, { stringResource(label(it)) }, enabled, choose = choose)
}

@Composable
internal fun <T> TextSelector(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    enabled: Boolean,
    premium: (T) -> Boolean = { isProChoice(it) },
    choose: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled, contentPadding = PaddingValues(horizontal = 4.dp)) {
            Text(label(selected), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (premium(selected)) ProBadge(Modifier.padding(start = 5.dp))
            Spacer(Modifier.width(4.dp))
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, Modifier.size(20.dp))
        }
        GradeLabMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (option in options) {
                GradeLabMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label(option), Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (premium(option)) ProBadge(Modifier.padding(start = 6.dp))
                        }
                    },
                    onClick = {
                        expanded = false
                        choose(option)
                    },
                    checked = option == selected,
                )
            }
        }
    }
}


@UnstableApi
@Composable
internal fun BalancePanel(
    model: EditorModel,
    values: Map<Adjustment, Float>,
    enabled: Boolean,
    property: (Adjustment) -> GradeProperty,
) {
    var tone by rememberSaveable { mutableStateOf(WheelRange.Midtones) }
    GradeChoiceStrip(balanceRanges.keys.toList(), tone, { it.label }, enabled) {
        model.commitGrade()
        tone = it
    }
    for (axis in balanceRanges.getValue(tone)) {
        key(axis) {
            val control = property(axis)
            AnimatedGradeSlider(model, control, values[axis] ?: 0f, -axis.limit..axis.limit,
                axis.valueFormat, enabled, { model.adjust(control, it) }, GradeSpectra.forAdjustment(axis))
        }
    }
}
