package com.aftab.gradelab.camera

import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.graphics.ColorSpace
import android.graphics.ImageFormat
import android.os.Build
import android.hardware.camera2.params.ColorSpaceTransform
import com.aftab.gradelab.editor.ProResEncoder
import com.aftab.gradelab.editor.ProResProfile
import com.aftab.gradelab.editor.appleLogProxyEdge
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.RggbChannelVector
import android.media.CamcorderProfile
import android.media.EncoderProfiles
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaCodec
import android.util.Range
import android.util.Size
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.pow
import com.aftab.gradelab.R

private const val SecondNs = 1_000_000_000L
internal const val CameraReservedSpace = 200L * 1024 * 1024

internal enum class CameraCodec(val title: String, val mime: String, val proRes: ProResProfile? = null) {
    Avc("H.264", MediaFormat.MIMETYPE_VIDEO_AVC),
    Hevc("HEVC", MediaFormat.MIMETYPE_VIDEO_HEVC),
    ProResProxy("ProRes 422 Proxy", "video/prores", ProResProfile.Proxy),
    ProResLT("ProRes 422 LT", "video/prores", ProResProfile.LT),
    ProRes422("ProRes 422", "video/prores", ProResProfile.Standard),
    ProResHQ("ProRes 422 HQ", "video/prores", ProResProfile.HQ),
}

internal enum class CameraProfile(val label: Int, val dynamicRange: Long) {
    Sdr(R.string.camera_sdr, DynamicRangeProfiles.STANDARD),
    Hlg(R.string.camera_hlg, DynamicRangeProfiles.HLG10),
    P3(R.string.camera_display_p3, DynamicRangeProfiles.STANDARD),
}

internal enum class CameraQuality(val label: Int, val factor: Double) {
    Efficient(com.aftab.gradelab.R.string.camera_quality_efficient, .55),
    Balanced(com.aftab.gradelab.R.string.camera_quality_balanced, .78),
    High(com.aftab.gradelab.R.string.camera_quality_high, 1.0),
    Maximum(com.aftab.gradelab.R.string.camera_quality_maximum, 1.45),
}

internal data class CameraVideoFormat(
    val width: Int, val height: Int, val fps: Int, val codec: CameraCodec,
    val profile: CameraProfile = CameraProfile.Sdr,
) {
    val key get() = "$width/$height/$fps/${codec.name}" + if (profile == CameraProfile.Sdr) "" else "/${profile.name}"

    fun bitrate(quality: CameraQuality): Int {
        codec.proRes?.let { return (width.toDouble() * height * fps * it.bitsPerPixelFrame).roundToInt() }
        val scale = if (codec == CameraCodec.Hevc) .78 else 1.0
        return (width.toDouble() * height * fps * .23 * quality.factor * scale).roundToInt().coerceIn(1_500_000, 75_000_000)
    }

    fun encoderFormat(quality: CameraQuality): MediaFormat = MediaFormat.createVideoFormat(codec.mime, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate(quality))
        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        val hdr = profile == CameraProfile.Hlg
        setInteger(MediaFormat.KEY_COLOR_STANDARD, if (hdr) MediaFormat.COLOR_STANDARD_BT2020 else MediaFormat.COLOR_STANDARD_BT709)
        setInteger(MediaFormat.KEY_COLOR_TRANSFER, if (hdr) MediaFormat.COLOR_TRANSFER_HLG else MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        if (hdr) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
    }
}

private data class CameraStream(val format: CameraVideoFormat, val preview: Size, val range: Range<Int>?)

