package com.aftab.gradelab.editor

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.metrics.LogSessionId
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.core.graphics.get
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.effect.DefaultVideoFrameProcessor
import androidx.media3.effect.MultipleInputVideoGraph
import androidx.media3.transformer.AudioEncoderSettings
import androidx.media3.transformer.Codec
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.aftab.gradelab.R
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class EditorState(
    val source: EditorSource? = null,
    val importing: Boolean = false,
    val ready: Boolean = false,
    val frameVisible: Boolean = false,
    val playing: Boolean = false,
    val durationMs: Long = 0,
    val playheadMs: Long = 0,
    val timeline: VideoTimeline? = null,
    val assets: Map<String, VideoAsset> = emptyMap(),
    val videoCanvas: VideoAsset? = null,
    val canvas: ProjectCanvas = ProjectCanvas(),
    val timelineVideoColor: TimelineVideoColor? = null,
    val previewToneMapped: Boolean = false,
    val photoSize: ExportDimensions? = null,
    val photoMime: String? = null,
    val selectedClip: String? = null,
    val clipboardReady: Boolean = false,
    val grade: GradeSettings = GradeSettings(),
    val comparing: Boolean = false,
    val viewport: PreviewViewport = PreviewViewport(),
    val maskMatte: Boolean = false,
    val maskTracking: MaskTrackingProgress? = null,
    val retimingProgress: Int? = null,
    val stabilizationProgress: Int? = null,
    val appleLogImport: AppleLogImportProgress? = null,
    val replacement: ClipReplacementDraft? = null,
    val scopes: Boolean = false,
    val scopeFrame: ScopeFrame? = null,
    val scopeDisplay: ScopeDisplay = ScopeDisplay(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val playbackFailed: Boolean = false,
    val export: ExportState? = null,
    val cubeExport: CubeExportSession? = null,
    val message: Int? = null,
) {
    val canExportProject: Boolean
        get() = !importing && export == null && maskTracking == null &&
            ((ready && frameVisible) || (playbackFailed && videoCanvas != null && durationMs > 0))
}

internal data class AppleLogImportProgress(val percent: Int = 0, val cancelling: Boolean = false)

private enum class TransitionPreviewMode {
    Normal, LowerResolution, Cuts;

    fun next(): TransitionPreviewMode? = when (this) {
        Normal -> LowerResolution
        LowerResolution -> Cuts
        Cuts -> null
    }
}

internal sealed interface ExportState {
    data class Configuring(
        val kind: MediaKind,
        val original: ExportDimensions,
        val containsHdr: Boolean = false,
        val nativeColor: VideoColor = VideoColor.Sdr,
        val canKeepHdr: Boolean = false,
        val canWriteProRes: Boolean = false,
        val durationMs: Long = 0,
        val hasAudio: Boolean = false,
        val canvasFps: Double = 30.0,
        val exportFollowsCanvas: Boolean = true,
        val sourceCodec: String? = null,
        val sourceLog: AppleLogProfile? = null,
        val sourceBitrate: Int? = null,
        val sourceSize: ExportDimensions? = null,
        val editingCopySize: ExportDimensions? = null,
        val sourceFps: Double? = null,
        val photoMime: String? = null,
        val photoSizes: List<ExportDimensions> = listOf(original),
        val hasAlpha: Boolean = false,
        val canWriteHeic: Boolean = false,
        val usage: ProEditUsage = ProEditUsage(),
        val id: String = UUID.randomUUID().toString(),
    ) : ExportState

    data class Rendering(
        val progress: Int? = null,
        val configuration: Configuring? = null,
        val settings: ExportSettings? = null,
        val startedAt: Long = SystemClock.elapsedRealtime(),
        val cancelling: Boolean = false,
        val preparingDepth: Boolean = false,
        val depthPaused: Boolean = false,
    ) : ExportState

    data class Problem(val configuration: Configuring?, val message: Int?) : ExportState

    data class Saved(
        val uri: Uri,
        val file: File,
        val name: String,
        val type: ExportFileType,
        val kind: MediaKind,
        val dimensions: ExportDimensions?,
        val bytes: Long,
        val requestedSize: ExportDimensions? = null,
        val videoColor: VideoColor = VideoColor.Sdr,
        val measuredFps: Double? = null,
        val codec: String? = null,
        val savedToGallery: Boolean = false,
        val savedToFiles: Boolean = false,
        val shared: Boolean = false,
        val writingCopy: Boolean = false,
        val message: Int? = null,
    ) : ExportState
}

@OptIn(ExperimentalApi::class)
@UnstableApi
internal class EditorModel(application: Application) : AndroidViewModel(application) {
    private val context = application
    private val preferences = context.getSharedPreferences("workspace_settings", Context.MODE_PRIVATE)
    var relightPreviewHigh by mutableStateOf(preferences.getBoolean("relight.high", false))
        private set

    fun selectRelightQuality(high: Boolean) {
        relightPreviewHigh = high
        preferences.edit { putBoolean("relight.high", high) }
    }

    var previewQuality by mutableStateOf(PreviewQuality.restore(preferences.getString(PreviewQuality.PreferenceKey, null)))
        private set
    private val store = ProjectStore(context)
    private val transitionPreviewFrames = TransitionPreviewFrames(context, store::videoUri)
    private val transitionFrameDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var transitionFrameJob: Job? = null
    private var transitionFrameRequest = emptyList<TransitionEdge>()
    private var transitionFrameWindow = -1L
    private val relightMaps = RelightStore(context)
    private val cutouts = CutoutStore(context)
    private var cutoutJob: Job? = null
    private var cutoutRun = 0
    var trackingCutout by mutableStateOf(false)
        private set
    var cutoutProgress by mutableStateOf<Int?>(null)
        private set
    var drawingCutout by mutableStateOf(false)
        private set
    var cutoutBrush by mutableStateOf<CutoutBrush?>(null)
        private set
    var cutoutBrushSoftness by mutableFloatStateOf(.3f)
    var showCutoutMatte by mutableStateOf(false)
        private set

    fun toggleCutoutMatte() {
        showCutoutMatte = !showCutoutMatte
        applyGrade()
    }

    var cutoutBrushRadius by mutableFloatStateOf(.035f)
    private var cutoutAnchor = 0L
    private var relightJob: Job? = null
    private var relightRun = 0L
    var relightPaused by mutableStateOf(false)
        private set
    var relightProgress by mutableStateOf<Int?>(null)
        private set
    val looks = LookLibrary(context)
    private val thumbnails = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val timelineThumbnailDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val lookPreviewDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val lookFrames = LruCache<LookFrameSource, LookPreviewFrame>(3)
    private val lookThumbnails = LruCache<Pair<LookFrameSource, LookSelection>, Bitmap>(96)
    private val waveformCache = LruCache<Pair<String, Long>, FloatArray>(96)
    private val waveformDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val voicePeaks = LruCache<VoiceKey, FloatArray>(24)
    private val voiceDecode = Mutex()
    private var voiceJob: Job? = null
    private var voiceRequest = emptySet<VoiceKey>()
    @Volatile private var activeVoicePeaks = emptyMap<VoiceKey, FloatArray>()
    var analyzingVoice by mutableStateOf(false)
        private set
    var detectingBeats by mutableStateOf(false)
        private set
    private var beatsJob: Job? = null
    var audioPeak by mutableFloatStateOf(0f)
        private set
    private data class AudioDraft(val id: String, val audio: ClipAudio)
    @Volatile private var liveAudio: AudioDraft? = null
    @Volatile private var meteredClip: String? = null
    private var lastMeterUpdate = 0L
    private val main = Handler(Looper.getMainLooper())
    var scopeFeed: ScopeFeed? = null
        private set
    var photoPreview: Bitmap? = null
        private set
    private var history = EditHistory(EditorEdit())
    private var clipEffects: Map<String, GradeEffect> = emptyMap()
    var stackMaskId by mutableStateOf<String?>(null)
        private set
    var showMaskOverlay by mutableStateOf(true)
        private set
    var maskOutlineDraft by mutableStateOf<MaskOutlineDraft?>(null)
        private set
    val drawingMask get() = maskOutlineDraft?.layer == false
    var selectedMaskAnchor by mutableStateOf<Int?>(null)
        private set
    var sampleTarget by mutableStateOf<GradeSampleTarget?>(null)
        private set
    var pickedWarpId by mutableStateOf<String?>(null)
        private set
    private var sampleJob: Job? = null
    private var maskDrag: Long? = null
    private var layerMaskDragId: String? = null
    private var nextMaskDrag = 0L
    private var relightDrag: Long? = null
    private var nextRelightDrag = 0L
    var textSelection by mutableStateOf<Set<String>>(emptySet())
        private set
    private var previewRangeEnd: Long? = null
    private var textDrag: Long? = null
    private var nextTextDrag = 0L
    val textFonts = TextFontLibrary(context)
    @Volatile private var previewTextLayers = emptyList<PlacedClip>()
    @Volatile private var previewCameraTimeline: VideoTimeline? = null
    @Volatile private var previewGraphics = emptyMap<String, List<PlacedClip>>()
    @Volatile private var previewMattes = TimelineMattes()
    @Volatile private var inspectedMatteId: String? = null
    var isInspectingMatte by mutableStateOf(false)
        private set
    private data class FramingDrag(val token: Long, val clipId: String, val start: ClipFraming)
    private var framingDrag: FramingDrag? = null
    private var nextFramingDrag = 0L
    private data class KeyframeDrag(
        val token: Long, val clipId: String, val property: AnimationProperty, var sourceMs: Long,
    )
    private var keyframeDrag: KeyframeDrag? = null
    private var nextKeyframeDrag = 0L
    private var trackingJob: Job? = null
    private var trackingRun = 0L
    private var activeProject: SavedProject? = null

    var projects by mutableStateOf<List<SavedProject>>(emptyList())
        private set
    var cameraTakes by mutableStateOf<List<CameraTake>>(emptyList())
        private set
    private val cameraTakeDispatcher = Dispatchers.IO.limitedParallelism(1)
    var loadingProjects by mutableStateOf(true)
        private set
    var importedLooks by mutableStateOf<List<ImportedLookEntry>>(emptyList())
        private set
    var importingLook by mutableStateOf(false)
        private set
    var gradePresets by mutableStateOf<List<GradePreset>>(emptyList())
        private set
    var copiedGrade by mutableStateOf<GradeSettings?>(null)
        private set

    private var exportJob: Job? = null
    private var retimingJob: Job? = null
    private var stabilizationJob: Job? = null
    private var mediaImportJob: Job? = null
    @Volatile private var bypassStabilizationId: String? = null
    var stabilizationBefore by mutableStateOf<String?>(null)
        private set
    private val retimingDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val exportDirectory = File(context.cacheDir, "exports")
    private val heicAvailable by lazy { supportsHeicExport() }
    var scrubPosition by mutableStateOf<Long?>(null)
        private set
    private val timelineMediaIdle by derivedStateOf { scrubPosition == null }
    private var scrubPreview: ScrubPreview? = null
    private var scrubFrames: ScrubFrames? = null
    var scrubImage by mutableStateOf<ImageBitmap?>(null)
        private set
    private val clearScrubImage = Runnable { scrubImage = null }
    private val settleScrub = Runnable {
        scrubPosition?.let { scrubPreview?.request(it) }
        // A same-frame seek may not generate another rendered-frame callback.
        main.postDelayed(clearScrubImage, 750)
    }

    suspend fun prepareScrubFrames(asset: VideoAsset?) {
        if (asset == null) {
            scrubFrames = null
            return
        }
        val clip = state.timeline?.clips?.singleOrNull() ?: return
        val sourceMs = clip.sourceTimeAt(state.playheadMs)
        val existing = scrubFrames
        if (existing?.asset == asset && existing.at(sourceMs) != null) return
        val frames = ScrubFrames(asset, sourceMs)
        scrubFrames = frames
        try {
            val uri = withContext(Dispatchers.IO) { store.videoUri(asset) }
            frames.fill(context, uri)
        } catch (cancelled: CancellationException) {
            // Don't mistake an interrupted warm-up for a complete window on pause.
            if (scrubFrames === frames) scrubFrames = null
            throw cancelled
        } catch (error: java.io.IOException) {
            Log.d(TAG, "Scrub samples unavailable", error)
        }
    }

    @Volatile private var scrubSeekMs: Long? = null
    @Volatile private var inspectionFraming = PreviewViewport()
    private var comparePinned = false
    private var compareHeld = false
    private var copiedClip: LayerSelection? = null
    private var exportClipId: String? = null
    private val hdrEncoderSupport = mutableMapOf<VideoColor, Boolean>()
    private var hdrPreviewUsesDecoder = false
    private var playerUsesDecoderToneMap = false
    private var previewVideoColor: TimelineVideoColor? = null
    private var previewLongEdge: Int? = null
    private var transitionPreviewMode = TransitionPreviewMode.Normal
    private var playerUsesReplayableCache = false
    private var playerUsesCenteredNoise = false
    private var previewRetryAttempted = false
    private var previewRetryPending = false
    private var redrawPending = false
    private var refreshingPausedFrame = false
    private var compositingPreviewDirty = false
    private val restartPausedCompositingPreview = Runnable {
        if (!compositingPreviewDirty || state.playing || state.importing || state.export != null || scrubPosition != null) return@Runnable
        val timeline = history.current.timeline ?: return@Runnable
        try {
            rebuildPlayback(timeline, state.playheadMs, replacePlayer = true)
        } catch (error: Exception) {
            Log.w(TAG, "Could not refresh the paused compositing preview", error)
        }
    }
    private val restorePausedPreview = Runnable {
        val player = preview ?: return@Runnable
        if ((previewLongEdge != null || playerUsesCenteredNoise) && scrubPosition == null && player.playerError == null &&
            (!player.playWhenReady || player.playbackState == Player.STATE_ENDED) && !state.importing && state.export == null) {
            changePreviewResolution(state.playheadMs, resume = false)
        }
    }
    private val previewRedraw = Runnable {
        val preview = preview
        if (preview != null && redrawPending && state.frameVisible && !state.playing &&
            scrubPosition == null && preview.playerError == null) {
            redrawPending = false
            if (playerUsesReplayableCache) preview.experimentalRedrawLastFrame()
            else redrawCompositeFrame(preview)
        }
    }

    var state by mutableStateOf(EditorState())
        private set
    var player by mutableStateOf<Player?>(null)
        private set
    private val preview get() = player as? CompositionPlayer

    // A secondary decoder can stall without reporting a player error. Bound each
    // attempt, dropping to the existing single-decoder preview and finally cuts.
    private val transitionTimeout = Runnable {
        val current = preview ?: return@Runnable
        if (state.timeline?.hasCenteredTransitions() != true || state.playbackFailed ||
            current.playerError != null || previewRetryPending || state.export != null ||
            (state.frameVisible && current.playbackState != Player.STATE_BUFFERING)) return@Runnable
        val next = transitionPreviewMode.next()
        if (next == null) {
            current.pause()
            state = state.copy(ready = false, playing = false, playbackFailed = true, frameVisible = false)
            return@Runnable
        }
        transitionPreviewMode = next
        recoverVideoPreview(state.playheadMs, current.playWhenReady)
        if (next == TransitionPreviewMode.Cuts) state = state.copy(message = R.string.transition_preview_fallback)
    }

    private val playbackListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (player !== this@EditorModel.player) return
            val ready = state.durationMs > 0 && player.playbackState != Player.STATE_IDLE && player.playerError == null
            val playing = player.playerError == null && player.playWhenReady && player.playbackState != Player.STATE_ENDED
            if (state.ready != ready || state.playing != playing) state = state.copy(ready = ready, playing = playing)
            refreshPlayhead()
            if (redrawPending && !state.playing) scheduleVideoRedraw()
            if ((previewLongEdge != null || playerUsesCenteredNoise) && !state.playing && scrubPosition == null) {
                main.removeCallbacks(restorePausedPreview)
                main.postDelayed(restorePausedPreview, PausedPreviewRestoreDelayMs)
            }
        }

        override fun onRenderedFirstFrame() {
            if (!state.frameVisible) state = state.copy(frameVisible = true)
            scrubPreview?.frameRendered()
            if (scrubImage != null && (scrubPosition == null || scrubPosition == scrubSeekMs)) {
                main.removeCallbacks(clearScrubImage)
                main.postDelayed(clearScrubImage, 32)
            }
            if (redrawPending) scheduleVideoRedraw()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.w(TAG, "Preview failed at ${state.playheadMs}ms (${error.errorCodeName})", error)
            if (previewRetryPending) return
            val retryable = canRetryPreviewError(error.errorCode)
            val hdrFallback = retryable && state.timelineVideoColor?.containsHdr == true && !hdrPreviewUsesDecoder
            val transitionFallback = transitionPreviewMode.next()?.takeIf {
                retryable && state.timeline?.hasCenteredTransitions() == true &&
                    (previewRetryAttempted || isPreviewVideoError(error.errorCode))
            }
            val failed = preview
            val project = activeProject
            if (failed == null || project == null ||
                !(hdrFallback || transitionFallback != null || (retryable && !previewRetryAttempted))) {
                state = state.copy(ready = false, playing = false, playbackFailed = true, frameVisible = false)
                return
            }
            val position = scrubPosition ?: state.playheadMs
            val resume = state.playing
            previewRetryPending = true
            state = state.copy(ready = false, playing = false, frameVisible = false)
            main.post {
                if (activeProject?.id != project.id || preview !== failed) return@post
                previewRetryPending = false
                when {
                    hdrFallback -> hdrPreviewUsesDecoder = true
                    transitionFallback != null -> {
                        transitionPreviewMode = transitionFallback
                        previewRetryAttempted = true
                        if (transitionFallback == TransitionPreviewMode.Cuts) {
                            transitionFrameJob?.cancel()
                            transitionFrameRequest = emptyList()
                        }
                    }
                    else -> previewRetryAttempted = true
                }
                recoverVideoPreview(position, resume)
                if (!hdrFallback && transitionFallback == TransitionPreviewMode.Cuts && !state.playbackFailed) {
                    state = state.copy(message = R.string.transition_preview_fallback)
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            try {
                val (library, pendingTakes) = withContext(Dispatchers.IO) {
                    store.removeIncompleteImports()
                    val stale = System.currentTimeMillis() - 86_400_000L
                    exportDirectory.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.delete() }
                    Triple(store.list(), looks.listImported(), store.listPresets()) to store.cameraTakes(cleanEmpty = true)
                }
                val (savedProjects, savedLooks, presets) = library
                projects = savedProjects
                cameraTakes = pendingTakes
                importedLooks = savedLooks
                gradePresets = presets
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Project library failed to load", error)
                state = state.copy(message = R.string.project_library_failed)
            } finally {
                loadingProjects = false
            }
        }
    }

    suspend fun prepareCameraTake(look: LookSelection, intensity: Int, saturation: Int, vibrance: Int, proRes: Boolean): CameraTake =
        withContext(cameraTakeDispatcher) { store.prepareCameraTake(look, intensity, saturation, vibrance, proRes) }

    suspend fun saveCameraOriginal(take: CameraTake): Uri = withContext(cameraTakeDispatcher) {
        val pending = store.cameraTakes().firstOrNull { it.id == take.id }
            ?: throw java.io.IOException("Missing recording")
        saveExport(context, pending.file, "${pending.name}.${pending.type.extension}", MediaKind.Video, pending.type)
    }

    fun recoverCameraTakes() {
        if (loadingProjects) return
        viewModelScope.launch {
            val takes = withContext(cameraTakeDispatcher) { store.cameraTakes() }
            cameraTakes = takes.filterNot { take -> projects.any { it.id == take.id } }
        }
    }

    fun openCameraTake(take: CameraTake) {
        if (loadingProjects || state.importing || state.source != null || state.export != null) return
        state = state.copy(importing = true, message = null)
        viewModelScope.launch {
            try {
                val project = withContext(cameraTakeDispatcher) { store.commitCameraTake(take.id) }
                cameraTakes = cameraTakes.filterNot { it.id == project.id }
                updateLibrary(project)
                val media = withContext(Dispatchers.IO) { loadMedia(project) }
                showProject(media)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Camera take could not be opened", error)
                if (activeProject?.id == take.id) abandonActiveProject()
                state = state.copy(message = R.string.camera_take_open_failed)
                recoverCameraTakes()
            } finally {
                state = state.copy(importing = false)
            }
        }
    }

    fun deleteCameraTake(take: CameraTake) {
        if (loadingProjects || state.importing || state.source != null || state.export != null) return
        state = state.copy(importing = true, message = null)
        viewModelScope.launch {
            try {
                withContext(cameraTakeDispatcher) { store.deleteCameraTake(take.id) }
                cameraTakes = cameraTakes.filterNot { it.id == take.id }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Camera take could not be deleted", error)
                state = state.copy(message = R.string.camera_take_delete_failed)
            } finally {
                state = state.copy(importing = false)
            }
        }
    }

    fun openSampleClip() {
        val sample = Uri.parse("android.resource://${context.packageName}/${R.raw.onboarding_before}")
        importMedia(listOf(sample), MediaKind.Video)
    }

    // Share only the selected movie via the same temporary directory as finished exports.
    // A hard link keeps a large recording readable even after it moves into a project.
    suspend fun shareableTake(take: CameraTake): Uri = withContext(cameraTakeDispatcher) {
        check(take.file.isFile && take.file.length() > 0)
        check(exportDirectory.isDirectory || exportDirectory.mkdirs())
        val target = File(exportDirectory, "${UUID.randomUUID()}.${take.type.extension}")
        try {
            try {
                android.system.Os.link(take.file.path, target.path)
            } catch (_: android.system.ErrnoException) {
                take.file.copyTo(target)
            }
            FileProvider.getUriForFile(context, "${context.packageName}.exports", target,
                "${take.name}.${take.type.extension}")
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    fun importMedia(uris: List<Uri>, kind: MediaKind) {
        val sources = if (kind == MediaKind.Photo) uris.take(1) else uris.distinct()
        if (sources.isEmpty() || loadingProjects || state.importing || state.export != null) return
        pause()
        state = state.copy(importing = true, message = null)
        val ids = sources.map { UUID.randomUUID().toString() }
        val id = ids.first()
        mediaImportJob = viewModelScope.launch {
            var registered = false
            try {
                val media = withContext(Dispatchers.IO) {
                    val project = if (kind == MediaKind.Photo) {
                        val uri = sources.first()
                        val name = sourceName(context, uri, context.getString(R.string.untitled_photo))
                        store.copySource(id, kind, uri)
                        SavedProject(id, name, kind = kind)
                    } else {
                        val assets = sources.zip(ids).map { (uri, assetId) -> importVideoAsset(uri, assetId) }
                        SavedProject(
                            id, assets.first().name, kind = kind,
                            assets = assets.associateBy { it.id },
                            timeline = VideoTimeline(assets.map { it.fullClip(it.id) }),
                        )
                    }
                    loadMedia(project)
                }
                showProject(media)
                store.save(media.project)
                registered = true
                updateLibrary(media.project)
            } catch (error: CancellationException) {
                throw error
            } catch (_: AppleLogDecoderUnavailable) {
                state = state.copy(message = R.string.apple_log_decoder_unavailable)
            } catch (_: UnsupportedSource) {
                state = state.copy(message = if (kind == MediaKind.Photo) R.string.unsupported_photo else R.string.unsupported_video)
            } catch (error: Exception) {
                Log.w(TAG, "Import failed", error)
                if (activeProject?.id == id) abandonActiveProject()
                state = state.copy(message = if (kind == MediaKind.Photo) R.string.photo_import_failed else R.string.import_failed)
            } finally {
                if (!registered) withContext(NonCancellable + Dispatchers.IO) {
                    ids.forEach { assetId ->
                        runCatching { store.deleteSource(assetId, kind) }.onFailure { Log.w(TAG, "Import cleanup failed", it) }
                    }
                }
                state = state.copy(importing = false, appleLogImport = null)
                mediaImportJob = null
            }
        }
    }

    suspend fun projectThumbnail(project: SavedProject): Bitmap? = thumbnail(project.id) {
        val source = store.source(project)
        if (project.kind == MediaKind.Photo) readPhotoPreview(source, edge = 256).bitmap else videoThumbnail(source.uri)
    }

    suspend fun clipThumbnail(asset: VideoAsset, sourceMs: Long): Bitmap? =
        thumbnail("clip:${asset.id}:${if (asset.type == TimelineMedia.Image) 0 else sourceMs}", timelineMedia = true) {
            val uri = store.videoUri(asset)
            if (asset.type == TimelineMedia.Image) readPhotoPreview(EditorSource(uri, asset.name, MediaKind.Photo), 256).bitmap
            else videoThumbnail(uri, sourceMs)
        }

    suspend fun clipWaveform(asset: VideoAsset, chunkStartMs: Long): FloatArray? =
        withContext(waveformDispatcher) {
            val key = asset.id to chunkStartMs
            waveformCache.get(key) ?: try {
                awaitTimelineMediaIdle()
                waveformCache.get(key)?.let { return@withContext it }
                readWaveform(context, store.videoUri(asset), chunkStartMs)?.also { waveformCache.put(key, it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d(TAG, "Waveform unavailable for this clip", error)
                null
            }
        }

    private suspend fun awaitTimelineMediaIdle() {
        if (!timelineMediaIdle) snapshotFlow { timelineMediaIdle }.first { it }
    }

    private suspend fun thumbnail(id: String, timelineMedia: Boolean = false, load: () -> Bitmap?): Bitmap? {
        thumbnails.get(id)?.let { return it }
        return withContext(if (timelineMedia) timelineThumbnailDispatcher else thumbnailDispatcher) {
            if (timelineMedia) awaitTimelineMediaIdle()
            thumbnails.get(id) ?: runCatching { load() }.getOrNull()?.also { thumbnails.put(id, it) }
        }
    }

    suspend fun videoMetadata(asset: VideoAsset): VideoMetadata = withContext(Dispatchers.IO) {
        readVideoMetadata(store.originalVideoFile(asset.id), asset)
    }

    private fun videoThumbnail(uri: Uri, sourceMs: Long = 0): Bitmap? = MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(context, uri)
        retriever.getScaledFrameAtTime(sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 144)
    }

    fun lookFrameSource(exact: Boolean = false): LookFrameSource? {
        val source = state.source ?: return null
        if (source.kind == MediaKind.Photo) return LookFrameSource(source)
        val position = state.timeline?.editingPosition(state.playheadMs, state.selectedClip)
        val asset = position?.clip?.assetId?.let(state.assets::get)
        if (asset == null || !asset.type.isPicture) return null
        val kind = if (asset.type == TimelineMedia.Image) MediaKind.Photo else MediaKind.Video
        val sample = if (kind == MediaKind.Photo) 0L else if (exact) position.sourceMs else
            (position.sourceMs / 250L * 250L).coerceAtLeast(position.clip.startMs)
        return LookFrameSource(EditorSource(store.itemUri(asset.id), asset.name, kind), sample)
    }

    suspend fun lookFrame(key: LookFrameSource?): LookPreviewFrame = withContext(lookPreviewDispatcher) {
        if (key == null) return@withContext LookPreviewFrame.create(null, false)
        lookFrames.get(key)?.let { return@withContext it }
        val photo = key.source.kind == MediaKind.Photo
        val bitmap = runCatching {
            if (photo) readPhotoPreview(key.source, 256).bitmap
            else MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(context, key.source.uri)
                val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                retriever.getScaledFrameAtTime(key.sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 256, 256, params)
            }
        }.getOrNull()
        try {
            LookPreviewFrame.create(bitmap, photo).also { if (!it.isReference) lookFrames.put(key, it) }
        } finally {
            bitmap?.recycle()
        }
    }

    suspend fun lookThumbnail(key: LookFrameSource?, frame: LookPreviewFrame, look: LookSelection): Bitmap? =
        withContext(lookPreviewDispatcher) {
            if (look == Look.None) return@withContext frame.original
            if (key == null || frame.isReference) return@withContext looks[look]?.let(frame::render)
            val cacheKey = key to look
            lookThumbnails.get(cacheKey) ?: looks[look]?.let(frame::render)?.also { lookThumbnails.put(cacheKey, it) }
        }

    suspend fun matchInput(key: LookFrameSource): Bitmap? = withContext(lookPreviewDispatcher) {
        try {
            analysisFrame(key)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Could not read match frame", error)
            null
        }
    }

    suspend fun matchClipFrames(
        clip: VideoClip, asset: VideoAsset, whole: Boolean, sourceMs: Long,
    ): List<Bitmap> {
        val kind = if (asset.type == TimelineMedia.Image) MediaKind.Photo else MediaKind.Video
        val source = EditorSource(store.itemUri(asset.id), asset.name, kind)
        val times = if (whole && kind == MediaKind.Video) {
            (1..5).map { clip.startMs + (clip.sourceDurationMs - 1) * it / 6 }
        } else listOf(sourceMs.coerceIn(clip.startMs, clip.endMs - 1))
        return times.distinct().mapNotNull { time ->
            val key = LookFrameSource(source, time)
            val input = matchInput(key) ?: return@mapNotNull null
            val grade = clip.animation.evaluate(clip.grade, time)
            val resolved = grade.copy(localMask = grade.localMask?.resolvedAt(time),
                masks = grade.masks.map { it.copy(mask = it.mask.resolvedAt(time)) })
            renderMatchFrame(input, resolved, kind == MediaKind.Photo, time)
        }
    }

    suspend fun renderMatchFrame(bitmap: Bitmap, grade: GradeSettings, photo: Boolean, sourceMs: Long): Bitmap {
        if (grade == GradeSettings()) return bitmap
        return withContext(lookPreviewDispatcher) {
            try {
                val depth = grade.relight.analysis?.let { relightMaps.frame(it, sourceMs) }
                gradedComparisonFrame(bitmap, grade, looks, photo, depth)
            } catch (error: Exception) {
                Log.w(TAG, "Comparison frame failed", error)
                bitmap
            }
        }
    }

    private fun analysisFrame(key: LookFrameSource): Bitmap? =
        if (key.source.kind == MediaKind.Photo) readPhotoPreview(key.source, 480).bitmap
        else MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(context, key.source.uri)
            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
            retriever.getScaledFrameAtTime(key.sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 480, 480, params)
        }

    suspend fun samplePalette(): List<PaletteColor> {
        if (!canEditSelectedVisual()) return emptyList()
        val key = lookFrameSource(exact = true) ?: return emptyList()
        return withContext(lookPreviewDispatcher) {
            try {
                val input = analysisFrame(key) ?: return@withContext emptyList()
                PaletteColor.extract(input.matchPixels(), key.source.kind == MediaKind.Photo)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "Palette sampling failed", error)
                emptyList()
            }
        }
    }

    fun setFilmPrint(value: FilmPrint?) = editGrade { it.copy(filmPrint = value) }

    fun setAdjustmentLayers(layers: List<AdjustmentLayer>) {
        if (layers.size <= MaxAdjustmentLayers) editGrade { it.copy(adjustmentLayers = layers) }
    }

    fun editLayers(edits: Map<String, List<AdjustmentLayer>>) {
        if (!canEditSelectedVisual()) return
        if (state.playing) pause()
        val edit = history.current
        val updated = edit.timeline?.withLayerEdits(edits) ?: return
        if (updated == edit.timeline) return
        history.adjust(edit.copy(timeline = updated))
        applyGrade()
    }

    fun setSkinProtection(value: SkinProtection) {
        editGrade { it.copy(skinProtection = value.takeUnless { it == SkinProtection() }) }
    }

    fun setPalette(colors: List<PaletteColor>) {
        editGrade { it.copy(palette = colors) }
    }

    suspend fun autoGrade(): AdjustmentLayer? {
        if (!canEditSelectedVisual()) return null
        pause()
        val key = lookFrameSource(exact = true) ?: return null
        val base = state.grade
        val clip = state.selectedClip
        val layer = withContext(lookPreviewDispatcher) {
            try {
                val input = analysisFrame(key) ?: return@withContext null
                val depth = base.relight.analysis?.let { relightMaps.frame(it, key.sourceMs) }
                val frame = gradedComparisonFrame(input, base, looks, key.source.kind == MediaKind.Photo, depth)
                CinemaDNA.autoGrade(frame.matchPixels(), context.getString(R.string.auto_grade))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "Auto Grade analysis failed", error)
                null
            }
        }
        return layer?.takeIf { canEditSelectedVisual() && state.selectedClip == clip &&
            state.grade == base && lookFrameSource(exact = true) == key }
    }

    // Sample the entire frame. Look strip tiles crop landscape footage to portrait.
    suspend fun analyzeCinemaDNA(uri: Uri): CinemaCandidate? {
        if (!canEditSelectedVisual()) return null
        pause()
        val key = lookFrameSource() ?: return null
        val base = state.grade
        return withContext(lookPreviewDispatcher) {
            try {
                val reference = readTimelinePhoto(context.contentResolver, uri, 480)
                val photo = key.source.kind == MediaKind.Photo
                val input = analysisFrame(key) ?: return@withContext null
                val grade = base.copy(cinemaDNA = null)
                val depth = grade.relight.analysis?.let { relightMaps.frame(it, key.sourceMs) }
                val current = gradedComparisonFrame(input, grade, looks, photo, depth)
                val dna = CinemaDNA.match(current.matchPixels(), reference.matchPixels()) ?: return@withContext null
                val preview = gradedComparisonFrame(input, grade.copy(cinemaDNA = dna), looks, photo, depth)
                CinemaCandidate(base, reference, preview, dna)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                Log.w(TAG, "Cinema DNA analysis failed", error)
                null
            }
        }
    }

    fun setCinemaDNA(look: CinemaDNA?, commit: Boolean = false) {
        if (commit) commitGrade()
        editGrade { it.copy(cinemaDNA = look) }
        if (commit) commitGrade()
    }

    suspend fun readMatchImage(uri: Uri): Bitmap? = withContext(lookPreviewDispatcher) {
        val bitmap = runCatching { readTimelinePhoto(context.contentResolver, uri) }.getOrNull() ?: return@withContext null
        val size = previewDimensions(bitmap.width, bitmap.height, 480)
        Bitmap.createScaledBitmap(bitmap, size.width, size.height, true).also { if (it !== bitmap) bitmap.recycle() }
    }

    fun openProject(project: SavedProject) {
        if (state.importing || loadingProjects || state.source != null) return
        state = state.copy(importing = true, message = null)
        viewModelScope.launch {
            try {
                val media = withContext(Dispatchers.IO) { loadMedia(project) }
                showProject(media)
                if (project.timeline == null && media.project.timeline != null) {
                    store.save(media.project)
                    projects = projects.map { if (it.id == project.id) media.project else it }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Project failed to open", error)
                abandonActiveProject()
                state = state.copy(message = R.string.project_open_failed)
            } finally {
                state = state.copy(importing = false)
            }
        }
    }

    private data class OpenMedia(val project: SavedProject, val source: EditorSource, val photo: PhotoPreview?)

    private fun loadMedia(project: SavedProject): OpenMedia {
        val source = store.source(project)
        if (source.kind == MediaKind.Photo) return OpenMedia(project, source, readPhotoPreview(source))
        val timelineProject = if (project.timeline == null) {
            val asset = inspectVideo(context, source.uri, project.id, project.name)
            project.copy(
                assets = mapOf(asset.id to asset),
                timeline = VideoTimeline(listOf(asset.fullClip(project.id, project.grade))),
            )
        } else {
            project
        }
        return OpenMedia(timelineProject, source, null)
    }

    private var matchSession: ShotMatchSession? = null

    fun shotMatchSession(clipId: String?): ShotMatchSession {
        matchSession?.takeIf { it.clipId == clipId }?.let { return it }
        discardMatchSession()
        return ShotMatchSession(clipId).also { matchSession = it }
    }

    private fun discardMatchSession() {
        matchSession?.analysis?.value?.cancel()
        matchSession?.imageJob?.cancel()
        matchSession = null
    }

    private fun showProject(media: OpenMedia) {
        discardMatchSession()
        releasePlayer()
        inspectionFraming = PreviewViewport()
        comparePinned = false
        compareHeld = false
        copiedClip = null
        exportClipId = null
        val project = media.project
        activeProject = project
        history = EditHistory(EditorEdit(project.grade, project.timeline, project.canvas))
        photoPreview = media.photo?.bitmap
        val monitor = ScopeDisplay.load(preferences)
        val showScopes = preferences.getBoolean("scopes.enabled", false)
        scopeFeed = createScopeFeed().apply { visible = showScopes; display = monitor }
        state = EditorState(scopes = showScopes, scopeDisplay = monitor, source = media.source, grade = project.grade, assets = project.assets,
            photoSize = media.photo?.sourceSize, photoMime = media.photo?.mime)
        val timeline = project.timeline ?: return
        rebuildPlayback(timeline, 0)
    }

    private fun createPreview(layered: Boolean, replayableCache: Boolean): CompositionPlayer {
        val builder = CompositionPlayer.Builder(context)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setAudioMixerFactory(TimelineAudioMixerFactory)
        if (layered) {
            builder.setVideoGraphFactory(MultipleInputVideoGraph.Factory(DefaultVideoFrameProcessor.Factory.Builder().build()))
        }
        if (replayableCache) builder.experimentalSetEnableReplayableCache(true)
        return builder.build()
    }

    fun retryVideoPreview() {
        if (!state.playbackFailed || state.importing || state.export != null) return
        previewRetryAttempted = false
        recoverVideoPreview(state.playheadMs, resume = false)
    }

    private fun recoverVideoPreview(position: Long, resume: Boolean) {
        val timeline = history.current.timeline ?: return
        if (activeProject == null) return
        try {
            rebuildPlayback(timeline, position, resume = resume, replacePlayer = true)
        } catch (error: Exception) {
            Log.w(TAG, "Could not restart the video preview", error)
            state = state.copy(ready = false, playing = false, playbackFailed = true, frameVisible = false)
        }
    }

    private suspend fun importVideoAsset(uri: Uri, id: String): VideoAsset {
        val name = if (uri.scheme == "android.resource") context.getString(R.string.home_sample_title)
        else sourceName(context, uri, context.getString(R.string.untitled_clip))
        store.copySource(id, MediaKind.Video, uri)
        val original = store.originalVideoFile(id)
        val originalUri = Uri.fromFile(original)
        val log = inspectAppleLogMedia(context, originalUri)
        if (log == null || (!log.isProRes && supportsAppleLogDecoder(context, originalUri))) {
            return inspectVideo(context, originalUri, id, name, knownLog = log?.profile, knownLogFullRange = log?.fullRange)
        }
        if (!ProResEncoder.isLogSourcePreparationAvailable) throw AppleLogDecoderUnavailable()
        val proxyEdge = appleLogProxyEdge(log.width, log.height) ?: throw AppleLogDecoderUnavailable()
        val operation = currentCoroutineContext()[Job]
        withContext(Dispatchers.Main.immediate) { state = state.copy(appleLogImport = AppleLogImportProgress()) }
        val compatible = store.preparedLogFile(id)
        try {
            ProResEncoder.prepareLogSource(original, compatible, maxLongEdge = proxyEdge) { progress ->
                main.post {
                    val preparing = state.appleLogImport
                    if (operation?.isActive == true && preparing != null && !preparing.cancelling) {
                        state = state.copy(appleLogImport = preparing.copy(percent = progress.coerceIn(0, 100)))
                    }
                }
            }
            val preparedUri = Uri.fromFile(compatible)
            if (!supportsAppleLogDecoder(context, preparedUri)) throw AppleLogDecoderUnavailable()
            val asset = inspectVideo(context, preparedUri, id, name, knownLog = log.profile, knownLogFullRange = false)
            val sourceMime = when (log.codec) {
                "apcn" -> "video/prores-422"
                "apch" -> "video/prores-422-hq"
                "hvc1", "hev1" -> MimeTypes.VIDEO_H265
                "avc1", "avc3" -> MimeTypes.VIDEO_H264
                else -> VideoCodec.ProRes422.mime
            }
            val rotated = (log.width > log.height && asset.width < asset.height) ||
                (log.width < log.height && asset.width > asset.height)
            val originalSize = if (log.width > 0 && log.height > 0) {
                if (rotated) ExportDimensions(log.height, log.width) else ExportDimensions(log.width, log.height)
            } else null
            return asset.copy(videoMime = sourceMime, sourceBitrate = null,
                originalLogSize = originalSize?.takeUnless { it == ExportDimensions(asset.width, asset.height) })
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { state = state.copy(appleLogImport = null) }
        }
    }

    fun cancelAppleLogImport() {
        val preparing = state.appleLogImport ?: return
        if (preparing.cancelling) return
        state = state.copy(appleLogImport = preparing.copy(cancelling = true))
        mediaImportJob?.cancel()
    }

    private fun createScopeFeed(): ScopeFeed {
        lateinit var feed: ScopeFeed
        feed = ScopeFeed(
            onFrame = { frame ->
                main.post {
                    if (scopeFeed === feed && feed.visible) state = state.copy(scopeFrame = frame)
                }
            },
            onVideoColor = { requested, hdr ->
                main.post {
                    val mode = state.timelineVideoColor
                    if (scopeFeed === feed && mode?.native == requested && mode.containsHdr) {
                        state = state.copy(previewToneMapped = !hdr)
                    }
                }
            },
        )
        return feed
    }

    fun photoFrame(bitmap: Bitmap, success: Boolean) {
        if (photoPreview !== bitmap) return
        state = state.copy(ready = success, frameVisible = success, playbackFailed = !success)
    }

    fun toggleScopes() {
        val visible = !state.scopes
        preferences.edit { putBoolean("scopes.enabled", visible) }
        scopeFeed?.visible = visible
        state = state.copy(scopes = visible, scopeFrame = null)
        refreshVideoFrame()
    }

    fun updateViewerAssist(display: ScopeDisplay) {
        val before = state.scopeDisplay
        if (display == before) return
        display.save(preferences)
        scopeFeed?.display = display
        state = state.copy(scopeDisplay = display)
        if (display.assist != before.assist || display.threshold != before.threshold) refreshVideoFrame()
    }

    fun deleteProject(project: SavedProject) {
        if (loadingProjects || state.importing || state.source != null) return
        loadingProjects = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { store.remove(project) }
                thumbnails.remove(project.id)
                projects = projects.filterNot { it.id == project.id }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Project deletion failed", error)
                state = state.copy(message = R.string.project_delete_failed)
            } finally {
                loadingProjects = false
            }
        }
    }

    fun closeClip() {
        if (state.replacement != null) {
            closeClipReplacement()
            return
        }
        if (state.importing || state.maskTracking != null || state.export != null) return
        commitGrade()
        abandonActiveProject()
    }

    private fun abandonActiveProject() {
        discardMatchSession()
        cancelRelight()
        cancelCutout()
        clearNoiseMeasurement()
        stackMaskId = null
        resetMaskDrawing()
        setGradeSampleTarget(null)
        releasePlayer()
        activeProject = null
        photoPreview = null
        scopeFeed?.visible = false
        scopeFeed = null
        comparePinned = false
        compareHeld = false
        state = EditorState()
    }

    private fun updateLibrary(project: SavedProject) {
        projects = listOf(project) + projects.filterNot { it.id == project.id }
    }

    private fun pause() {
        previewRangeEnd = null
        player?.pause()
        finishActiveScrub()
        refreshPlayhead()
    }

    fun onBackgrounded() {
        pause()
        setCompareHeld(false)
        commitGrade()
    }

    fun togglePlayback() {
        if (scrubPosition != null) return
        val preview = player ?: return
        previewRangeEnd = null
        if (state.playing) {
            preview.pause()
        } else {
            val restart = preview.playbackState == Player.STATE_ENDED || state.playheadMs >= state.durationMs - 1
            playPreview(if (restart) 0L else null)
        }
    }

    fun choosePreviewQuality(value: PreviewQuality) {
        if (previewQuality == value) return
        previewQuality = value
        preferences.edit { putString(PreviewQuality.PreferenceKey, value.name) }
        if (state.playing || state.timeline?.let { it.hasCenteredTransitions() || it.hasTrackMattes() } == true) {
            changePreviewResolution(state.playheadMs, resume = state.playing)
        }
    }

    private fun playPreview(position: Long? = null) {
        val player = preview ?: return
        val target = position ?: player.currentPosition
        if (changePreviewResolution(target, resume = true)) return
        if (position != null) player.seekTo(position)
        player.play()
    }

    private fun changePreviewResolution(position: Long, resume: Boolean): Boolean {
        val timeline = state.timeline ?: return false
        val project = activeProject ?: return false
        if (previewLimit(timeline, project, resume) == previewLongEdge &&
            (resume && timeline.usesCenteredNoise()) == playerUsesCenteredNoise) return false
        return try {
            rebuildPlayback(timeline, position, project, resume = resume, preserveFrame = true)
            true
        } catch (error: Exception) {
            Log.w(TAG, "Could not change the preview resolution", error)
            false
        }
    }

    private fun previewLimit(timeline: VideoTimeline, project: SavedProject, playing: Boolean): Int? {
        val centered = timeline.hasCenteredTransitions()
        val quality = if (centered && transitionPreviewMode != TransitionPreviewMode.Normal) PreviewQuality.Low else previewQuality
        if (!playing && !centered && !timeline.hasTrackMattes()) return null
        return quality.playbackLimit(project.canvasFor(timeline), timeline, project.assets, playing)
    }

    private fun VideoTimeline.usesCenteredNoise() = trackRows().any { row ->
        !row.settings.hidden && row.kind.isPicture &&
            row.items.any { it.clip.mayUseCenteredNoise() }
    }

    fun stepFrame(direction: Int, count: Int = 1) {
        val player = preview ?: return
        if (!state.ready || state.importing) return
        val fps = state.videoCanvas?.exportFps ?: return
        pause()
        commitGrade()
        val timeline = history.current.timeline ?: return
        val target = steppedTimelineTime(state.playheadMs, direction * count.coerceIn(FrameStepRange), fps, timeline.durationMs)
        player.seekTo(target)
        publishPosition(target)
    }

    fun beginScrub(liveInspector: Boolean = true) {
        if (scrubPosition != null) return
        val player = preview ?: return
        commitGrade()
        scrubPosition = state.playheadMs
        if (scrubFrames?.asset != state.scrubSource()) scrubFrames = null
        main.removeCallbacks(clearScrubImage)
        scrubImage = null
        scrubPreview = ScrubPreview(
            state.durationMs, state.videoCanvas?.exportFps,
            schedule = { task, delay -> main.postDelayed(task, delay) },
            cancel = { main.removeCallbacks(it) },
        ) { target ->
            if (player.playerError == null) {
                // A tap begins and ends in one input callback. Only change decoder
                // and audio modes if we actually dispatch an intermediate seek.
                if (scrubSeekMs == null) player.setScrubbingModeEnabled(true)
                scrubSeekMs = target
                // The timeline has its own touch clock. Avoid invalidating the whole
                // workspace for every frame unless an inspector needs live values.
                if (liveInspector) publishPosition(target)
                player.seekTo(target)
            }
        }
        previewRangeEnd = null
        main.removeCallbacks(restorePausedPreview)
        // Keep the current video graph for the gesture so pausing to scrub cannot rebuild it.
        player.pause()
    }

    fun scrubTo(positionMs: Long) {
        if (scrubPosition == null) return
        val target = positionMs.coerceIn(0, state.durationMs)
        if (scrubPosition == target) return
        scrubPosition = target
        main.removeCallbacks(clearScrubImage)
        main.removeCallbacks(settleScrub)
        val frames = scrubFrames
        val clip = state.timeline?.clips?.singleOrNull()
        scrubImage = if (frames != null && clip != null && frames.asset.id == clip.assetId && target < clip.durationMs)
            frames.at(clip.sourceTimeAt(target)) else null
        // Keep the exact decoder idle during a cache hit. A stationary finger
        // still gets a full-quality frame without having to end the gesture.
        if (scrubImage != null) {
            scrubPreview?.discardPending()
            main.postDelayed(settleScrub, 120)
        } else scrubPreview?.request(target)
    }

    private fun stopScrubPreview(keepImage: Boolean = false) {
        main.removeCallbacks(settleScrub)
        main.removeCallbacks(clearScrubImage)
        if (keepImage && scrubImage != null) main.postDelayed(clearScrubImage, 750)
        else scrubImage = null
        scrubPreview?.stop()
        scrubPreview = null
        scrubSeekMs = null
    }

    fun finishActiveScrub() {
        val positionMs = scrubPosition ?: return
        val player = preview
        stopScrubPreview(keepImage = true)
        // Leave scrubbing mode before the exact seek, including an end-of-timeline release.
        player?.setScrubbingModeEnabled(false)
        publishPosition(positionMs)
        player?.seekTo(positionMs)
        scrubPosition = null
        if (redrawPending) scheduleVideoRedraw()
        scheduleCompositingPreviewRestart()
        if (previewLongEdge != null) {
            main.removeCallbacks(restorePausedPreview)
            main.postDelayed(restorePausedPreview, PausedPreviewRestoreDelayMs)
        }
    }

    fun setInspectionZoom(percent: Int) = inspect(PreviewViewport(percent.coerceIn(50, 800) / 100f))

    fun inspect(view: PreviewViewport) {
        if (!state.ready || state.importing || view == state.viewport) return
        inspectionFraming = view
        state = state.copy(viewport = view)
        refreshVideoFrame()
    }

    fun refreshPlayhead() {
        val preview = player ?: return
        if (!state.ready || state.timeline == null || scrubPosition != null || refreshingPausedFrame) return
        val end = previewRangeEnd
        if (end != null && preview.currentPosition >= end) {
            previewRangeEnd = null
            preview.pause()
            preview.seekTo(end)
            publishPosition(end)
        } else {
            publishPosition(preview.currentPosition)
        }
        val timeline = state.timeline ?: return
        val position = state.playheadMs
        if (timeline.transitions.isNotEmpty() && transitionFrameWindow != position / 2_500L) {
            activeProject?.let { project ->
                prepareTransitionFrames(timeline, project, position)
            }
        }
        if (audioPeak != 0f && (!state.playing || SystemClock.elapsedRealtime() - lastMeterUpdate > 360)) audioPeak = 0f
    }

    private fun publishPosition(position: Long) {
        val timeline = state.timeline ?: return
        val time = position.coerceIn(0, timeline.durationMs)
        val location = timeline.editingPosition(time, state.selectedClip)
        if (state.playheadMs == time && state.selectedClip == location?.clip?.id) return
        state = state.copy(playheadMs = time, selectedClip = location?.clip?.id,
            grade = location?.let { it.clip.gradeAt(it.localMs) } ?: GradeSettings())
    }

    private fun prepareTransitionFrames(timeline: VideoTimeline, project: SavedProject, position: Long) {
        transitionFrameWindow = position / 2_500L
        val liveTransitions = state.timelineVideoColor?.native?.isHdr == true &&
            !hdrPreviewUsesDecoder && transitionPreviewMode == TransitionPreviewMode.Normal
        val spans = if (timeline.transitions.isEmpty() || liveTransitions ||
            transitionPreviewMode == TransitionPreviewMode.Cuts) emptyList() else timeline.trackRows()
            .flatMap(timeline::transitionSpans)
            .sortedBy { kotlin.math.abs(it.cut.timeMs - position) }
        val motion = if (transitionPreviewMode == TransitionPreviewMode.Normal) {
            spans.take(2).flatMap { it.motionPlan(project.assets) }.distinct()
        } else emptyList()
        val edges = spans.asSequence()
            .flatMap { span -> sequenceOf(span.cut.previewEdge(position >= span.cut.timeMs, project.assets),
                span.cut.previewEdge(position < span.cut.timeMs, project.assets)) }
            .distinct()
            .take(8)
            .toList()
        val request = edges + motion
        if (request == transitionFrameRequest) return
        transitionFrameRequest = request
        transitionFrameJob?.cancel()
        if (request.all { transitionPreviewFrames[it] != null }) return
        transitionFrameJob = viewModelScope.launch {
            withContext(transitionFrameDispatcher) {
                for (edge in edges) {
                    ensureActive()
                    try {
                        transitionPreviewFrames.load(edge, project.assets.getValue(edge.assetId))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.d(TAG, "Could not read a transition preview frame", error)
                    }
                }
            }
            if (activeProject?.id == project.id && !state.playing) refreshVideoFrame()
            if (motion.isEmpty()) return@launch
            withContext(transitionFrameDispatcher) {
                for ((id, samples) in motion.groupBy { it.assetId }) {
                    try {
                        transitionPreviewFrames.loadMotion(samples, project.assets.getValue(id), motion.size)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        Log.d(TAG, "Transition handle unavailable", error)
                    }
                }
            }
            if (request.any { transitionPreviewFrames[it] == null }) transitionFrameRequest = emptyList()
            if (activeProject?.id == project.id && !state.playing) refreshVideoFrame()
        }
    }

    private fun seekAfterTimelineEdit(position: Long) {
        val target = position.coerceIn(0L, (state.durationMs - 1).coerceAtLeast(0))
        if (state.playheadMs != target) preview?.seekTo(target)
        publishPosition(target)
    }

    fun selectClip(id: String) {
        if (!state.ready || state.importing) return
        val item = history.current.timeline?.findClip(id)?.item ?: return
        holdTimelinePlayback()
        selectPausedClip(item)
    }

    private fun selectPausedClip(item: PlacedClip) {
        val time = item.selectionTime(state.playheadMs, state.videoCanvas?.exportFps)
        state = state.copy(selectedClip = item.clip.id, grade = item.clip.gradeAt(time - item.timeMs))
        if (time != state.playheadMs) {
            player?.seekTo(time)
            publishPosition(time)
        }
    }

    fun holdTimelinePlayback() {
        pause()
        commitGrade()
    }

    fun trimClip(id: String, startMs: Long, endMs: Long) = editTimeline { timeline ->
        val clip = timeline.findClip(id)?.item?.clip ?: return@editTimeline timeline
        val asset = activeProject?.assets?.get(clip.assetId) ?: return@editTimeline timeline
        timeline.trimPlaced(id, startMs, endMs, asset)
    }

    fun setClipSpeed(id: String, speed: Int) = changeRetiming(id) {
        it.withConstantSpeed(speed)
    }

    fun setSpeedRamp(id: String, points: List<SpeedPoint>) = changeRetiming(id) {
        val length = state.assets[it.assetId]?.durationMs ?: it.endMs
        val ramp = points.filter { point -> point.sourceMs in 0..length }
            .map { point -> point.copy(rate = point.rate.coerceIn(ClipSpeedRange),
                outgoing = point.outgoing.normalized(), incoming = point.incoming.normalized()) }
            .distinctBy(SpeedPoint::sourceMs).sortedBy(SpeedPoint::sourceMs).take(MaxSpeedPoints)
        it.copy(speedPoints = ramp)
    }

    fun setReverse(id: String, enabled: Boolean) = changeRetiming(id) { it.copy(reversed = enabled) }

    fun setOpticalFlow(id: String, enabled: Boolean) = setFrameInterpolation(id,
        if (enabled) FrameInterpolation.Flow else FrameInterpolation.Sampling)

    fun setFrameInterpolation(id: String, mode: FrameInterpolation) = changeRetiming(id) {
        it.copy(opticalFlow = mode == FrameInterpolation.Flow, frameBlending = mode == FrameInterpolation.Blending)
    }

    fun setRetimedAudio(id: String, mode: RetimedAudio) = changeRetiming(id) { it.copy(retimedAudio = mode) }

    fun addInlineFreeze(id: String) {
        val item = state.timeline?.findClip(id)?.item?.takeIf { it.contains(state.playheadMs) } ?: return
        val clip = item.clip
        val asset = state.assets[clip.assetId]?.takeIf { it.type in setOf(TimelineMedia.Footage, TimelineMedia.Overlay) } ?: return
        val project = activeProject ?: return
        if (clip.inlineFreezes.size >= 32) return
        val requested = clip.sourceTimeAt(state.playheadMs - item.timeMs)
        pause()
        viewModelScope.launch {
            val frameAndEnd = try {
                withContext(Dispatchers.IO) {
                    val times = frameTimestamps(context, store.videoUri(asset), requested * 1_000 + asset.frameMs * 2_000)
                    val hit = times.binarySearch(requested * 1_000 + 499L)
                    val index = (if (hit >= 0) hit else -hit - 2).coerceAtLeast(0)
                    val frame = ((times[index] + 500L) / 1_000).coerceIn(clip.startMs, clip.endMs - 1)
                    val end = ((times.getOrNull(index + 1)?.plus(500L)?.div(1_000) ?: (frame + asset.frameMs)))
                        .coerceIn(frame + 1, minOf(clip.endMs, frame + 1_000))
                    frame to end
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                state = state.copy(message = R.string.freeze_failed)
                return@launch
            }
            if (activeProject?.id != project.id || state.timeline?.findClip(id)?.item?.clip != clip) return@launch
            val (frame, end) = frameAndEnd
            val freeze = InlineFreeze(frame, end - frame, DefaultFreezeMs)
            if (clip.inlineFreezes.any { it.sourceMs < freeze.endMs && freeze.sourceMs < it.endMs }) return@launch
            changeRetiming(id) { it.copy(inlineFreezes = (it.inlineFreezes + freeze).sortedBy(InlineFreeze::sourceMs)) }
        }
    }

    fun changeInlineFreeze(id: String, sourceMs: Long, durationMs: Long?) = changeRetiming(id) { clip ->
        clip.copy(inlineFreezes = clip.inlineFreezes.mapNotNull {
            if (it.sourceMs != sourceMs) it else durationMs?.let { value -> it.copy(durationMs = value.coerceIn(FreezeDurationRange)) }
        })
    }

    fun setOpticalFlowQuality(id: String, quality: OpticalFlowQuality) = changeRetiming(id) {
        it.copy(opticalFlowQuality = quality)
    }

    fun canStabilize(id: String): Boolean {
        val selection = state.timeline?.findClip(id) ?: return false
        val clip = selection.item.clip
        return state.ready && !state.importing && state.export == null && state.maskTracking == null &&
            canEditCompositing(id) && clip.freezeSourceMs == null && state.assets[clip.assetId]?.type == TimelineMedia.Footage
    }

    fun stabilize(id: String) {
        if (!canStabilize(id)) return
        if (!com.aftab.gradelab.purchases.ProBilling.get(context).requirePro(
                context.getString(R.string.ui_stabilize_your_footage_and_export_smoother_video))) return
        pause()
        commitGrade()
        val project = activeProject ?: return
        val clip = history.current.timeline?.findClip(id)?.item?.clip ?: return
        val asset = project.assets[clip.assetId] ?: return
        state = state.copy(importing = true, stabilizationProgress = 0, message = null)
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val operation = requireNotNull(coroutineContext[Job])
            try {
                val result = withContext(retimingDispatcher) {
                    analyzeStabilization(context, store.videoUri(asset), clip, asset) { progress ->
                        main.post {
                            if (stabilizationJob === operation) state = state.copy(stabilizationProgress = progress)
                        }
                    }.also { it.zoom }
                }
                if (stabilizationJob !== operation || activeProject?.id != project.id ||
                    history.current.timeline?.findClip(id)?.item?.clip != clip) return@launch
                state = state.copy(importing = false, stabilizationProgress = null)
                editTimeline { it.mapClip(id) { current -> current.copy(stabilization = result) } }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Stabilization analysis failed", error)
                if (stabilizationJob === operation) state = state.copy(message = R.string.stabilize_failed)
            } finally {
                if (stabilizationJob === operation) {
                    stabilizationJob = null
                    state = state.copy(importing = false, stabilizationProgress = null)
                }
            }
        }
        stabilizationJob = job
        job.start()
    }

    fun cancelStabilization() {
        val job = stabilizationJob ?: return
        stabilizationJob = null
        state = state.copy(importing = false, stabilizationProgress = null)
        job.cancel()
    }

    fun inspectStabilization(id: String?) {
        if (stabilizationBefore == id) return
        bypassStabilizationId = id
        stabilizationBefore = id
        refreshVideoFrame()
    }

    fun changeStabilization(id: String, change: Stabilization.() -> Stabilization) {
        if (!canStabilize(id)) return
        if (!com.aftab.gradelab.purchases.ProBilling.get(context).requirePro(
                context.getString(R.string.ui_adjust_stabilization_and_export_smoother_video_with))) return
        editTimeline { it.mapClip(id) { clip -> clip.copy(stabilization = clip.stabilization?.change()) } }
    }

    fun removeStabilization(id: String) {
        if (!canStabilize(id)) return
        inspectStabilization(null)
        editTimeline { it.mapClip(id) { clip -> clip.copy(stabilization = null) } }
    }

    fun cancelRetiming() {
        val job = retimingJob ?: return
        retimingJob = null
        state = state.copy(importing = false, retimingProgress = null)
        job.cancel()
    }

    private fun changeRetiming(id: String, change: (VideoClip) -> VideoClip) {
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null) return
        pause()
        commitGrade()
        val project = activeProject ?: return
        val before = history.current.timeline ?: return
        val item = before.findClip(id)?.item ?: return
        if (!before.canEditClip(id)) return
        val source = project.assets[item.clip.assetId] ?: return
        if (source.type !in setOf(TimelineMedia.Footage, TimelineMedia.Overlay, TimelineMedia.Audio) || item.clip.freezeSourceMs != null) return
        val authored = change(item.clip)
        if (authored == item.clip) return
        val canvasFps = project.canvasFor(before).exportFps
        val scale = authored.interpolationScale(source.exportFps, canvasFps)
        val needsPicture = authored.reversed || scale > 1
        val prepared = authored.retimedPicture?.takeIf { needsPicture && it.usable(authored, scale) }
        if (needsPicture && prepared == null && (source.type !in setOf(TimelineMedia.Footage, TimelineMedia.Overlay) || authored.audioOnly ||
                !canPrepareHdrPicture(source))) {
            state = state.copy(message = R.string.retiming_unavailable)
            return
        }
        val target = authored.copy(retimedPicture = prepared)
        val next = before.changeClipTiming(id, target)
        if (next == before) {
            state = state.copy(message = R.string.timeline_cannot_place)
            return
        }
        val position = if (target.reversed != item.clip.reversed) item.timeMs
            else next.positionAfterEdit(before, state.playheadMs, state.selectedClip)
        if (!needsPicture || prepared != null) {
            editTimeline(position = { position }) { next }
            return
        }

        state = state.copy(importing = true, retimingProgress = 0, message = null)
        val proxy = RetimedPicture(UUID.randomUUID().toString(), authored.startMs, authored.endMs, scale,
            authored.reversed, authored.opticalFlowQuality, authored.frameInterpolation,
            if (scale > 1) authored.visibleFreezes().map { it.sourceMs until it.endMs } else emptyList())
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val operation = requireNotNull(coroutineContext[Job])
            var committed = false
            try {
                val updateProgress: (Int) -> Unit = { progress ->
                    main.post {
                        if (retimingJob === operation) state = state.copy(retimingProgress = progress)
                    }
                }
                val asset = if (source.videoColor.isHdr) {
                    prepareHdrRetiming(source, proxy, canvasFps, updateProgress)
                } else withContext(retimingDispatcher) {
                    renderRetimedPicture(context, store.videoUri(source), source, proxy, store.retimedFile(proxy.assetId),
                        canvasFps, updateProgress)
                }
                if (retimingJob !== operation) return@launch
                val current = activeProject?.takeIf { it.id == project.id } ?: return@launch
                if (history.current.timeline != before) return@launch
                val timeline = next.mapClip(id) { it.copy(retimedPicture = proxy) }
                val expanded = current.copy(assets = current.assets + (asset.id to asset))
                rebuildPlayback(timeline, position, expanded)
                activeProject = expanded
                history.adjust(history.current.copy(timeline = timeline))
                commitGrade()
                committed = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not prepare retimed video", error)
                if (retimingJob === operation) state = state.copy(message = R.string.retiming_failed)
            } catch (error: OutOfMemoryError) {
                Log.w(TAG, "Not enough memory to prepare retimed video", error)
                if (retimingJob === operation) state = state.copy(message = R.string.retiming_failed)
            } finally {
                // Returning from off-thread cleanup can itself be cancelled. Clear the UI first.
                if (retimingJob === operation) {
                    retimingJob = null
                    state = state.copy(importing = false, retimingProgress = null)
                }
                if (!committed) withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        runCatching { store.deleteSource(proxy.assetId, MediaKind.Video) }
                    }
                }
            }
        }
        retimingJob = job
        job.start()
    }

    fun setFreezeDuration(id: String, durationMs: Long) = editTimeline { timeline ->
        val clip = timeline.findClip(id)?.item?.clip ?: return@editTimeline timeline
        val next = timeline.resizeFreeze(id, durationMs)
        if (next == timeline && durationMs != clip.durationMs) {
            state = state.copy(message = R.string.timeline_cannot_place)
        }
        next
    }

    fun canPrepareHdrPicture(asset: VideoAsset): Boolean =
        !asset.videoColor.isHdr || supportsHdrEncoding(asset.videoColor)

    private fun hdrPreparationSettings(source: VideoAsset, fps: Double): ExportSettings.Video {
        val dimensions = previewDimensions(source.width, source.height, 1920)
        val size = ExportDimensions((dimensions.width and -2).coerceAtLeast(2),
            (dimensions.height and -2).coerceAtLeast(2))
        return ExportSettings.Video(size, VideoQuality.High, color = source.videoColor,
            type = ExportFileType.Mp4, fps = fps)
    }

    private suspend fun prepareHdrRetiming(
        source: VideoAsset, proxy: RetimedPicture, canvasFps: Double, progress: (Int) -> Unit,
    ): VideoAsset {
        val fps = maxOf(canvasFps, source.exportFps).coerceIn(24.0, 60.0)
        val settings = hdrPreparationSettings(source, fps)
        val duration = (proxy.endMs - proxy.startMs) * proxy.scale
        val output = store.retimedFile(proxy.assetId)
        val directory = requireNotNull(output.parentFile)
        val copies = if (proxy.reversed) 3 else 1
        check(android.os.StatFs(directory.absolutePath).availableBytes >
            copies * settings.estimateBytes(duration, audio = false) + 64L * 1024 * 1024)
        val preparation = if (proxy.reversed) File.createTempFile("hdr-reverse-", ".mp4", directory) else output
        try {
            val flow = proxy.quality.takeIf { proxy.scale > 1 && proxy.interpolation == FrameInterpolation.Flow }
            val first = proxy.startMs * 1_000
            val bypassMotion = proxy.sourceHolds.map {
                (it.first * 1_000 - first) * proxy.scale until ((it.last + 1) * 1_000 - first) * proxy.scale
            }
            val composition = hdrPreparationComposition(source, store.videoUri(source),
                first, proxy.endMs * 1_000, fps, settings.size, scale = proxy.scale, flow = flow,
                frameBlending = proxy.scale > 1 && proxy.interpolation == FrameInterpolation.Blending,
                bypassMotion = bypassMotion)
            runTransformer(composition, preparation, settings, duration * 1_000, independentFrames = proxy.reversed) {
                progress(if (proxy.reversed) it * 75 / 100 else it)
            }
            return withContext(retimingDispatcher) {
                if (!matchesHdrExport(preparation, source.videoColor)) throw HdrExportUnavailable()
                if (proxy.reversed) {
                    reverseIndependentVideo(preparation, output, duration * 1_000, fps) { progress(75 + it / 4) }
                    if (!matchesHdrExport(output, source.videoColor)) throw HdrExportUnavailable()
                }
                inspectVideo(context, Uri.fromFile(output), proxy.assetId, source.name).copy(durationMs = duration)
            }
        } finally {
            if (proxy.reversed) withContext(NonCancellable + Dispatchers.IO) { preparation.delete() }
        }
    }

    fun freezeFrame(id: String) {
        if (!state.ready || !state.frameVisible || state.importing || state.export != null || state.maskTracking != null) return
        pause()
        commitGrade()
        val project = activeProject ?: return
        val before = history.current.timeline ?: return
        val item = before.findClip(id)?.item ?: return
        val source = project.assets[item.clip.assetId] ?: return
        if (source.type != TimelineMedia.Footage || !item.contains(state.playheadMs)) return
        if (!canPrepareHdrPicture(source)) return
        val local = state.playheadMs - item.timeMs
        val sourceMs = item.clip.sourceTimeAt(local)
        val freezeId = UUID.randomUUID().toString()
        val grade = item.clip.gradeAt(local)
        val hold = VideoClip(
            id = freezeId, assetId = freezeId, startMs = 0, endMs = DefaultFreezeMs,
            grade = grade.copy(
                localMask = grade.localMask?.resolvedAt(sourceMs)?.copy(motion = MaskMotion()),
                masks = grade.masks.map { it.copy(mask = it.mask.resolvedAt(sourceMs).copy(motion = MaskMotion())) },
            ),
            framing = item.clip.framingAt(local), reframe = item.clip.reframeAt(local), color = item.clip.color,
            title = item.clip.title?.takeIf { it.visibleAt(sourceMs) }?.copy(startMs = 0, endMs = FreezeDurationRange.last),
            freezeSourceMs = sourceMs,
        )
        val next = before.insertFreeze(id, hold, UUID.randomUUID().toString(), source.frameMs)
        if (next == before) {
            state = state.copy(message = R.string.timeline_cannot_place)
            return
        }
        val placement = requireNotNull(next.findClip(freezeId)).item.timeMs
        state = state.copy(importing = true, message = null)
        viewModelScope.launch {
            var saved = false
            try {
                val picture = item.clip.retimedPicture
                val frameAsset = if (picture == null) source else project.assets.getValue(picture.assetId)
                val uri = store.videoUri(frameAsset)
                val start: Long
                val time: Long
                if (picture == null) {
                    start = item.clip.startMs * 1_000L
                    time = sourceMs * 1_000L
                } else {
                    val (inMs, outMs) = picture.range(item.clip.startMs, item.clip.endMs)
                    start = inMs * 1_000L
                    val offset = (item.clip.playbackSourceOffset(local.toDouble()) * picture.scale * 1_000.0).roundToLong()
                    time = (start + offset).coerceIn(start, outMs * 1_000L - 1)
                }
                val hdr = frameAsset.videoColor.isHdr
                val frameUs = withContext(Dispatchers.IO) {
                    frameAtOrBefore(context, uri, start, time, exact = hdr)
                }
                val asset = if (hdr) {
                    val output = store.retimedFile(freezeId)
                    val fps = source.exportFps.coerceIn(24.0, 60.0)
                    val settings = hdrPreparationSettings(frameAsset, fps)
                    runTransformer(hdrFreezeComposition(frameAsset, uri, frameUs, fps, settings.size), output,
                        settings, FreezeDurationRange.last * 1_000)
                    withContext(Dispatchers.IO) {
                        if (!matchesHdrExport(output, frameAsset.videoColor)) throw HdrExportUnavailable()
                        val name = context.getString(R.string.freeze_frame)
                        inspectVideo(context, Uri.fromFile(output), freezeId, name).copy(durationMs = FreezeDurationRange.last)
                    }
                } else withContext(Dispatchers.IO) {
                    MediaMetadataRetriever().use { retriever ->
                        retriever.setDataSource(context, uri)
                        val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                        val bitmap = retriever.getFrameAtTime(frameUs, MediaMetadataRetriever.OPTION_CLOSEST, params)
                            ?: throw java.io.IOException("Could not read the selected frame")
                        try {
                            store.storeTimelineImage(freezeId, bitmap)
                            VideoAsset(freezeId, context.getString(R.string.freeze_frame), FreezeDurationRange.last,
                                source.frameMs.coerceAtMost(42), bitmap.width, bitmap.height, false, TimelineMedia.Image,
                                nominalFrameRate = source.exportFps.coerceAtLeast(24.0),
                                appleLog = frameAsset.appleLog ?: source.appleLog)
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
                val current = activeProject?.takeIf { it.id == project.id } ?: return@launch
                if (history.current.timeline != before) return@launch
                val expanded = current.copy(assets = current.assets + (freezeId to asset))
                rebuildPlayback(next, placement, expanded)
                activeProject = expanded
                state = state.copy(selectedClip = freezeId, grade = hold.grade)
                history.adjust(history.current.copy(timeline = next))
                commitGrade()
                saved = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Could not create freeze frame", error)
                if (activeProject?.id == project.id) state = state.copy(message = R.string.freeze_failed)
            } catch (error: OutOfMemoryError) {
                Log.w(TAG, "Not enough memory to capture the frame", error)
                if (activeProject?.id == project.id) state = state.copy(message = R.string.freeze_failed)
            } finally {
                if (!saved) withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { store.deleteSource(freezeId, MediaKind.Video) }
                }
                if (activeProject?.id == project.id) state = state.copy(importing = false)
            }
        }
    }

    fun trimToPlayhead(id: String, startEdge: Boolean) {
        val clip = history.current.timeline?.findClip(id) ?: return
        val video = clip.item.clip
        val target = video.sourceBoundaryAt(state.playheadMs - clip.item.timeMs)
        if (target <= video.startMs || target >= video.endMs) return
        val trimLow = startEdge != video.reversed
        trimClip(id, if (trimLow) target else video.startMs, if (trimLow) video.endMs else target)
    }

    fun canSplitAtPlayhead(): Boolean {
        val timeline = state.timeline ?: return false
        val id = state.selectedClip ?: return false
        val item = timeline.findClip(id)?.item ?: return false
        if (!timeline.canEditClip(id) || !item.contains(state.playheadMs)) return false
        val clip = item.clip
        val frame = state.assets[clip.assetId]?.frameMs ?: return false
        val point = clip.sourceBoundaryAt(state.playheadMs - item.timeMs)
        return point - clip.startMs >= frame && clip.endMs - point >= frame
    }

    fun splitAtPlayhead() {
        var splitTime: Long? = null
        editTimeline(position = { splitTime }) { timeline ->
            val time = state.playheadMs
            val location = timeline.editingPosition(time, state.selectedClip) ?: return@editTimeline timeline
            val asset = activeProject?.assets?.get(location.clip.assetId) ?: return@editTimeline timeline
            val selection = timeline.findClip(location.clip.id) ?: return@editTimeline timeline
            val clip = location.clip
            val point = clip.sourceBoundaryAt(location.localMs)
            if (!timeline.canEditClip(clip.id) || point - clip.startMs < asset.frameMs ||
                clip.endMs - point < asset.frameMs) return@editTimeline timeline
            val (left, right) = clip.splitAtSource(point, UUID.randomUUID().toString())
            val rightStart = location.startMs + left.durationMs
            splitTime = rightStart
            if (selection.track.id == MainTrackId) return@editTimeline timeline.split(time, right.id, asset.frameMs)
            val rightEnd = rightStart + right.durationMs
            if (selection.track.items.any { it.clip.id != clip.id && it.timeMs < rightEnd && it.endMs > location.startMs }) {
                return@editTimeline timeline
            }
            timeline.copy(layers = timeline.layers.map { row ->
                if (row.id != selection.track.id) row else row.copy(items = row.items.flatMap { item ->
                    if (item.clip.id != clip.id) listOf(item)
                    else listOf(item.copy(clip = left), PlacedClip(right, rightStart))
                })
            }, transitions = timeline.transitions.map { if (it.outgoingId == clip.id) it.copy(outgoingId = right.id) else it })
        }
    }

    fun moveClip(id: String, rowId: String, timeMs: Long, newLayerIndex: Int? = null): Boolean {
        var newPosition: Long? = null
        editTimeline(position = { newPosition }) {
            val item = it.findClip(id)?.item ?: return@editTimeline it
            val clip = item.clip
            val asset = state.assets[clip.assetId] ?: return@editTimeline it
            val moved = if (newLayerIndex == null) it.placeClip(clip, asset, rowId, timeMs, moving = true)
                else it.moveClipToNewLayer(id, asset, newLayerIndex, timeMs, rowId)
            if (moved != it) {
                val local = (state.playheadMs - item.timeMs).coerceIn(0, clip.durationMs - 1)
                newPosition = moved.findClip(id)?.item?.timeMs?.plus(local)
                state = state.copy(selectedClip = id)
            }
            moved
        }
        return state.timeline?.findClip(id)?.track?.id == rowId
    }

    fun moveSelectedClips(ids: Set<String>, anchor: String, deltaMs: Long) {
        if (anchor !in ids) return
        var position: Long? = null
        editTimeline(position = { position }) { before ->
            val moved = before.moveClipGroup(ids, deltaMs) ?: return@editTimeline before
            if (moved.timeline == before) return@editTimeline before
            val item = before.findClip(anchor)?.item ?: return@editTimeline before
            val local = (state.playheadMs - item.timeMs).coerceIn(0, item.clip.durationMs - 1)
            position = item.timeMs + moved.deltaMs + local
            state = state.copy(selectedClip = anchor)
            moved.timeline
        }
    }

    fun selectLayer(id: String) {
        val timeline = state.timeline ?: return
        if (!state.ready || state.importing) return
        val row = timeline.trackRows().firstOrNull { it.id == id } ?: return
        holdTimelinePlayback()
        val time = state.playheadMs
        val item = row.items.firstOrNull { it.contains(time) }
            ?: row.items.firstOrNull { it.endMs == time } ?: return
        selectPausedClip(item)
    }

    fun moveLayer(id: String, direction: Int) = editTimeline { it.moveLayer(id, direction) }

    fun renameTrack(id: String, proposed: String) = setTrack(id) { it.copy(name = trackName(proposed)) }

    fun removeClip(id: String) = editTimeline { timeline ->
        if (timeline.trackRows().sumOf { it.items.size } <= 1 || !timeline.canEditClip(id)) timeline
        else timeline.withoutClip(id)
    }

    fun setTrack(id: String, change: (TrackSettings) -> TrackSettings) = editTimeline { timeline ->
        if (id == MainTrackId) timeline.copy(mainTrack = change(timeline.mainTrack))
        else timeline.copy(layers = timeline.layers.map { if (it.id == id) it.copy(settings = change(it.settings)) else it })
    }

    fun toggleClipLock(id: String) = editTimeline { timeline ->
        if (timeline.findClip(id)?.track?.settings?.locked != false) timeline
        else timeline.mapClip(id) { it.copy(locked = !it.locked) }
    }

    fun setClipColor(id: String, color: LayerColor) = editTimeline { timeline ->
        if (timeline.canEditClip(id)) timeline.mapClip(id) { it.copy(color = color) } else timeline
    }

    fun copyClip(id: String, cut: Boolean = false) {
        val timeline = history.current.timeline ?: return
        val selection = timeline.findClip(id) ?: return
        if (cut && (!timeline.canEditClip(id) || timeline.trackRows().sumOf { it.items.size } <= 1 ||
                !timeline.preservesLockedFootage(timeline.withoutClip(id)))) return
        copiedClip = selection
        state = state.copy(clipboardReady = true)
        if (cut) removeClip(id)
    }

    fun duplicateClip(id: String) = editTimeline { timeline ->
        val selection = timeline.findClip(id) ?: return@editTimeline timeline
        if (!timeline.canEditClip(id)) return@editTimeline timeline
        val copy = selection.item.clip.copy(id = UUID.randomUUID().toString(), locked = false)
        val asset = state.assets[copy.assetId] ?: return@editTimeline timeline
        if (selection.track.id == MainTrackId) timeline.placeClip(copy, asset, MainTrackId, selection.item.endMs, false)
        else {
            val row = selection.track
            val time = row.items.filter { it.timeMs >= selection.item.endMs }.fold(selection.item.endMs) { start, item ->
                if (item.timeMs < start + copy.durationMs) item.endMs else start
            }
            timeline.placeClip(copy, asset, row.id, time, false)
        }
    }

    fun pasteClipAtPlayhead(snap: Boolean) {
        val timeline = state.timeline ?: return
        val (source, item) = copiedClip ?: return
        val asset = state.assets[item.clip.assetId] ?: return
        val time = snapTimeline(state.playheadMs, 0, timeline.snapPoints(), if (snap) 180 else 0).timeMs
        val selected = state.selectedClip?.let(timeline::findClip)?.track
        val original = timeline.trackRows().firstOrNull { it.id == source.id }
        val target = listOfNotNull(selected, original).firstOrNull { row ->
            !row.settings.locked && row.accepts(item.clip, asset) &&
                (row.id == MainTrackId || row.items.none { time < it.endMs && time + item.clip.durationMs > it.timeMs })
        }
        pasteClip(target?.id ?: if (original == null) source.id else UUID.randomUUID().toString(), time)
    }

    fun pasteClip(target: String, timeMs: Long) = editTimeline { timeline ->
        val (sourceTrack, sourceItem) = copiedClip ?: return@editTimeline timeline
        val copy = sourceItem.clip.copy(id = UUID.randomUUID().toString(), locked = false)
        val asset = state.assets[copy.assetId] ?: return@editTimeline timeline
        val row = timeline.trackRows().firstOrNull { it.id == target }
        val next = if (row == null || ((asset.type.isGraphic || asset.type == TimelineMedia.Camera) && row.kind != asset.type)) {
            // A cut can remove the focused row. Reuse its ID if pasting there creates it again.
            val newId = if (row == null && target == sourceTrack.id) target else UUID.randomUUID().toString()
            timeline.insertImportedClip(copy, asset, sourceTrack.kind, timeMs, null, newId)
        } else timeline.placeClip(copy, asset, target, timeMs, moving = false)
        if (next == timeline) state = state.copy(message = R.string.timeline_cannot_place)
        next
    }

    fun separateAudio(id: String) = editTimeline { timeline ->
        val selection = timeline.findClip(id) ?: return@editTimeline timeline
        val clip = selection.item.clip
        val asset = state.assets[clip.assetId] ?: return@editTimeline timeline
        if (!timeline.canEditClip(id) || !clip.hasSourceAudio(asset) || clip.audioOnly ||
            asset.type == TimelineMedia.Audio) return@editTimeline timeline
        val audio = VideoClip(UUID.randomUUID().toString(), clip.assetId, clip.startMs, clip.endMs,
            audio = clip.audio.copy(muted = clip.audio.muted || selection.track.settings.muted),
            audioOnly = true, speed = clip.speed, speedPoints = clip.speedPoints,
            retimedAudio = clip.retimedAudio, inlineFreezes = clip.inlineFreezes)
        val time = selection.item.timeMs
        val reusable = timeline.layers.firstOrNull { row ->
            row.kind == TimelineMedia.Audio && !row.settings.locked && !row.settings.hidden && !row.settings.muted &&
                row.items.none { time < it.endMs && time + audio.durationMs > it.timeMs }
        }
        val layer = reusable ?: TimelineTrackLayer(UUID.randomUUID().toString(), TimelineMedia.Audio)
        val next = if (reusable == null) timeline.copy(layers = timeline.layers + layer) else timeline
        next.placeClip(audio, asset, layer.id, time, false).mapClip(id) { it.copy(audioSeparated = true) }
    }

    fun monitorAudio(id: String?) {
        if (meteredClip != id) liveAudio = null
        meteredClip = id
        audioPeak = 0f
        lastMeterUpdate = 0
    }

    fun voiceEnvelope(id: String): DuckingEnvelope? {
        val timeline = state.timeline ?: return null
        val clip = timeline.findClip(id)?.item?.clip ?: return null
        val source = timeline.voiceFor(id, clip.audio.effects.ducking) ?: return null
        val peaks = activeVoicePeaks[source.key] ?: return null
        return DuckingEnvelope.fromPeaks(source, peaks, clip.audio.effects.ducking)
    }

    private fun audioMeter(clipId: String, peak: Float) {
        if (meteredClip != clipId) return
        main.post {
            if (meteredClip == clipId && state.playing) {
                audioPeak = peak
                lastMeterUpdate = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun voiceKeys(timeline: VideoTimeline): Set<VoiceKey> = timeline.trackRows().flatMap { row ->
        row.items.mapNotNull { item -> timeline.voiceFor(item.clip.id, item.clip.audio.effects.ducking)?.key }
    }.toSet()

    private suspend fun prepareVoicePeaks(keys: Set<VoiceKey>, project: SavedProject): Map<VoiceKey, FloatArray> =
        withContext(Dispatchers.IO) {
            keys.associateWith { key ->
                voiceDecode.withLock {
                    activeVoicePeaks[key] ?: voicePeaks.get(key) ?: decodeVoice(key, project).also { voicePeaks.put(key, it) }
                }
            }
        }

    private suspend fun decodeVoice(key: VoiceKey, project: SavedProject): FloatArray {
        val asset = project.assets[key.assetId] ?: return FloatArray(0)
        if (!asset.hasAudio) return FloatArray(0)
        return try {
            readWaveform(context, store.videoUri(asset), key.startMs, key.durationMs, key.bucketMs,
                budgetMs = (key.durationMs / 2).coerceIn(4_000, 90_000)) ?: FloatArray(0)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Voice analysis failed", error)
            FloatArray(0)
        }
    }

    private fun analyzeVoices(timeline: VideoTimeline, project: SavedProject) {
        val needed = voiceKeys(timeline)
        if (voiceRequest == needed && voiceJob?.isActive == true) return
        voiceRequest = needed
        voiceJob?.cancel()
        val available = needed.mapNotNull { key -> (activeVoicePeaks[key] ?: voicePeaks.get(key))?.let { key to it } }.toMap()
        activeVoicePeaks = available
        analyzingVoice = available.size != needed.size
        if (!analyzingVoice) return
        voiceJob = viewModelScope.launch {
            val decoded = prepareVoicePeaks(needed, project)
            if (voiceRequest == needed) {
                activeVoicePeaks = decoded
                analyzingVoice = false
            }
        }
    }

    fun detectBeats(id: String) {
        val project = activeProject ?: return
        val selection = history.current.timeline?.findClip(id) ?: return
        val clip = selection.item.clip
        val asset = project.assets[clip.assetId]?.takeIf(clip::hasSourceAudio) ?: return
        if (detectingBeats || state.importing || state.export != null || !state.ready) return
        detectingBeats = true
        val key = VoiceKey(asset.id, clip.startMs, clip.endMs)
        beatsJob = viewModelScope.launch {
            try {
                val markers = withContext(Dispatchers.Default) {
                    val peaks = prepareVoicePeaks(setOf(key), project)[key]?.takeIf { it.isNotEmpty() } ?: return@withContext null
                    detectClipBeats(peaks, key.bucketMs)
                }
                if (activeProject?.id != project.id) return@launch
                if (markers.isNullOrEmpty()) {
                    state = state.copy(message = if (markers == null) R.string.audio_beats_failed else R.string.audio_beats_none)
                    return@launch
                }
                editTimeline { timeline ->
                    val updated = timeline.findClip(id)?.item ?: return@editTimeline timeline
                    if (updated.clip.assetId != key.assetId || updated.clip.startMs != key.startMs ||
                        updated.clip.endMs != key.endMs) return@editTimeline timeline
                    val early = updated.timeMs
                    val existing = timeline.markers.mapTo(mutableSetOf()) { it.timeMs }
                    val label = context.getString(R.string.audio_beat)
                    val notes = markers.mapNotNull { offset ->
                        val time = early + updated.clip.timelineOffsetAt(offset)
                        if (time in early until updated.endMs && existing.add(time)) {
                            TimelineMarker(UUID.randomUUID().toString(), time, label)
                        } else null
                    }
                    timeline.copy(markers = (timeline.markers + notes).sortedBy(TimelineMarker::timeMs))
                }
            } finally {
                detectingBeats = false
            }
        }
    }

    fun addMarkerAtPlayhead() = editTimeline { timeline ->
        timeline.addMarker(UUID.randomUUID().toString(), state.playheadMs)
    }

    fun setMarkerColor(id: String, color: MarkerColor) = editTimeline { it.setMarkerColor(id, color) }

    fun goToMarker(timeMs: Long) {
        pause()
        val time = timeMs.coerceIn(0, state.durationMs)
        player?.seekTo(time)
        publishPosition(time)
    }

    fun removeMarker(id: String) = editTimeline { it.copy(markers = it.markers.filterNot { marker -> marker.id == id }) }

    fun previewClipAudio(id: String, audio: ClipAudio) {
        val timeline = state.timeline ?: return
        val clip = timeline.findClip(id)?.item?.clip ?: return
        if (!state.ready || state.importing || !timeline.canEditClip(id)) return
        liveAudio = AudioDraft(id, audio.normalized(ClipAudio.maxFadeAt(clip.durationMs)))
    }

    fun setClipAudio(id: String, audio: ClipAudio) {
        liveAudio = null
        editTimeline(keepPlaying = true) { timeline ->
            if (timeline.canEditClip(id)) timeline.mapClip(id) { clip ->
                clip.copy(audio = audio.normalized(ClipAudio.maxFadeAt(clip.durationMs)))
            } else timeline
        }
    }

    private suspend fun readTimelineAsset(uri: Uri, kind: TimelineMedia, id: String): VideoAsset = when (kind) {
        TimelineMedia.Text, TimelineMedia.Shape, TimelineMedia.Camera -> error("Generated layers do not import media")
        TimelineMedia.Footage, TimelineMedia.Overlay -> importVideoAsset(uri, id)
        TimelineMedia.Audio -> {
            val name = sourceName(context, uri, context.getString(R.string.untitled_clip))
            inspectTimelineAudio(context, uri, id, name).also { store.copySource(id, MediaKind.Video, uri) }
        }
        TimelineMedia.Image -> {
            val name = sourceName(context, uri, context.getString(R.string.untitled_photo))
            val bitmap = readTimelinePhoto(context.contentResolver, uri)
            try {
                store.storeTimelineImage(id, bitmap)
                VideoAsset(id, name, 86_400_000L, 33, bitmap.width, bitmap.height, false, TimelineMedia.Image)
            } finally { bitmap.recycle() }
        }
    }

    fun importTimelineAsset(uri: Uri, kind: TimelineMedia, timeMs: Long, trackId: String? = null) {
        if (kind.isPicture || kind == TimelineMedia.Audio) addTimelineAsset(kind, timeMs, trackId) { id -> readTimelineAsset(uri, kind, id) }
    }

    fun openClipReplacement(id: String) {
        val project = activeProject ?: return
        val timeline = history.current.timeline ?: return
        val (track, item) = timeline.findClip(id) ?: return
        val asset = project.assets[item.clip.assetId] ?: return
        if (!state.ready || state.importing || state.maskTracking != null || state.export != null ||
            state.replacement != null || (!track.kind.isPicture && track.kind != TimelineMedia.Audio) || !timeline.canEditClip(id)) return
        holdTimelinePlayback()
        state = state.copy(selectedClip = id, replacement = ClipReplacementDraft(project.id, id, item.clip, asset.name, track.kind))
        // Release the timeline decoder while this sheet owns a source player.
        releasePlayer()
    }

    fun selectReplacementSource(assetId: String) {
        val draft = state.replacement?.takeUnless { it.busy } ?: return
        val asset = activeProject?.assets?.get(assetId)?.takeIf(draft.kind::acceptsReplacement) ?: return
        if (draft.source?.asset?.id == asset.id) return
        val uri = runCatching { store.videoUri(asset) }.getOrNull()
        if (uri == null) {
            state = state.copy(replacement = draft.copy(error = R.string.import_failed))
            return
        }
        state = state.copy(replacement = draft.copy(source = ReplacementSource(asset, uri), error = null))
        discardReplacementSource(draft.source)
    }

    fun stageReplacementSource(uri: Uri) {
        val draft = state.replacement?.takeUnless { it.busy } ?: return
        val id = UUID.randomUUID().toString()
        state = state.copy(replacement = draft.copy(importing = true, error = null))
        mediaImportJob = viewModelScope.launch {
            var retained = false
            try {
                val source = withContext(Dispatchers.IO) {
                    val asset = readTimelineAsset(uri, draft.kind, id)
                    ReplacementSource(asset, store.videoUri(asset), staged = true)
                }
                if (activeProject?.id != draft.projectId || state.replacement?.clipId != draft.clipId) return@launch
                state = state.copy(replacement = draft.copy(source = source))
                retained = true
                discardReplacementSource(draft.source)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Replacement source could not be opened", error)
                val label = if (error is AppleLogDecoderUnavailable) R.string.apple_log_decoder_unavailable else R.string.import_failed
                state = state.copy(replacement = state.replacement?.copy(error = label))
            } finally {
                state = state.copy(replacement = state.replacement?.copy(importing = false))
                mediaImportJob = null
                if (!retained) withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { store.deleteSource(id, MediaKind.Video) }
                }
            }
        }
    }

    fun closeClipReplacement() {
        val draft = state.replacement?.takeUnless { it.busy } ?: return
        state = state.copy(replacement = null)
        discardReplacementSource(draft.source)
        recoverVideoPreview(state.playheadMs, resume = false)
    }

    fun cancelReplacementPreparation() { mediaImportJob?.takeIf { state.replacement?.busy == true }?.cancel() }

    private fun discardReplacementSource(source: ReplacementSource?) {
        if (source?.staged != true) return
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            runCatching { store.deleteSource(source.asset.id, MediaKind.Video) }
        }
    }

    fun applyClipReplacement(timing: ReplacementTiming, sourceStart: Long, useAudio: Boolean) {
        val draft = state.replacement?.takeUnless { it.busy } ?: return
        val source = draft.source ?: return
        val project = activeProject?.takeIf { it.id == draft.projectId } ?: return
        val before = history.current.timeline ?: return
        val selection = before.findClip(draft.clipId)?.takeIf { it.item.clip == draft.original } ?: return
        val firstPlan = before.prepareReplacement(draft.clipId, source.asset, timing, sourceStart, useAudio)
        if (firstPlan !is ReplacementEdit.Ready) {
            state = state.copy(replacement = draft.copy(error = firstPlan.errorLabel()))
            return
        }
        state = state.copy(replacement = draft.copy(applying = true, error = null))
        mediaImportJob = viewModelScope.launch {
            var committed = false
            var proxyId: String? = null
            try {
                var plan = firstPlan.plan
                if (plan.holdsLastFrame && !plan.clip.reversed && !plan.clip.audioOnly) {
                    val frame = withContext(Dispatchers.IO) {
                        val target = plan.clip.endMs * 1_000L - 1
                        val at = frameAtOrBefore(context, source.uri, plan.clip.startMs * 1_000L, target, exact = true)
                        ((at + 999L) / 1_000L).coerceAtMost(plan.clip.endMs - 1)
                    }
                    val updated = before.prepareReplacement(draft.clipId, source.asset, timing, sourceStart, useAudio, frame)
                    if (updated is ReplacementEdit.Ready) plan = updated.plan
                }
                val clip = plan.clip
                val fps = project.canvasFor(before).exportFps
                val scale = clip.interpolationScale(source.asset.exportFps, fps)
                var assets = project.assets + (source.asset.id to source.asset)
                var timeline = plan.timeline
                if (clip.reversed || scale > 1) {
                    if (!canPrepareHdrPicture(source.asset)) throw UnsupportedSource()
                    val proxy = RetimedPicture(UUID.randomUUID().toString(), clip.startMs, clip.endMs, scale,
                        clip.reversed, clip.opticalFlowQuality, clip.frameInterpolation,
                        if (scale > 1) clip.visibleFreezes().map { it.sourceMs until it.endMs } else emptyList())
                    proxyId = proxy.assetId
                    val prepared = if (source.asset.videoColor.isHdr) prepareHdrRetiming(source.asset, proxy, fps) {}
                    else withContext(retimingDispatcher) {
                        renderRetimedPicture(context, source.uri, source.asset, proxy, store.retimedFile(proxy.assetId), fps) {}
                    }
                    assets = assets + (prepared.id to prepared)
                    timeline = timeline.mapClip(clip.id) { it.copy(retimedPicture = proxy) }
                }
                currentCoroutineContext().ensureActive()
                if (activeProject?.id != draft.projectId || history.current.timeline != before) return@launch
                val expanded = project.copy(assets = assets)
                // The busy sheet releases its source player while the replacement is prepared.
                rebuildPlayback(timeline, selection.item.timeMs, expanded)
                activeProject = expanded
                history.adjust(history.current.copy(timeline = timeline))
                commitGrade()
                committed = true
                state = state.copy(selectedClip = clip.id, replacement = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Clip replacement failed", error)
                state = state.copy(replacement = state.replacement?.copy(error = R.string.replacement_failed))
            } finally {
                mediaImportJob = null
                if (!committed) {
                    state = state.copy(replacement = state.replacement?.copy(applying = false))
                    proxyId?.let { id -> withContext(NonCancellable + Dispatchers.IO) {
                        runCatching { store.deleteSource(id, MediaKind.Video) }
                    } }

                }
            }
        }
    }

    fun addSoundEffect(sound: SoundEffect, timeMs: Long) {
        addTimelineAsset(TimelineMedia.Audio, timeMs) { id ->
            store.copySound(id, sound)
            inspectTimelineAudio(context, store.itemUri(id), id, sound.title)
        }
    }

    private fun addTimelineAsset(
        kind: TimelineMedia, timeMs: Long, trackId: String? = null,
        load: suspend (String) -> VideoAsset,
    ) {
        val project = activeProject ?: return
        val timeline = history.current.timeline ?: return
        val row = trackId?.let { id -> timeline.trackRows().firstOrNull { it.id == id } }
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null ||
            (trackId != null && (row == null || row.kind != kind || row.settings.locked)) ||
            (kind == TimelineMedia.Footage && timeline.mainTrack.locked)) return
        pause()
        commitGrade()
        state = state.copy(importing = true, message = null)
        val id = UUID.randomUUID().toString()
        mediaImportJob = viewModelScope.launch {
            var saved = false
            try {
                val asset = withContext(Dispatchers.IO) { load(id) }
                val before = requireNotNull(history.current.timeline)
                val duration = if (asset.type == TimelineMedia.Image) 3_000 else asset.durationMs
                val clip = VideoClip(id, id, 0, duration, audioOnly = asset.type == TimelineMedia.Audio)
                val next = before.insertImportedClip(clip, asset, kind, timeMs, row?.id, UUID.randomUUID().toString())
                if (next == before || !before.preservesLockedFootage(next)) {
                    state = state.copy(message = R.string.timeline_cannot_place)
                    return@launch
                }
                val expanded = project.copy(assets = project.assets + (id to asset))
                val placement = requireNotNull(next.findClip(clip.id)).item.timeMs
                rebuildPlayback(next, placement, expanded)
                state = state.copy(selectedClip = clip.id)
                publishPosition(placement)
                activeProject = expanded
                history.adjust(history.current.copy(timeline = next))
                commitGrade()
                saved = true
            } catch (error: CancellationException) {
                throw error
            } catch (_: AppleLogDecoderUnavailable) {
                state = state.copy(message = R.string.apple_log_decoder_unavailable)
            } catch (error: Exception) {
                Log.w(TAG, "Timeline media import failed", error)
                state = state.copy(message = R.string.import_failed)
            } finally {
                if (!saved) withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { store.deleteSource(id, MediaKind.Video) }
                }
                state = state.copy(importing = false, appleLogImport = null)
                mediaImportJob = null
            }
        }
    }

    fun addText(trackId: String? = null, onAdded: (String) -> Unit = {}) = addGraphic(trackId, null, onAdded = onAdded)

    fun addShape(kind: ShapeKind = ShapeKind.Rectangle, trackId: String? = null) = addGraphic(trackId, kind) {}

    fun addSceneCamera(trackId: String? = null, onAdded: (String) -> Unit = {}) =
        addGraphic(trackId, null, camera = true, onAdded = onAdded)

    private fun addGraphic(trackId: String?, shape: ShapeKind?, camera: Boolean = false, onAdded: (String) -> Unit) {
        val project = activeProject ?: return
        val canvas = state.videoCanvas ?: return
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null) return
        pause()
        commitGrade()
        val before = history.current.timeline ?: return
        val playhead = state.playheadMs
        val atPictureBoundary = before.trackRows().any { row ->
            row.kind in setOf(TimelineMedia.Footage, TimelineMedia.Overlay, TimelineMedia.Image) &&
                !row.settings.hidden && row.items.any { it.timeMs == playhead }
        }
        val (start, graphicDuration) = textInsertionTiming(playhead, before.durationMs, canvas.frameMs, atPictureBoundary)
        val duration = if (camera) (before.durationMs - start).coerceAtLeast(1L) else graphicDuration
        val previewPosition = playhead.coerceIn(start, start + duration - 1)
        val id = UUID.randomUUID().toString()
        val type = when {
            camera -> TimelineMedia.Camera
            shape != null -> TimelineMedia.Shape
            else -> TimelineMedia.Text
        }
        val title = context.getString(shape?.label ?: type.trackLabel)
        val asset = VideoAsset(id, title, maxOf(TextMaximumDuration, duration), canvas.frameMs, canvas.width, canvas.height,
            false, type, nominalFrameRate = canvas.nominalFrameRate)
        val text = if (type == TimelineMedia.Text) TextLayer(text = title).with(TextField.Size, maxOf(32f, canvas.width * .08f)) else null
        val clip = VideoClip(id, id, 0, duration, textLayer = text, shapeLayer = shape?.let(ShapeLayer::create),
            sceneCamera = SceneCamera.Default.takeIf { camera })
        val after = before.insertImportedClip(clip, asset, type, start, trackId, UUID.randomUUID().toString())
        if (after == before) {
            state = state.copy(message = R.string.timeline_cannot_place)
            return
        }
        val expanded = project.copy(assets = project.assets + (id to asset))
        // A reused layered graph can remain parked on its old output when a text edit starts at a cut.
        val refreshLayeredText = type == TimelineMedia.Text && state.timelineVideoColor?.composite == true
        val rebuild = refreshLayeredText || !before.matchesPlayback(after)
        try {
            if (rebuild) rebuildPlayback(after, previewPosition, expanded, replacePlayer = refreshLayeredText)
            activeProject = expanded
            history.adjust(history.current.copy(timeline = after))
            state = state.copy(assets = expanded.assets, timeline = after, selectedClip = id, message = null)
            commitGrade()
            if (!rebuild) {
                seekAfterTimelineEdit(previewPosition)
                refreshVideoFrame()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not add the graphic layer", error)
            state = state.copy(message = R.string.timeline_edit_failed)
            return
        }
        onAdded(id)
    }

    fun canEditSceneCamera(id: String): Boolean {
        val hit = state.timeline?.findClip(id) ?: return false
        return hit.track.kind == TimelineMedia.Camera && !hit.track.settings.hidden &&
            state.ready && !state.importing && state.export == null && state.maskTracking == null &&
            state.timeline?.canEditClip(id) == true
    }

    fun adjustSceneCamera(id: String, field: SceneCameraField, value: Float) {
        if (!canEditSceneCamera(id)) return
        val item = state.timeline?.findClip(id)?.item ?: return
        if (!item.contains(state.playheadMs)) return
        if (state.playing) pause()
        updateAnimatedClip(id) { withAnimationValue(it, state.playheadMs - item.timeMs, field, value) }
    }

    fun setCameraDepth(id: String, depth: CameraDepth) {
        if (!canEditCompositing(id)) return
        pause()
        commitGrade()
        updateAnimatedClip(id) { it.copy(cameraDepth = depth) }
        commitGrade()
    }

    fun canEditCompositing(id: String): Boolean {
        val timeline = state.timeline ?: return false
        val selection = timeline.findClip(id) ?: return false
        return state.ready && !state.importing && state.export == null && state.maskTracking == null &&
            !selection.track.settings.hidden && timeline.canEditClip(id) && selection.isVisual()
    }

    fun editShape(id: String, change: (ShapeLayer) -> ShapeLayer) {
        if (!canEditCompositing(id)) return
        pause()
        commitGrade()
        updateAnimatedClip(id) { clip -> clip.copy(shapeLayer = clip.shapeLayer?.let(change)) }
        commitGrade()
    }

    fun setShapeDuration(id: String, duration: Long) = editTimeline { timeline ->
        val item = timeline.findClip(id)?.item ?: return@editTimeline timeline
        val clip = item.clip
        val asset = state.assets[clip.assetId] ?: return@editTimeline timeline
        if (clip.shapeLayer == null || !timeline.canEditClip(id)) return@editTimeline timeline
        val end = (clip.startMs + duration.coerceAtLeast(asset.frameMs)).coerceAtMost(asset.durationMs)
        val changed = timeline.trimPlaced(id, clip.startMs, end, asset)
        if (changed == timeline && end != clip.endMs) state = state.copy(message = R.string.timeline_cannot_place)
        changed
    }

    fun setCompositingFields(id: String, fields: List<Pair<NumericAnimationProperty, Float>>) {
        if (fields.isEmpty() || !canEditCompositing(id)) return
        if (state.playing) pause()
        val timeline = history.current.timeline ?: return
        val item = timeline.findClip(id)?.item ?: return
        updateAnimatedClip(id) { clip ->
            fields.fold(clip) { result, (field, value) ->
                if (result.animation.frames(field).isNotEmpty() && !item.contains(state.playheadMs)) result
                else withAnimationValue(result, state.playheadMs - item.timeMs, field, value)
            }
        }
    }

    fun setShapeInk(id: String, ink: ShapeInk, argb: Int) {
        if (!canEditCompositing(id)) return
        setAnimatedColor(id, ink, argb)
    }

    fun setRelightFilter(ink: RelightFilter, argb: Int) {
        if (!canEditSelectedVisual() || state.grade.relight.lights.none { it.id == ink.lightId }) return
        setAnimatedColor(state.selectedClip ?: return, ink, argb)
    }

    private fun setAnimatedColor(id: String, ink: ColorAnimationProperty, argb: Int) {
        pause()
        commitGrade()
        val item = history.current.timeline?.findClip(id)?.item ?: return
        val frame = state.assets[item.clip.assetId]?.frameMs ?: return
        updateAnimatedClip(id) { clip ->
            if (clip.animation.frames(ink).isEmpty()) ink.writeColor(clip, argb)
            else if (item.contains(state.playheadMs)) clip.copy(animation = clip.animation.put(ink,
                clip.sourceFrameAt(state.playheadMs - item.timeMs, frame), argb)) else clip
        }
        commitGrade()
    }

    fun setLayerMask(id: String, mask: LayerMask?, resetGeometry: Boolean = false) = editTimeline { timeline ->
        if (!canEditCompositing(id) || timeline.findClip(id)?.track?.kind?.isGraphic != false) return@editTimeline timeline
        timeline.mapClip(id) { clip ->
            val animation = if (mask == null || resetGeometry) clip.animation.copy(
                tracks = clip.animation.tracks.filterKeys { it !is LayerMaskField || mask != null && it == LayerMaskField.Feather },
            ) else clip.animation
            clip.copy(layerMask = mask, animation = animation)
        }
    }

    private fun updateLayerMaskOutline(id: String, change: (LocalMask) -> LocalMask) {
        if (!canEditCompositing(id)) return
        val item = history.current.timeline?.findClip(id)?.item ?: return
        if (!item.contains(state.playheadMs)) return
        val local = state.playheadMs - item.timeMs
        updateAnimatedClip(id) { clip ->
            val base = clip.layerMask ?: return@updateAnimatedClip clip
            val current = clip.layerMaskAt(local, resolveMotion = false) ?: return@updateAnimatedClip clip
            val changed = current.withGeometry(current.geometry().editingAt(clip.sourceTimeAt(local), change))
            LayerMaskField.entries.fold(clip.copy(layerMask = base.copy(path = changed.path, motion = changed.motion))) { next, field ->
                if (changed[field] == current[field]) next else withAnimationValue(next, local, field, changed[field])
            }
        }
    }

    fun setTrackMatte(id: String, matte: TrackMatte?) = editTimeline { timeline ->
        if (!canEditCompositing(id) || (matte != null && !timeline.canUseMatte(id, matte.sourceId))) timeline
        else timeline.mapClip(id) { it.copy(trackMatte = matte) }
    }

    fun inspectTrackMatte(id: String?) {
        val resolved = id?.takeIf { state.timeline?.findClip(it)?.item?.clip?.trackMatte != null }
        if (resolved == inspectedMatteId) return
        if (resolved != null) pause()
        inspectedMatteId = resolved
        isInspectingMatte = resolved != null
        refreshVideoFrame()
    }

    fun discardCompositingGesture() {
        history.discardDraft()
        applyGrade()
        scheduleCompositingPreviewRestart()
    }

    fun replayText(id: String, slot: TextMotionSlot) {
        if (!canEditText(id)) return
        val item = state.timeline?.findClip(id)?.item ?: return
        val motion = item.clip.textLayer?.motion ?: return
        if (motion[slot] == null) return
        val player = preview ?: return
        pause()
        commitGrade()
        val (enter, exit) = motion.windows(item.clip.durationMs)
        val start = item.timeMs
        val end = item.endMs - 1
        val (from, to) = when (slot) {
            TextMotionSlot.In -> start to minOf(end, start + maxOf(250L, enter.toLong()))
            TextMotionSlot.Out -> maxOf(start, end - maxOf(250L, exit.toLong())) to end
            TextMotionSlot.Loop -> {
                val first = minOf(end, start + enter.toLong())
                first to minOf(end, first + (4_000 / motion.speed).toLong())
            }
        }
        state = state.copy(selectedClip = id)
        publishPosition(from)
        if (to > from) {
            previewRangeEnd = to
            playPreview(from)
        } else player.seekTo(from)
    }

    fun canEditText(id: String): Boolean {
        val timeline = state.timeline ?: return false
        val hit = timeline.findClip(id) ?: return false
        return state.ready && !state.importing && state.export == null && state.maskTracking == null &&
            !hit.track.settings.hidden && hit.item.clip.textLayer != null && timeline.canEditClip(id)
    }

    fun selectTextGroup(ids: Set<String>) {
        textSelection = ids.filterTo(mutableSetOf(), ::canEditText)
    }

    private fun editTextTargets(id: String, includeSelection: Boolean): Set<String> =
        if (includeSelection && id in textSelection) textSelection.filterTo(mutableSetOf(), ::canEditText)
        else setOf(id).filterTo(mutableSetOf(), ::canEditText)

    fun editText(id: String, includeSelection: Boolean = true, change: (TextLayer) -> TextLayer) {
        val targets = editTextTargets(id, includeSelection)
        if (targets.isEmpty()) return
        pause()
        updateAnimatedClips(targets) { clip -> clip.copy(textLayer = clip.textLayer?.let(change)) }
    }

    fun finishTextEditing() {
        commitGrade()
        refreshVideoFrame()
    }

    fun setTextFields(id: String, changes: List<Pair<TextField, Float>>, positionsOnlyForGroup: Boolean = false) {
        val timeline = state.timeline ?: return
        val reference = timeline.findClip(id)?.item ?: return
        val targets = editTextTargets(id, true)
        if (targets.isEmpty()) return
        pause()
        val position = state.playheadMs
        val referenceStyle = reference.clip.textAt(position - reference.timeMs) ?: return
        updateAnimatedClips(targets) { clip ->
            val item = timeline.findClip(clip.id)?.item ?: return@updateAnimatedClips clip
            val local = (position - item.timeMs).coerceIn(0L, clip.durationMs - 1)
            val currentStyle = clip.textAt(local) ?: return@updateAnimatedClips clip
            changes.fold(clip) { current, (property, value) ->
                val translates = property == TextField.X || property == TextField.Y
                if (current.animation.frames(property).isNotEmpty() && !item.contains(position)) return@fold current
                if (clip.id != id && positionsOnlyForGroup && !translates) return@fold current
                val updated = if (translates && clip.id != id) currentStyle[property] +
                    (property.normalized(value) - referenceStyle[property]) else value
                withAnimationValue(current, local, property, updated)
            }
        }
    }

    fun setTextColor(id: String, ink: TextInk, argb: Int) {
        val timeline = state.timeline ?: return
        val targets = editTextTargets(id, true)
        if (targets.isEmpty()) return
        pause()
        updateAnimatedClips(targets) { clip ->
            val item = timeline.findClip(clip.id)?.item ?: return@updateAnimatedClips clip
            val layer = clip.textLayer ?: return@updateAnimatedClips clip
            val gradient = layer.gradient || ink == TextInk.GradientStart || ink == TextInk.GradientEnd
            if (clip.animation.frames(ink).isEmpty()) clip.copy(textLayer = layer.with(ink, argb).copy(gradient = gradient))
            else {
                if (!item.contains(state.playheadMs)) return@updateAnimatedClips clip
                val frame = state.assets[clip.assetId]?.frameMs ?: return@updateAnimatedClips clip
                val time = clip.sourceFrameAt(state.playheadMs - item.timeMs, frame)
                clip.copy(textLayer = layer.copy(gradient = gradient), animation = clip.animation.put(ink, time, argb))
            }
        }
        commitGrade()
    }

    fun alignText(id: String, alignment: TextCanvasAlignment) {
        val timeline = state.timeline ?: return
        val canvas = state.videoCanvas ?: return
        val targets = editTextTargets(id, true)
        if (targets.isEmpty()) return
        pause()
        commitGrade()
        val position = state.playheadMs
        val items = targets.mapNotNull { timeline.findClip(it)?.item }
        val reference = items.firstOrNull { it.clip.id == id } ?: return
        viewModelScope.launch {
            val bounds = withContext(Dispatchers.Default) {
                items.mapNotNull { item ->
                    val title = item.clip.textAt(position - item.timeMs) ?: return@mapNotNull null
                    textCanvasBounds(title, textFonts, canvas.width, canvas.height)
                }.reduceOrNull { union, next -> union.apply { union(next) } }
            } ?: return@launch
            if (state.timeline != timeline || state.playheadMs != position || state.selectedClip != id) return@launch
            val style = reference.clip.textAt(position - reference.timeMs) ?: return@launch
            val (field, delta) = alignment.adjustment(bounds)
            setTextFields(id, listOf(field to (style[field] + delta)))
            commitGrade()
        }
    }

    fun resizeText(id: String, length: Long) {
        val hit = state.timeline?.findClip(id) ?: return
        if (!canEditText(id)) return
        val clip = hit.item.clip
        val next = hit.track.items.firstOrNull { it.timeMs > hit.item.timeMs }
        val longest = minOf(TextMaximumDuration - clip.startMs, next?.let { it.timeMs - hit.item.timeMs } ?: Long.MAX_VALUE)
        val shortest = 100L.coerceAtMost(longest)
        trimClip(id, clip.startMs, clip.startMs + length.coerceIn(shortest, longest))
    }

    fun beginTextDrag(id: String): Long? {
        if (!canEditText(id) || state.selectedClip != id || state.timeline?.findClip(id)?.item?.contains(state.playheadMs) != true) return null
        pause()
        commitGrade()
        return (++nextTextDrag).also { textDrag = it }
    }

    fun endTextDrag(token: Long, complete: Boolean) {
        if (textDrag != token) return
        textDrag = null
        if (complete) commitGrade() else {
            history.discardDraft()
            applyGrade()
        }
    }

    suspend fun importTextFont(uri: Uri): TextFontFace? = try {
        withContext(Dispatchers.IO) { textFonts.import(uri) }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "Text font import failed", error)
        state = state.copy(message = R.string.text_font_import_failed)
        null
    }

    fun trackGraphic(sourceId: String, targetId: String, uprightPoint: MaskUv, completed: () -> Unit) {
        if (sourceId != state.selectedClip || !canEditFraming()) return
        holdTimelinePlayback()
        val project = activeProject ?: return
        val timeline = history.current.timeline ?: return
        val source = timeline.findClip(sourceId)?.item ?: return
        val anchorMs = state.playheadMs
        val target = timeline.graphicTrackingTargets(sourceId, anchorMs).find { it.item.clip.id == targetId } ?: return
        val fields = target.graphicPositionFields() ?: return
        val asset = project.assets[source.clip.assetId] ?: return
        val canvas = project.canvasFor(timeline)
        val windows = graphicTrackingWindows(source, target.item, anchorMs, asset.frameMs)
        if (windows.isEmpty()) {
            state = state.copy(message = R.string.graphic_tracking_short)
            return
        }
        val sourceAspect = asset.width.toFloat() / asset.height
        val canvasAspect = canvas.width.toFloat() / canvas.height
        val anchor = source.clip.sourceTimeAt(anchorMs - source.timeMs)
        val stabilization = source.clip.stabilization?.takeIf { it.enabled && it.covers(source.clip) }?.at(anchor)
        val raw = stabilization?.let { ClipPlacement.Identity.relightPlacement(it, sourceAspect).toSource(uprightPoint) }
            ?: uprightPoint
        // Keep a square patch in display pixels and leave enough texture around the tap.
        val halfWidth = .07f * minOf(1f, 1f / sourceAspect)
        val halfHeight = .07f * minOf(1f, sourceAspect)
        val point = MaskUv(raw.x.coerceIn(halfWidth, 1f - halfWidth), raw.y.coerceIn(halfHeight, 1f - halfHeight))
        val patch = LocalMask(shape = MaskShape.Rectangle, center = point, width = 2f * halfWidth, height = 2f * halfHeight)
        val run = ++trackingRun
        state = state.copy(maskTracking = MaskTrackingProgress(TrackDirection.Forward, graphic = true), message = null)
        trackingJob = viewModelScope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    val span = windows.sumOf { kotlin.math.abs(it.targetMs - anchor) }.toFloat()
                    var traversed = 0f
                    var totalSamples = 0
                    windows.map { window ->
                        val length = kotlin.math.abs(window.targetMs - anchor).toFloat()
                        val finished = traversed
                        val count = totalSamples
                        val result = analyzeMaskMotion(context, store.videoUri(asset), patch, window) { fraction, samples ->
                            main.post {
                                val active = state.maskTracking
                                if (trackingRun == run && active != null && !active.cancelling) {
                                    state = state.copy(maskTracking = active.copy(
                                        fraction = ((finished + fraction * length) / span).coerceIn(0f, 1f),
                                        samples = count + samples,
                                    ))
                                }
                            }
                        }
                        traversed += length
                        totalSamples += (result.samples.size - 1).coerceAtLeast(0)
                        result
                    }
                }
                val current = history.current
                val editTimeline = current.timeline
                val targetNow = editTimeline?.graphicTrackingTargets(sourceId, anchorMs)?.find { it.item.clip.id == targetId }
                if (editTimeline == null || activeProject?.id != project.id || current.canvas != project.canvas ||
                    editTimeline.findClip(sourceId)?.item != source || targetNow != target) {
                    state = state.copy(message = R.string.graphic_tracking_changed)
                    return@launch
                }
                val samples = graphicTrackSamples(source, target.item, anchorMs, point, sourceAspect, canvasAspect,
                    results.flatMap(MaskTrackResult::samples))
                val updated = fields.track(target.item, sourceId, anchorMs, samples)
                if (updated == target.item.clip) {
                    state = state.copy(message = R.string.graphic_tracking_failed)
                    return@launch
                }
                updateAnimatedClip(targetId) { updated }
                commitGrade()
                state = state.copy(message = if (results.all { it.end == TrackingEnd.Complete })
                    R.string.graphic_tracking_done else R.string.graphic_tracking_partial)
                completed()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Graphic tracking failed", error)
                state = state.copy(message = R.string.graphic_tracking_failed)
            } finally {
                if (trackingRun == run) {
                    trackingJob = null
                    state = state.copy(maskTracking = null)
                }
            }
        }
    }

    fun offsetTrackedGraphic(sourceId: String, targetId: String, delta: MaskUv) {
        if (sourceId != state.selectedClip || !canEditFraming() || !delta.x.isFinite() || !delta.y.isFinite()) return
        val target = state.timeline?.graphicTrackingTargets(sourceId, state.playheadMs)
            ?.find { it.item.clip.id == targetId } ?: return
        val fields = target.graphicPositionFields()?.takeIf { it.hasTrackingFor(target.item.clip, sourceId) } ?: return
        holdTimelinePlayback()
        updateAnimatedClip(targetId) { fields.offset(it, delta) }
        commitGrade()
    }

    fun setReframeEnabled(id: String, enabled: Boolean) {
        if (state.selectedClip != id || !canEditFraming()) return
        editTimeline {
            it.mapClip(id) { clip ->
                if (enabled) clip.copy(reframe = clip.reframe ?: ClipReframe())
                else clip.copy(reframe = null,
                    animation = clip.animation.copy(tracks = clip.animation.tracks.filterKeys { field -> field !is ReframeField }))
            }
        }
    }

    fun adjustReframe(id: String, change: (ClipReframe) -> ClipReframe) {
        if (state.selectedClip != id || !canEditFraming()) return
        val position = state.timeline?.findClip(id)?.item?.takeIf { it.contains(state.playheadMs) } ?: return
        val local = state.playheadMs - position.timeMs
        val current = position.clip.reframeAt(local) ?: return
        val next = change(current)
        if (next == current) return
        if (state.playing) pause()
        updateAnimatedClip(id) { clip ->
            val base = if (current.cropFit == next.cropFit) clip
                else clip.copy(reframe = clip.reframe?.copy(cropFit = next.cropFit))
            ReframeField.entries.fold(base) { result, field ->
                if (current[field] == next[field]) result
                else withAnimationValue(result, local, field, next[field])
            }
        }
    }

    fun toggleReframeKeyframe(id: String, sourceMs: Long) = editKeyframes(id) { clip ->
        if (clip.reframe == null || sourceMs !in clip.startMs until clip.endMs) return@editKeyframes clip
        val removing = ReframeField.framing(clip.reframe.cropFit).all { field -> clip.animation.frames(field).any { it.sourceMs == sourceMs } }
        ReframeField.framing(clip.reframe.cropFit).fold(clip) { result, field ->
            if (removing) removeFrame(result, field, sourceMs)
            else if (result.animation.frames(field).any { it.sourceMs == sourceMs }) result
            else result.copy(animation = result.animation.put(field, sourceMs,
                result.animation.value(field, sourceMs) ?: field.baseValue(result))
                .interpolation(field, sourceMs, KeyframeInterpolation.EaseInOut))
        }
    }

    fun reframeSource(position: ClipPosition, asset: VideoAsset): ReframeSource {
        val clip = position.clip
        val prepared = clip.retimedPicture?.let { state.assets[it.assetId] }
        val sourceMs = if (prepared == null) position.sourceMs else {
            val picture = requireNotNull(clip.retimedPicture)
            val (start, end) = picture.range(clip.startMs, clip.endMs)
            (start + (clip.playbackSourceOffset(position.localMs.toDouble()) * picture.scale).roundToLong())
                .coerceIn(start, end - 1)
        }
        val correction = clip.stabilization?.takeIf { it.enabled && it.covers(clip) }?.at(position.sourceMs)
        return ReframeSource(prepared ?: asset, sourceMs, correction)
    }

    suspend fun loadReframeSource(source: ReframeSource): Bitmap? = withContext(lookPreviewDispatcher) {
        val asset = source.asset
        val uri = store.videoUri(asset)
        try {
            if (asset.type == TimelineMedia.Image) readPhotoPreview(EditorSource(uri, asset.name, MediaKind.Photo), 960).bitmap
            else MediaMetadataRetriever().use { reader ->
                reader.setDataSource(context, uri)
                val size = previewDimensions(asset.width, asset.height, 960)
                val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                reader.getScaledFrameAtTime(source.timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST,
                    size.width, size.height, params)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.d(TAG, "Reframe source preview unavailable", error)
            null
        }
    }

    fun adjustFraming(clipId: String, change: (ClipFraming) -> ClipFraming) {
        if (framingDrag == null) updateFraming(clipId, change)
    }

    fun setFramingBlend(clipId: String, blend: VisualBlend) = editTimeline { timeline ->
        val hit = timeline.findClip(clipId) ?: return@editTimeline timeline
        if (!timeline.canEditClip(clipId) || hit.track.settings.hidden ||
            !hit.track.kind.isPicture) return@editTimeline timeline
        timeline.mapClip(clipId) { it.copy(framing = it.framing.copy(blend = blend)) }
    }

    fun resetFraming(clipId: String) {
        if (!canEditFraming() || state.selectedClip != clipId) return
        editTimeline { timeline ->
            timeline.mapClip(clipId) { clip ->
                clip.copy(framing = ClipFraming.Default, animation = clip.animation.copy(
                    tracks = clip.animation.tracks.filterKeys { it !is FramingControl },
                ))
            }
        }
    }

    private fun updateFraming(clipId: String, change: (ClipFraming) -> ClipFraming) {
        if (!canEditFraming()) return
        if (state.playing) pause()
        if (state.selectedClip != clipId) return
        val edit = history.current
        val timeline = edit.timeline ?: return
        val position = timeline.editingPosition(state.playheadMs, clipId)?.takeIf { it.clip.id == clipId } ?: return
        val current = position.clip.framingAt(position.localMs)
        val next = change(current).normalized()
        val previous = current.copy(turns = next.turns)
        val changes = FramingControl.entries.filter { it.value(previous) != it.value(next) }
        val updated = timeline.mapClip(clipId) { clip ->
            val base = clip.framing.copy(fill = next.fill, turns = next.turns, mirrored = next.mirrored, flipped = next.flipped)
            changes.fold(clip.copy(framing = base)) { result, parameter ->
                withAnimationValue(result, position.localMs, parameter, parameter.value(next))
            }
        }
        if (updated == timeline) return
        history.adjust(edit.copy(timeline = updated))
        applyGrade()
    }

    fun beginFramingDrag(clipId: String): Long? {
        if (!canEditFraming()) return null
        pause()
        commitGrade()
        val position = history.current.timeline?.editingPosition(state.playheadMs, state.selectedClip) ?: return null
        if (position.clip.id != clipId) return null
        return (++nextFramingDrag).also {
            framingDrag = FramingDrag(it, clipId, position.clip.framingAt(position.localMs))
        }
    }

    fun dragFraming(token: Long, xDelta: Int, yDelta: Int, factor: Float, rotation: Float) {
        val drag = framingDrag?.takeIf { it.token == token } ?: return
        val origin = drag.start
        updateFraming(drag.clipId) {
            origin.copy(x = origin.x + xDelta, y = origin.y + yDelta,
                zoom = (origin.zoom * factor).roundToInt(),
                rotation = (origin.degrees + rotation).coerceIn(FramingControl.Rotation.range) - origin.quarterDegrees)
        }
    }

    fun endFramingDrag(token: Long, complete: Boolean) {
        if (framingDrag?.token != token) return
        framingDrag = null
        if (complete) {
            commitGrade()
        } else {
            history.discardDraft()
            applyGrade()
        }
    }

    private fun canEditFraming(): Boolean =
        state.ready && !state.importing && state.export == null && state.maskTracking == null && canEditSelectedVisual()

    private fun editTimeline(
        position: () -> Long? = { null }, keepPlaying: Boolean = false, change: (VideoTimeline) -> VideoTimeline,
    ) {
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null) return
        val before = history.current.timeline ?: return
        val resume = keepPlaying && state.playing
        try {
            pause()
            commitGrade()
            val after = change(before).withoutEmptyTracks().reconcileTransitions().reconcileMattes()
            if (after == before || !before.preservesLockedFootage(after)) return
            val time = position() ?: after.positionAfterEdit(before, state.playheadMs, state.selectedClip)
            val rebuild = !before.matchesPlayback(after)
            if (rebuild) rebuildPlayback(after, time, resume = resume)
            history.adjust(history.current.copy(timeline = after))
            if (!rebuild) {
                state = state.copy(timeline = after)
                seekAfterTimelineEdit(time)
                applyGrade()
            }
            commitGrade()
        } catch (error: Exception) {
            Log.w(TAG, "Timeline edit failed", error)
            state = state.copy(message = R.string.timeline_edit_failed)
        } finally {
            if (resume && state.playheadMs < state.durationMs && preview?.playWhenReady != true) playPreview(state.playheadMs)
        }
    }

    fun setAppleLogDecoding(enabled: Boolean) {
        if (state.assets.values.none { it.appleLog != null }) return
        editTimeline(position = { state.playheadMs }) { it.copy(decodeAppleLog = enabled) }
    }

    fun setCanvasSize(size: ExportDimensions?) = editCanvas { it.copy(size = size) }

    fun setCanvasFrameRate(rate: ExportFrameRate) = editCanvas { it.copy(frameRate = rate) }

    fun setCanvasBackground(argb: Int) = editCanvas { it.copy(background = argb or CanvasBlack) }

    fun setCanvasExportDefault(follows: Boolean) = editCanvas { it.copy(exportFollowsCanvas = follows) }

    private fun editCanvas(change: (ProjectCanvas) -> ProjectCanvas) {
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null) return
        commitGrade()
        val project = activeProject ?: return
        val before = history.current
        val timeline = before.timeline ?: return
        val canvas = change(before.canvas)
        val size = canvas.size
        if (canvas == before.canvas || (size != null && canvasDimensions(size.width, size.height) == null)) return
        try {
            if (!canvas.matchesPreview(before.canvas)) {
                pause()
                rebuildPlayback(timeline, state.playheadMs, project.copy(canvas = canvas))
            }
            history.adjust(before.copy(canvas = canvas))
            commitGrade()
        } catch (error: Exception) {
            Log.w(TAG, "Could not update the project canvas", error)
            state = state.copy(message = R.string.canvas_edit_failed)
        }
    }

    private fun rebuildPlayback(
        timeline: VideoTimeline,
        position: Long,
        project: SavedProject = requireNotNull(activeProject),
        resume: Boolean = false,
        replacePlayer: Boolean = false,
        preserveFrame: Boolean = false,
    ) {
        val effects = mutableMapOf<String, GradeEffect>()
        val playbackTimeline = timeline.sequentialPicturePreview(project.assets) ?: timeline
        val colorMode = playbackTimeline.videoColor(project.assets, useTransitionStills = true,
            canvasClock = project.canvas.needsBackgroundClock(playbackTimeline), interactivePreview = true)
        val canvas = project.canvasFor(timeline)
        val centered = timeline.hasCenteredTransitions()
        val showTransitions = !centered || transitionPreviewMode != TransitionPreviewMode.Cuts
        val limit = previewLimit(timeline, project, resume)
        val centeredNoise = resume && timeline.usesCenteredNoise()
        val replayableCache = !centeredNoise && !colorMode.composite && (!centered || transitionPreviewMode == TransitionPreviewMode.Normal)
        val decoderToneMapping = hdrPreviewUsesDecoder && colorMode.containsHdr
        val useStillTransitions = !colorMode.native.isHdr || decoderToneMapping ||
            transitionPreviewMode != TransitionPreviewMode.Normal
        val previewColor = if ((centered && useStillTransitions) || decoderToneMapping ||
            !deviceCanPreviewHdr(context, colorMode.native)) {
            VideoColor.Sdr
        } else colorMode.native
        val composition = timelineComposition(
            project, playbackTimeline, store::videoUri,
            inspectionFraming = { inspectionFraming }, clockUri = store::timelineClockUri,
            duckingTimeline = timeline, voicePeaks = { activeVoicePeaks[it] },
            meter = ClipAudioMeter({ meteredClip == it }, ::audioMeter),
            liveAudio = { id -> liveAudio?.takeIf { it.id == id }?.audio },
            previewScopes = scopeFeed, previewLongEdge = limit,
            transitionPreview = transitionPreviewFrames.takeIf { useStillTransitions },
            showPreviewTransitions = showTransitions, colorMode = colorMode, outputColor = previewColor,
            decoderToneMapping = decoderToneMapping,
            textFonts = textFonts, liveTextLayers = { previewTextLayers },
            liveGraphicLayers = { previewGraphics[it].orEmpty() },
            liveMattes = { previewMattes },
            inspectedMatte = { inspectedMatteId }, originalCanvas = canvas,
            liveSceneCamera = { time -> previewCameraTimeline?.sceneCameraAt(time) ?: SceneCamera.Default },
        ) { clip, startMs ->
            GradeEffect(looks, clip, startMs, state.comparing, state.maskMatte && clip.id == state.selectedClip, relightMaps, stackMaskId,
                stabilizationBefore = { bypassStabilizationId == clip.id }, cutouts = cutouts,
                pausedPlayhead = {
                    val snapshot = state
                    scrubSeekMs ?: snapshot.playheadMs.takeIf { !snapshot.playing && snapshot.selectedClip == clip.id }
                }, centeredNoise = centeredNoise && clip.mayUseCenteredNoise()).also {
                    it.showCutoutMatte = showCutoutMatte && clip.id == state.selectedClip
                    effects[clip.id] = it
                }
        }
        val oldPlayer = preview
        val previousTimeline = state.timeline
        val sequentialPreview = playbackTimeline !== timeline
        val previousSequentialPreview = previousTimeline?.sequentialPicturePreview(state.assets) != null
        fun reframeInputs(value: VideoTimeline?) = value?.trackRows().orEmpty()
            .filterNot { it.settings.hidden }.flatMap { row ->
                row.items.mapNotNull { item -> item.clip.id.takeIf { item.clip.reframe != null } }
            }.toSet()
        // Adding or removing Reframe changes the per-input shader chain and its dimensions.
        val reframeInputsChanged = reframeInputs(previousTimeline) != reframeInputs(timeline)
        fun picturePlacements(value: VideoTimeline?) = value?.trackRows()
            ?.filter { !it.settings.hidden && it.kind.isPicture }
            ?.map { row -> row.id to row.items.map { Triple(it.clip.id, it.timeMs, it.endMs) } }
        // Media3's multi-input graph keeps its installed final effects while the output size is unchanged.
        val hadMattes = previousTimeline?.hasTrackMattes() == true
        val replacesLayeredEffects = if (colorMode.composite) {
            colorMode.native.isHdr || timeline.usesGraphicsCompositor() || previousTimeline?.usesGraphicsCompositor() == true ||
                previousTimeline?.needsTextClock() != timeline.needsTextClock() ||
                previousTimeline?.transitions != timeline.transitions ||
                picturePlacements(timeline) != picturePlacements(previousTimeline)
        } else hadMattes != timeline.hasTrackMattes()
        val previousCanvas = state.videoCanvas
        // The preview graph retains its output configuration when only the composition is replaced.
        val canvasResized = previousCanvas != null &&
            (previousCanvas.width != canvas.width || previousCanvas.height != canvas.height)
        val cameraInputsChanged = (previousTimeline?.cameraRows?.isNotEmpty() == true) != timeline.cameraRows.isNotEmpty()
        val player = oldPlayer?.takeIf {
            !cameraInputsChanged && !replacePlayer && !canvasResized && !reframeInputsChanged && !replacesLayeredEffects && it.playerError == null &&
                sequentialPreview == previousSequentialPreview && colorMode == previewVideoColor &&
                decoderToneMapping == playerUsesDecoderToneMap && replayableCache == playerUsesReplayableCache
        } ?: createPreview(colorMode.composite, replayableCache)
        val swapped = player !== oldPlayer
        val time = position.coerceIn(0, (timeline.durationMs - 1).coerceAtLeast(0))
        val previousState = state
        val previousEffects = clipEffects
        val previousText = previewTextLayers
        val previousCamera = previewCameraTimeline
        val previousGraphics = previewGraphics
        val previousMattes = previewMattes
        val previousLimit = previewLongEdge
        val keepingFrame = preserveFrame && !swapped
        previewLongEdge = limit
        main.removeCallbacks(previewRedraw)
        main.removeCallbacks(restorePausedPreview)
        main.removeCallbacks(restartPausedCompositingPreview)
        compositingPreviewDirty = false
        redrawPending = false
        previewRetryPending = false
        if (!replacePlayer) previewRetryAttempted = false
        stopScrubPreview()
        if (scrubPosition != null && !swapped) player.setScrubbingModeEnabled(false)
        scrubPosition = null
        clipEffects = effects
        previewTextLayers = if (state.maskMatte) emptyList() else timeline.visibleText()
        previewCameraTimeline = timeline.takeIf { it.cameraRows.isNotEmpty() }
        previewGraphics = timeline.graphicLayers()
        previewMattes = timeline.trackMattes()
        state = state.copy(
            timeline = timeline,
            assets = project.assets,
            videoCanvas = canvas,
            canvas = project.canvas,
            timelineVideoColor = colorMode,
            previewToneMapped = colorMode.containsHdr && !previewColor.isHdr,
            durationMs = timeline.durationMs,
            frameVisible = keepingFrame && previousState.frameVisible,
            selectedClip = state.selectedClip?.takeIf { timeline.findClip(it) != null },
            playbackFailed = false,
            ready = keepingFrame && previousState.ready,
            scopeFrame = null,
        )
        publishPosition(time)
        var installed = false
        try {
            player.setComposition(composition, time)
            if (swapped) {
                // A recovery should not start a new decoder while the failed player still owns one.
                oldPlayer?.removeListener(playbackListener)
                oldPlayer?.release()
                this.player = player
                installed = true
                previewVideoColor = colorMode
                playerUsesDecoderToneMap = decoderToneMapping
                playerUsesReplayableCache = replayableCache
                player.addListener(playbackListener)
            }
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            playerUsesCenteredNoise = centeredNoise
            if (resume) player.play()
            if (!centered) transitionPreviewMode = TransitionPreviewMode.Normal
            publishPosition(time)
            main.removeCallbacks(transitionTimeout)
            if (centered) main.postDelayed(transitionTimeout, 6000L)
            prepareTransitionFrames(timeline, project, time)
            analyzeVoices(timeline, project)
        } catch (error: Exception) {
            if (swapped) {
                player.removeListener(playbackListener)
                player.release()
            }
            clipEffects = previousEffects
            previewTextLayers = previousText
            previewCameraTimeline = previousCamera
            previewGraphics = previousGraphics
            previewMattes = previousMattes
            previewLongEdge = previousLimit
            if (installed) {
                this.player = null
                previewVideoColor = null
                playerUsesReplayableCache = false
                playerUsesCenteredNoise = false
            }
            state = if (installed) {
                previousState.copy(ready = false, playing = false, playbackFailed = true, frameVisible = false)
            } else previousState
            throw error
        }
    }

    fun adjust(parameter: GradeProperty, value: Float) = adjustProperties(listOf(parameter to value))

    private fun adjustProperties(changes: List<Pair<GradeProperty, Float>>) {
        if (!canEditSelectedVisual() || changes.isEmpty()) return
        if (state.playing) pause()
        val timeline = history.current.timeline
        if (timeline == null) {
            editGrade { grade -> changes.fold(grade) { result, (property, value) ->
                property.write(result, property.normalized(value))
            } }
        } else {
            val position = timeline.editingPosition(state.playheadMs, state.selectedClip) ?: return
            updateAnimatedClip(position.clip.id) { clip ->
                changes.fold(clip) { result, (property, value) ->
                    withAnimationValue(result, position.localMs, property, value)
                }
            }
        }
    }

    private fun withAnimationValue(clip: VideoClip, localMs: Long, property: NumericAnimationProperty, value: Float): VideoClip {
        if (clip.animation.frames(property).isEmpty()) return property.writeBase(clip, property.normalized(value))
        val frameMs = state.assets[clip.assetId]?.frameMs ?: return clip
        return clip.copy(animation = clip.animation.put(property, clip.sourceFrameAt(localMs, frameMs), value))
    }

    private fun updateAnimatedClip(id: String, change: (VideoClip) -> VideoClip) =
        updateAnimatedClips(setOf(id), change)

    private fun updateAnimatedClips(ids: Set<String>, change: (VideoClip) -> VideoClip) {
        val timeline = history.current.timeline ?: return
        val updated = ids.fold(timeline) { current, id -> current.mapClip(id, change) }
        if (updated == timeline) return
        history.adjust(history.current.copy(timeline = updated))
        applyGrade()
    }

    private fun editKeyframes(id: String, change: (VideoClip) -> VideoClip) {
        if ((!canEditFraming() && !canEditText(id) && !canEditCompositing(id) && !canEditSceneCamera(id)) || state.selectedClip != id) return
        pause()
        commitGrade()
        updateAnimatedClip(id, change)
        commitGrade()
    }

    fun toggleKeyframe(clipId: String, property: AnimationProperty, time: Long) = editKeyframes(clipId) { clip ->
        if (time !in clip.startMs until clip.endMs) return@editKeyframes clip
        if (clip.animation.frames(property).any { it.sourceMs == time }) removeFrame(clip, property, time)
        else clip.copy(animation = when (property) {
            is NumericAnimationProperty ->
                clip.animation.put(property, time, clip.animation.value(property, time) ?: property.baseValue(clip))
            is CurveProperty ->
                clip.animation.put(property, time, clip.animation.value(property, time) ?: property.read(clip.grade))
            is ColorAnimationProperty -> clip.animation.put(property, time,
                clip.animation.value(property, time) ?: property.baseColor(clip))
        })
    }

    fun deleteKeyframe(clipId: String, property: AnimationProperty, time: Long) =
        editKeyframes(clipId) { removeFrame(it, property, time) }

    private fun removeFrame(clip: VideoClip, property: AnimationProperty, time: Long): VideoClip {
        val animation = clip.animation.remove(property, time)
        val base = if (animation.frames(property).isEmpty()) holdProperty(clip, clip, property, time) else clip
        return base.copy(animation = animation)
    }

    fun setKeyframeInterpolation(clipId: String, property: AnimationProperty, time: Long, mode: KeyframeInterpolation) =
        editKeyframes(clipId) { it.copy(animation = it.animation.interpolation(property, time, mode)) }

    fun clearAnimation(
        clipId: String, property: AnimationProperty? = null, reset: Boolean = false,
        include: ((AnimationProperty) -> Boolean)? = null,
    ) {
        val timeline = state.timeline ?: return
        val item = timeline.findClip(clipId)?.item ?: return
        val time = item.clip.sourceTimeAt(state.playheadMs - item.timeMs)
        editKeyframes(clipId) { clip ->
            val properties = property?.let(::listOf) ?: clip.animation.tracks.keys.filter { include?.invoke(it) != false }
            val remaining = clip.animation.copy(tracks = clip.animation.tracks - properties.toSet())
            properties.fold(clip.copy(animation = remaining)) { result, parameter ->
                holdProperty(clip, result, parameter, time, reset)
            }
        }
    }

    private fun holdProperty(
        source: VideoClip, target: VideoClip, property: AnimationProperty, time: Long, reset: Boolean = false,
    ): VideoClip = when (property) {
        is NumericAnimationProperty -> {
            val value = if (reset) property.default else source.animation.value(property, time) ?: property.baseValue(source)
            // Keep fractional evaluated grades. The source is quantized only when authoring a new keyframe.
            property.writeBase(target, value)
        }
        is CurveProperty -> {
            val curve = if (reset) property.channel.neutral else source.animation.value(property, time) ?: property.read(source.grade)
            target.copy(grade = property.write(target.grade, curve.authored()))
        }
        is ColorAnimationProperty -> {
            val color = if (reset) property.argb else source.animation.value(property, time) ?: property.baseColor(source)
            property.writeColor(target, color)
        }
    }

    fun beginKeyframeDrag(clipId: String, property: AnimationProperty, time: Long): Long? {
        if ((!canEditFraming() && !canEditText(clipId) && !canEditCompositing(clipId)) || state.selectedClip != clipId) return null
        pause()
        commitGrade()
        val clip = state.timeline?.findClip(clipId)?.item?.clip ?: return null
        if (clip.visibleKeyframes(property).none { it.sourceMs == time }) return null
        return (++nextKeyframeDrag).also { keyframeDrag = KeyframeDrag(it, clipId, property, time) }
    }

    fun moveKeyframe(token: Long, target: Long): Long? {
        val drag = keyframeDrag?.takeIf { it.token == token } ?: return null
        updateAnimatedClip(drag.clipId) { clip ->
            val frameMs = state.assets[clip.assetId]?.frameMs ?: return@updateAnimatedClip clip
            val index = clip.animation.frames(drag.property).indexOfFirst { it.sourceMs == drag.sourceMs }
            if (index < 0) return@updateAnimatedClip clip
            val snapped = (((target + frameMs / 2) / frameMs) * frameMs).coerceIn(clip.startMs, clip.endMs - 1)
            val updated = clip.animation.move(drag.property, drag.sourceMs, snapped, clip.startMs until clip.endMs, frameMs)
            drag.sourceMs = updated.frames(drag.property)[index].sourceMs
            clip.copy(animation = updated)
        }
        return drag.sourceMs
    }

    fun endKeyframeDrag(token: Long, complete: Boolean) {
        if (keyframeDrag?.token != token) return
        keyframeDrag = null
        if (complete) commitGrade() else {
            history.discardDraft()
            applyGrade()
        }
    }

    fun seekClipSource(clipId: String, sourceMs: Long) {
        val timeline = history.current.timeline ?: return
        val clip = timeline.findClip(clipId)?.item?.clip ?: return
        if (sourceMs !in clip.startMs until clip.endMs) return
        val position = (timeline.findClip(clipId)?.item?.timeMs ?: return) + clip.timelineOffsetAt(sourceMs - clip.startMs).coerceAtMost(clip.durationMs - 1)
        pause()
        commitGrade()
        player?.seekTo(position)
        publishPosition(position)
    }

    fun setClipTitle(id: String, title: ClipTitle?) {
        var previewAt: Long? = null
        editTimeline(position = { previewAt }) { timeline ->
            val clip = timeline.findClip(id)?.item?.clip ?: return@editTimeline timeline
            if (!timeline.canEditClip(id) || clip.audioOnly) return@editTimeline timeline
            if (title != null && title.startMs < clip.endMs && title.endMs > clip.startMs) {
                val start = timeline.findClip(id)?.item?.timeMs ?: return@editTimeline timeline
                val source = clip.sourceTimeAt(state.playheadMs - start)
                if (!title.visibleAt(source) || state.selectedClip != id) {
                    previewAt = start + clip.timelineOffsetAt(title.startMs - clip.startMs).coerceAtLeast(0)
                }
            }
            timeline.mapClip(id) { it.copy(title = title) }
        }
    }

    fun revealTransitionCut(outgoingId: String) {
        val cut = state.timeline?.transitionCut(outgoingId) ?: return
        if (!state.ready || state.importing) return
        pause()
        commitGrade()
        seekAfterTimelineEdit(cut.timeMs)
    }

    fun chooseTransition(style: TransitionStyle, selected: String?, onSelect: (String) -> Unit) {
        var outcome: String? = null
        var previewAt: Long? = null
        editTimeline(position = { previewAt }) { timeline ->
            val frame = state.videoCanvas?.frameMs?.coerceAtLeast(1) ?: 33L
            val preferred = state.selectedClip?.let(timeline::findClip)
            var updated = timeline
            var cut = selected?.let(timeline::transitionCut)
                ?: timeline.transitionAt(state.playheadMs, frame, preferred?.track?.id)
            if (cut == null && style != TransitionStyle.Cut) {
                val usable = preferred?.takeIf { it.item.contains(state.playheadMs) &&
                    (it.track.kind == TimelineMedia.Footage || it.track.kind == TimelineMedia.Overlay) }
                val id = usable?.item?.clip?.id ?: timeline.at(state.playheadMs)?.clip?.id
                if (id != null) {
                    val right = UUID.randomUUID().toString()
                    updated = timeline.splitForTransition(id, state.playheadMs, right, frame)
                    cut = updated.transitionCut(id, right)
                }
            }
            if (cut == null) {
                if (style != TransitionStyle.Cut) state = state.copy(message = R.string.transition_invalid_cut)
                return@editTimeline timeline
            }
            if (!updated.canEditTransition(cut)) {
                state = state.copy(message = R.string.transition_invalid_cut)
                return@editTimeline timeline
            }
            val previous = updated.transitionAfter(cut.outgoingId)
            if (style == TransitionStyle.Cut) {
                if (previous == null) return@editTimeline timeline
                outcome = cut.outgoingId
                return@editTimeline updated.withTransition(previous.copy(style = TransitionStyle.Cut))
            }
            val limits = updated.transitionDurationLimits(cut, frame)
            if (limits == null) {
                state = state.copy(message = R.string.transition_too_short)
                return@editTimeline timeline
            }
            val duration = snapTransitionDuration(previous?.durationMs ?: ClipTransition.DefaultDuration, limits, frame)
            outcome = cut.outgoingId
            previewAt = cut.timeMs
            updated.withTransition(ClipTransition(cut.outgoingId, cut.incomingId, style, duration, centered = true))
        }
        outcome?.takeIf { state.timeline?.transitionCut(it) != null }?.let(onSelect)
    }

    fun resizeTransition(outgoingId: String, durationMs: Long) = editTimeline { timeline ->
        val transition = timeline.transitionAfter(outgoingId) ?: return@editTimeline timeline
        val cut = timeline.transitionCut(outgoingId, transition.incomingId) ?: return@editTimeline timeline
        if (!timeline.canEditTransition(cut)) return@editTimeline timeline
        val frame = state.videoCanvas?.frameMs?.coerceAtLeast(1) ?: 33L
        val limits = timeline.transitionDurationLimits(cut, frame) ?: return@editTimeline timeline
        timeline.withTransition(transition.copy(durationMs = snapTransitionDuration(durationMs, limits, frame)))
    }

    fun replayTransition(outgoingId: String) {
        if (!state.ready || state.importing || state.export != null) return
        val timeline = state.timeline ?: return
        val transition = timeline.transitionAfter(outgoingId) ?: return
        val cut = timeline.transitionCut(outgoingId, transition.incomingId) ?: return
        val row = timeline.findClip(outgoingId)?.track ?: return
        val half = if (transition.centered) {
            timeline.transitionSpans(row).firstOrNull { it.cut.outgoingId == outgoingId }?.half ?: return
        } else transition.spanOnEachClip(cut.outgoing.clip, cut.incoming.clip)
        if (half == 0L) return
        pause()
        commitGrade()
        if (preview == null) return
        val start = (cut.timeMs - half - 120).coerceAtLeast(0L)
        previewRangeEnd = (cut.timeMs + half + 120).coerceAtMost(timeline.durationMs - 1)
        publishPosition(start)
        playPreview(start)
    }

    fun selectLook(look: LookSelection) {
        commitGrade()
        editGrade { it.copy(look = look, intensity = if (look == Look.None || it.look == Look.None) 100 else it.intensity) }
        commitGrade()
    }

    fun importLook(uri: Uri) {
        if (importingLook || !state.ready || state.importing || state.export != null || state.maskTracking != null) return
        val projectId = activeProject?.id ?: return
        pause()
        val clipId = state.selectedClip
        val previousLook = state.grade.look
        importingLook = true
        state = state.copy(message = null)
        viewModelScope.launch {
            try {
                val imported = withContext(Dispatchers.IO) { looks.importCube(uri) }
                importedLooks = (importedLooks + imported).sortedBy { it.name.lowercase() }
                if (activeProject?.id == projectId && state.selectedClip == clipId && state.grade.look == previousLook &&
                    !state.importing && state.export == null && state.maskTracking == null
                ) {
                    selectLook(imported.look)
                }
                state = state.copy(message = R.string.look_import_saved)
            } catch (error: CancellationException) {
                throw error
            } catch (error: InvalidCube) {
                val message = when (error.issue) {
                    CubeIssue.Format, CubeIssue.Size -> R.string.look_import_format
                    CubeIssue.Domain -> R.string.look_import_domain
                    CubeIssue.Samples -> R.string.look_import_samples
                    CubeIssue.TooLarge -> R.string.look_import_large
                }
                state = state.copy(message = message)
            } catch (error: Exception) {
                Log.w(TAG, "LUT import failed", error)
                state = state.copy(message = R.string.look_import_failed)
            } finally {
                importingLook = false
            }
        }
    }

    suspend fun importedLookName(look: ImportedLook) = withContext(Dispatchers.IO) { looks.importedName(look) }

    fun removeImportedLook(look: ImportedLook) {
        if (importingLook || importedLooks.none { it.look == look }) return
        importingLook = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { looks.archive(look) }
                importedLooks = importedLooks.filterNot { it.look == look }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "LUT removal failed", error)
                state = state.copy(message = R.string.look_remove_failed)
            } finally {
                importingLook = false
            }
        }
    }

    fun adjustIntensity(value: Float) = adjust(LookStrength, value)

    private fun setCutout(value: BackgroundRemoval?) {
        if (!canEditSelectedVisual() || state.export != null) return
        val clipId = state.selectedClip
        if (clipId != null && (state.grade.cutout == null) != (value == null)) {
            editTimeline { it.mapClip(clipId) { clip -> clip.copy(grade = clip.grade.copy(cutout = value)) } }
        } else {
            commitGrade()
            editGrade { it.copy(cutout = value) }
            commitGrade()
        }
    }

    fun adjustCutout(change: (BackgroundRemoval) -> BackgroundRemoval) =
        editGrade { grade -> grade.copy(cutout = grade.cutout?.let(change)) }

    fun chooseKeyColor(hue: Float, rgb: Int? = null) {
        drawingCutout = false
        cutoutBrush = null
        val previous = state.grade.cutout?.takeIf { it.mode == CutoutMode.Chroma }
        setCutout((previous ?: BackgroundRemoval()).copy(hue = hue, keyRgb = rgb))
    }

    fun removeCutout() {
        cancelCutout()
        setCutout(null)
    }

    fun startCutoutOutline() {
        if (!canEditSelectedVisual()) return
        holdTimelinePlayback()
        setGradeSampleTarget(null)
        cutoutBrush = null
        drawingCutout = true
        val item = state.selectedClip?.let { state.timeline?.findClip(it)?.item }
        if (item != null && !item.contains(state.playheadMs)) selectClip(item.clip.id)
        cutoutAnchor = item?.clip?.sourceTimeAt(state.playheadMs - item.timeMs) ?: 0L
    }

    fun leaveCutoutTool() {
        if (showCutoutMatte) toggleCutoutMatte()
        drawingCutout = false
        cutoutBrush = null
        if (sampleTarget == GradeSampleTarget.Cutout) setGradeSampleTarget(null)
    }

    fun finishCutoutOutline(points: List<MaskUv>) {
        if (!drawingCutout) return
        val mask = LocalMask().freehand(points.take(MaxMaskVertices))
        if (mask.shape != MaskShape.Freehand) return
        drawingCutout = false
        val anchored = mask.copy(motion = MaskMotion(listOf(MaskMotionPoint(cutoutAnchor, MaskUv(0f, 0f)))))
        val current = state.grade.cutout?.takeIf { it.mode == CutoutMode.Lasso }
        val timeline = state.timeline
        val reversed = state.selectedClip?.let { timeline?.findClip(it)?.item?.clip?.reversed } == true
        val updated = when {
            current?.lasso == null -> BackgroundRemoval(CutoutMode.Lasso, feather = .06f, lasso = anchored)
            timeline == null -> current.copy(lasso = anchored, corrections = emptyList())
            else -> current.correctOutline(cutoutAnchor, anchored, reversed)
        }
        if (updated.corrections.size <= MaxCutoutCorrections) setCutout(updated)
    }

    fun chooseCutoutBrush(brush: CutoutBrush?) {
        if (!canEditSelectedVisual() || state.grade.cutout == null) return
        holdTimelinePlayback()
        setGradeSampleTarget(null)
        drawingCutout = false
        cutoutBrush = brush
    }

    private fun cutoutStrokeTime(): LongRange? {
        val item = state.selectedClip?.let { state.timeline?.findClip(it)?.item } ?: return null
        val asset = state.assets[item.clip.assetId] ?: return null
        if (asset.type == TimelineMedia.Image) return null
        if (!item.contains(state.playheadMs)) return LongRange.EMPTY
        val frame = asset.frameMs
        val source = item.clip.sourceTimeAt(state.playheadMs - item.timeMs)
        val start = (source - frame / 2).coerceAtLeast(0L)
        return start until (source + (frame + 1) / 2)
    }

    val hasCutoutBrushMarks: Boolean get() {
        val frame = cutoutStrokeTime()
        if (frame?.isEmpty() == true) return false
        val time = frame?.let { it.first + (it.last - it.first + 1) / 2 } ?: 0L
        return state.grade.cutout?.strokes?.any { it.appliesAt(time) } == true
    }

    fun paintCutout(points: List<MaskUv>) {
        val brush = cutoutBrush ?: return
        val cutout = state.grade.cutout ?: return
        if (points.isEmpty() || cutout.strokes.size >= MaxCutoutStrokes || state.playing) return
        val frame = cutoutStrokeTime()
        if (frame?.isEmpty() == true) return
        val item = state.selectedClip?.let { state.timeline?.findClip(it)?.item }
        val asset = item?.let { state.assets[it.clip.assetId] }
        val aspect = asset?.let { it.width.toFloat() / it.height }
            ?: photoPreview?.let { it.width.toFloat() / it.height } ?: return
        val stroke = CutoutStroke(brush, points.take(MaxMaskVertices), cutoutBrushRadius, aspect,
            frame?.first, frame?.last?.plus(1), cutoutBrushSoftness)
        setCutout(cutout.copy(strokes = cutout.strokes + stroke))
    }

    fun clearCutoutBrushMarks() {
        val frame = cutoutStrokeTime()
        if (frame?.isEmpty() == true) return
        val time = frame?.let { it.first + (it.last - it.first + 1) / 2 } ?: 0L
        val cutout = state.grade.cutout ?: return
        setCutout(cutout.copy(strokes = cutout.strokes.filterNot { it.appliesAt(time) }))
    }

    fun resetCutoutRefinement() {
        state.grade.cutout?.let { setCutout(it.copy(strokes = emptyList())) }
    }

    fun clearCutoutTracking() {
        state.grade.cutout?.let { setCutout(it.withoutTracking()) }
    }

    fun canTrackCutout(): Boolean {
        val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip } ?: return false
        return state.assets[clip.assetId]?.type.let { it == TimelineMedia.Footage || it == TimelineMedia.Overlay }
    }

    fun canTrackCutout(direction: TrackDirection) = cutoutTrackingWindow(direction) != null

    private fun cutoutTrackingWindow(direction: TrackDirection): TrackWindow? {
        if (!canTrackCutout()) return null
        val item = state.selectedClip?.let { state.timeline?.findClip(it)?.item } ?: return null
        val clip = item.clip
        val asset = state.assets[clip.assetId] ?: return null
        val cutout = state.grade.cutout?.takeIf { it.mode == CutoutMode.Lasso } ?: return null
        if (!item.contains(state.playheadMs)) return null
        val anchor = clip.sourceTimeAt(state.playheadMs - item.timeMs)
        val correction = cutout.correctionAt(anchor)
        val lower = maxOf(clip.startMs, correction?.sourceMs ?: clip.startMs)
        val upper = minOf(clip.endMs - 1, (cutout.corrections.firstOrNull { it.sourceMs > anchor }?.sourceMs ?: clip.endMs) - 1)
        val forward = (direction == TrackDirection.Forward) != clip.reversed
        val target = if (forward) upper else lower
        if (kotlin.math.abs(target - anchor) < maxOf(1L, asset.frameMs / 2)) return null
        return TrackWindow(anchor, target, maxOf(asset.frameMs, (upper - lower) / 900 + 1))
    }

    fun jumpToCutoutTrackingLoss() {
        val id = state.selectedClip ?: return
        val lost = state.grade.cutout?.trackingLostMs ?: return
        seekClipSource(id, lost)
    }

    fun trackCutout(direction: TrackDirection? = null) {
        val windows = TrackDirection.entries.filter { direction == null || it == direction }
            .mapNotNull(::cutoutTrackingWindow)
        val anchor = windows.firstOrNull()?.anchorMs ?: return
        val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip } ?: return
        val asset = state.assets[clip.assetId] ?: return
        val cutout = state.grade.cutout ?: return
        val correction = cutout.correctionAt(anchor)
        val path = correction?.mask ?: cutout.lasso ?: return
        runCutout(tracking = true) { progress ->
            // Both directions start from the same outline and commit as one undo step.
            var motion = path.motion
            var lost: Long? = null
            for ((index, window) in windows.withIndex()) {
                val result = analyzeMaskMotion(context, store.videoUri(asset), path, window, adaptive = true) { fraction, _ ->
                    progress(((index + fraction) * 100f / windows.size).roundToInt())
                }
                motion = motion.replacing(window, result.samples)
                if (lost == null && result.end != TrackingEnd.Complete) {
                    val last = result.samples.lastOrNull()?.sourceMs
                    lost = if (last == null) anchor else window.times().firstOrNull {
                        if (window.targetMs > anchor) it > last else it < last
                    } ?: last
                }
            }
            val tracked = path.copy(motion = motion)
            val updated = if (correction == null) cutout.copy(lasso = tracked)
                else cutout.correctOutline(correction.sourceMs, tracked)
            updated.copy(trackingLostMs = lost)
        }
    }

    fun analyzeCutout() {
        val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
        val asset = clip?.let { state.assets[it.assetId] }
        val photo = photoPreview
        if (photo == null && asset == null) return
        val previous = state.grade.cutout?.takeIf { it.mode == CutoutMode.People }
        runCutout { progress ->
            val image = if (asset?.type == TimelineMedia.Image) {
                readPhotoPreview(EditorSource(store.videoUri(asset), asset.name, MediaKind.Photo), MatteEdge).bitmap
            } else photo
            try {
                val id = cutouts.analyze(context, asset?.let(store::videoUri), image, if (image != null) 0L else clip?.startMs ?: 0L,
                    clip?.endMs ?: 1L, asset, progress)
                (previous ?: BackgroundRemoval(CutoutMode.People)).copy(analysis = id)
            } finally {
                if (image !== photo) image?.recycle()
            }
        }
    }

    private fun runCutout(tracking: Boolean = false, analyze: suspend ((Int) -> Unit) -> BackgroundRemoval) {
        if (cutoutJob?.isActive == true || !state.ready || state.export != null || !canEditSelectedVisual()) return
        val project = activeProject?.id ?: return
        val clip = state.selectedClip
        drawingCutout = false
        cutoutBrush = null
        holdTimelinePlayback()
        setGradeSampleTarget(null)
        val run = ++cutoutRun
        trackingCutout = tracking
        cutoutProgress = 0
        cutoutJob = viewModelScope.launch {
            try {
                val cutout = withContext(Dispatchers.IO) {
                    analyze { value -> main.post { if (cutoutRun == run && cutoutProgress != null) cutoutProgress = value } }
                }
                if (activeProject?.id == project && state.selectedClip == clip) setCutout(cutout)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Background removal failed", error)
                state = state.copy(message = R.string.cutout_failed)
            } finally {
                if (cutoutRun == run) cutoutProgress = null
            }
        }
    }

    fun cancelCutout() {
        leaveCutoutTool()
        cutoutRun++
        cutoutJob?.cancel()
        cutoutJob = null
        cutoutProgress = null
    }

    var depthRevision by mutableStateOf(0)
        private set

    suspend fun relightCoverage(clip: VideoClip, high: Boolean): Int {
        val asset = state.assets[clip.assetId] ?: return 0
        return withContext(Dispatchers.IO) { relightMaps.coverage(asset, clip, high) }
    }

    fun clearRelightAnalysis(clip: VideoClip) {
        if (relightProgress != null || state.export != null) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { relightMaps.clear(clip.assetId) }
                depthRevision++
                refreshVideoFrame()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                state = state.copy(message = R.string.relight_failed)
            }
        }
    }

    fun analyzeRelight(high: Boolean, setup: ((RelightSettings) -> RelightSettings)? = null) {
        if (relightJob?.isActive == true || !state.ready || state.export != null || !canEditSelectedVisual()) return
        val projectId = activeProject?.id ?: return
        val clipId = state.selectedClip ?: return
        val clip = state.timeline?.findClip(clipId)?.item?.clip ?: return
        val asset = state.assets[clip.assetId]?.takeIf { it.type == TimelineMedia.Footage || it.type == TimelineMedia.Overlay } ?: return
        pause()
        val item = state.timeline?.findClip(clipId)?.item ?: return
        val cursor = clip.freezeSourceMs ?: clip.sourceTimeAt((state.playheadMs - item.timeMs).coerceIn(0L, clip.durationMs))
        val run = ++relightRun
        relightProgress = 0
        relightJob = viewModelScope.launch {
            try {
                val analysis = withContext(Dispatchers.IO) {
                    val size = depthSize(asset.width, asset.height, high)
                    relightMaps.analyze(context, store.videoUri(asset), asset.durationMs, size, high,
                        asset.id, clip.depthWindow(asset, high), cursor, paused = { paused ->
                        main.post { if (relightRun == run && relightProgress != null) relightPaused = paused }
                    }) { value ->
                        main.post { if (relightRun == run && relightProgress != null) relightProgress = value }
                    }
                }
                if (activeProject?.id == projectId) {
                    val current = history.current.timeline
                    if (current?.findClip(clipId)?.item?.clip?.assetId == asset.id && current.canEditClip(clipId)) {
                        commitGrade()
                        updateAnimatedClip(clipId) {
                            val before = it.grade.relight
                            val next = setup?.invoke(before) ?: before
                            val lights = if (before.analysis == null) next.lights.ifEmpty { listOf(SceneLight()) } else next.lights
                            it.withRelight(next.copy(analysis = analysis, lights = lights, highQuality = high))
                        }
                        commitGrade()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Relight analysis failed", error)
                state = state.copy(message = R.string.relight_failed)
            } finally {
                depthRevision++
                if (relightRun == run) {
                    relightProgress = null
                    relightPaused = false
                }
            }
        }
    }

    fun cancelRelight() {
        relightRun++
        relightJob?.cancel()
        relightJob = null
        relightPaused = false
        relightProgress = null
    }

    fun editRelight(change: (RelightSettings) -> RelightSettings) {
        val id = state.selectedClip ?: return
        if (!canEditSelectedVisual()) return
        if (state.playing) pause()
        updateAnimatedClip(id) { it.withRelight(change(it.grade.relight)) }
    }

    fun duplicateRelightLight(lightId: String, copyId: String) {
        val clipId = state.selectedClip ?: return
        if (canEditSelectedVisual()) editKeyframes(clipId) { it.duplicateRelightLight(lightId, copyId) }
    }

    fun setRelightAim(lightId: String, aim: MaskUv) {
        commitGrade()
        adjustProperties(listOf(RelightLightProperty(lightId, RelightField.AimX) to aim.x,
            RelightLightProperty(lightId, RelightField.AimY) to aim.y))
        commitGrade()
    }

    fun resetRelightLight(lightId: String) {
        val clipId = state.selectedClip ?: return
        editKeyframes(clipId) { clip ->
            val relight = clip.grade.relight
            val lights = relight.lights.map {
                if (it.id != lightId) it else {
                    val reset = SceneLight(id = it.id, kind = it.kind, name = it.name)
                    if (it.kind == LightKind.Spot) reset.aimAt(MaskUv(.5f, .45f)) else reset
                }
            }
            clip.copy(
                grade = clip.grade.copy(relight = relight.copy(lights = lights)),
                animation = clip.animation.copy(tracks = clip.animation.tracks.filterKeys {
                    it.relightId != lightId
                }),
            )
        }
    }

    fun beginRelightDrag(id: String): Long? {
        if (state.selectedClip != id || !state.ready || state.playing || state.comparing || state.importing ||
            state.export != null || state.maskTracking != null || relightProgress != null || !canEditSelectedVisual()) return null
        val clip = state.timeline?.findClip(id)?.item ?: return null
        if (!clip.contains(state.playheadMs)) return null
        commitGrade()
        return (++nextRelightDrag).also { relightDrag = it }
    }

    fun dragRelight(token: Long, clipId: String, light: SceneLight) {
        if (relightDrag != token || state.selectedClip != clipId) return
        val current = state.grade.relight.lights.find { it.id == light.id } ?: return
        val fields = when (light.kind) {
            LightKind.Directional -> listOf(RelightField.Azimuth, RelightField.Elevation)
            LightKind.Point -> listOf(RelightField.X, RelightField.Y, RelightField.Radius)
            LightKind.Spot -> listOf(RelightField.X, RelightField.Y, RelightField.Cone, RelightField.AimX, RelightField.AimY)
        }
        adjustProperties(fields.mapNotNull { field ->
            field.read(light).takeIf { it != field.read(current) }?.let { RelightLightProperty(light.id, field) to it }
        })
    }

    fun endRelightDrag(token: Long, complete: Boolean) {
        if (relightDrag != token) return
        relightDrag = null
        if (complete) commitGrade() else {
            history.discardDraft()
            applyGrade()
        }
    }

    fun savePreset(name: String, favorite: Boolean) {
        if (!canSaveGradePreset()) return
        val clean = name.trim().take(64)
        if (clean.isBlank() || !canEditSelectedVisual()) return
        updatePreset(GradePreset(UUID.randomUUID().toString(), clean, state.grade.asGradePreset(),
            favorite, System.currentTimeMillis()))
    }

    fun canSaveGradePreset(): Boolean = com.aftab.gradelab.purchases.ProBilling.get(context)
        .requirePro(context.getString(R.string.ui_save_your_grades_as_reusable_presets_with))

    fun updatePreset(preset: GradePreset) {
        if (gradePresets.none { it.id == preset.id } && !canSaveGradePreset()) return
        val normalized = preset.copy(name = preset.name.trim().take(64))
        if (normalized.name.isBlank()) return
        store.savePreset(normalized)
        gradePresets = (gradePresets.filterNot { it.id == normalized.id } + normalized)
            .sortedWith(compareByDescending<GradePreset> { it.favorite }.thenByDescending { it.updated })
    }

    fun duplicatePreset(preset: GradePreset) = updatePreset(preset.copy(
        id = UUID.randomUUID().toString(), name = context.getString(R.string.grade_preset_copy, preset.name.take(55)),
        updated = System.currentTimeMillis(),
    ))

    fun removePreset(id: String) {
        store.removePreset(id)
        gradePresets = gradePresets.filterNot { it.id == id }
    }

    fun openCubeExport() {
        if (!state.ready || !canEditSelectedVisual()) return
        pause()
        state = state.copy(cubeExport = CubeExportSession(state.grade, viewModelScope))
    }

    fun closeCubeExport() {
        state = state.copy(cubeExport = null)
    }

    val canChangeGrade get() = canEditFraming() && relightProgress == null
    private val gradeClip get() = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
    private val baseGrade get() = gradeClip?.grade ?: state.grade
    val canResetGrade get() = canChangeGrade && (baseGrade.hasGlobalGrade() ||
        gradeClip?.animation?.tracks?.keys?.any { it.globalGradeTrack } == true)

    fun copyGrade() {
        if (canChangeGrade) copiedGrade = baseGrade.forClipboard()
    }

    fun pasteGrade(mode: GradePasteMode): Boolean {
        if (!canChangeGrade) return false
        val incoming = copiedGrade ?: return false
        val target = baseGrade.pasting(incoming, mode, video = state.timeline != null) ?: return false
        val id = state.selectedClip
        if (id == null) {
            commitGrade()
            editGrade { target }
            commitGrade()
        } else editKeyframes(id) { clip ->
            clip.withRelight(target.relight).copy(grade = target)
        }
        return true
    }

    fun applyMatch(origin: GradeSettings, target: GradeSettings, saved: SavedMatch? = null) {
        if (!canEditSelectedVisual()) return
        commitGrade()
        adjustProperties(Adjustment.entries.filter { origin[it] != target[it] }.map { it to target[it] })
        val property = CurveProperty(CurveChannel.Master)
        val curve = property.read(target)
        if (curve != property.read(origin)) adjustCurve(property.channel, curve)
        state.selectedClip?.let { id -> updateAnimatedClip(id) { it.copy(savedMatch = saved) } }
        commitGrade()
    }

    fun replaceGlobalGrade(input: GradeSettings) {
        val grade = input.copy(adjustmentLayers = input.adjustmentLayers.map { if (it.linked) it.detached() else it })
        val clipId = state.selectedClip
        if (clipId == null) {
            commitGrade()
            editGrade { grade.copy(localMask = it.localMask, masks = it.masks, cutout = it.cutout, relight = if (grade.relight.analysis == null) it.relight else grade.relight) }
            commitGrade()
        } else editKeyframes(clipId) { clip ->
            clip.applyingPreset(grade)
        }
    }

    var measuringNoise by mutableStateOf(false)
        private set
    var measuredNoise by mutableStateOf<NoiseMeasurement?>(null)
        private set
    private var noiseJob: Job? = null

    fun clearNoiseMeasurement() {
        noiseJob?.cancel()
        noiseJob = null
        measuringNoise = false
        measuredNoise = null
    }

    fun measureSelectedNoise() {
        if (noiseJob?.isActive == true || !state.ready || state.export != null || !canEditSelectedVisual()) return
        val projectId = activeProject?.id ?: return
        val clipId = state.selectedClip
        val clip = clipId?.let { state.timeline?.findClip(it)?.item?.clip }
        val asset = clip?.let { state.assets[it.assetId] }
        val photo = photoPreview
        pause()
        measuringNoise = true
        measuredNoise = null
        noiseJob = viewModelScope.launch {
            val operation = kotlin.coroutines.coroutineContext[Job]
            try {
                val estimate = withContext(Dispatchers.IO) {
                    fun sample(bitmap: Bitmap): NoiseMeasurement? {
                        val w = minOf(288, bitmap.width)
                        val h = minOf(288, bitmap.height)
                        val pixels = IntArray(w * h)
                        bitmap.getPixels(pixels, 0, w, (bitmap.width - w) / 2, (bitmap.height - h) / 2, w, h)
                        return measureNoise(pixels, w, h)
                    }
                    val measures = when {
                        photo != null -> listOfNotNull(sample(photo))
                        asset?.type == TimelineMedia.Image -> {
                            val image = readPhotoPreview(EditorSource(store.videoUri(asset), asset.name, MediaKind.Photo), 1280).bitmap
                            try { listOfNotNull(sample(image)) } finally { image.recycle() }
                        }
                        asset != null -> MediaMetadataRetriever().use { reader ->
                            reader.setDataSource(context, store.videoUri(asset))
                            val selected = requireNotNull(clip)
                            val start = selected.startMs
                            val length = selected.sourceDurationMs
                            val parms = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                            listOf(1L, 2L, 3L).mapNotNull { part ->
                                ensureActive()
                                reader.getScaledFrameAtTime((start + length * part / 4) * 1000L,
                                    MediaMetadataRetriever.OPTION_CLOSEST, 1280, 1280, parms)?.let { frame ->
                                    try { sample(frame) } finally { frame.recycle() }
                                }
                            }
                        }
                        else -> emptyList()
                    }
                    if (measures.isEmpty()) null else NoiseMeasurement(
                        measures.map { it.luma }.sorted()[measures.size / 2],
                        measures.map { it.chroma }.sorted()[measures.size / 2])
                }
                if (projectId != activeProject?.id || clipId != state.selectedClip || state.export != null) return@launch
                if (estimate == null) state = state.copy(message = R.string.noise_measure_failed)
                else {
                    measuredNoise = estimate
                    if (estimate.luma > .6f || estimate.chroma > .8f) {
                        commitGrade()
                        adjustProperties(estimate.suggestion())
                        commitGrade()
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Noise analysis failed", error)
                if (noiseJob === operation) state = state.copy(message = R.string.noise_measure_failed)
            } finally {
                if (noiseJob === operation) {
                    noiseJob = null
                    measuringNoise = false
                }
            }
        }
    }

    fun applyNoisePreset(preset: DenoisePreset) {
        commitGrade()
        val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
        val kind = clip?.let { state.assets[it.assetId]?.type }
        adjustProperties(preset.adjustments(forVideo = kind == TimelineMedia.Footage || kind == TimelineMedia.Overlay))
        commitGrade()
    }

    fun setNoiseQuality(quality: NoiseQuality) {
        if (quality == state.grade.noiseQuality) return
        commitGrade()
        editGrade { it.copy(noiseQuality = quality) }
        commitGrade()
    }

    fun resetGradeTool(tool: GradeTool, maskId: String? = null) {
        if (!canChangeGrade) return
        setGradeSampleTarget(null)
        if (tool == GradeTool.Noise) clearNoiseMeasurement()
        val id = state.selectedClip
        if (id == null) {
            commitGrade()
            editGrade { it.resetTool(tool, maskId) }
            commitGrade()
        } else editKeyframes(id) { it.resetGradeTool(tool, maskId) }
    }

    fun updateWarps(change: (List<WarpPoint>) -> List<WarpPoint>) =
        editGrade { grade -> grade.copy(warps = change(grade.warps).map(WarpPoint::normalized)) }

    fun setWarpPreservesLuma(preserve: Boolean) {
        commitGrade()
        editGrade { it.copy(warpPreservesLuma = preserve) }
        commitGrade()
    }

    fun adjustCurve(channel: CurveChannel, value: ToneCurve, maskId: String? = null) {
        if (!canEditSelectedVisual()) return
        if (state.playing) pause()
        val property = CurveProperty(channel, maskId)
        val position = state.timeline?.editingPosition(state.playheadMs, state.selectedClip)
        if (position != null && position.clip.animation.frames(property).isNotEmpty()) {
            val frame = state.assets[position.clip.assetId]?.frameMs ?: return
            val sourceMs = position.clip.sourceFrameAt(position.localMs, frame)
            updateAnimatedClip(position.clip.id) { it.copy(animation = it.animation.put(property, sourceMs, value)) }
        } else editGrade { property.write(it, value) }
    }

    fun adjustWheel(range: WheelRange, value: WheelGrade) {
        val proposed = state.grade.copy(advanced = state.grade.advanced.withWheel(range, value))
        adjustProperties(WheelAxis.entries.map { WheelProperty(range, it) }.mapNotNull {
            val target = it.value(proposed)
            if (target == it.value(state.grade)) null else it to target
        })
    }

    fun adjustHsl(band: HueBand, value: HslGrade) {
        val proposed = state.grade.copy(advanced = state.grade.advanced.withHsl(band, value))
        adjustProperties(HslAxis.entries.map { HslProperty(band, it) }.mapNotNull {
            val target = it.value(proposed)
            if (target == it.value(state.grade)) null else it to target
        })
    }

    fun canEditSelectedVisual(): Boolean {
        val timeline = state.timeline ?: return true
        val id = state.selectedClip ?: return false
        val selection = timeline.findClip(id) ?: return false
        return !selection.track.settings.hidden && selection.track.kind.isPicture && timeline.canEditClip(id)
    }

    private fun editGrade(change: (GradeSettings) -> GradeSettings) {
        if (!canEditSelectedVisual()) return
        if (state.playing) pause()
        val edit = history.current
        val timeline = edit.timeline
        val id = state.selectedClip
        val updated = if (timeline != null && id != null) {
            edit.copy(timeline = timeline.mapClip(id) { it.copy(grade = change(it.grade)) })
        } else {
            edit.copy(photoGrade = change(edit.photoGrade))
        }
        if (updated == edit) return
        history.adjust(updated)
        applyGrade()
    }

    fun selectStackMask(id: String?) {
        if (stackMaskId == id) return
        setGradeSampleTarget(null)
        stackMaskId = id
        showMaskOverlay = true
        resetMaskDrawing()
        if (state.maskMatte) {
            state = state.copy(maskMatte = false)
            applyGrade()
        }
    }

    fun addStackMask(duplicate: MaskedGrade? = null, shape: MaskShape = MaskShape.Ellipse) {
        if (state.grade.masks.size >= MaxGradeMasks || !canEditSelectedVisual()) return
        val id = UUID.randomUUID().toString()
        commitGrade()
        editGrade { it.copy(masks = it.masks + (duplicate?.copy(id = id) ?: MaskedGrade(id, LocalMask(shape = shape)))) }
        commitGrade()
        selectStackMask(id)
        if (duplicate == null && shape == MaskShape.Freehand) changeMaskDrawing(true)
    }

    fun removeStackMask(id: String) {
        fun GradeSettings.withoutMask() = copy(
            masks = masks.filterNot { it.id == id },
            relight = relight.copy(lights = relight.lights.map { if (it.maskId == id) it.copy(maskId = null) else it }),
        )
        commitGrade()
        val clipId = state.selectedClip
        if (clipId == null) editGrade { it.withoutMask() }
        else if (canEditSelectedVisual()) updateAnimatedClip(clipId) { clip ->
            clip.copy(grade = clip.grade.withoutMask(),
                animation = clip.animation.copy(tracks = clip.animation.tracks.filterKeys { it.maskLayerId != id }))
        }
        commitGrade()
        if (id == stackMaskId) selectStackMask(state.grade.masks.firstOrNull()?.id)
    }

    fun moveStackMask(id: String, direction: Int) {
        commitGrade()
        editGrade { grade ->
            val index = grade.masks.indexOfFirst { it.id == id }
            val target = index + direction
            if (index < 0 || target !in grade.masks.indices) grade
            else grade.copy(masks = grade.masks.toMutableList().apply { add(target, removeAt(index)) })
        }
        commitGrade()
    }

    fun editStackMask(id: String, change: (MaskedGrade) -> MaskedGrade) = editGrade { grade ->
        grade.copy(masks = grade.masks.map { if (it.id == id) change(it) else it })
    }

    fun resetStackMaskGrade(id: String) {
        if (!canEditSelectedVisual()) return
        commitGrade()
        fun reset(layer: MaskedGrade) = layer.copy(mask = layer.mask.copy(adjustments = emptyMap()), advanced = AdvancedGrade())
        val clipId = state.selectedClip
        if (clipId == null) editStackMask(id, ::reset)
        else updateAnimatedClip(clipId) { clip ->
            clip.copy(
                grade = clip.grade.copy(masks = clip.grade.masks.map { if (it.id == id) reset(it) else it }),
                animation = clip.animation.copy(tracks = clip.animation.tracks.filterKeys {
                    (it !is MaskLayerControl && it !is CurveProperty) || it.maskLayerId != id
                }),
            )
        }
        commitGrade()
    }

    fun setGradeSampleTarget(target: GradeSampleTarget?) {
        sampleJob?.cancel()
        sampleTarget = target?.takeIf { state.ready && state.frameVisible && canEditSelectedVisual() }
        if (sampleTarget != null) pause()
    }

    fun sampleGradeColor(point: MaskUv) {
        val target = sampleTarget ?: return
        val projectId = activeProject?.id ?: return
        val clipId = state.selectedClip
        val source = state.source ?: return
        val position = state.timeline?.editingPosition(state.playheadMs, clipId)
        val asset = position?.clip?.let { state.assets[it.assetId] }
        val photo = photoPreview
        sampleTarget = null
        sampleJob?.cancel()
        sampleJob = viewModelScope.launch {
            val color = try {
                withContext(lookPreviewDispatcher) {
                    val bitmap = when {
                        photo != null -> photo
                        asset?.type == TimelineMedia.Image ->
                            readPhotoPreview(EditorSource(store.videoUri(asset), asset.name, MediaKind.Photo), MatteEdge).bitmap
                        asset != null && asset.type != TimelineMedia.Audio -> MediaMetadataRetriever().use { retriever ->
                            retriever.setDataSource(context, store.videoUri(asset))
                            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
                            retriever.getScaledFrameAtTime(position.sourceMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST,
                                640, 640, params)
                        }
                        else -> null
                    }
                    bitmap?.let { image ->
                        try {
                            var r = 0f
                            var g = 0f
                            var b = 0f
                            val x = (point.x * (image.width - 1)).roundToInt()
                            val y = (point.y * (image.height - 1)).roundToInt()
                            for (dy in -1..1) for (dx in -1..1) {
                                val pixel = image[(x + dx).coerceIn(0, image.width - 1),
                                    (y + dy).coerceIn(0, image.height - 1)]
                                r += (pixel shr 16 and 255)
                                g += (pixel shr 8 and 255)
                                b += (pixel and 255)
                            }
                            GradeColorSample.fromColor(r / 2295f, g / 2295f, b / 2295f)
                        } finally {
                            if (image !== photo) image.recycle()
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Couldn’t sample the source frame", error)
                null
            }
            if (activeProject?.id != projectId || state.source != source || state.selectedClip != clipId ||
                state.export != null || !canEditSelectedVisual()) return@launch
            if (color == null) {
                state = state.copy(message = R.string.grade_sample_failed)
                return@launch
            }
            commitGrade()
            when (target) {
                GradeSampleTarget.Cutout -> chooseKeyColor(color.hue, color.rgb)
                is GradeSampleTarget.Curve -> {
                    val property = CurveProperty(target.channel, target.maskId)
                    adjustCurve(target.channel, property.read(state.grade).anchorHue(color.hue), target.maskId)
                }
                is GradeSampleTarget.Qualifier -> editStackMask(target.maskId) { layer ->
                    layer.copy(qualifier = MaskQualifier(hue = color.hue, luma = color.luma, inverted = layer.qualifier?.inverted == true,
                        saturation = (color.saturation * .33f).coerceAtMost(.30f)))
                }
                is GradeSampleTarget.Warp -> {
                    val point = WarpPoint(target.plane, color.inPlane(target.plane))
                    updateWarps { if (it.size < MaxWarpPoints) it + point else it }
                    if (state.grade.warps.any { it.id == point.id }) pickedWarpId = point.id
                }
            }
            commitGrade()
        }
    }

    fun changeMaskDrawing(enabled: Boolean) {
        if (!enabled) abortMaskOutline()
        else if (canEditSelectedVisual() && state.grade.maskAt(stackMaskId) != null) {
            pause()
            showMaskOverlay = true
            maskOutlineDraft = MaskOutlineDraft(state.selectedClip, stackMaskId, layer = false)
            selectMaskAnchor(null)
        }
    }

    fun drawLayerMask(id: String) {
        if (state.selectedClip != id || !canEditCompositing(id)) return
        pause()
        maskOutlineDraft = MaskOutlineDraft(id, null, layer = true)
        selectMaskAnchor(null)
    }

    fun abortMaskOutline() {
        maskOutlineDraft = null
    }

    fun selectMaskAnchor(index: Int?) {
        selectedMaskAnchor = index
    }

    fun resetMaskDrawing() {
        abortMaskOutline()
        selectMaskAnchor(null)
    }

    fun appendMaskOutline(points: List<MaskUv>) {
        val draft = maskOutlineDraft ?: return
        maskOutlineDraft = draft.copy(points = cleanMaskOutline(draft.points + points))
    }

    fun finishMaskOutline(points: List<MaskUv> = maskOutlineDraft?.points.orEmpty()) {
        val draft = maskOutlineDraft ?: return
        if (draft.clipId != state.selectedClip || draft.stackId != stackMaskId && !draft.layer) return
        if (draft.layer) {
            val id = draft.clipId ?: return
            val clip = history.current.timeline?.findClip(id)?.item?.clip ?: return
            val base = clip.layerMask ?: LayerMask()
            val geometry = base.geometry()
            val next = geometry.freehand(points)
            if (next != geometry) {
                setLayerMask(id, base.withGeometry(next).copy(kind = LayerMaskKind.Freehand, enabled = true), resetGeometry = true)
                resetMaskDrawing()
            }
            return
        }
        val base = state.grade.maskAt(draft.stackId) ?: return
        val mask = base.freehand(points)
        if (mask == base) return
        commitGrade()
        val clipId = draft.clipId
        if (clipId != null && draft.stackId != null && canEditSelectedVisual()) updateAnimatedClip(clipId) { clip ->
            clip.copy(grade = clip.grade.withMask(draft.stackId) { mask }, animation = clip.animation.copy(
                tracks = clip.animation.tracks.filterKeys { it !is MaskGeometryControl || it.id != draft.stackId ||
                    it.field == MaskField.Feather || it.field == MaskField.Opacity },
            ))
        } else editGrade { it.withMask(draft.stackId) { mask } }
        commitGrade()
        resetMaskDrawing()
    }

    fun editMaskPath(layerId: String?, change: (FreehandPath) -> FreehandPath) {
        commitGrade()
        if (layerId == null) adjustMask { it.withPath(change(it.path)) }
        else updateLayerMaskOutline(layerId) { it.withPath(change(it.path)) }
        commitGrade()
    }

    fun addMask() {
        commitGrade()
        editGrade { if (it.localMask == null) it.copy(localMask = LocalMask()) else it }
        commitGrade()
    }

    fun removeMask() {
        commitGrade()
        setMaskMatte(false)
        val id = state.selectedClip
        if (id == null) editGrade { it.copy(localMask = null) }
        else if (canEditSelectedVisual()) updateAnimatedClip(id) { clip ->
            clip.copy(grade = clip.grade.copy(localMask = null), animation = clip.animation.copy(
                tracks = clip.animation.tracks.filterKeys { it !is MaskProperty },
            ))
        }
        commitGrade()
    }

    fun adjustMask(change: (LocalMask) -> LocalMask) {
        if (state.playing) pause()
        val sourceMs = history.current.timeline?.editingPosition(state.playheadMs, state.selectedClip)?.sourceMs ?: 0
        editGrade { grade -> grade.withMask(stackMaskId) { it.editingAt(sourceMs, change) } }
    }

    var trackingContinuation by mutableStateOf<TrackingContinuation?>(null)
        private set
    @Volatile private var stopTracking = false

    fun clearMaskMotion(layerId: String? = null) {
        val position = state.timeline?.editingPosition(state.playheadMs, state.selectedClip) ?: return
        if (layerId != null && (position.clip.id != layerId || !canEditCompositing(layerId))) return
        if (layerId == null && !canEditSelectedVisual()) return
        editKeyframes(position.clip.id) { it.clearMaskGeometry(position.localMs, stackMaskId, layerId != null) }
        trackingContinuation = null
    }

    fun startMaskTracking(direction: TrackDirection?, layerId: String? = null) {
        if (layerId == null && !canEditSelectedVisual() || layerId != null && !canEditCompositing(layerId)) return
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null) return
        pause()
        commitGrade()
        val project = activeProject ?: return
        val position = history.current.timeline?.editingPosition(state.playheadMs, state.selectedClip) ?: return
        val clip = position.clip
        if (layerId != null && layerId != clip.id) return
        val maskId = stackMaskId
        val baseLayer = clip.layerMask.takeIf { layerId != null }
        val originalMask = clip.grade.maskAt(maskId)
        val mask = if (layerId == null) clip.gradeAt(position.localMs).maskAt(maskId) else
            clip.layerMaskAt(position.localMs, resolveMotion = false)?.geometry()
        if (mask == null) return
        if (mask.shape == MaskShape.Gradient) return
        if (mask.shape == MaskShape.Freehand && mask.vertices.size < 3) return
        val asset = project.assets[clip.assetId] ?: return
        val directions = direction?.let(::listOf) ?: TrackDirection.entries
        val windows = directions.mapNotNull { trackWindow(clip, position.sourceMs, asset.frameMs, it) }
        if (windows.isEmpty()) return

        val run = ++trackingRun
        trackingContinuation = null
        stopTracking = false
        state = state.copy(maskTracking = MaskTrackingProgress(direction ?: TrackDirection.Forward, both = direction == null), message = null)
        trackingJob = viewModelScope.launch {
            try {
                val results = withContext(Dispatchers.IO) {
                    var tracked = 0
                    windows.mapIndexed { index, window ->
                        val prior = tracked
                        val result = analyzeMaskMotion(context, store.videoUri(asset), mask, window, followSize = true, stop = { stopTracking }) { fraction, samples ->
                            main.post {
                                val tracking = state.maskTracking
                                if (trackingRun == run && tracking != null && !tracking.cancelling) {
                                    state = state.copy(maskTracking = tracking.copy(
                                        fraction = (index + fraction) / windows.size, samples = prior + samples,
                                    ))
                                }
                            }
                        }
                        tracked += (result.samples.size - 1).coerceAtLeast(0)
                        window to result
                    }
                }
                val edit = history.current
                val timeline = edit.timeline
                val current = timeline?.findClip(clip.id)?.item?.clip
                if (activeProject?.id != project.id || timeline == null || current == null ||
                    (if (layerId == null) current.grade.maskAt(maskId) != originalMask else current.layerMask != baseLayer)) return@launch
                val failed = results.firstOrNull { (_, result) -> result.end != TrackingEnd.Complete }?.second
                val accepted = results.any { (_, result) -> result.samples.size > 1 }

                if (accepted) {
                    val motion = results.fold(mask.motion) { before, (window, result) -> before.replacing(window, result.samples) }
                    val updated = timeline.mapClip(clip.id) {
                        if (layerId == null) it.copy(grade = it.grade.withMask(maskId) { base -> base.copy(motion = motion) })
                        else it.copy(layerMask = baseLayer?.copy(motion = motion))
                    }
                    history.adjust(edit.copy(timeline = updated))
                    applyGrade()
                    commitGrade()
                }
                if (failed != null) {
                    val window = results.first { it.second === failed }.first
                    val forward = (window.targetMs > window.anchorMs) != clip.reversed
                    trackingContinuation = TrackingContinuation(clip.id, maskId, layerId,
                        if (forward) TrackDirection.Forward else TrackDirection.Backward)
                    failed.samples.lastOrNull()?.let { seekClipSource(clip.id, it.sourceMs) }
                }

                val message = when (failed?.end ?: TrackingEnd.Complete) {
                    TrackingEnd.Stopped -> if (accepted) R.string.mask_tracking_stopped else R.string.mask_no_motion
                    TrackingEnd.Complete -> R.string.mask_tracking_done
                    TrackingEnd.DecodeFailed -> if (accepted) R.string.mask_tracking_partial else R.string.mask_tracking_decode
                    TrackingEnd.Unreliable -> if (accepted) R.string.mask_tracking_partial else R.string.mask_tracking_uncertain
                    TrackingEnd.WeakAnchor -> if (accepted) R.string.mask_tracking_partial else R.string.mask_tracking_detail_needed
                }
                state = state.copy(message = message)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Mask tracking failed", error)
                state = state.copy(message = R.string.mask_tracking_decode)
            } finally {
                if (trackingRun == run) {
                    trackingJob = null
                    state = state.copy(maskTracking = null)
                }
            }
        }
    }

    fun cancelMaskTracking() {
        val progress = state.maskTracking ?: return
        if (progress.cancelling) return
        state = state.copy(maskTracking = progress.copy(cancelling = true))
        if (progress.graphic) trackingJob?.cancel() else stopTracking = true
    }

    fun setMaskMatte(visible: Boolean) {
        if (visible == state.maskMatte || (visible && state.grade.maskAt(stackMaskId) == null)) return
        state = state.copy(maskMatte = visible)
        applyGrade()
    }

    fun toggleMaskOverlay() {
        showMaskOverlay = !showMaskOverlay
        if (!showMaskOverlay) resetMaskDrawing()
    }

    fun beginMaskDrag(clipId: String?, layerId: String? = null): Long? {
        if (layerId == null && !canEditSelectedVisual() || layerId != null && !canEditCompositing(layerId)) return null
        if (!state.ready || state.importing || state.comparing || state.export != null || state.maskTracking != null) return null
        pause()
        if (state.selectedClip != clipId || layerId == null && state.grade.maskAt(stackMaskId) == null) return null
        commitGrade()
        layerMaskDragId = layerId
        return (++nextMaskDrag).also { maskDrag = it }
    }

    fun dragMask(token: Long, mask: LocalMask) {
        if (maskDrag != token) return
        val id = layerMaskDragId
        if (id == null) adjustMask { mask } else updateLayerMaskOutline(id) { mask }
    }

    fun endMaskDrag(token: Long, complete: Boolean) {
        if (maskDrag != token) return
        maskDrag = null
        val wasLayer = layerMaskDragId != null
        layerMaskDragId = null
        if (complete) {
            commitGrade()
        } else {
            history.discardDraft()
            applyGrade()
            if (wasLayer) scheduleCompositingPreviewRestart()
        }
    }

    fun commitGrade() {
        keyframeDrag?.let { endKeyframeDrag(it.token, complete = false) }
        textDrag?.let { endTextDrag(it, complete = false) }
        maskDrag?.let { endMaskDrag(it, complete = false) }
        relightDrag?.let { endRelightDrag(it, complete = false) }
        framingDrag?.let { endFramingDrag(it.token, complete = false) }
        if (history.commit()) autosave()
        syncHistory()
        scheduleCompositingPreviewRestart()
    }

    fun undoGrade() = stepHistory(undo = true)

    fun redoGrade() = stepHistory(undo = false)

    private fun stepHistory(undo: Boolean) {
        pause()
        commitGrade()
        val beforeEdit = history.current
        val before = beforeEdit.timeline
        val changed = if (undo) history.undo() else history.redo()
        if (!changed) return
        val afterEdit = history.current
        val after = afterEdit.timeline
        if (before != null && after != null) {
            val position = after.positionAfterEdit(before, state.playheadMs, state.selectedClip)
            if (!before.matchesPlayback(after) || !beforeEdit.canvas.matchesPreview(afterEdit.canvas)) {
                try {
                    rebuildPlayback(after, position, requireNotNull(activeProject).copy(canvas = afterEdit.canvas))
                } catch (error: Exception) {
                    if (undo) history.redo() else history.undo()
                    syncHistory()
                    Log.w(TAG, "Timeline history replay failed", error)
                    state = state.copy(message = R.string.timeline_edit_failed)
                    return
                }
            } else {
                state = state.copy(timeline = after)
                seekAfterTimelineEdit(position)
            }
        }
        autosave()
        applyGrade()
        scheduleCompositingPreviewRestart()
    }

    fun toggleCompare() {
        comparePinned = !comparePinned
        updateComparison()
    }

    fun setCompareHeld(held: Boolean) {
        if (compareHeld == held) return
        compareHeld = held
        updateComparison()
    }

    private fun updateComparison() {
        val original = comparePinned || compareHeld
        if (state.comparing == original) return
        state = state.copy(comparing = original)
        applyGrade()
    }

    fun resetColorGrade() {
        if (!canResetGrade) return
        setGradeSampleTarget(null)
        val id = state.selectedClip
        if (id == null) {
            commitGrade()
            editGrade { it.resetGlobalGrade() }
            commitGrade()
        } else editKeyframes(id) { clip ->
            clip.copy(grade = clip.grade.resetGlobalGrade(), savedMatch = null, animation = clip.animation.copy(
                tracks = clip.animation.tracks.filterKeys { !it.globalGradeTrack },
            ))
        }
    }

    private fun autosave() {
        val project = activeProject ?: return
        val edit = history.current
        val updated = project.copy(
            grade = edit.timeline?.clips?.firstOrNull()?.grade ?: edit.photoGrade,
            timeline = edit.timeline,
            canvas = edit.canvas,
            updatedAt = System.currentTimeMillis(),
        )
        store.save(updated)
        activeProject = updated
        updateLibrary(updated)
    }

    private fun syncHistory() {
        val edit = history.current
        previewTextLayers = if (state.maskMatte) emptyList() else edit.timeline?.visibleText().orEmpty()
        val nextCamera = edit.timeline?.takeIf { it.cameraRows.isNotEmpty() }
        if (!playerUsesReplayableCache && previewCameraTimeline?.sceneCameraState() != nextCamera?.sceneCameraState()) {
            compositingPreviewDirty = true
        }
        previewCameraTimeline = nextCamera
        val graphics = edit.timeline?.graphicLayers().orEmpty()
        if (!playerUsesReplayableCache && graphics != previewGraphics) {
            fun redrawLayers(layers: Map<String, List<PlacedClip>>) =
                layers.values.flatten().filter { it.clip.shapeLayer != null || it.clip.graphicTrackingSourceId != null }
            if (redrawLayers(graphics) != redrawLayers(previewGraphics)) compositingPreviewDirty = true
        }
        previewGraphics = graphics
        previewMattes = edit.timeline?.trackMattes() ?: TimelineMattes()
        if (inspectedMatteId?.let { it !in previewMattes.configurations } == true) inspectTrackMatte(null)
        val position = edit.timeline?.editingPosition(state.playheadMs, state.selectedClip)
        val grade = position?.let { it.clip.gradeAt(it.localMs) } ?: edit.photoGrade
        state = state.copy(grade = grade, timeline = edit.timeline, canvas = edit.canvas,
            canUndo = history.canUndo, canRedo = history.canRedo)
    }

    private fun applyGrade() {
        syncHistory()
        val timeUs = state.playheadMs * 1_000L
        history.current.timeline?.trackRows()?.flatMap { it.items }?.forEach { (clip) ->
            val effect = clipEffects[clip.id] ?: return@forEach
            val watchMask = !playerUsesReplayableCache && clip.layerMask != null
            val watchReframe = !playerUsesReplayableCache && clip.reframe != null
            val previousMask = if (watchMask) effect.layerMask(timeUs) else null
            val previousReframe = if (watchReframe) effect.reframe(timeUs) else null
            val watchGraphic = !playerUsesReplayableCache && clip.graphicTrackingSourceId != null
            val previousFraming = if (watchGraphic) effect.framing(timeUs) else null
            effect.showCutoutMatte = showCutoutMatte && clip.id == state.selectedClip
            effect.update(clip, state.comparing, state.maskMatte && clip.id == state.selectedClip, stackMaskId)
            if ((watchMask && previousMask != effect.layerMask(timeUs)) ||
                (watchReframe && previousReframe != effect.reframe(timeUs)) ||
                (watchGraphic && previousFraming != effect.framing(timeUs))) compositingPreviewDirty = true
        }
        refreshVideoFrame()
    }

    fun reattachVideoPreview(surfacePlayer: Player) {
        if (surfacePlayer !== player || !state.frameVisible ||
            state.importing || state.export != null || state.playbackFailed || scrubPosition != null) return
        recoverVideoPreview(state.playheadMs, resume = state.playing)
    }

    fun redrawResizedPreview(surfacePlayer: Player) {
        if (surfacePlayer !== player || !state.frameVisible || !state.ready || state.playing ||
            state.importing || state.export != null || scrubPosition != null) return
        refreshVideoFrame()
    }

    private fun refreshVideoFrame() {
        if (!state.playing) {
            scopeFeed?.refresh = true
            redrawPending = true
            scheduleVideoRedraw()
        }
    }

    private fun scheduleVideoRedraw() {
        if (!main.hasCallbacks(previewRedraw)) main.postDelayed(previewRedraw, if (playerUsesReplayableCache) 16L else 40L)
    }

    private fun scheduleCompositingPreviewRestart() {
        if (compositingPreviewDirty && !main.hasCallbacks(restartPausedCompositingPreview)) {
            main.postDelayed(restartPausedCompositingPreview, 120L)
        }
    }

    private fun redrawCompositeFrame(player: CompositionPlayer) {
        val lastFrameMs = (state.durationMs - 1).coerceAtLeast(0)
        val target = state.playheadMs.coerceIn(0, lastFrameMs)
        if (lastFrameMs == 0L) {
            // A one-millisecond composition has nowhere else to seek.
            val timeline = history.current.timeline ?: return
            try {
                rebuildPlayback(timeline, target, preserveFrame = true)
            } catch (error: Exception) {
                Log.w(TAG, "Could not refresh the paused preview", error)
            }
            return
        }
        // Media3 skips a same-position seek, and the multi-input graph cannot replay a frame.
        // Reset the renderers with a neighboring seek, then request the exact frame.
        val neighbor = if (target > 0) target - 1 else 1
        refreshingPausedFrame = true
        try {
            player.seekTo(neighbor)
            player.seekTo(target)
        } finally {
            refreshingPausedFrame = false
        }
    }

    fun exportTimelineClip(id: String) {
        if (!state.ready || state.importing || state.export != null || state.maskTracking != null) return
        val timeline = history.current.timeline ?: return
        val selection = timeline.findClip(id) ?: return
        val clip = selection.item.clip
        val asset = state.assets[clip.assetId] ?: return
        if (asset.type == TimelineMedia.Camera) return
        pause()
        commitGrade()
        if (asset.type != TimelineMedia.Audio && !clip.audioOnly) {
            val canvas = state.videoCanvas ?: return
            exportClipId = id
            val isolated = timeline.isolateVisualClip(selection)
            val color = isolated.videoColor(state.assets, canvasClock = state.canvas.needsBackgroundClock(isolated))
            state = state.copy(export = exportConfiguration(MediaKind.Video, ExportDimensions(canvas.width, canvas.height),
                color, canvas, clip.durationMs, clip.hasSourceAudio(asset), asset, edit = EditorEdit(timeline = isolated)))
            return
        }
        val project = activeProject ?: return
        val output = exportFile(ExportFileType.M4a) ?: return
        state = state.copy(export = ExportState.Rendering())
        exportJob = viewModelScope.launch {
            var completed = false
            try {
                val voice = timeline.voiceFor(id, clip.audio.effects.ducking)
                val peaks = prepareVoicePeaks(voiceKeys(timeline), project)
                val ducking = voice?.let { ClipDucking(it, clip.audio.effects.ducking, peaks::get) }
                val start = timeline.findClip(id)?.item?.timeMs ?: 0
                runTransformer(clipAudioComposition(clip, asset, store.videoUri(asset), start, ducking), output)
                val name = exportName(asset.name, ExportFileType.M4a)
                state = state.copy(export = finishedExport(output, name, MediaKind.Audio, ExportFileType.M4a, null))
                completed = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Audio export failed", error)
                state = state.copy(export = ExportState.Problem(null, R.string.export_failed))
            } finally {
                if (!completed) withContext(NonCancellable + Dispatchers.IO) { output.delete() }
            }
        }
    }

    private fun exportFile(type: ExportFileType): File? {
        if (!exportDirectory.isDirectory && !exportDirectory.mkdirs()) {
            state = state.copy(message = R.string.export_storage_low)
            return null
        }
        return File(exportDirectory, "${UUID.randomUUID()}.${type.extension}")
    }

    private fun exportName(name: String, type: ExportFileType): String {
        val extension = name.substringAfterLast('.', "").lowercase()
        val mediaExtensions = setOf("mp4", "mov", "m4v", "mkv", "webm", "jpeg", "jpg", "heic", "heif", "png", "webp", "wav", "mp3", "m4a")
        val stem = if (extension in mediaExtensions) name.substringBeforeLast('.') else name
        val reserved = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
        val safe = stem.map { if (it.isISOControl() || it in reserved) '_' else it }.joinToString("")
            .trim().take(90).ifBlank { context.getString(R.string.untitled_clip) }
        return "$safe - GradeLab.${type.extension}"
    }

    private fun supportsHdrEncoding(color: VideoColor): Boolean =
        hdrEncoderSupport.getOrPut(color) { deviceCanEncodeHdr(color) }

    private fun exportConfiguration(
        kind: MediaKind, size: ExportDimensions, color: TimelineVideoColor?, canvas: VideoAsset? = null,
        duration: Long = 0L, audio: Boolean = false, source: VideoAsset? = canvas,
        edit: EditorEdit = history.current,
    ): ExportState.Configuring {
        val transfer = color?.native ?: VideoColor.Sdr
        val nativeAvailable = transfer.isHdr && supportsHdrEncoding(transfer)
        return ExportState.Configuring(
            kind = kind, original = size, containsHdr = color?.containsHdr == true, nativeColor = transfer,
            canKeepHdr = nativeAvailable, canWriteProRes = kind == MediaKind.Video && ProResEncoder.isAvailable,
            durationMs = duration, hasAudio = audio, canvasFps = canvas?.exportFps ?: 30.0,
            exportFollowsCanvas = state.canvas.exportFollowsCanvas,
            sourceCodec = exportCodecLabel(source?.videoMime), sourceBitrate = source?.sourceBitrate,
            sourceLog = source?.appleLog,
            sourceSize = source?.let { it.originalLogSize ?: ExportDimensions(it.width, it.height) },
            editingCopySize = source?.takeIf { it.originalLogSize != null }?.let { ExportDimensions(it.width, it.height) },
            sourceFps = source?.exportFps,
            photoMime = state.photoMime, hasAlpha = photoPreview?.hasAlpha() == true || state.grade.cutout != null,
            photoSizes = if (kind == MediaKind.Photo) {
                val sizes = photoExportSizes(size, photoExportPixelBudget(context))
                (sizes + size.limitedTo(minOf(1920, sizes.first().longEdge))).distinct()
            } else listOf(size),
            canWriteHeic = kind == MediaKind.Photo && heicAvailable,
            usage = edit.proUsage(),
        )
    }

    fun showExportOptions() {
        val source = state.source ?: return
        if (!state.canExportProject) return
        exportClipId = null
        val original = state.photoSize ?: state.videoCanvas?.let { ExportDimensions(it.width, it.height) } ?: return
        pause()
        commitGrade()
        val audio = state.timeline?.trackRows()?.any { row ->
            row.settings.audioEnabled &&
                row.items.any { state.assets[it.clip.assetId]?.let(it.clip::hasSourceAudio) == true }
        } ?: false
        val metadata = state.timeline?.let { activeProject?.sourceCanvas(it) }
        state = state.copy(export = exportConfiguration(source.kind, original, state.timelineVideoColor,
            state.videoCanvas, state.durationMs, audio, metadata), message = null)
    }

    fun startExport(settings: ExportSettings) {
        val configuration = state.export as? ExportState.Configuring ?: return
        val source = state.source ?: return
        val photo = source.kind == MediaKind.Photo
        if (source.kind != configuration.kind || photo != (settings is ExportSettings.Photo)) return
        val valid = when (settings) {
            is ExportSettings.Photo -> settings.size in configuration.photoSizes &&
                (settings.type == ExportFileType.Jpeg || settings.type == ExportFileType.Png ||
                    (settings.type == ExportFileType.Heic && configuration.canWriteHeic)) &&
                settings.quality in ExportSettings.Photo.QualityRange
            is ExportSettings.Video -> (settings.type == ExportFileType.Mp4 || settings.type == ExportFileType.Mov) &&
                settings.size.width in 2..7680 && settings.size.height in 2..7680 &&
                settings.size.width % 2 == 0 && settings.size.height % 2 == 0 &&
                settings.fps in 1.0..240.0 &&
                (if (settings.codec.isProRes) configuration.canWriteProRes && settings.type == ExportFileType.Mov &&
                    settings.manualBitrate == null else settings.bitrate in 2_000_000..240_000_000) &&
                (!settings.color.isHdr || (settings.codec.supportsHdr &&
                    (configuration.canKeepHdr || settings.codec.isProRes && configuration.canWriteProRes) &&
                    settings.color == configuration.nativeColor))
        }
        if (!valid) {
            state = state.copy(export = ExportState.Problem(configuration, R.string.export_settings_invalid))
            return
        }
        val edit = history.current
        val project = activeProject ?: return
        val selectedExport = exportClipId?.let { edit.timeline?.findClip(it) ?: return }
        val exportTimeline = if (selectedExport == null) edit.timeline else {
            requireNotNull(edit.timeline).isolateVisualClip(selectedExport)
        }
        val pro = com.aftab.gradelab.purchases.ProBilling.get(context)
        val requirement = proExportRequirement(settings, configuration, edit.copy(timeline = exportTimeline))
        if (requirement != null && !pro.requirePro(requirement.localized(context))) return
        val output = exportFile(settings.type) ?: return
        state = state.copy(export = ExportState.Rendering(configuration = configuration, settings = settings))
        exportJob = viewModelScope.launch {
            var completed = false
            try {
                if (settings is ExportSettings.Video) {
                    val issue = withContext(Dispatchers.IO) {
                        preflightVideoExport(context, settings, configuration.durationMs, configuration.hasAudio)
                    }
                    if (issue != null) {
                        state = state.copy(export = ExportState.Problem(configuration, issue))
                        return@launch
                    }
                }
                val visibleClips = exportTimeline?.trackRows()?.filter { !it.settings.hidden }
                    ?.flatMap { it.items.map(PlacedClip::clip) }
                val grades = visibleClips?.map { clip ->
                    if (clip.animation.frames(LookStrength).any { (it.value as AnimationValue.Number).value > 0 }) {
                        clip.grade.copy(intensity = 100)
                    } else clip.grade
                } ?: listOf(edit.photoGrade)
                val usedLuts = grades.filter { it.intensity > 0 }.map { it.look }.filter { it != Look.None }.distinct()
                if (usedLuts.isNotEmpty() && withContext(Dispatchers.IO) { usedLuts.any { looks[it] == null } }) {
                    state = state.copy(export = ExportState.Problem(configuration, R.string.look_export_unavailable))
                    return@launch
                }
                val operation = kotlin.coroutines.coroutineContext[Job]
                val report = when (settings) {
                    is ExportSettings.Photo -> withContext(Dispatchers.IO) {
                        if (settings.size.pixels > photoExportPixelBudget(context)) throw PhotoTooLarge()
                        val size = renderPhoto(source, edit.photoGrade, looks, output, settings, cutouts) { progress ->
                            main.post { if (operation?.isActive == true) updateExportProgress(progress) }
                        }
                        ExportVideoReport(size, null, null)
                    }
                    is ExportSettings.Video -> {
                        val timeline = requireNotNull(exportTimeline)
                        val depth = prepareExportDepth(project, visibleClips.orEmpty())
                        renderVideo(project, timeline, output, settings, requireNotNull(edit.timeline), depth)
                        withContext(Dispatchers.IO) {
                            if (settings.codec.isProRes) ProResEncoder.inspect(output, expectedColor = settings.color).also { encoded ->
                                check(encoded.codec == settings.codec.title) { "Unexpected encoded video codec" }
                                check(encoded.size == settings.size) { "Unexpected ProRes dimensions" }
                            } else inspectExportedVideo(output)
                        }
                    }
                }
                val name = selectedExport?.item?.clip?.assetId?.let { project.assets[it]?.name } ?: source.name
                state = state.copy(export = finishedExport(output, exportName(name, settings.type), source.kind, settings.type,
                    report, settings.size, (settings as? ExportSettings.Video)?.color ?: VideoColor.Sdr))
                completed = true
            } catch (error: CancellationException) {
                throw error
            } catch (error: HdrExportUnavailable) {
                Log.w(TAG, "HDR export unavailable", error)
                state = state.copy(export = ExportState.Problem(configuration, R.string.export_hdr_failed))
            } catch (_: PhotoTooLarge) {
                val sizes = photoExportSizes(configuration.original, photoExportPixelBudget(context))
                state = state.copy(export = ExportState.Problem(configuration.copy(photoSizes = sizes), R.string.photo_too_large))
            } catch (error: OutOfMemoryError) {
                if (!photo) throw error
                Log.w(TAG, "Not enough memory to export this photo", error)
                state = state.copy(export = ExportState.Problem(configuration, R.string.photo_export_memory))
            } catch (error: Exception) {
                Log.w(TAG, "Export failed", error)
                state = state.copy(export = ExportState.Problem(configuration,
                    if (photo) R.string.photo_export_failed else R.string.export_failed))
            } finally {
                if (!completed) withContext(NonCancellable + Dispatchers.IO) { output.delete() }
            }
        }
    }

    private fun finishedExport(
        file: File, name: String, kind: MediaKind, type: ExportFileType, report: ExportVideoReport?,
        requestedSize: ExportDimensions? = null, color: VideoColor = VideoColor.Sdr,
    ): ExportState.Saved {
        check(file.length() > 0)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file, name)
        return ExportState.Saved(uri, file, name, type, kind, report?.size, file.length(), requestedSize,
            color, report?.fps, report?.codec)
    }

    private suspend fun prepareExportDepth(project: SavedProject, clips: List<VideoClip>): Map<String, String> {
        val jobs = clips.filter { it.usedRelightAnalysis() != null }
        if (jobs.isEmpty()) return emptyMap()
        val operation = kotlin.coroutines.coroutineContext[Job]
        val results = mutableMapOf<String, String>()
        val rendering = state.export as ExportState.Rendering
        state = state.copy(export = rendering.copy(preparingDepth = true, progress = 0))
        fun report(value: Int? = null, paused: Boolean = false) {
            main.post {
                val current = state.export as? ExportState.Rendering ?: return@post
                if (operation?.isActive == true && current.preparingDepth && !current.cancelling) {
                    state = state.copy(export = current.copy(progress = value ?: current.progress, depthPaused = paused))
                }
            }
        }
        for ((index, clip) in jobs.withIndex()) {
            val asset = project.assets.getValue(clip.assetId)
            results[clip.id] = withContext(Dispatchers.IO) {
                relightMaps.analyze(context, store.videoUri(asset), asset.durationMs,
                    depthSize(asset.width, asset.height, true), true, asset.id, clip.depthWindow(asset, true),
                    paused = { report(paused = it) }) { report((index * 100 + it) / jobs.size) }
            }
        }
        depthRevision++
        state = state.copy(export = rendering.copy(startedAt = SystemClock.elapsedRealtime()))
        return results
    }

    private suspend fun renderVideo(
        project: SavedProject, timeline: VideoTimeline, output: File, settings: ExportSettings.Video,
        duckingTimeline: VideoTimeline, exportDepth: Map<String, String>,
    ) {
        val decoded = prepareVoicePeaks(voiceKeys(duckingTimeline), project)
        val colorMode = timeline.videoColor(project.assets, canvasClock = project.canvas.needsBackgroundClock(timeline))
        fun composition(decoderToneMap: Boolean) = timelineComposition(project, timeline, store::videoUri, settings.size,
            clockUri = store::timelineClockUri, duckingTimeline = duckingTimeline, voicePeaks = decoded::get,
            colorMode = colorMode, outputColor = settings.color, decoderToneMapping = decoderToneMap,
            exportFps = settings.fps, textFonts = textFonts) { clip, startMs ->
            val base = clip.grade.forNoiseExport()
            val grade = exportDepth[clip.id]?.let { base.copy(relight = base.relight.copy(analysis = it, highQuality = true)) } ?: base
            GradeEffect(looks, clip.copy(grade = grade), startMs, relight = relightMaps, cutouts = cutouts,
                centeredNoise = clip.mayUseCenteredNoise())
        }
        val intermediate = if (settings.type == ExportFileType.Mov && !settings.codec.isProRes)
            File.createTempFile("encoding-", ".mp4", exportDirectory) else output
        try {
            try {
                runTransformer(composition(false), intermediate, settings, timeline.durationMs * 1_000)
            } catch (error: ExportException) {
                if (settings.color.isHdr) throw HdrExportUnavailable().apply { initCause(error) }
                if (!colorMode.containsHdr || error.errorCode !in setOf(
                        ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED,
                        ExportException.ERROR_CODE_DECODER_INIT_FAILED,
                        ExportException.ERROR_CODE_DECODING_FAILED,
                    )) throw error
                Log.w(TAG, "Retrying HDR to SDR with the device decoder", error)
                withContext(Dispatchers.IO) { intermediate.delete() }
                runTransformer(composition(true), intermediate, settings, timeline.durationMs * 1_000)
            }
            updateExportProgress(99)
            withContext(Dispatchers.IO) {
                if (output != intermediate) {
                    val operation = kotlin.coroutines.coroutineContext[Job]
                    writeQuickTime(intermediate, output, settings.fastStart) { operation?.ensureActive() }
                }
                if (settings.color.isHdr && !settings.codec.isProRes &&
                    !runCatching { matchesHdrExport(output, settings.color) }.getOrDefault(false)) {
                    throw HdrExportUnavailable()
                }
            }
        } finally {
            if (output != intermediate) withContext(NonCancellable + Dispatchers.IO) { intermediate.delete() }
        }
    }

    private fun updateExportProgress(progress: Int) {
        val rendering = state.export as? ExportState.Rendering ?: return
        if (!rendering.cancelling) state = state.copy(export = rendering.copy(progress = progress.coerceIn(0, 99)))
    }

    private suspend fun runTransformer(
        composition: Composition, output: File, settings: ExportSettings.Video? = null, durationUs: Long? = null,
        independentFrames: Boolean = false, onProgress: (Int) -> Unit = ::updateExportProgress,
    ) = coroutineScope {
        var transformer: Transformer? = null
        val poll = launch {
            val holder = ProgressHolder()
            while (true) {
                if (transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                delay(200)
            }
        }
        try {
            suspendCancellableCoroutine { continuation ->
                val builder = Transformer.Builder(context)
                    .setAudioMixerFactory(TimelineAudioMixerFactory)
                    .setVideoMimeType(settings?.codec?.mime ?: MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (continuation.isActive) continuation.resumeWithException(exportException)
                        }
                    })
                val factory = DefaultEncoderFactory.Builder(context)
                    .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(ExportAudioBitrate).build())
                if (settings != null && !settings.codec.isProRes) {
                    val video = VideoEncoderSettings.Builder().setBitrate(settings.bitrate)
                    if (independentFrames) video.setiFrameIntervalSeconds(0f).setMaxBFrames(0)
                    factory.setRequestedVideoEncoderSettings(video.build())
                    val muxer = InAppMp4Muxer.Factory()
                        .setAttemptStreamableOutputEnabled(settings.type == ExportFileType.Mp4 && settings.fastStart)
                    durationUs?.let(muxer::setVideoDurationUs)
                    builder.setMuxerFactory(muxer)
                }
                val encoder = factory.setEnableFallback(settings == null).build()
                if (settings?.codec?.isProRes == true) {
                    DirectProResExport(settings, requireNotNull(durationUs)) { continuation.isActive }.configure(builder, encoder)
                } else {
                    builder.setEncoderFactory(if (settings == null) encoder else object : Codec.EncoderFactory by encoder {
                        override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?): Codec =
                            encoder.createForVideoEncoding(format.buildUpon().setFrameRate(settings.fps.toFloat()).build(), logSessionId)
                    })
                }
                val renderer = builder.build()
                transformer = renderer
                renderer.start(composition, output.absolutePath)
                continuation.invokeOnCancellation { renderer.cancel() }
            }
        } finally {
            poll.cancel()
        }
    }

    fun saveExportCopy(destination: Uri? = null) {
        val current = state.export as? ExportState.Saved ?: return
        if (current.writingCopy || (destination == null && current.savedToGallery)) return
        state = state.copy(export = current.copy(writingCopy = true, message = null))
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (destination == null) saveExport(context, current.file, current.name, current.kind, current.type)
                    else {
                        val out = context.contentResolver.openOutputStream(destination, "wt")
                            ?: throw java.io.IOException("Missing destination")
                        out.use { target -> current.file.inputStream().use { it.copyMediaTo(target) } }
                    }
                }
                state = state.copy(export = current.copy(
                    savedToGallery = current.savedToGallery || destination == null,
                    savedToFiles = current.savedToFiles || destination != null,
                    message = if (destination != null) R.string.export_copy_saved else null,
                ))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Export copy failed", error)
                state = state.copy(export = current.copy(message = R.string.export_save_failed))
            }
        }
    }

    fun markExportShared() {
        val current = state.export as? ExportState.Saved ?: return
        if (!current.writingCopy) state = state.copy(export = current.copy(shared = true))
    }

    fun exportBackToSettings() {
        val current = state.export as? ExportState.Problem ?: return
        state = state.copy(export = current.configuration)
    }

    fun dismissExport() {
        when (val current = state.export) {
            is ExportState.Rendering -> {
                if (current.cancelling) return
                val running = exportJob
                state = state.copy(export = current.copy(cancelling = true))
                viewModelScope.launch {
                    running?.cancel()
                    running?.join()
                    if ((state.export as? ExportState.Rendering)?.cancelling == true) {
                        state = state.copy(export = ExportState.Problem(current.configuration, null))
                    }
                }
                return
            }
            is ExportState.Saved -> {
                if (current.writingCopy) return
                if (!current.shared) viewModelScope.launch(Dispatchers.IO) { current.file.delete() }
            }
            else -> Unit
        }
        exportClipId = null
        state = state.copy(export = null)
    }

    fun dismissMessage() {
        state = state.copy(message = null)
    }

    private fun releasePlayer() {
        scrubFrames = null
        cancelStabilization()
        stabilizationBefore = null
        bypassStabilizationId = null
        main.removeCallbacks(previewRedraw)
        main.removeCallbacks(restorePausedPreview)
        stopScrubPreview()
        main.removeCallbacks(restartPausedCompositingPreview)
        compositingPreviewDirty = false
        transitionFrameJob?.cancel()
        transitionFrameJob = null
        transitionFrameRequest = emptyList()
        transitionFrameWindow = -1L
        main.removeCallbacks(transitionTimeout)
        transitionPreviewFrames.clear()
        previewRetryPending = false
        previewRetryAttempted = false
        redrawPending = false
        voiceJob?.cancel()
        beatsJob?.cancel()
        detectingBeats = false
        voiceRequest = emptySet()
        activeVoicePeaks = emptyMap()
        analyzingVoice = false
        monitorAudio(null)
        liveAudio = null
        previewVideoColor = null
        previewLongEdge = null
        transitionPreviewMode = TransitionPreviewMode.Normal
        playerUsesReplayableCache = false
        playerUsesCenteredNoise = false
        hdrPreviewUsesDecoder = false
        playerUsesDecoderToneMap = false
        player?.removeListener(playbackListener)
        player?.release()
        player = null
        previewRangeEnd = null
        textSelection = emptySet()
        clipEffects = emptyMap()
        previewTextLayers = emptyList()
        previewCameraTimeline = null
        previewGraphics = emptyMap()
        previewMattes = TimelineMattes()
        inspectedMatteId = null
        isInspectingMatte = false
        scrubPosition = null
    }

    override fun onCleared() {
        discardReplacementSource(state.replacement?.source)
        cancelRetiming()
        cancelRelight()
        cancelCutout()
        scopeFeed?.visible = false
        scopeFeed = null
        photoPreview = null
        releasePlayer()
    }

    private companion object {
        const val TAG = "GradeLabEditor"
        const val PausedPreviewRestoreDelayMs = 220L
    }
}


@UnstableApi
private fun canRetryPreviewError(code: Int): Boolean = isPreviewVideoError(code) || when (code) {
    PlaybackException.ERROR_CODE_UNSPECIFIED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
    PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> true
    else -> false
}

@UnstableApi
private fun isPreviewVideoError(code: Int): Boolean = when (code) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED,
    PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED -> true
    else -> false
}
