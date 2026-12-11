package com.aftab.gradelab.editor

import androidx.media3.common.MimeTypes
import com.aftab.gradelab.R
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val ExportAudioBitrate = 256_000
internal val CustomExportEdge = 64..7680
internal val ManualBitrateMbps = 2..240

internal data class ExportDimensions(val width: Int, val height: Int) {
    val pixels get() = width.toLong() * height
    val longEdge get() = maxOf(width, height)

    fun limitedTo(maxEdge: Int): ExportDimensions =
        if (longEdge <= maxEdge) this else scaledTo(maxEdge)

    fun scaledTo(edge: Int, even: Boolean = false): ExportDimensions {
        val scale = edge.toDouble() / longEdge
        val unit = if (even) 2 else 1
        fun resize(side: Int): Int = (side * scale / unit).roundToInt().coerceAtLeast(1) * unit
        return ExportDimensions(resize(width), resize(height))
    }
}

internal fun photoExportSizes(source: ExportDimensions, pixelBudget: Long): List<ExportDimensions> {
    require(source.width > 0 && source.height > 0)
    if (pixelBudget < 1) return emptyList()
    if (source.pixels <= pixelBudget && source.longEdge <= 4096) return listOf(source)
    // Find the largest size that fits after both dimensions have been rounded.
    var low = 1
    var high = source.longEdge
    while (low < high) {
        val edge = low + (high - low) / 2 + 1
        if (source.limitedTo(edge).pixels <= pixelBudget) low = edge else high = edge - 1
    }
    return listOf(low, 4096, 2560, 1600).filter { it <= low }.map(source::limitedTo).distinct()
}

internal enum class ExportFileType(val extension: String, val mime: String, val title: String) {
    Mov("mov", "video/quicktime", "MOV"),
    Mp4("mp4", "video/mp4", "MP4"),
    Jpeg("jpg", "image/jpeg", "JPEG"),
    Heic("heic", "image/heic", "HEIC"),
    Png("png", "image/png", "PNG"),
    M4a("m4a", "audio/mp4", "M4A"),
}

internal enum class VideoResolution(val label: Int, private val edge: Int? = null) {
    Canvas(R.string.export_canvas_size), Hd(R.string.export_size_720, 1280),
    FullHd(R.string.export_size_1080, 1920), UltraHd(R.string.export_size_4k, 3840),
    Custom(R.string.export_size_custom);

    fun dimensions(canvas: ExportDimensions, custom: Int?): ExportDimensions? {
        val target = when (this) {
            Canvas -> canvas.longEdge
            Custom -> custom?.takeIf { it in CustomExportEdge } ?: return null
            else -> requireNotNull(edge)
        }
        return canvas.scaledTo(target, even = true)
    }
}

internal enum class ExportFrameRate(val fps: Double?) {
    Canvas(null), Fps24(24.0), Fps25(25.0), Fps30(30.0), Fps50(50.0), Fps60(60.0),
}

internal enum class VideoCodec(
    val title: String, val mime: String, val bitrateScale: Double, val detail: Int,
    val proResBitsPerPixelFrame: Double? = null,
) {
    Hevc("HEVC", MimeTypes.VIDEO_H265, 1.0, R.string.export_codec_hevc_detail),
    H264("H.264", MimeTypes.VIDEO_H264, 1.4, R.string.export_codec_h264_detail),
    // Approximate rates at 1920 × 1080 and 29.97 fps, scaled by pixels and frame rate.
    ProRes422("ProRes 422", "video/prores", 1.0, R.string.export_codec_prores_detail, 2.37),
    ProRes422HQ("ProRes 422 HQ", "video/prores", 1.0, R.string.export_codec_prores_hq_detail, 3.54);

    val isProRes get() = proResBitsPerPixelFrame != null
    val supportsHdr get() = this != H264
}

internal enum class VideoQuality(val label: Int, val bitsPerPixelFrame: Double) {
    Maximum(R.string.export_quality_maximum, 0.24), High(R.string.export_quality_high, 0.14),
    Compact(R.string.export_quality_compact, 0.07);

    fun bitrate(size: ExportDimensions, fps: Double, codec: VideoCodec): Int =
        (size.pixels * fps * bitsPerPixelFrame * codec.bitrateScale).coerceIn(2_000_000.0, 240_000_000.0).roundToInt()
}

internal sealed interface ExportSettings {
    val size: ExportDimensions
    val type: ExportFileType

    data class Video(
        override val size: ExportDimensions,
        val quality: VideoQuality,
        val color: VideoColor = VideoColor.Sdr,
        val codec: VideoCodec = VideoCodec.Hevc,
        override val type: ExportFileType = ExportFileType.Mov,
        val fps: Double,
        val manualBitrate: Int? = null,
        val fastStart: Boolean = false,
        val customFrameRate: Boolean = false,
    ) : ExportSettings {
        val bitrate get() = manualBitrate ?: quality.bitrate(size, fps, codec)

        fun estimateBytes(durationMs: Long, audio: Boolean): Long {
            val videoRate = codec.proResBitsPerPixelFrame?.let { size.pixels * fps * it } ?: bitrate.toDouble()
            return ((videoRate + if (audio) ExportAudioBitrate else 0) * (durationMs / 8_000.0)).roundToLong()
        }
    }

    data class Photo(
        override val size: ExportDimensions,
        val quality: Int,
        override val type: ExportFileType = ExportFileType.Jpeg,
        val background: Int = -1,
    ) : ExportSettings {
        companion object {
            const val DefaultQuality = 92
            val QualityRange = 40..100
        }
    }
}

internal fun photoOutputType(mime: String?, heicAvailable: Boolean): ExportFileType = when {
    mime == "image/png" -> ExportFileType.Png
    heicAvailable && mime in setOf("image/heic", "image/heif") -> ExportFileType.Heic
    else -> ExportFileType.Jpeg
}

internal fun exportFrameTimeUs(frameIndex: Long, fps: Double) = (frameIndex * 1_000_000.0 / fps).roundToLong()

internal fun exportFrameAtOrAfter(timeUs: Long, fps: Double): Long {
    val estimate = (timeUs * fps / 1_000_000.0).toLong()
    return if (exportFrameTimeUs(estimate, fps) >= timeUs) estimate else estimate + 1
}

internal fun compositePhotoPixel(r: Int, g: Int, b: Int, alpha: Int, background: Int?): Int {
    if (background == null || alpha == 255) return (alpha shl 24) or (r shl 16) or (g shl 8) or b
    fun channel(value: Int, shift: Int): Int =
        (value * alpha + ((background ushr shift) and 255) * (255 - alpha) + 127) / 255
    return (255 shl 24) or (channel(r, 16) shl 16) or (channel(g, 8) shl 8) or channel(b, 0)
}
