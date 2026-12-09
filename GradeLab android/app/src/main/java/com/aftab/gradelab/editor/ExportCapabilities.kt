package com.aftab.gradelab.editor

import android.content.Context
import android.media.MediaCodecList
import android.os.StatFs
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EncoderUtil
import com.aftab.gradelab.R

@UnstableApi
internal fun supportsVideoExport(settings: ExportSettings.Video): Boolean {
    if (settings.codec.isProRes) {
        return settings.type == ExportFileType.Mov && ProResEncoder.isAvailable &&
            settings.size.width % 2 == 0 && settings.size.height % 2 == 0
    }
    return runCatching {
        val info = if (settings.color.isHdr) settings.color.mediaColorInfo() else null
        val encoders = if (info != null) EncoderUtil.getSupportedEncodersForHdrEditing(settings.codec.mime, info)
            else EncoderUtil.getSupportedEncoders(settings.codec.mime)
        encoders.any { encoder ->
            val capability = encoder.getCapabilitiesForType(settings.codec.mime)
            val video = capability.videoCapabilities ?: return@any false
            settings.bitrate in video.bitrateRange && (
                video.areSizeAndRateSupported(settings.size.width, settings.size.height, settings.fps) ||
                    video.areSizeAndRateSupported(settings.size.height, settings.size.width, settings.fps)
                )
        }
    }.getOrDefault(false)
}

internal fun supportsHeicExport(): Boolean = runCatching {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
        codec.isEncoder && codec.supportedTypes.any { it == MimeTypes.VIDEO_H265 || it == "image/vnd.android.heic" }
    }
}.getOrDefault(false)

@UnstableApi
internal fun preflightVideoExport(context: Context, settings: ExportSettings.Video, durationMs: Long, audio: Boolean): Int? {
    if (!supportsVideoExport(settings)) return R.string.export_encoder_unavailable
    val estimate = settings.estimateBytes(durationMs, audio)
    val temporary = when {
        settings.codec.isProRes -> if (settings.fastStart) estimate * 2 else estimate
        settings.type == ExportFileType.Mov -> estimate * 2
        else -> estimate
    }
    val free = runCatching { StatFs(context.cacheDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
    return R.string.export_storage_low.takeIf { free < temporary + 16L * 1024 * 1024 }
}

internal data class ExportVideoReport(val size: ExportDimensions?, val fps: Double?, val codec: String?)

internal fun exportCodecLabel(mime: String?): String? = when (mime) {
    MimeTypes.VIDEO_H264 -> VideoCodec.H264.title
    MimeTypes.VIDEO_H265 -> VideoCodec.Hevc.title
    VideoCodec.ProRes422.mime -> "ProRes"
    "video/prores-422" -> VideoCodec.ProRes422.title
    "video/prores-422-hq" -> VideoCodec.ProRes422HQ.title
    else -> mime?.substringAfter('/')
}
