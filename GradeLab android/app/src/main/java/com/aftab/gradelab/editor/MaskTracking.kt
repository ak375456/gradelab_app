package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

internal enum class TrackingEnd { Complete, Unreliable, DecodeFailed, WeakAnchor }

internal data class MaskTrackResult(val samples: List<MaskMotionPoint>, val end: TrackingEnd)

internal data class MaskTrackingProgress(
    val direction: TrackDirection,
    val fraction: Float = 0f,
    val samples: Int = 0,
    val cancelling: Boolean = false,
    val graphic: Boolean = false,
    val both: Boolean = false,
)

internal suspend fun analyzeMaskMotion(
    context: Context,
    uri: Uri,
    mask: LocalMask,
    window: TrackWindow,
    followSize: Boolean = false,
    progress: (Float, Int) -> Unit,
): MaskTrackResult = MediaMetadataRetriever().use { decoder ->
    decoder.setDataSource(context, uri)
    val frames = TrackingFrames(decoder)
    currentCoroutineContext().ensureActive()
    val anchor = frames.get(window.anchorMs) ?: return@use MaskTrackResult(emptyList(), TrackingEnd.DecodeFailed)
    val resolved = mask.resolvedAt(window.anchorMs)
    val matcher = MaskMatcher.create(anchor, resolved) ?: return@use MaskTrackResult(emptyList(), TrackingEnd.WeakAnchor)
    val anchorScale = if (followSize) mask.motion.sampleAt(window.anchorMs).scale else MaskUv(1f, 1f)
    val samples = mutableListOf(MaskMotionPoint(window.anchorMs, resolved.center - mask.center, anchorScale))
    var previous = TrackingShift(0, 0)
    val span = abs(window.targetMs - window.anchorMs)
    var lastReport = SystemClock.elapsedRealtime()
    for (time in window.times()) {
        currentCoroutineContext().ensureActive()
        val frame = frames.get(time) ?: return@use MaskTrackResult(samples, TrackingEnd.DecodeFailed)
        currentCoroutineContext().ensureActive()
        val shift = (if (followSize) matcher.matchSize(frame, previous) else matcher.match(frame, previous))
            ?: return@use MaskTrackResult(samples, TrackingEnd.Unreliable)
        val center = resolved.center + MaskUv(shift.x.toFloat() / frame.width, shift.y.toFloat() / frame.height)
        val scale = MaskUv((anchorScale.x * shift.widthScale).coerceIn(.125f, 8f),
            (anchorScale.y * shift.heightScale).coerceIn(.125f, 8f))
        samples.add(MaskMotionPoint(time, center - mask.center, scale))
        previous = shift
        val now = SystemClock.elapsedRealtime()
        if (now - lastReport >= 120 || time == window.targetMs) {
            lastReport = now
            progress(abs(time - window.anchorMs).toFloat() / span, samples.size - 1)
        }
    }
    MaskTrackResult(samples, TrackingEnd.Complete)
}

private class TrackingFrames(private val decoder: MediaMetadataRetriever) {
    private var rgba = IntArray(0)
    private var pixels = ByteArray(0)
    private val params = MediaMetadataRetriever.BitmapParams().apply {
        preferredConfig = Bitmap.Config.ARGB_8888
    }

    fun get(sourceMs: Long): TrackingLuma? {
        // The retriever applies orientation and fits the display aspect inside these bounds.
        val bitmap = try {
            decoder.getScaledFrameAtTime(
                sourceMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST, AnalysisEdge, AnalysisEdge, params,
            )
        } catch (_: RuntimeException) {
            return null
        } ?: return null
        try {
            val width = bitmap.width
            val height = bitmap.height
            val count = width * height
            if (rgba.size != count) {
                rgba = IntArray(count)
                pixels = ByteArray(count)
            }
            bitmap.getPixels(rgba, 0, width, 0, 0, width, height)
            for (i in 0 until count) {
                val pixel = rgba[i]
                val r = pixel shr 16 and 255
                val g = pixel shr 8 and 255
                val b = pixel and 255
                pixels[i] = ((54 * r + 183 * g + 19 * b + 128) shr 8).toByte()
            }
            return TrackingLuma(width, height, pixels)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val AnalysisEdge = 192
    }
}