internal class CameraLens(
    val id: String,
    private val characteristics: CameraCharacteristics,
    val size: Size,
    val fps: Int,
    private val fpsRange: Range<Int>?,
    private val hasFront: Boolean,
    private val hasBack: Boolean,
    format: CameraVideoFormat,
    val previewSize: Size,
    private val formats: List<CameraVideoFormat>,
    private val qualities: Map<CameraVideoFormat, List<CameraQuality>>,
) {
    var format = format
        private set

    fun supportsRec709Yuv(): Boolean {
        if (Build.VERSION.SDK_INT < 34) return false
        val spaces = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_COLOR_SPACE_PROFILES) ?: return false
        return listOf(ImageFormat.PRIVATE, ImageFormat.YUV_420_888).all { imageFormat ->
            spaces.getSupportedDynamicRangeProfiles(ColorSpace.Named.BT709, imageFormat).contains(DynamicRangeProfiles.STANDARD)
        }
    }

    fun switchCodec(key: String?): Boolean {
        val next = formats.firstOrNull {
            it.key == key && it.width == size.width && it.height == size.height && it.fps == fps && it.profile == format.profile
        }
            ?: return false
        format = next
        return true
    }

    val front = characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
    private val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
    private val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
    private val ranges = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
    val previewProfile get() = when {
        format.profile == CameraProfile.P3 -> CameraProfile.P3
        format.profile == CameraProfile.Hlg && !canPairSdrAndHlg(ranges) -> CameraProfile.Hlg
        else -> CameraProfile.Sdr
    }
    private val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
    private val awbModes = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
    private val activeSensor = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    private val requestKeys = characteristics.availableCaptureRequestKeys.orEmpty()
    private val frameDuration = SecondNs / fps
    private val hasManualSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capabilities
    private val supportsMetering = (characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0
    private val supportsAeMetering = (characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0
    private val canDisableCropRotation = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_ROTATE_AND_CROP_MODES)
        ?.contains(CaptureRequest.SCALER_ROTATE_AND_CROP_NONE) == true
    private val stabilizationModes = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
    private val canStabilize = CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON in stabilizationModes
    private val evStep = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat()
        ?.takeIf { it > 0f } ?: 0f
    private val evRange = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        ?.takeIf { evStep > 0f && it.lower < it.upper }?.let { it.lower..it.upper }
    private val zoom = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        ?.takeIf { CaptureRequest.CONTROL_ZOOM_RATIO in requestKeys }
        ?.let { it.lower..min(it.upper, 10f) } ?: (1f..1f)
    private val iso = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        ?.takeIf { hasManualSensor && CaptureRequest.SENSOR_SENSITIVITY in requestKeys }
        ?.let { it.lower..it.upper }
    private val shutter = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        ?.takeIf { iso != null && CaptureRequest.SENSOR_EXPOSURE_TIME in requestKeys && it.lower <= frameDuration }
        ?.let { it.lower..min(it.upper, frameDuration) }
    private val focus = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
        ?.takeIf { it > 0f && CaptureRequest.CONTROL_AF_MODE_OFF in afModes && CaptureRequest.LENS_FOCUS_DISTANCE in requestKeys }
    private val autoFocus = sequenceOf(
        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE,
        CaptureRequest.CONTROL_AF_MODE_AUTO,
        CaptureRequest.CONTROL_AF_MODE_OFF,
    ).firstOrNull { it in afModes }
    val canTapFocus = supportsMetering && activeSensor != null && CaptureRequest.CONTROL_AF_MODE_AUTO in afModes
    private val nativeTemperature = if (Build.VERSION.SDK_INT >= 36 &&
        CaptureRequest.CONTROL_AWB_MODE_OFF in awbModes && CaptureRequest.COLOR_CORRECTION_COLOR_TEMPERATURE in requestKeys
    ) characteristics.get(CameraCharacteristics.COLOR_CORRECTION_COLOR_TEMPERATURE_RANGE)?.let { it.lower..it.upper }
    else null
    private val gainBalance = (2500..9000).takeIf {
        CaptureRequest.CONTROL_AWB_MODE_OFF in awbModes &&
            CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in capabilities &&
            CaptureRequest.COLOR_CORRECTION_GAINS in requestKeys && CaptureRequest.COLOR_CORRECTION_TRANSFORM in requestKeys
    }
    private val whiteBalance = nativeTemperature ?: gainBalance
    private val nativeTint = Build.VERSION.SDK_INT >= 36 && nativeTemperature != null &&
        CaptureRequest.COLOR_CORRECTION_COLOR_TINT in requestKeys
    private val tint = when {
        nativeTint -> -50..50
        gainBalance != null -> -100..100
        else -> null
    }

    fun info(displayRotation: Int) = CameraInfo(
        size.width, size.height, fps, cameraOutputRotation(sensorOrientation, displayRotation, front),
        front, hasFront, hasBack, iso.takeIf { shutter != null }, shutter, focus, whiteBalance, canTapFocus,
        previewSize.width, previewSize.height, formats, format, qualities[format].orEmpty(), evRange, evStep, zoom, canStabilize,
        tint, previewProfile,
    )

    fun clamp(controls: CameraControls) = CameraControls(
        iso = if (shutter == null) null else controls.iso?.let { value -> iso?.let(value::coerceIn) },
        shutterNs = controls.shutterNs?.let { value -> shutter?.let(value::coerceIn) },
        focusDiopters = controls.focusDiopters?.takeIf(Float::isFinite)?.let { value -> focus?.let { value.coerceIn(0f, it) } },
        whiteBalanceKelvin = controls.whiteBalanceKelvin?.let { value -> whiteBalance?.let(value::coerceIn) },
        whiteBalanceTint = controls.whiteBalanceTint?.let { value -> tint?.let(value::coerceIn) }
            ?.takeIf { controls.whiteBalanceKelvin != null },
        exposureCompensation = evRange?.let(controls.exposureCompensation::coerceIn) ?: 0,
        zoom = controls.zoom.coerceIn(zoom),
        stabilization = controls.stabilization && canStabilize,
    )

    fun applyControls(
        request: CaptureRequest.Builder, controls: CameraControls, exposure: CameraReadings,
        balanceMatrix: ColorSpaceTransform?, focusRegion: MeteringRectangle?, afTrigger: Int,
    ) = with(request) {
        fpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        if (canDisableCropRotation) {
            set(CaptureRequest.SCALER_ROTATE_AND_CROP, CaptureRequest.SCALER_ROTATE_AND_CROP_NONE)
        }
        if (CaptureRequest.CONTROL_ZOOM_RATIO in requestKeys) set(CaptureRequest.CONTROL_ZOOM_RATIO, controls.zoom)
        if (CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF in stabilizationModes) {
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, if (controls.stabilization) {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            } else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }

        val manualExposure = iso != null && shutter != null && (controls.iso != null || controls.shutterNs != null)
        if (manualExposure) {
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.SENSOR_SENSITIVITY, (controls.iso ?: exposure.iso ?: 100).coerceIn(requireNotNull(iso)))
            set(CaptureRequest.SENSOR_EXPOSURE_TIME,
                (controls.shutterNs ?: exposure.shutterNs ?: (SecondNs / 60)).coerceIn(requireNotNull(shutter)))
            if (CaptureRequest.SENSOR_FRAME_DURATION in requestKeys) set(CaptureRequest.SENSOR_FRAME_DURATION, frameDuration)
        } else {
            if (evRange != null) set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, controls.exposureCompensation)
            if (focusRegion != null && supportsAeMetering) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(focusRegion))
        }

        val diopters = controls.focusDiopters
        if (diopters != null) {
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else if (focusRegion != null) {
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(focusRegion))
            set(CaptureRequest.CONTROL_AF_TRIGGER, afTrigger)
        } else autoFocus?.let { set(CaptureRequest.CONTROL_AF_MODE, it) }

        controls.whiteBalanceKelvin?.let { kelvin ->
            val tintValue = controls.whiteBalanceTint ?: 0
            set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            if (Build.VERSION.SDK_INT >= 36 && nativeTemperature != null && (nativeTint || tintValue == 0)) {
                set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_CCT)
                set(CaptureRequest.COLOR_CORRECTION_COLOR_TEMPERATURE, kelvin)
                if (nativeTint) set(CaptureRequest.COLOR_CORRECTION_COLOR_TINT, tintValue)
            } else {
                set(CaptureRequest.COLOR_CORRECTION_MODE, CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                set(CaptureRequest.COLOR_CORRECTION_GAINS, temperatureGains(kelvin, tintValue))
                set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, balanceMatrix ?: IdentityColorTransform)
            }
        }
    }

    fun meteringRegion(x: Float, y: Float, rotation: Int): MeteringRectangle? {
        val sensor = activeSensor ?: return null
        val (u, v) = when (rotation) {
            90 -> y to 1f - x
            180 -> 1f - x to 1f - y
            270 -> 1f - y to x
            else -> x to y
        }
        val aspect = size.width.toFloat() / size.height
        val cropWidth = min(sensor.width(), (sensor.height() * aspect).roundToInt())
        val cropHeight = min(sensor.height(), (sensor.width() / aspect).roundToInt())
        val insetX = sensor.left + (sensor.width() - cropWidth) / 2
        val insetY = sensor.top + (sensor.height() - cropHeight) / 2
        val width = (cropWidth / 7).coerceAtLeast(1)
        val height = (cropHeight / 7).coerceAtLeast(1)
        val left = (insetX + (u.coerceIn(0f, 1f) * cropWidth).roundToInt() - width / 2)
            .coerceIn(insetX, insetX + cropWidth - width)
        val top = (insetY + (v.coerceIn(0f, 1f) * cropHeight).roundToInt() - height / 2)
            .coerceIn(insetY, insetY + cropHeight - height)
        return MeteringRectangle(Rect(left, top, left + width, top + height), MeteringRectangle.METERING_WEIGHT_MAX)
    }
}

