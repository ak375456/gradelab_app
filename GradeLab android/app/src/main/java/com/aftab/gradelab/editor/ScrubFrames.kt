package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Use source samples only when displaying them cannot bypass a visual edit. */
internal fun EditorState.scrubSource(): VideoAsset? {
    val edit = timeline ?: return null
    if (edit.mainTrack.hidden || edit.transitions.isNotEmpty() || edit.hasMainGaps ||
        edit.layers.any { it.kind != TimelineMedia.Audio && !it.settings.hidden } ||
        viewport != PreviewViewport() || scopeDisplay.assist != ViewerAssist.Off || maskMatte) return null
    val clip = edit.clips.singleOrNull() ?: return null
    val asset = assets[clip.assetId] ?: return null
    if (asset.durationMs <= 0 || asset.width <= 0 || asset.height <= 0 ||
        asset.type != TimelineMedia.Footage || asset.videoColor != VideoColor.Sdr || asset.appleLog != null ||
        asset.width != videoCanvas?.width || asset.height != videoCanvas.height) return null
    val plain = VideoClip(clip.id, asset.id, clip.startMs, clip.endMs,
        audio = clip.audio, locked = clip.locked, color = clip.color, audioSeparated = clip.audioSeparated)
    return asset.takeIf { clip == plain }
}

/** A small window decoded sequentially, so dragging backwards doesn't repeatedly
 * decode from the previous keyframe. The player owns the full-quality release. */
internal class ScrubFrames(val asset: VideoAsset, positionMs: Long) {
    private val size = previewDimensions(asset.width, asset.height, 320)
    private val capacity = minOf(200L, 24L * 1024 * 1024 / (size.pixels * 2))
    // Fit short clips in one window. Keep samples close together on long clips.
    private val step = maxOf(asset.frameMs, ((asset.durationMs - 1) / capacity + 1).coerceIn(80L, 120L))
    private val total = (asset.durationMs - 1) / step + 1
    private val count = minOf(capacity, total).toInt()
    private val start = (positionMs / step - count / 3).coerceIn(0, total - count) * step
    private val frames = AtomicReferenceArray<ImageBitmap?>(count)

    fun at(sourceMs: Long): ImageBitmap? {
        if (sourceMs < start || sourceMs >= start + count * step) return null
        val index = ((sourceMs - start).toDouble() / step).roundToInt()
        return frames.get(index.coerceAtMost(count - 1))
    }

    suspend fun fill(context: Context, uri: Uri) {
        if (count < 3) return
        delay(350)
        var index = 0
        try {
            // The decoder reuses its readback buffer. Publish immutable, compact
            // copies only, and let Compose release them after the last draw.
            decodeRelightFrames(context, uri, DepthSize(size.width, size.height), count, step, start, {}) { frame ->
                val copy = checkNotNull(frame.copy(Bitmap.Config.RGB_565, false))
                frames.set(index++, copy.asImageBitmap())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.d("ScrubFrames", "Using the player for uncached frames", error)
        }
    }
}
