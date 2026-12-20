package com.aftab.gradelab.camera

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aftab.gradelab.R
import com.aftab.gradelab.editor.BundledLook
import com.aftab.gradelab.editor.CameraTake
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.ImportedLook
import com.aftab.gradelab.editor.Look
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.LookSelection
import com.aftab.gradelab.editor.LookWorkingSpace
import com.aftab.gradelab.editor.ScopeFeed
import com.aftab.gradelab.editor.ScopeFrame
import com.aftab.gradelab.editor.WorkspaceGlyph
import com.aftab.gradelab.editor.WorkspaceGlyphKind
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RecordRed = Color(0xFFFF535E)

@Composable
internal fun CameraWorkspace(activity: ComponentActivity, model: EditorModel, close: () -> Unit) {
    val context = activity.applicationContext
    val scope = rememberCoroutineScope()
    val lookLibrary = remember(context) { LookLibrary(context) }
    val looks by produceState(emptyList<CameraLook>(), lookLibrary) {
        value = withContext(Dispatchers.IO) {
            lookLibrary.bundled.filter { it.input == LookWorkingSpace }.map { CameraLook(it.look, it.name) } +
                lookLibrary.listImported().map { CameraLook(it.look, it.name) }
        }
    }
    var lookKey by rememberSaveable { mutableStateOf<String?>(null) }
    val look = remember(lookKey) { decodeCameraLook(lookKey) }
    var intensity by rememberSaveable { mutableIntStateOf(100) }
    var pro by rememberSaveable { mutableStateOf(false) }
    var guides by remember { mutableStateOf(CameraGuides()) }
    var scopeExpanded by rememberSaveable { mutableStateOf(false) }
    var clean by rememberSaveable { mutableStateOf(false) }
    var formatRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var quality by rememberSaveable { mutableStateOf(CameraQuality.High) }
    var angleMode by rememberSaveable { mutableStateOf(false) }
    var relativeAngle by rememberSaveable { mutableStateOf<Int?>(null) }
    var flicker by rememberSaveable { mutableStateOf<Int?>(null) }
    var saturation by rememberSaveable { mutableIntStateOf(0) }
    var vibrance by rememberSaveable { mutableIntStateOf(0) }
    var guidesOpen by remember { mutableStateOf(false) }
    var lensOpen by remember { mutableStateOf(false) }
    var formatOpen by remember { mutableStateOf(false) }
    var storageOpen by remember { mutableStateOf(false) }
    var heatOpen by remember { mutableStateOf(false) }
    var savingTake by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val micReading = remember { mutableStateOf<CameraMicReading?>(null) }
    var micRouteChanged by remember { mutableStateOf(false) }
    val micRoute = remember { mutableStateOf<Int?>(null) }
    val scopeFrame = remember { mutableStateOf<ScopeFrame?>(null) }
    val scopes = remember {
        val main = Handler(Looper.getMainLooper())
        ScopeFeed(onFrame = { frame -> main.post { scopeFrame.value = frame } }, onVideoColor = { _, _ -> })
    }
    var front by rememberSaveable { mutableStateOf(false) }
    var muteMic by rememberSaveable { mutableStateOf(false) }
    var requestedCamera by rememberSaveable { mutableStateOf(false) }
    var cameraGranted by remember { mutableStateOf(context.hasPermission(Manifest.permission.CAMERA)) }
    var micGranted by remember { mutableStateOf(context.hasPermission(Manifest.permission.RECORD_AUDIO)) }
    var micDenied by remember { mutableStateOf(false) }
    var foreground by remember { mutableStateOf(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var camera by remember { mutableStateOf(CameraCaptureState()) }
    var preparing by remember { mutableStateOf(false) }
    var startFailed by remember { mutableStateOf(false) }
    var glFailure by remember { mutableStateOf(false) }
    var previewVersion by remember { mutableIntStateOf(0) }
    var openLookPicker by rememberSaveable { mutableStateOf(false) }
    var lookSearch by rememberSaveable { mutableStateOf("") }
    var adjustment by rememberSaveable { mutableStateOf<CameraAdjustment?>(null) }
    var activeTake by remember { mutableStateOf<CameraTake?>(null) }
    var takeReady by remember { mutableStateOf<CameraTake?>(null) }
    var recordingSince by remember { mutableStateOf<Long?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var orientationBeforeRecord by remember { mutableStateOf<Int?>(null) }

    fun restoreOrientation() {
        val previous = orientationBeforeRecord ?: return
        orientationBeforeRecord = null
        activity.requestedOrientation = previous
    }

    val onTake by rememberUpdatedState<(java.io.File) -> Unit> { file ->
        val take = activeTake
        activeTake = null
        if (take != null && take.file == file) {
            saveFailed = false
            takeReady = take
        }
        model.recoverCameraTakes()
    }
    val onCaptureState by rememberUpdatedState<(CameraCaptureState) -> Unit> { next ->
        camera = next
        if (next.phase != CameraPhase.Recording) {
            micRoute.value = null
            micRouteChanged = false
        }
        if (activeTake != null && (next.phase == CameraPhase.Error ||
                (next.phase == CameraPhase.Ready && next.error != null) || next.phase == CameraPhase.Idle)) {
            activeTake = null
            model.recoverCameraTakes()
        }
    }
    val capture = remember(context) {
        CameraCapture(context, onState = { onCaptureState(it) }, onTake = { onTake(it) },
            onMicrophone = { reading ->
                if (camera.phase == CameraPhase.Recording) reading?.routeId?.let { route ->
                    if (micRoute.value != null && micRoute.value != route) micRouteChanged = true
                    micRoute.value = route
                }
                micReading.value = reading
            })
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        cameraGranted = it
    }
    var startAfterMicPermission by remember { mutableStateOf(false) }

    fun startRecording(withMic: Boolean) {
        if (preparing || activeTake != null || camera.phase != CameraPhase.Ready || takeReady != null) return
        if (!com.aftab.gradelab.purchases.ProBilling.get(context).requirePro(
                context.getString(R.string.ui_record_with_live_lut_previews_and_manual_alt))) return
        preparing = true
        adjustment = null
        startFailed = false
        scope.launch {
            try {
                val take = model.prepareCameraTake(look, intensity, saturation, vibrance, camera.info?.format?.codec?.proRes != null)
                if (!foreground || camera.phase != CameraPhase.Ready) {
                    model.recoverCameraTakes()
                    return@launch
                }
                activeTake = take
                orientationBeforeRecord = activity.requestedOrientation
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
                capture.startRecording(take.file, withMic, quality)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("GradeLabCamera", "Could not prepare recording", failure)
                startFailed = true
                restoreOrientation()
                model.recoverCameraTakes()
            } finally {
                preparing = false
            }
        }
    }

    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        micDenied = !granted
        muteMic = !granted
        val shouldStart = startAfterMicPermission
        startAfterMicPermission = false
        if (granted && shouldStart && foreground) startRecording(withMic = true)
    }

    DisposableEffect(activity, capture) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    cameraGranted = context.hasPermission(Manifest.permission.CAMERA)
                    micGranted = context.hasPermission(Manifest.permission.RECORD_AUDIO)
                    foreground = true
                }
                Lifecycle.Event.ON_STOP -> {
                    foreground = false
                    capture.close()
                }
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose {
            activity.lifecycle.removeObserver(observer)
            restoreOrientation()
            capture.release()
            model.recoverCameraTakes()
        }
    }
    LaunchedEffect(requestedCamera, cameraGranted) {
        if (!requestedCamera && !cameraGranted) {
            requestedCamera = true
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    val degrees = cameraDisplayRotation(activity)
    val showCamera = cameraGranted && foreground && !glFailure
    val view = LocalView.current
    DisposableEffect(view, showCamera) {
        val previous = view.keepScreenOn
        if (showCamera) view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
    LaunchedEffect(texture, front, showCamera, previewVersion, formatRequest) {
        val producer = texture
        if (showCamera && producer != null) capture.open(producer, front, degrees, formatRequest)
    }
    LaunchedEffect(degrees) { capture.updateRotation(degrees) }
    val recording = camera.phase == CameraPhase.Recording
    val starting = preparing || camera.phase == CameraPhase.Starting ||
        (activeTake != null && camera.phase == CameraPhase.Ready && camera.error == null)
    val finishing = camera.phase == CameraPhase.Finishing
    val busy = starting || recording || finishing
    val ready = camera.phase == CameraPhase.Ready && !preparing && activeTake == null && takeReady == null
    val canAdjust = ready || recording
    val audio = if (recording) camera.recordingWithAudio else micGranted && !muteMic
    val scopeVisible = showCamera && guides.scope && !clean
    SideEffect {
        if (!scopes.visible && scopeVisible) scopes.refresh = true
        scopes.visible = scopeVisible
    }
    DisposableEffect(scopes) { onDispose { scopes.visible = false } }
    LaunchedEffect(showCamera, clean, micGranted, muteMic) {
        capture.monitorMicrophone(showCamera && !clean && micGranted && !muteMic)
    }
    val freeBytes by produceState<Long?>(null, showCamera, recording) {
        while (showCamera) {
            value = withContext(Dispatchers.IO) {
                runCatching { StatFs(context.noBackupFilesDir.path).availableBytes }.getOrNull()
            }
            delay(5_000)
        }
    }
    val remaining = camera.info?.format?.let { format ->
        freeBytes?.let { bytes ->
            (bytes - CameraReservedSpace).coerceAtLeast(0) * 8 / (format.bitrate(quality) + if (audio) 192_000 else 0)
        }
    }
    fun toggleMic() {
        micDenied = false
        if (micGranted) muteMic = !muteMic else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun toggleRecording() {
        if (recording) capture.stopRecording()
        else if (!muteMic && !micGranted) {
            startAfterMicPermission = true
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else startRecording(withMic = audio)
    }
    LaunchedEffect(camera.phase, camera.error) {
        if (camera.phase == CameraPhase.Recording) {
            recordingSince = camera.startedAtElapsedMs ?: SystemClock.elapsedRealtime()
            seconds = 0
        } else if (camera.phase != CameraPhase.Starting && camera.phase != CameraPhase.Finishing) {
            restoreOrientation()
        }
    }
    LaunchedEffect(recording, recordingSince) {
        val start = recordingSince ?: return@LaunchedEffect
        while (recording) {
            val elapsed = SystemClock.elapsedRealtime() - start
            seconds = (elapsed / 1000L).toInt()
            delay(1_000L - elapsed % 1_000L)
        }
    }
    BackHandler(enabled = takeReady == null) {
        when {
            recording -> capture.stopRecording()
            clean -> clean = false
            !busy -> close()
        }
    }

    val error = when {
        glFailure -> R.string.camera_preview_failed
        startFailed -> R.string.camera_record_failed
        else -> camera.error?.label()
    }
    val info = camera.info
    val thermal = remember(context) { context.getSystemService(PowerManager::class.java) }
    var thermalStatus by remember(thermal) { mutableIntStateOf(PowerManager.THERMAL_STATUS_NONE) }
    DisposableEffect(thermal, showCamera) {
        val listener = PowerManager.OnThermalStatusChangedListener { status -> thermalStatus = status }
        if (showCamera && thermal != null) {
            listener.onThermalStatusChanged(thermal.currentThermalStatus)
            thermal.addThermalStatusListener(context.mainExecutor, listener)
        }
        onDispose { if (showCamera) thermal?.removeThermalStatusListener(listener) }
    }

    Column(Modifier.fillMaxSize().background(Background).safeDrawingPadding()) {
        if (!clean) {
            Row(Modifier.fillMaxWidth().heightIn(min = 55.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = close, enabled = !busy && takeReady == null) {
                    Icon(Icons.Default.Close, stringResource(R.string.export_close))
                }
                Text(stringResource(R.string.camera_title), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                if (cameraGranted) {
                    if (thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) CameraIcon(
                        WorkspaceGlyphKind.Temperature, R.string.camera_heat,
                        tint = if (thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL) RecordRed else Color(0xFFFFCE75),
                    ) {
                        heatOpen = true
                    }
                    CameraChoiceStrip(listOf(false, true), pro, {
                        stringResource(if (it) R.string.camera_pro else R.string.camera_simple)
                    }) { next -> if (pro != next) { pro = next; adjustment = null } }
                    CameraIcon(WorkspaceGlyphKind.EyeOff, R.string.camera_hide_controls) { clean = true }
                }
            }
            HorizontalDivider(color = Outline)
        }
        if (!cameraGranted) {
            CameraCenterMessage(R.string.camera_needs_permission, R.string.camera_allow, Modifier.weight(1f)) {
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
            if (requestedCamera && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                TextButton(
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
                    onClick = {
                        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    },
                ) { Text(stringResource(R.string.camera_settings)) }
            }
        } else {
            if (!clean && info != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    CameraBadge(enabled = ready && info.hasFront && info.hasBack, click = { lensOpen = true }) {
                        Text(cameraZoomText(camera.controls.zoom), color = Accent, fontFamily = FontFamily.Monospace)
                        Text(stringResource(if (info.front) R.string.camera_selfie_lens else R.string.camera_main_lens))
                        WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.size(14.dp))
                    }
                    CameraBadge(enabled = !busy, click = { formatOpen = true }) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            val format = info.format
                            val rate = if (format.width * 9 == format.height * 16) {
                                val resolution = if (format.height == 2160) "4K" else "${format.height}p"
                                stringResource(R.string.camera_resolution_short, resolution, format.fps)
                            } else stringResource(R.string.camera_resolution_rate, format.width, format.height, format.fps)
                            Text(rate, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
                            Text(stringResource(
                                when (format.profile) {
                                    CameraProfile.Hlg -> R.string.camera_format_hlg_summary
                                    CameraProfile.P3 -> R.string.camera_format_p3_summary
                                    CameraProfile.Sdr -> R.string.camera_format_summary
                                },
                                format.codec.title,
                            ), color = TextSecondary,
                                style = MaterialTheme.typography.labelSmall)
                        }
                        WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.size(14.dp))
                    }
                }
            }
            val viewer: @Composable (Modifier) -> Unit = { modifier ->
                val shownGuides = if (clean) CameraGuides(scope = false) else guides
                val level = cameraHorizon(showCamera && shownGuides.level, degrees)
                CameraViewfinder(
                    modifier, info, showCamera, lookLibrary, look, intensity, saturation, vibrance, shownGuides,
                    scopes, { scopeFrame.value }, scopeExpanded, { scopeExpanded = !scopeExpanded }, level, previewVersion,
                    canFocus = canAdjust && camera.controls.focusDiopters == null,
                    onTexture = { texture = it }, onDetach = capture::detachPreview,
                    onPreviewError = { glFailure = true; capture.close() }, onFocus = capture::tapFocus,
                    onZoom = capture::zoomBy, scopeSettings = { guidesOpen = true }, showFocusMarker = !clean,
                ) {
                    if (error != null || camera.phase == CameraPhase.Opening || camera.phase == CameraPhase.Idle) {
                        val shape = RoundedCornerShape(14.dp)
                        Column(Modifier.align(Alignment.Center).padding(20.dp).background(Background.copy(alpha = .88f), shape)
                            .padding(horizontal = 14.dp, vertical = 9.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(error ?: R.string.camera_opening),
                                color = if (error == null) TextSecondary else MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall)
                            if (camera.phase == CameraPhase.Error || glFailure) TextButton(onClick = {
                                glFailure = false
                                startFailed = false
                                previewVersion++
                            }) { Text(stringResource(R.string.camera_retry)) }
                        }
                    }
                    if (clean) {
                        CameraIcon(WorkspaceGlyphKind.Eye, R.string.camera_show_controls,
                            Modifier.align(Alignment.TopEnd).padding(8.dp).background(Background.copy(alpha = .8f), CircleShape)) {
                            clean = false
                        }
                        if (recording) Text(cameraElapsed(seconds), Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                            .background(Background.copy(alpha = .8f), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
                            color = RecordRed, fontFamily = FontFamily.Monospace)
                    } else {
                        CameraDashboard(camera, pro, adjustment, canAdjust, {
                            adjustment = if (it == adjustment) null else it
                        }, Modifier.align(Alignment.TopCenter).padding(horizontal = 8.dp, vertical = 6.dp))
                        if (info != null && canAdjust) CameraZoomRail(info.zoomRange, camera.controls.zoom,
                            Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)) {
                            capture.setControls(camera.controls.copy(zoom = it))
                        }
                    }
                }
            }
            val controls: @Composable (Modifier, androidx.compose.ui.unit.Dp) -> Unit = { modifier, drawerHeight ->
                Column(modifier.background(Background)) {
                    if (micDenied) Text(stringResource(R.string.camera_mic_denied), Modifier.padding(horizontal = 12.dp),
                        color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                    if (!clean) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(enabled = ready, onClick = { openLookPicker = true }) {
                                WorkspaceGlyph(WorkspaceGlyphKind.Look, if (look != Look.None || saturation != 0 || vibrance != 0) Accent else TextSecondary, Modifier.size(19.dp))
                                Text(stringResource(R.string.camera_looks), Modifier.padding(start = 6.dp))
                            }
                            TextButton(enabled = canAdjust, onClick = { guidesOpen = true }) {
                                WorkspaceGlyph(WorkspaceGlyphKind.Fit, TextSecondary, Modifier.size(19.dp))
                                Text(stringResource(R.string.camera_guides), Modifier.padding(start = 6.dp))
                            }
                            Box(Modifier.weight(1f))
                            if (recording) Text(cameraElapsed(seconds), color = RecordRed, fontFamily = FontFamily.Monospace)
                            CameraIcon(if (audio) WorkspaceGlyphKind.Volume else WorkspaceGlyphKind.VolumeOff,
                                if (audio) R.string.camera_mic_disable else R.string.camera_mic_enable, enabled = ready, click = ::toggleMic)
                            if (adjustment != null) CameraIcon(WorkspaceGlyphKind.ChevronDown, R.string.camera_close_adjustment) { adjustment = null }
                        }
                        adjustment?.let {
                            CameraManualDrawer(camera, it, canAdjust, angleMode, { angleMode = it }, relativeAngle, { relativeAngle = it },
                                flicker, { flicker = it }, capture::setControls, Modifier.heightIn(max = drawerHeight),
                                focusPeaking = { CameraPeakingControls(guides, { guides = it }) })
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (!clean) CameraMicrophoneCard(micReading.value, audio, ready, ::toggleMic, Modifier.fillMaxWidth())
                        }
                        CameraRecordControl(recording, starting, finishing, ready, ::toggleRecording)
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            if (!clean) CameraCapacity(freeBytes, remaining, { storageOpen = true })
                        }
                    }
                    if (micRouteChanged && !clean) Text(stringResource(R.string.camera_mic_route_changed),
                        modifier = Modifier.padding(horizontal = 12.dp), color = TextSecondary,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val cameraHeight = maxHeight
                if (maxWidth >= 600.dp && maxWidth > maxHeight * 1.2f) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        viewer(Modifier.weight(1f).fillMaxSize())
                        controls(Modifier.width(if (clean) 130.dp else 332.dp).verticalScroll(rememberScrollState()), cameraHeight * .58f)
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        viewer(Modifier.weight(1f).fillMaxWidth())
                        controls(Modifier.fillMaxWidth(), minOf(230.dp, cameraHeight * .39f))
                    }
                }
            }
        }
    }
    if (openLookPicker) CameraLookPicker(looks, look, lookSearch, { lookSearch = it }, intensity, saturation, vibrance, { intensity = it },
        { saturation = it }, { vibrance = it }, { lookKey = encodeCameraLook(it) }, { openLookPicker = false })
    if (guidesOpen) CameraGuideSheet(guides, { guides = it }) { guidesOpen = false }
    if (formatOpen && info != null) CameraFormatSheet(info, quality, camera.controls.stabilization, { selected ->
        formatOpen = false
        if (info.format != selected) {
            formatRequest = selected.key
            val limits = camera.adjustmentRange(CameraAdjustment.Shutter)
            val targetShutter = if (flicker != null && limits != null) flickerShutter(selected.fps, flicker!!, limits)
                else relativeAngle?.let { shutterForAngle(it, selected.fps).roundToLong() }
            if (targetShutter != null) capture.setControls(camera.controls.copy(shutterNs = targetShutter))
        }
    }, { quality = it }, { capture.setControls(camera.controls.copy(stabilization = it)) }, { formatOpen = false })
    if (lensOpen) AlertDialog(onDismissRequest = { lensOpen = false }, title = { Text(stringResource(R.string.camera_lens)) },
        text = {
            Column {
                for (nextFront in listOf(false, true)) {
                    if (if (nextFront) info?.hasFront == true else info?.hasBack == true) {
                        CameraLookRow(stringResource(if (nextFront) R.string.camera_front else R.string.camera_rear), nextFront == front) {
                            lensOpen = false
                            if (nextFront != front) {
                                front = nextFront
                                formatRequest = null
                                adjustment = null
                                relativeAngle = null
                                flicker = null
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { lensOpen = false }) { Text(stringResource(R.string.done)) } })
    if (storageOpen) AlertDialog(onDismissRequest = { storageOpen = false },
        title = { Text(stringResource(R.string.camera_storage_title)) },
        text = { Text(stringResource(R.string.camera_storage_detail)) },
        confirmButton = { TextButton(onClick = { storageOpen = false }) { Text(stringResource(R.string.done)) } })
    if (heatOpen) AlertDialog(onDismissRequest = { heatOpen = false },
        title = { Text(stringResource(R.string.camera_heat)) },
        text = { Text(stringResource(when {
            thermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> R.string.camera_heat_critical
            thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> R.string.camera_heat_detail
            thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> R.string.camera_heat_moderate
            else -> R.string.camera_heat_normal
        })) },
        confirmButton = { TextButton(onClick = { heatOpen = false }) { Text(stringResource(R.string.done)) } })
    takeReady?.let { take ->
        val opening = model.state.importing
        val takeBusy = opening || savingTake
        val detail = when {
            saveFailed -> R.string.camera_take_save_failed
            model.state.message == R.string.camera_take_open_failed -> R.string.camera_take_open_failed
            (take.grade.look != Look.None || take.grade.adjustments.isNotEmpty()) -> R.string.camera_take_ready_detail
            else -> R.string.camera_take_ready_original
        }
        AlertDialog(
            onDismissRequest = { if (!takeBusy) takeReady = null },
            title = { Text(stringResource(R.string.camera_take_ready)) },
            text = {
                Column {
                    Text(stringResource(detail))
                    TextButton(enabled = !takeBusy, onClick = {
                        savingTake = true
                        saveFailed = false
                        scope.launch {
                            try {
                                model.saveCameraOriginal(take)
                                takeReady = null
                                android.widget.Toast.makeText(context, R.string.export_saved_gallery, android.widget.Toast.LENGTH_SHORT).show()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                Log.w("GradeLabCamera", "Could not save camera original", error)
                                saveFailed = true
                            } finally {
                                savingTake = false
                            }
                        }
                    }) { Text(stringResource(if (savingTake) R.string.saving_export else R.string.camera_save_original)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { model.openCameraTake(take) }, enabled = !takeBusy) {
                    Text(stringResource(if (opening) R.string.opening_media else R.string.camera_take_edit))
                }
            },
            dismissButton = {
                TextButton(onClick = { takeReady = null }, enabled = !takeBusy) {
                    Text(stringResource(R.string.camera_take_later))
                }
            },
        )
    }
}

@Composable
private fun CameraViewfinder(
    modifier: Modifier, info: CameraInfo?, active: Boolean, lookLibrary: LookLibrary, look: LookSelection,
    intensity: Int, saturation: Int, vibrance: Int, guides: CameraGuides, scopes: ScopeFeed,
    scopeFrame: () -> ScopeFrame?, scopeExpanded: Boolean, toggleScope: () -> Unit, level: Float?,
    previewVersion: Int, canFocus: Boolean, onTexture: (SurfaceTexture?) -> Unit,
    onDetach: (SurfaceTexture, () -> Unit) -> Unit, onPreviewError: () -> Unit, onFocus: (Float, Float) -> Unit,
    onZoom: (Float) -> Unit, scopeSettings: () -> Unit, showFocusMarker: Boolean, chrome: @Composable BoxScope.() -> Unit,
) {
    var focusMarker by remember { mutableStateOf<Offset?>(null) }
    val focusAction by rememberUpdatedState(onFocus)
    val zoomAction by rememberUpdatedState(onZoom)
    LaunchedEffect(focusMarker) {
        if (focusMarker != null) { delay(900); focusMarker = null }
    }
    BoxWithConstraints(modifier.background(Panel), contentAlignment = Alignment.Center) {
        val rotation = info?.rotation ?: 0
        val ratio = info?.let { if (rotation % 180 == 0) it.width.toFloat() / it.height else it.height.toFloat() / it.width }
            ?: 1f
        val width = minOf(maxWidth, maxHeight * ratio)
        val height = width / ratio
        Box(Modifier.size(width, height)) {
            androidx.compose.runtime.key(previewVersion) {
                CameraPreview(lookLibrary, look, info?.let { Size(it.previewWidth, it.previewHeight) }, rotation, active,
                    Modifier.fillMaxSize(), intensity, onDetach, onPreviewError, guides, scopes, saturation, vibrance,
                    hlg = info?.previewProfile == CameraProfile.Hlg,
                    displayP3 = info?.previewProfile == CameraProfile.P3, onTexture = onTexture)
            }
            if (info != null) {
                val focus = if (canFocus && info.canTapFocus) Modifier.pointerInput(Unit) {
                    detectTapGestures { point ->
                        if (size.width > 0 && size.height > 0) {
                            val x = (point.x / size.width).coerceIn(0f, 1f)
                            val y = (point.y / size.height).coerceIn(0f, 1f)
                            focusMarker = Offset(x, y)
                            focusAction(x, y)
                        }
                    }
                } else Modifier
                val zoom = if (info.zoomRange.endInclusive - info.zoomRange.start > .01f) Modifier.pointerInput(Unit) {
                    detectTransformGestures { _, _, scale, _ -> if (abs(scale - 1f) > .001f) zoomAction(scale) }
                } else Modifier
                CameraCompositionGuides(guides, level, Modifier.fillMaxSize().then(zoom).then(focus))
                Canvas(Modifier.fillMaxSize()) {
                    focusMarker?.takeIf { showFocusMarker }?.let { point ->
                        drawCircle(Accent, radius = 15.dp.toPx(), center = Offset(point.x * size.width, point.y * size.height),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                }
                if (guides.scope && width >= 110.dp && height >= 155.dp) {
                    CameraScopeCard(scopeFrame(), guides, scopeExpanded, toggleScope, scopeSettings,
                        Modifier.align(Alignment.BottomStart).padding(8.dp))
                }
            }
        }
        chrome()
    }
}

@Composable
private fun CameraZoomRail(range: ClosedFloatingPointRange<Float>, zoom: Float, modifier: Modifier, select: (Float) -> Unit) {
    val stops = (listOf(range.start, 1f, 2f, 3f, 5f).filter { it in range }.sorted())
        .fold(emptyList<Float>()) { values, stop -> if (values.lastOrNull()?.let { stop - it < .08f } == true) values else values + stop }
    if (stops.size < 2) return
    val shape = RoundedCornerShape(30.dp)
    val closest = stops.minBy { abs(zoom - it) }
    Column(modifier.clip(shape).background(Background.copy(alpha = .87f)).border(1.dp, Outline, shape).padding(3.dp)) {
        for (stop in stops) {
            val active = closest == stop
            Box(Modifier.size(44.dp).clip(CircleShape)
                .then(if (active) Modifier.border(1.dp, Accent, CircleShape) else Modifier)
                .clickable(role = Role.Button) { select(stop) }, contentAlignment = Alignment.Center) {
                Text(cameraZoomText(if (active) zoom else stop), color = if (active) Accent else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun CameraBadge(enabled: Boolean, click: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.heightIn(min = 44.dp).clip(shape).border(1.dp, Outline, shape)
        .clickable(enabled, role = Role.Button, onClick = click).padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

@Composable
private fun CameraIcon(
    kind: WorkspaceGlyphKind, label: Int, modifier: Modifier = Modifier, enabled: Boolean = true,
    tint: Color = TextSecondary, click: () -> Unit,
) {
    val description = stringResource(label)
    IconButton(onClick = click, modifier = modifier.semantics { contentDescription = description }, enabled = enabled) {
        WorkspaceGlyph(kind, tint.copy(alpha = if (enabled) 1f else .35f), Modifier.size(21.dp))
    }
}

@Composable
private fun CameraRecordControl(recording: Boolean, starting: Boolean, finishing: Boolean, ready: Boolean, click: () -> Unit) {
    val description = stringResource(when {
        finishing -> R.string.camera_record_finishing
        starting -> R.string.camera_record_starting
        recording -> R.string.camera_stop
        else -> R.string.camera_record
    })
    Box(
        Modifier.size(74.dp).padding(3.dp).border(2.dp, if (recording || ready) Color.White else Outline, CircleShape)
            .clip(CircleShape).clickable(enabled = ready || recording, role = Role.Button, onClick = click)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (starting || finishing) CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.dp)
        else Box(Modifier.size(if (recording) 26.dp else 54.dp).background(
            if (ready || recording) RecordRed else Outline, if (recording) RoundedCornerShape(5.dp) else CircleShape,
        ))
    }
}

@Composable
private fun CameraCenterMessage(message: Int, action: Int, modifier: Modifier = Modifier, onAction: () -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(message), color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onAction) { Text(stringResource(action)) }
        }
    }
}

private data class CameraLook(val id: LookSelection, val name: String)

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CameraLookPicker(
    looks: List<CameraLook>, selection: LookSelection, search: String, searchChanged: (String) -> Unit,
    intensity: Int, saturation: Int, vibrance: Int,
    changeIntensity: (Int) -> Unit, changeSaturation: (Int) -> Unit, changeVibrance: (Int) -> Unit,
    select: (LookSelection) -> Unit, dismiss: () -> Unit,
) {
    var active by rememberSaveable { mutableIntStateOf(R.string.camera_look_strength) }
    val configuration = LocalConfiguration.current
    val shortWindow = configuration.screenHeightDp < 480 && configuration.screenWidthDp >= 500
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = Panel,
        dragHandle = { if (!shortWindow) BottomSheetDefaults.DragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (!shortWindow || !WindowInsets.isImeVisible) Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.camera_looks), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = dismiss) { Text(stringResource(R.string.done)) }
            }
            val focus = LocalFocusManager.current
            val filtered = remember(search, looks) { looks.filter { matchesCameraLook(it.name, search) } }
            val results = rememberLazyListState()
            LaunchedEffect(search) { results.scrollToItem(0) }
            val searchField: @Composable (Modifier) -> Unit = { modifier ->
                OutlinedTextField(
                    value = search, onValueChange = searchChanged, singleLine = true,
                    placeholder = { Text(stringResource(R.string.camera_search_looks)) },
                    modifier = modifier, shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    trailingIcon = {
                        if (search.isNotEmpty()) IconButton(onClick = { searchChanged("") }) {
                            Icon(Icons.Default.Close, stringResource(R.string.camera_clear_search))
                        }
                    },
                )
            }
            val choices: @Composable (Modifier) -> Unit = { modifier ->
                LazyRow(modifier, state = results, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    item {
                        FilterChip(selected = selection == Look.None, onClick = {
                            focus.clearFocus()
                            select(Look.None)
                        }, label = { Text(stringResource(R.string.original)) })
                    }
                    items(filtered, key = { encodeCameraLook(it.id) ?: it.name }) { item ->
                        FilterChip(selected = selection == item.id, onClick = {
                            focus.clearFocus()
                            select(item.id)
                        }, label = { Text(item.name) })
                    }
                    if (filtered.isEmpty() && search.isNotBlank()) item {
                        Text(stringResource(R.string.camera_no_looks), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
            // Both the query and matches must fit above a landscape keyboard.
            if (shortWindow) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    searchField(Modifier.fillMaxWidth(.4f))
                    choices(Modifier.weight(1f))
                }
            } else {
                searchField(Modifier.fillMaxWidth())
                choices(Modifier.fillMaxWidth())
            }
            CameraChoiceStrip(listOf(R.string.camera_look_strength, R.string.saturation, R.string.vibrance), active,
                { stringResource(it) }) { active = it }
            val range = if (active == R.string.camera_look_strength) 0.0..100.0 else -100.0..100.0
            val scale = remember(active) { CameraRulerScale.steps(range, 1.0, 10) }
            val value = when (active) {
                R.string.saturation -> saturation
                R.string.vibrance -> vibrance
                else -> intensity
            }
            CameraRuler(stringResource(active), value.toDouble(), scale, active != R.string.camera_look_strength || selection != Look.None,
                { "${it.roundToInt()}%" }) { next ->
                when (active) {
                    R.string.saturation -> changeSaturation(next.roundToInt())
                    R.string.vibrance -> changeVibrance(next.roundToInt())
                    else -> changeIntensity(next.roundToInt())
                }
            }
        }
    }
}

internal fun matchesCameraLook(name: String, query: String) = name.contains(query.trim(), ignoreCase = true)

@Composable
private fun CameraLookRow(title: String, selected: Boolean, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) Accent.copy(alpha = .13f) else Color.Transparent)
            .clickable(role = Role.Button, onClick = click).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = if (selected) Accent else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun encodeCameraLook(look: LookSelection): String? = when (look) {
    Look.None -> null
    is BundledLook -> "b:" + look.filename
    is ImportedLook -> "i:" + look.id
}

private fun decodeCameraLook(encoded: String?): LookSelection = when {
    encoded == null -> Look.None
    encoded.startsWith("b:") -> Look.restore(encoded.drop(2))
    encoded.startsWith("i:") -> runCatching { ImportedLook(UUID.fromString(encoded.drop(2))) }.getOrDefault(Look.None)
    else -> Look.None
}

private fun CameraError.label(): Int = when (this) {
    CameraError.Permission -> R.string.camera_needs_permission
    CameraError.Unavailable -> R.string.camera_no_camera
    CameraError.Preview -> R.string.camera_preview_failed
    CameraError.Recording -> R.string.camera_record_failed
    CameraError.Storage -> R.string.camera_storage_low
    CameraError.Hlg -> R.string.camera_hlg_failed
}

private fun Context.hasPermission(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

private fun cameraElapsed(seconds: Int): String =
    (seconds / 60).toString().padStart(2, '0') + ":" + (seconds % 60).toString().padStart(2, '0')

@Composable
private fun cameraDisplayRotation(activity: ComponentActivity): Int {
    fun current() = when (activity.display?.rotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }
    var rotation by remember(activity) { mutableIntStateOf(current()) }
    DisposableEffect(activity) {
        val manager = activity.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) { rotation = current() }
        }
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { manager.unregisterDisplayListener(listener) }
    }
    return rotation
}
