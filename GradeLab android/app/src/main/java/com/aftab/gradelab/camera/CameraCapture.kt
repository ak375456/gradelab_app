package com.aftab.gradelab.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ColorSpace
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import com.aftab.gradelab.editor.VideoColor
import com.aftab.gradelab.editor.matchesHdrExport

internal enum class CameraPhase { Idle, Opening, Ready, Starting, Recording, Finishing, Error }

internal enum class CameraError { Permission, Unavailable, Preview, Recording, Storage, Hlg }

internal data class CameraControls(
    val iso: Int? = null,
    val shutterNs: Long? = null,
    val focusDiopters: Float? = null,
    val whiteBalanceKelvin: Int? = null,
    val whiteBalanceTint: Int? = null,
    val exposureCompensation: Int = 0,
    val zoom: Float = 1f,
    val stabilization: Boolean = false,
)

internal data class CameraReadings(
    val iso: Int? = null,
    val shutterNs: Long? = null,
    val focusDiopters: Float? = null,
    val whiteBalanceKelvin: Int? = null,
    val whiteBalanceTint: Int? = null,
)

internal data class CameraInfo(
    val width: Int,
    val height: Int,
    val fps: Int,
    val rotation: Int,
    val front: Boolean,
    val hasFront: Boolean,
    val hasBack: Boolean,
    val isoRange: IntRange?,
    val shutterRangeNs: LongRange?,
    val focusMaxDiopters: Float?,
    val whiteBalanceRange: IntRange?,
    val canTapFocus: Boolean,
    val previewWidth: Int,
    val previewHeight: Int,
    val formats: List<CameraVideoFormat>,
    val format: CameraVideoFormat,
    val qualities: List<CameraQuality>,
    val evRange: IntRange?,
    val evStep: Float,
    val zoomRange: ClosedFloatingPointRange<Float>,
    val canStabilize: Boolean,
    val whiteBalanceTintRange: IntRange?,
    val previewProfile: CameraProfile,
)

internal data class CameraCaptureState(
    val phase: CameraPhase = CameraPhase.Idle,
    val info: CameraInfo? = null,
    val controls: CameraControls = CameraControls(),
    val readings: CameraReadings = CameraReadings(),
    val error: CameraError? = null,
    val startedAtElapsedMs: Long? = null,
    val recordingWithAudio: Boolean = false,
)