internal fun selectCameraLens(manager: CameraManager, front: Boolean, requestedFormat: String? = null): CameraLens? {
    val cameras = manager.cameraIdList.mapNotNull { id ->
        val characteristics = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: return@mapNotNull null
        val facing = characteristics.get(CameraCharacteristics.LENS_FACING) ?: return@mapNotNull null
        Triple(id, characteristics, facing)
    }
    val back = cameras.any { it.third == CameraCharacteristics.LENS_FACING_BACK }
    val selfie = cameras.any { it.third == CameraCharacteristics.LENS_FACING_FRONT }
    val requested = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
    val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
    val codecs = codecList.codecInfos.filter { it.isEncoder }
    val platformCodecs = CameraCodec.entries.filter { it.proRes == null }
    val encoders = platformCodecs.associateWith { codec ->
        codecs.filter { info -> codec.mime in info.supportedTypes }.mapNotNull { info ->
            runCatching { info.getCapabilitiesForType(codec.mime) }.getOrNull()
        }
    }
    for ((id, characteristics) in cameras.sortedBy { if (it.third == requested) 0 else 1 }) {
        val streams = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
        val previews = streams.getOutputSizes(SurfaceTexture::class.java).orEmpty()
        val platformRecords = streams.getOutputSizes(MediaCodec::class.java).orEmpty().toSet()
        val softwareRecords = if (ProResEncoder.isLogSourcePreparationAvailable) {
            streams.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().filter { size ->
                size.width.toLong() * size.height <= 1920L * 1080 && maxOf(size.width, size.height) <= 1920 &&
                    appleLogProxyEdge(size.width, size.height) != null
            }.toSet()
        } else emptySet()
        val records = platformRecords + softwareRecords
        val p3 = if (Build.VERSION.SDK_INT >= 34) {
            val spaces = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_COLOR_SPACE_PROFILES)
            listOf(ImageFormat.PRIVATE, ImageFormat.YUV_420_888).all { imageFormat ->
                spaces?.getSupportedDynamicRangeProfiles(ColorSpace.Named.DISPLAY_P3, imageFormat)
                    ?.contains(DynamicRangeProfiles.STANDARD) == true
            }
        } else false
        val rates = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val profiles = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
        val canHlg = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT) == true &&
            profiles?.supportedProfiles?.contains(DynamicRangeProfiles.HLG10) == true
        val fastHlgProfiles = if (canHlg && rates.any { it.upper > 30 }) advertisedFastHlgProfiles(id) else emptyList()
        val options = mutableListOf<CameraStream>()
        for (size in records) {
            if (size.width !in 640..4096 || size.height !in 360..3072 || size.width % 2 != 0 || size.height % 2 != 0) continue
            val aspect = size.width.toDouble() / size.height
            val minDuration = runCatching { streams.getOutputMinFrameDuration(MediaCodec::class.java, size) }.getOrDefault(0)
            val maxRate = if (minDuration > 0) (SecondNs.toDouble() / minDuration).roundToInt() else 30
            for (fps in listOf(24, 25, 30, 50, 60)) {
                if (fps > maxRate) continue
                val range = rates.filter { it.upper == fps }.maxByOrNull { it.lower }
                if (range == null && (fps != 30 || rates.isNotEmpty())) continue
                val preview = previews.filter {
                    abs(it.width.toDouble() / it.height - aspect) < .02 &&
                        it.width <= min(size.width, 1280) && it.height <= min(size.height, 960)
                }.filter {
                    val duration = runCatching { streams.getOutputMinFrameDuration(SurfaceTexture::class.java, it) }.getOrDefault(0)
                    duration == 0L || (SecondNs.toDouble() / duration).roundToInt() >= fps
                }.maxByOrNull { it.width * it.height } ?: continue
                if (size in softwareRecords && fps <= 30) {
                    val floor = runCatching { streams.getOutputMinFrameDuration(ImageFormat.YUV_420_888, size) }.getOrDefault(0)
                    if (floor > 0 && (SecondNs.toDouble() / floor).roundToInt() >= fps) {
                        for (codec in CameraCodec.entries.filter { it.proRes != null }) {
                            val format = CameraVideoFormat(size.width, size.height, fps, codec)
                            options += CameraStream(format, preview, range)
                            if (p3) options += CameraStream(format.copy(profile = CameraProfile.P3), preview, range)
                        }
                    }
                }
                if (size !in platformRecords) continue
                for (codec in platformCodecs) {
                    val standard = CameraVideoFormat(size.width, size.height, fps, codec)
                    if (encoders.getValue(codec).any { it.videoCapabilities?.accepts(size, fps) == true }) {
                        options += CameraStream(standard, preview, range)
                    }
                    if (canHlg && codec == CameraCodec.Hevc &&
                        (fps <= 30 || fastHlgProfiles.any {
                            it.width == size.width && it.height == size.height && it.frameRate == fps
                        }) &&
                        encoders.getValue(codec).any { caps ->
                            caps.isFormatSupportedSafely(standard.copy(profile = CameraProfile.Hlg))
                        }) {
                        options += CameraStream(standard.copy(profile = CameraProfile.Hlg), preview, range)
                    }
                }
            }
        }
        // Size/rate checks alone can advertise a stream that cannot be encoded
        // with our surface, color tags and bitrate. Probe exactly what Record uses.
        val qualities = mutableMapOf<CameraVideoFormat, List<CameraQuality>>()
        val ordered = options.distinctBy { it.format }.filter { stream ->
            val format = stream.format
            if (format.codec.proRes != null) return@filter true
            val supported = CameraQuality.entries.filter { quality ->
                runCatching { codecList.findEncoderForFormat(format.encoderFormat(quality)) }.getOrNull() != null
            }
            if (supported.isNotEmpty()) qualities[format] = supported
            supported.isNotEmpty()
        }.sortedWith(
            compareByDescending<CameraStream> { it.format.width * it.format.height }
                .thenBy { it.format.fps }.thenBy { it.format.profile.ordinal }.thenBy { it.format.codec.ordinal },
        )
        val preferred = ordered.firstOrNull { it.format.key == requestedFormat }
            ?: requestedFormat?.split('/')?.getOrNull(2)?.toIntOrNull()?.takeIf { it > 30 }?.let { requestedFps ->
                // Restore older high-rate HLG selections at a supported rate, keeping the resolution and color.
                ordered.lastOrNull {
                    val format = it.format
                    format.profile == CameraProfile.Hlg && format.fps <= 30 &&
                        format.copy(fps = requestedFps).key == requestedFormat
                }
            }
            ?: ordered.firstOrNull { it.format == CameraVideoFormat(1920, 1080, 30, CameraCodec.Avc) }
            ?: ordered.firstOrNull { it.format.fps == 30 && it.format.codec == CameraCodec.Avc && it.format.width <= 1920 }
            ?: ordered.lastOrNull { it.format.profile == CameraProfile.Sdr }
        if (preferred != null) {
            val format = preferred.format
            return CameraLens(id, characteristics, Size(format.width, format.height), format.fps, preferred.range,
                selfie, back, format, preferred.preview, ordered.map { it.format }, qualities)
        }
    }
    return null
}

