package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import androidx.core.graphics.scale
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun analyzeStabilization(
    context: Context, uri: Uri, clip: VideoClip, asset: VideoAsset, report: (Int) -> Unit,
): Stabilization {
    val times = frameTimestamps(context, uri, clip.endMs * 1000 - 1)
    val first = times.indexOfFirst { it >= clip.startMs * 1000 }
    val last = times.indexOfLast { it < clip.endMs * 1000 }
    require(first >= 0 && last > first)
    val stride = maxOf(
        kotlin.math.ceil(asset.exportFps / 60.0).toInt(),
        kotlin.math.ceil((last - first + 1).toDouble() / MaxStabilizationSamples).toInt(),
        1,
    )
    val dimensions = previewDimensions(asset.width, asset.height, 576)
    val (width, height) = dimensions
    require(minOf(width, height) >= 32)
    val pixels = arrayOf(IntArray(width * height), IntArray(width * height))
    val poses = ArrayList<CameraSample>((last - first) / stride + 1)
    val aspect = width.toDouble() / height
    var pose = CameraSample(times[first] / 1000, 0.0, 0.0, 0.0, 0)
    var lastReport = 0L
    var sample = 0
    MediaMetadataRetriever().use { decoder ->
        decoder.setDataSource(context, uri)
        val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
        val canBatch = maxOf(asset.width, asset.height) <= 1920 &&
            (decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0) >= times.size
        var batch: List<Bitmap> = emptyList()
        var batchStart = -1
        try {
            for (index in first..last step stride) {
                currentCoroutineContext().ensureActive()
                if (canBatch && index - batchStart !in batch.indices) {
                    batch.forEach(Bitmap::recycle)
                    batchStart = index
                    batch = runCatching { decoder.getFramesAtIndex(index, minOf(4, last - index + 1), params) }.getOrNull().orEmpty()
                }
                val cached = batch.getOrNull(index - batchStart)
                val bitmap = cached ?: decoder.getScaledFrameAtTime(times[index], MediaMetadataRetriever.OPTION_CLOSEST,
                    width, height, params) ?: error("Missing stabilization frame")
                val scaled = if (bitmap.width == width && bitmap.height == height) bitmap else bitmap.scale(width, height)
                val current = pixels[sample % 2]
                try {
                    scaled.getPixels(current, 0, width, 0, 0, width, height)
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                    if (cached == null) bitmap.recycle()
                }
                val ms = times[index] / 1000
                if (sample > 0) {
                    val flow = OpticalFlow(pixels[(sample - 1) % 2], current, width, height, OpticalFlowQuality.High)
                    val motion = estimateGlobalMotion(flow.reliableMatches())
                    pose = if (motion == null) CameraSample(ms, 0.0, 0.0, 0.0, pose.segment + 1) else {
                        val c = cos(motion.roll)
                        val s = sin(motion.roll)
                        CameraSample(ms, c * pose.x - s * pose.y + motion.x,
                            s * pose.x + c * pose.y + motion.y, pose.roll + motion.roll, pose.segment)
                    }
                }
                poses += pose
                sample++
                val now = SystemClock.elapsedRealtime()
                if (now - lastReport >= 150) {
                    report((index - first) * 100 / (last - first))
                    lastReport = now
                }
            }
        } finally {
            batch.forEach(Bitmap::recycle)
        }
    }
    check(poses.zipWithNext().count { (a, b) -> a.segment == b.segment } >= minOf(3, poses.size - 1))
    return Stabilization(clip.startMs, clip.endMs, aspect, smoothCameraPath(poses))
}
