package com.aftab.gradelab.editor

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaFormat
import android.os.Build
import android.view.Display
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EncoderUtil
import com.aftab.gradelab.R
import java.io.IOException

internal enum class VideoColor(val label: Int) {
    Sdr(R.string.video_color_sdr), Hlg(R.string.video_color_hlg), Hdr10(R.string.video_color_hdr10);

    val isHdr get() = this != Sdr
}

internal fun videoColor(transfer: Int, standards: Int): VideoColor? = when (transfer) {
    MediaFormat.COLOR_TRANSFER_HLG -> VideoColor.Hlg.takeIf { standards == MediaFormat.COLOR_STANDARD_BT2020 }
    MediaFormat.COLOR_TRANSFER_ST2084 -> VideoColor.Hdr10.takeIf { standards == MediaFormat.COLOR_STANDARD_BT2020 }
    else -> VideoColor.Sdr.takeUnless { standards == MediaFormat.COLOR_STANDARD_BT2020 }
}

internal data class TimelineVideoColor(val containsHdr: Boolean, val native: VideoColor, val composite: Boolean)

internal fun VideoTimeline.videoColor(
    assets: Map<String, VideoAsset>, useTransitionStills: Boolean = false,
    canvasClock: Boolean = false, interactivePreview: Boolean = false,
): TimelineVideoColor {
    val rows = trackRows().filter { row ->
        !row.settings.hidden && row.kind.isPicture
    }
    val colors = rows.flatMap { row -> row.items.map { assets.getValue(it.clip.assetId).videoColor } }.toSet()
    // Prefer the main track transfer and keep it fixed for the project. The graph converts
    // other transfers, graphics and SDR images into linear BT.2020 before compositing.
    val mainHdr = rows.firstOrNull { it.id == MainTrackId }?.items?.firstNotNullOfOrNull {
        assets.getValue(it.clip.assetId).videoColor.takeIf(VideoColor::isHdr)
    }
    val native = mainHdr ?: colors.firstOrNull(VideoColor::isHdr) ?: VideoColor.Sdr
    val anyHdr = native.isHdr
    val centered = hasCenteredTransitions()
    val directHdr = !centered && colors.size == 1 && anyHdr
    val layeredVideo = hasLayeredVideo()
    val directPreview = interactivePreview && hasTrackMattes() && !layeredVideo &&
        !mainTrack.hidden && !hasMainGaps && footageDurationMs == durationMs
    // A mask operates on its own picture. Keep it in the replayable input graph during preview.
    val composite = canvasClock || mainTrack.hidden || graphicsBelowPicture || (cameraRows.isNotEmpty() && footageDurationMs < durationMs) || hasMainGaps || (!directPreview && usesLayerCompositor(includeMasks = !directHdr && !interactivePreview)) || layeredVideo ||
        (centered && (!useTransitionStills || anyHdr)) || needsTextClock() ||
        (anyHdr && (colors.size > 1 || footageDurationMs < durationMs))
    return TimelineVideoColor(anyHdr, native, composite)
}

@UnstableApi
internal fun VideoColor.mediaColorInfo(): ColorInfo = when (this) {
    VideoColor.Sdr -> ColorInfo.SDR_BT709_LIMITED
    VideoColor.Hlg, VideoColor.Hdr10 -> ColorInfo.Builder().setColorSpace(C.COLOR_SPACE_BT2020)
        .setColorRange(C.COLOR_RANGE_LIMITED)
        .setColorTransfer(if (this == VideoColor.Hlg) C.COLOR_TRANSFER_HLG else C.COLOR_TRANSFER_ST2084)
        .build()
}

internal fun deviceCanPreviewHdr(context: Context, color: VideoColor): Boolean {
    val screen = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
    @Suppress("DEPRECATION")
    val types = if (Build.VERSION.SDK_INT >= 34) screen.mode.supportedHdrTypes
        else screen.hdrCapabilities?.supportedHdrTypes ?: return false
    return when (color) {
        VideoColor.Sdr -> false
        VideoColor.Hdr10 -> Display.HdrCapabilities.HDR_TYPE_HDR10 in types
        VideoColor.Hlg -> Display.HdrCapabilities.HDR_TYPE_HLG in types ||
            (Build.VERSION.SDK_INT < 34 && Display.HdrCapabilities.HDR_TYPE_HDR10 in types)
    }
}

@UnstableApi
internal fun deviceCanEncodeHdr(color: VideoColor): Boolean {
    if (!color.isHdr) return false
    val info = color.mediaColorInfo()
    return runCatching { EncoderUtil.getSupportedEncodersForHdrEditing(MimeTypes.VIDEO_H265, info).isNotEmpty() }
        .getOrDefault(false)
}

internal class HdrExportUnavailable : IOException()