private fun advertisedFastHlgProfiles(cameraId: String): List<EncoderProfiles.VideoProfile> =
    listOf(
        CamcorderProfile.QUALITY_720P, CamcorderProfile.QUALITY_1080P,
        CamcorderProfile.QUALITY_2K, CamcorderProfile.QUALITY_QHD, CamcorderProfile.QUALITY_2160P,
        CamcorderProfile.QUALITY_HIGH,
    ).flatMap { quality ->
        // Regular stream timings and Main10 encoder limits don't establish HDR capture at these rates.
        runCatching { CamcorderProfile.getAll(cameraId, quality)?.videoProfiles.orEmpty() }.getOrDefault(emptyList())
    }.filter {
        it.hdrFormat == EncoderProfiles.VideoProfile.HDR_HLG && it.bitDepth == 10 && it.frameRate > 30
    }

private fun canPairSdrAndHlg(profiles: DynamicRangeProfiles?): Boolean {
    if (profiles == null) return false
    fun permits(source: Long, other: Long) = profiles.getProfileCaptureRequestConstraints(source)
        .let { it.isEmpty() || other in it }
    return permits(DynamicRangeProfiles.STANDARD, DynamicRangeProfiles.HLG10) &&
        permits(DynamicRangeProfiles.HLG10, DynamicRangeProfiles.STANDARD)
}