/** Camera2 serves the same capture request to an original recorder and to the independent LUT viewer. */
internal class CameraCapture(
    context: Context,
    private val onState: (CameraCaptureState) -> Unit,
    private val onTake: (File) -> Unit,
    private val onMicrophone: (CameraMicReading?) -> Unit = {},
) {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(CameraManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("GradeLabCamera").apply { start() }
    private val worker = Handler(thread.looper)
    private val executor = Executor { worker.post(it) }
    private val released = AtomicBoolean()
    private val microphone = CameraMicrophone(worker) { level -> main.post { onMicrophone(level) } }
    @Volatile private var monitorAudio = false

    fun monitorMicrophone(enabled: Boolean) = dispatch {
        monitorAudio = enabled
        if (take == null && state.phase == CameraPhase.Ready) microphone.preview(enabled)
        if (take != null && !enabled) microphone.stop()
    }

    // These members belong to the Camera2 thread, including all device/session callbacks.
    private var state = CameraCaptureState()
    private var texture: SurfaceTexture? = null
    private var preview: Surface? = null
    private var lens: CameraLens? = null
    private var lastLensId: String? = null
    private var formatRequest: String? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var take: Recording? = null
    private var cameraGeneration = 0
    private var sessionGeneration = 0
    private var displayRotation = 0
    private var focusRegion: MeteringRectangle? = null
    private var lastReadings = CameraReadings()
    private var lastReadingReport = 0L
    private var autoBalanceMatrix: ColorSpaceTransform? = null
    private var exposureSnapshot = CameraReadings()
    private var previewWarning: CameraError? = null

    fun open(preview: SurfaceTexture, front: Boolean, rotation: Int, format: String? = null) = dispatch {
        val previous = lens
        if (texture === preview && previous != null && previous.front == front) {
            if (format == formatRequest && state.phase != CameraPhase.Error && state.phase != CameraPhase.Idle) {
                setRotation(rotation)
                return@dispatch
            }
            if (state.phase == CameraPhase.Ready && previous.switchCodec(format)) {
                formatRequest = format
                setRotation(rotation)
                return@dispatch
            }
        }
        if (take != null && texture === preview) return@dispatch
        closeCamera()
        formatRequest = format
        openCamera(preview, front, rotation)
    }

    fun updateRotation(rotation: Int) = dispatch { setRotation(rotation) }

    fun setControls(controls: CameraControls) = dispatch { updateControls(controls) }

    fun resetControls() = dispatch {
        if (state.phase != CameraPhase.Ready || take != null) return@dispatch
        worker.removeCallbacks(restoreContinuousFocus)
        focusRegion = null
        updateControls(CameraControls())
        updateRepeating()
    }

    fun zoomBy(factor: Float) = dispatch {
        if (factor.isFinite() && factor > 0f) updateControls(state.controls.copy(zoom = state.controls.zoom * factor))
    }

    private fun updateControls(controls: CameraControls) {
        val selected = lens ?: return
        val next = selected.clamp(controls)
        if (state.controls == next) return
        if (state.controls.iso == null && state.controls.shutterNs == null) exposureSnapshot = lastReadings
        if (next.focusDiopters != null) {
            focusRegion = null
            worker.removeCallbacks(restoreContinuousFocus)
        }
        publish(state.copy(controls = next))
        worker.removeCallbacks(applyControls)
        worker.postDelayed(applyControls, 16L)
    }

    /** Coordinates are normalized to the upright, unmirrored picture. */
    fun tapFocus(x: Float, y: Float) = dispatch {
        val selected = lens ?: return@dispatch
        val current = session ?: return@dispatch
        val output = state.info ?: return@dispatch
        if (!x.isFinite() || !y.isFinite() || !selected.canTapFocus || state.controls.focusDiopters != null) return@dispatch
        if (state.phase != CameraPhase.Ready && state.phase != CameraPhase.Recording) return@dispatch
        focusRegion = selected.meteringRegion(x, y, output.rotation) ?: return@dispatch
        try {
            request(afTrigger = CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)?.let { current.capture(it, null, worker) }
            request(afTrigger = CaptureRequest.CONTROL_AF_TRIGGER_START)?.let { current.capture(it, null, worker) }
            updateRepeating()
            worker.removeCallbacks(restoreContinuousFocus)
            worker.postDelayed(restoreContinuousFocus, 2500L)
        } catch (error: Exception) {
            Log.w(Tag, "Autofocus unavailable for this capture", error)
            focusRegion = null
            updateRepeating()
        }
    }

    fun startRecording(file: File, audio: Boolean, quality: CameraQuality) = dispatch {
        val selected = lens ?: return@dispatch
        val output = state.info ?: return@dispatch
        if (state.phase != CameraPhase.Ready || take != null || file.exists()) return@dispatch
        val parent = file.parentFile
        val freeBytes = parent?.takeIf(File::isDirectory)?.let {
            runCatching { StatFs(it.absolutePath).availableBytes }.getOrDefault(0L)
        } ?: 0L
        if (freeBytes < MinimumSpace) {
            publish(state.copy(error = CameraError.Storage))
            return@dispatch
        }
        val useAudio = audio && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        microphone.stop()
        var recorder: CameraRecording? = null
        val profile = selected.format.profile
        publish(state.copy(phase = CameraPhase.Starting, error = null, recordingWithAudio = useAudio))
        try {
            val created = CameraRecording(file, selected.format, quality, output.rotation, useAudio,
                freeBytes - CameraReservedSpace, meter = { reading ->
                    if (monitorAudio) main.post { if (monitorAudio) onMicrophone(reading) }
                }, interrupted = { warning ->
                    worker.post {
                        if (take?.file == file) finishRecording(resume = true, warning = warning)
                    }
                })
            recorder = created
            take = Recording(created, file, profile)
            configureSession(take)
        } catch (error: Exception) {
            Log.w(Tag, "Could not begin video recording", error)
            val warning = if (profile == CameraProfile.Hlg) CameraError.Hlg else CameraError.Recording
            if (take != null) finishRecording(resume = true, warning = warning)
            else {
                recorder?.stop()
                if (file.length() == 0L) file.delete()
                publish(state.copy(phase = CameraPhase.Ready, error = warning, recordingWithAudio = false))
                microphone.preview(monitorAudio)
            }
        }
    }

    fun stopRecording() = dispatch {
        val current = take ?: return@dispatch
        if (state.phase == CameraPhase.Finishing) return@dispatch
        if (current.startedAt != null) {
            publish(state.copy(phase = CameraPhase.Finishing))
            val delay = (MinimumTakeMs - (SystemClock.elapsedRealtime() - requireNotNull(current.startedAt))).coerceAtLeast(0L)
            worker.postDelayed({ if (take === current) finishRecording(resume = true) }, delay)
        } else finishRecording(resume = true)
    }

    fun close(onClosed: () -> Unit = {}) {
        if (!worker.post {
                closeCamera()
                main.post(onClosed)
            }
        ) main.post(onClosed)
    }

    fun detachPreview(texture: SurfaceTexture, onClosed: () -> Unit = {}) {
        if (!worker.post {
                if (this.texture === texture) closeCamera()
                main.post(onClosed)
            }
        ) main.post(onClosed)
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        worker.post {
            closeCamera()
            thread.quitSafely()
        }
    }

    private fun dispatch(block: () -> Unit) {
        if (!released.get()) worker.post { if (!released.get()) block() }
    }

    private fun publish(next: CameraCaptureState) {
        if (state == next) return
        state = next
        main.post { onState(next) }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(surfaceTexture: SurfaceTexture, front: Boolean, rotation: Int) {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            publish(CameraCaptureState(phase = CameraPhase.Error, error = CameraError.Permission))
            return
        }
        texture = surfaceTexture
        displayRotation = rotation
        val generation = ++cameraGeneration
        try {
            val service = manager
            val selected = service?.let { selectCameraLens(it, front, formatRequest) }
            if (selected == null) {
                failCamera(CameraError.Unavailable)
                return
            }
            val controls = if (selected.id == lastLensId) state.controls else {
                autoBalanceMatrix = null
                exposureSnapshot = CameraReadings()
                CameraControls()
            }
            lens = selected
            lastLensId = selected.id
            surfaceTexture.setDefaultBufferSize(selected.previewSize.width, selected.previewSize.height)
            preview = Surface(surfaceTexture)
            publish(CameraCaptureState(
                phase = CameraPhase.Opening,
                info = selected.info(displayRotation),
                controls = selected.clamp(controls),
            ))
            requireNotNull(service).openCamera(selected.id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (generation != cameraGeneration) {
                        camera.close()
                        return
                    }
                    try {
                        device = camera
                        configureSession(null)
                    } catch (error: Exception) {
                        Log.w(Tag, "Camera preview configuration failed", error)
                        failCamera(CameraError.Preview)
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (generation == cameraGeneration) failCamera(CameraError.Unavailable)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    Log.w(Tag, "Camera2 device error $error")
                    camera.close()
                    if (generation == cameraGeneration) failCamera(CameraError.Preview)
                }
            }, worker)
            worker.postDelayed({
                if (generation == cameraGeneration && state.phase == CameraPhase.Opening) failCamera(CameraError.Preview)
            }, PreviewTimeoutMs)
        } catch (error: Exception) {
            Log.w(Tag, "Could not open the camera", error)
            failCamera(if (error is SecurityException) CameraError.Permission else CameraError.Unavailable)
        }
    }

    private fun setRotation(rotation: Int) {
        displayRotation = rotation
        val selected = lens ?: return
        if (take == null) publish(state.copy(info = selected.info(rotation)))
    }

    private fun configureSession(recording: Recording?) {
        val camera = requireNotNull(device)
        val selected = requireNotNull(lens)
        val previewSurface = requireNotNull(preview)
        closeSession()
        val generation = sessionGeneration
        val outputs = buildList {
            add(OutputConfiguration(previewSurface).apply {
                mirrorMode = OutputConfiguration.MIRROR_MODE_NONE
                dynamicRangeProfile = requireNotNull(lens).previewProfile.dynamicRange
            })
            if (recording != null) add(OutputConfiguration(recording.recorder.surface).apply {
                mirrorMode = OutputConfiguration.MIRROR_MODE_NONE
                dynamicRangeProfile = recording.profile.dynamicRange
            })
        }
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                if (generation != sessionGeneration || device !== camera) {
                    configured.close()
                    return
                }
                session = configured
                try {
                    val first = requireNotNull(request())
                    configured.setRepeatingRequest(first, captureCallback, worker)
                    recording?.recorder?.start()
                } catch (error: Exception) {
                    Log.w(Tag, "Could not start the capture session", error)
                    onSessionFailure(recording)
                }
            }

            override fun onConfigureFailed(failed: CameraCaptureSession) {
                failed.close()
                if (generation == sessionGeneration) onSessionFailure(recording)
            }
        }
        val configuration = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, callback)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            when {
                selected.format.profile == CameraProfile.P3 -> configuration.setColorSpace(ColorSpace.Named.DISPLAY_P3)
                recording != null && selected.format.codec.proRes != null && selected.supportsRec709Yuv() ->
                    configuration.setColorSpace(ColorSpace.Named.BT709)
            }
        }
        camera.createCaptureSession(configuration)
        worker.postDelayed({
            if (generation == sessionGeneration && (state.phase == CameraPhase.Opening || state.phase == CameraPhase.Starting)) {
                onSessionFailure(recording)
            }
        }, PreviewTimeoutMs)
    }

    private fun onSessionFailure(recording: Recording?) {
        if (recording == null) failCamera(CameraError.Preview)
        else if (recording === take) finishRecording(resume = true,
            warning = if (recording.profile == CameraProfile.Hlg) CameraError.Hlg else CameraError.Recording)
    }

    private fun request(afTrigger: Int = CaptureRequest.CONTROL_AF_TRIGGER_IDLE): CaptureRequest? {
        val selected = lens ?: return null
        val camera = device ?: return null
        val output = preview ?: return null
        val recording = take
        return camera.createCaptureRequest(if (recording == null) CameraDevice.TEMPLATE_PREVIEW else CameraDevice.TEMPLATE_RECORD)
            .apply {
                addTarget(output)
                recording?.let { addTarget(it.recorder.surface) }
                selected.applyControls(this, state.controls, exposureSnapshot, autoBalanceMatrix, focusRegion, afTrigger)
            }.build()
    }

    private val applyControls = Runnable { updateRepeating() }
    private val restoreContinuousFocus = Runnable {
        focusRegion = null
        updateRepeating()
    }

    private fun updateRepeating() {
        val activeSession = session ?: return
        try {
            request()?.let { activeSession.setRepeatingRequest(it, captureCallback, worker) }
        } catch (error: Exception) {
            Log.w(Tag, "Camera controls could not be applied", error)
            if (take != null) finishRecording(resume = true, warning = CameraError.Recording) else failCamera(CameraError.Preview)
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            if (session !== this@CameraCapture.session) return
            if (state.controls.whiteBalanceKelvin == null) {
                autoBalanceMatrix = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM) ?: autoBalanceMatrix
            }
            lastReadings = cameraReadings(result)
            val now = SystemClock.elapsedRealtime()
            if (state.phase == CameraPhase.Starting) {
                // Session configuration can precede the first captured picture by hundreds of ms.
                // Start the elapsed timer on the first result for this take, after sensor warm-up.
                val recording = take ?: return
                recording.startedAt = now
                publish(state.copy(phase = CameraPhase.Recording, startedAtElapsedMs = now, readings = lastReadings))
            } else if (state.phase == CameraPhase.Opening) {
                lastReadingReport = now
                publish(state.copy(phase = CameraPhase.Ready, readings = lastReadings, error = previewWarning))
                previewWarning = null
                microphone.preview(monitorAudio)
            } else if (now - lastReadingReport >= 250L) {
                lastReadingReport = now
                publish(state.copy(readings = lastReadings))
            }
        }
    }

    private fun finishRecording(resume: Boolean, warning: CameraError? = null) {
        val current = take ?: return
        take = null
        microphone.stop()
        publish(state.copy(phase = CameraPhase.Finishing))
        closeSession()
        val stopped = current.recorder.stop()
        val valid = stopped && (current.profile != CameraProfile.Hlg ||
            runCatching { matchesHdrExport(current.file, VideoColor.Hlg) }.getOrDefault(false))
        if (valid) main.post { onTake(current.file) }
        else if (stopped || current.file.length() == 0L) current.file.delete()
        if (!resume || device == null || preview == null) return
        val failure = if (current.profile == CameraProfile.Hlg) CameraError.Hlg else CameraError.Recording
        previewWarning = warning ?: failure.takeUnless { valid }
        publish(state.copy(
            phase = CameraPhase.Opening,
            info = lens?.info(displayRotation),
            error = null, startedAtElapsedMs = null, recordingWithAudio = false,
        ))
        try {
            configureSession(null)
        } catch (error: Exception) {
            Log.w(Tag, "Could not restore the camera preview", error)
            failCamera(CameraError.Preview)
        }
    }

    private fun closeSession() {
        sessionGeneration++
        session?.let { active ->
            runCatching { active.stopRepeating() }
            active.close()
        }
        session = null
    }

    private fun failCamera(error: CameraError) {
        val prior = state
        closeCamera()
        publish(prior.copy(phase = CameraPhase.Error, error = error, startedAtElapsedMs = null, recordingWithAudio = false))
    }

    private fun closeCamera() {
        cameraGeneration++
        microphone.stop()
        finishRecording(resume = false)
        closeSession()
        worker.removeCallbacks(applyControls)
        worker.removeCallbacks(restoreContinuousFocus)
        device?.close()
        device = null
        preview?.release()
        preview = null
        texture = null
        lens = null
        focusRegion = null
        lastReadings = CameraReadings()
        lastReadingReport = 0L
        previewWarning = null
        publish(CameraCaptureState(controls = state.controls))
    }

    private data class Recording(
        val recorder: CameraRecording,
        val file: File,
        val profile: CameraProfile,
        var startedAt: Long? = null,
    )

    private companion object {
        const val Tag = "GradeLabCamera"
        const val PreviewTimeoutMs = 10_000L
        const val MinimumTakeMs = 350L
        const val MinimumSpace = 250L * 1024 * 1024
    }
}
