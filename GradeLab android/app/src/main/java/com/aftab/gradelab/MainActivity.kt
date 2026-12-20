package com.aftab.gradelab

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context.MODE_PRIVATE
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.net.Uri
import androidx.core.content.IntentCompat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.camera.CameraWorkspace
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.EditorScreen
import androidx.compose.runtime.CompositionLocalProvider
import com.aftab.gradelab.editor.DurationDisplayFormat
import com.aftab.gradelab.editor.LocalDurationFormat
import com.aftab.gradelab.editor.LocalDurationFrameRate
import com.aftab.gradelab.editor.EditorSettingsDialog
import com.aftab.gradelab.editor.ExportDialog
import com.aftab.gradelab.editor.FrameStepRange
import com.aftab.gradelab.editor.GradeTool
import com.aftab.gradelab.editor.HomeScreen
import com.aftab.gradelab.editor.MediaKind
import com.aftab.gradelab.editor.MaskTrackingDialog
import com.aftab.gradelab.editor.TimelinePreferences
import com.aftab.gradelab.feedback.FeedbackClient
import com.aftab.gradelab.feedback.FeedbackDialog
import com.aftab.gradelab.onboarding.OnboardingCompleted
import com.aftab.gradelab.onboarding.OnboardingPreferences
import com.aftab.gradelab.onboarding.OnboardingScreen
import com.aftab.gradelab.onboarding.needsOnboarding
import com.aftab.gradelab.ui.theme.GradeLabTheme
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.purchases.Paywall

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val model by viewModels<EditorModel>()
    private var sharedVideos by mutableStateOf(emptyList<Uri>())

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveVideo(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("pendingVideos", ArrayList(sharedVideos.map(Uri::toString)))
        super.onSaveInstanceState(outState)
    }

    private fun receiveVideo(intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_VIEW, Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return
        val videos = sharedVideoUris(intent, packageName) { uri ->
            checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        }
        if (videos == null) Toast.makeText(this, R.string.import_failed, Toast.LENGTH_SHORT).show()
        else sharedVideos = videos
    }

    override fun onResume() {
        super.onResume()
        ProBilling.get(this).refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (savedInstanceState == null) receiveVideo(intent)
        else sharedVideos = savedInstanceState.getStringArrayList("pendingVideos").orEmpty().map(Uri::parse)
        val firstLaunch = needsOnboarding(this)
        setContent { GradeLabTheme { GradeLabApp(this, model, firstLaunch, sharedVideos) { sharedVideos = emptyList() } } }
    }

    override fun onStop() {
        model.onBackgrounded()
        super.onStop()
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun GradeLabApp(activity: ComponentActivity, model: EditorModel, firstLaunch: Boolean,
                        sharedVideos: List<Uri>, consumeShare: () -> Unit) {
    val context = LocalContext.current
    val pro = remember { ProBilling.get(context) }
    val state = model.state
    val snackbar = remember { SnackbarHostState() }
    val preferences = remember(context) { context.getSharedPreferences("workspace_settings", MODE_PRIVATE) }
    var compactColor by rememberSaveable { mutableStateOf(preferences.getBoolean("compact_color", true)) }
    var frameStep by rememberSaveable { mutableIntStateOf(preferences.getInt("timeline_frame_step", 1).coerceIn(FrameStepRange)) }
    var showClipNames by rememberSaveable { mutableStateOf(preferences.getBoolean("timeline_clip_names", true)) }
    var showClipDurations by rememberSaveable { mutableStateOf(preferences.getBoolean("timeline_clip_durations", true)) }
    var durationFormat by rememberSaveable {
        mutableStateOf(DurationDisplayFormat.entries.firstOrNull {
            it.name == preferences.getString("duration_display", null)
        } ?: DurationDisplayFormat.Milliseconds)
    }
    var showCanvasOutline by rememberSaveable { mutableStateOf(preferences.getBoolean("canvas_outline", false)) }
    val timelinePreferences = TimelinePreferences(frameStep, showClipNames, showClipDurations, durationFormat, showCanvasOutline)
    var settings by rememberSaveable { mutableStateOf(false) }
    var feedback by rememberSaveable { mutableStateOf(false) }
    var onboarding by remember { mutableStateOf(firstLaunch) }
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    val hasCamera = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        model.importMedia(uris, MediaKind.Video)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { model.importMedia(listOf(it), MediaKind.Photo) }
    }
    val fileVideoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.importMedia(uris, MediaKind.Video)
    }
    val filePhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.importMedia(listOf(it), MediaKind.Photo) }
    }
    val chooseMedia: (MediaKind, Boolean) -> Unit = { kind, fromFiles ->
        when {
            fromFiles && kind == MediaKind.Photo -> filePhotoPicker.launch(arrayOf("image/*"))
            fromFiles -> fileVideoPicker.launch(arrayOf("video/*"))
            kind == MediaKind.Photo -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            else -> videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
    }
    var launchTool by rememberSaveable { mutableStateOf<GradeTool?>(null) }
    val source = state.source
    val canReceive = sharedVideos.isNotEmpty() && !onboarding && !settings && !feedback && !cameraOpen &&
        !model.loadingProjects && !state.importing && state.export == null && state.maskTracking == null &&
        state.replacement == null && model.cutoutProgress == null && model.relightProgress == null
    if (canReceive && source != null) {
        AlertDialog(onDismissRequest = consumeShare,
            title = { Text(stringResource(R.string.shared_open)) },
            text = { Text(stringResource(R.string.shared_project)) },
            confirmButton = { TextButton(onClick = model::closeClip) { Text(stringResource(R.string.shared_confirm)) } },
            dismissButton = { TextButton(onClick = consumeShare) { Text(stringResource(R.string.cancel)) } })
    }
    LaunchedEffect(canReceive, source, sharedVideos) {
        if (canReceive && source == null) {
            launchTool = null
            consumeShare()
            model.importMedia(sharedVideos, MediaKind.Video)
        }
    }
    LaunchedEffect(source) {
        if (source != null) cameraOpen = false else if (!state.importing) launchTool = null
    }
    BackHandler(enabled = source != null && state.export == null && state.maskTracking == null && !settings) { model.closeClip() }

    val message = state.message?.let { stringResource(it) }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.dismissMessage()
        }
    }

    CompositionLocalProvider(LocalDurationFormat provides durationFormat,
        LocalDurationFrameRate provides state.videoCanvas?.exportFps) {
        Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            val screen = Modifier.fillMaxSize().padding(padding)
            if (onboarding) {
                OnboardingScreen(onFinish = {
                    context.getSharedPreferences(OnboardingPreferences, MODE_PRIVATE).edit {
                        putBoolean(OnboardingCompleted, true)
                    }
                    onboarding = false
                }, modifier = screen)
            } else if (cameraOpen && source == null && hasCamera) {
                CameraWorkspace(activity, model) { cameraOpen = false }
            } else if (source == null) {
                HomeScreen(
                    projects = model.projects,
                    cameraTakes = model.cameraTakes,
                    busy = model.loadingProjects || state.importing,
                    importing = state.importing,
                    thumbnail = model::projectThumbnail,
                    onImport = chooseMedia,
                    onExplorePro = if (pro.hasPro || pro.checkingAccess) null else {
                        { pro.requirePro(context.getString(R.string.pro_home_detail)) }
                    },
                    onOpen = model::openProject,
                    onDelete = model::deleteProject,
                    onCamera = { launchTool = null; cameraOpen = true }.takeIf { hasCamera },
                    onOpenTake = model::openCameraTake,
                    onDeleteTake = model::deleteCameraTake,
                    onSettings = { settings = true },
                    onChooseTool = { launchTool = it },
                    onSample = { model.openSampleClip() },
                    onFeedback = { feedback = true },
                    feedbackOpen = feedback,
                    shareTake = model::shareableTake,
                    modifier = screen,
                )
            } else {
                EditorScreen(source, model, { chooseMedia(source.kind, false) }, compactColor, { settings = true },
                    screen.consumeWindowInsets(padding), timelinePreferences, initialTool = launchTool,
                    canShowIntroduction = !settings && !feedback && !canReceive && pro.requestedFeature == null)
            }
        }

        if (settings && !feedback) {
            EditorSettingsDialog(compactColor, {
                compactColor = it
                preferences.edit { putBoolean("compact_color", it) }
            }, { settings = false }, timelinePreferences, openFeedback = { feedback = true }) { next ->
                frameStep = next.frameStep
                showClipNames = next.showClipNames
                showClipDurations = next.showClipDurations
                durationFormat = next.durationFormat
                showCanvasOutline = next.showCanvasOutline
                preferences.edit {
                    putInt("timeline_frame_step", frameStep)
                    putBoolean("timeline_clip_names", showClipNames)
                    putBoolean("timeline_clip_durations", showClipDurations)
                    putString("duration_display", durationFormat.name)
                    putBoolean("canvas_outline", showCanvasOutline)
                }
            }
        }
        if (feedback) {
            val client = remember(context.applicationContext) { FeedbackClient(context.applicationContext) }
            FeedbackDialog(client) { feedback = false }
        }

        state.appleLogImport?.let { progress ->
            AlertDialog(
                onDismissRequest = model::cancelAppleLogImport,
                title = {
                    Text(stringResource(
                        if (progress.cancelling) R.string.apple_log_import_canceling else R.string.apple_log_import,
                    ))
                },
                text = {
                    if (progress.cancelling || progress.percent == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { progress.percent / 100f }, modifier = Modifier.fillMaxWidth())
                },
                confirmButton = {
                    TextButton(onClick = model::cancelAppleLogImport, enabled = !progress.cancelling) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }
        state.maskTracking?.let { progress ->
            MaskTrackingDialog(progress, model::cancelMaskTracking)
        }
        state.export?.let {
            val shareVideo = stringResource(R.string.share_export)
            val sharePhoto = stringResource(R.string.share_photo)
            val shareAudio = stringResource(R.string.timeline_share_audio)
            ExportDialog(it, model::startExport, model::dismissExport, model::exportBackToSettings, model::saveExportCopy) { item ->
                val title = when (item.kind) {
                    MediaKind.Photo -> sharePhoto
                    MediaKind.Video -> shareVideo
                    MediaKind.Audio -> shareAudio
                }
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = item.type.mime
                    putExtra(Intent.EXTRA_STREAM, item.uri)
                    clipData = ClipData.newRawUri(title, item.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(Intent.createChooser(send, title))
                    model.markExportShared()
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (pro.requestedFeature != null) {
            Paywall(activity, pro) { pro.requestedFeature = null }
        }
    }
}

internal fun sharedVideoUris(intent: Intent, packageName: String, canRead: (Uri) -> Boolean): List<Uri>? = runCatching {
    require(intent.type?.startsWith("video/", ignoreCase = true) == true)
    val supplied = when (intent.action) {
        Intent.ACTION_VIEW -> listOfNotNull(intent.data)
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> return null
    }
    val clips = intent.clipData
    val items = if (supplied.isEmpty() && clips != null && intent.action != Intent.ACTION_VIEW)
        (0 until clips.itemCount).mapNotNull { clips.getItemAt(it).uri } else supplied
    items.distinct().also { uris ->
        require(uris.isNotEmpty() && uris.all { uri ->
            uri.scheme == "content" && !uri.authority.isNullOrBlank() &&
                uri.authority?.substringAfterLast('@') != "$packageName.exports" &&
                canRead(uri)
        })
    }
}.getOrNull()