private fun MediaCodecInfo.CodecCapabilities.isFormatSupportedSafely(format: CameraVideoFormat): Boolean =
    runCatching {
        profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 } &&
            isFormatSupported(format.encoderFormat(CameraQuality.High))
    }.getOrDefault(false)

private fun MediaCodecInfo.VideoCapabilities.accepts(size: Size, fps: Int): Boolean =
    runCatching { areSizeAndRateSupported(size.width, size.height, fps.toDouble()) }.getOrDefault(false)

/** Unmirrored camera output rotation is clockwise. Android Display rotation is counterclockwise. */
internal fun cameraOutputRotation(sensor: Int, display: Int, front: Boolean): Int =
    Math.floorMod(sensor + if (front) display else -display, 360)

internal fun cameraReadings(result: CaptureResult) = CameraReadings(
    iso = result.get(CaptureResult.SENSOR_SENSITIVITY),
    shutterNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
    focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE),
    whiteBalanceKelvin = if (Build.VERSION.SDK_INT >= 36) result.get(CaptureResult.COLOR_CORRECTION_COLOR_TEMPERATURE) else null,
    whiteBalanceTint = if (Build.VERSION.SDK_INT >= 36) result.get(CaptureResult.COLOR_CORRECTION_COLOR_TINT) else null,
)

private val IdentityColorTransform
    get() = ColorSpaceTransform(intArrayOf(1, 1, 0, 1, 0, 1, 0, 1, 1, 1, 0, 1, 0, 1, 0, 1, 1, 1))

/** Approximate Planckian white adapted via camera gains on lenses without the native CCT control. */
private fun temperatureGains(kelvin: Int, tint: Int): RggbChannelVector {
    val t = kelvin.toDouble()
    val x = if (kelvin <= 4000) ((-.2661239e9 / t - .2343589e6) / t + .8776956e3) / t + .179910
    else ((-3.0258469e9 / t + 2.1070379e6) / t + .2226347e3) / t + .240390
    val y = if (kelvin <= 4000) ((-.9549476 * x - 1.37418593) * x + 2.09137015) * x - .16748867
    else ((3.0817580 * x - 5.87338670) * x + 3.75112997) * x - .37001483
    val xx = x / y
    val zz = (1.0 - x - y) / y
    val red = 1.0 / (3.2406 * xx - 1.5372 - .4986 * zz).coerceAtLeast(.125)
    // Positive values correct a green cast by boosting red and blue relative to green.
    val green = 1.0 / ((-.9689 * xx + 1.8758 + .0415 * zz).coerceAtLeast(.125) * 2.0.pow(tint / 100.0))
    val blue = 1.0 / (.0557 * xx - .2040 + 1.0570 * zz).coerceAtLeast(.125)
    val normalization = minOf(red, green, blue)
    fun gain(value: Double) = (value / normalization).toFloat().coerceIn(1f, 8f)
    return RggbChannelVector(gain(red), gain(green), gain(green), gain(blue))
}
