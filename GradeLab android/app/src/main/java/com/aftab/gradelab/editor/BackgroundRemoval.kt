package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.nio.FloatBuffer
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

internal enum class CutoutMode { People, Lasso, Chroma }

internal data class BackgroundRemoval(
    val mode: CutoutMode = CutoutMode.Chroma,
    val hue: Float = 1f / 3,
    val tolerance: Float = .35f,
    val feather: Float = .25f,
    val refine: Float = 0f,
    val lasso: LocalMask? = null,
    val analysis: String? = null,
    val corrections: List<CutoutLassoCorrection> = emptyList(),
    val strokes: List<CutoutStroke> = emptyList(),
    val trackingLostMs: Long? = null,
    val inverted: Boolean = false,
    val smoothness: Float = .25f,
    val spill: Float = .35f,
    val keyRgb: Int? = null, // Missing on legacy hue-only keys.
    val showMatte: Boolean = false, // Applied to a display copy only.
) {
    val hasTracking get() = trackingLostMs != null || (lasso?.motion?.points?.size ?: 0) > 1 ||
        corrections.any { it.mask.motion.points.size > 1 }

    fun withoutTracking() = copy(
        lasso = lasso?.copy(motion = MaskMotion()),
        corrections = corrections.map { it.copy(mask = it.mask.copy(motion = MaskMotion())) },
        trackingLostMs = null,
    )

    fun correctionAt(sourceMs: Long) = corrections.lastOrNull { it.sourceMs <= sourceMs }
    fun outlineAt(sourceMs: Long) = correctionAt(sourceMs)?.mask ?: lasso

    fun correctOutline(sourceMs: Long, mask: LocalMask, reversed: Boolean = false): BackgroundRemoval {
        val start = if (reversed) correctionAt(sourceMs)?.sourceMs ?: 0L else sourceMs
        val restore = if (reversed && corrections.none { it.sourceMs == sourceMs + 1 }) {
            outlineAt(sourceMs + 1)?.let { CutoutLassoCorrection(sourceMs + 1, it) }
        } else null
        val updated = corrections.filterNot { it.sourceMs == start } + listOfNotNull(CutoutLassoCorrection(start, mask), restore)
        return copy(corrections = updated.sortedBy { it.sourceMs }, trackingLostMs = null)
    }
}

internal data class CutoutLassoCorrection(val sourceMs: Long, val mask: LocalMask)

internal const val CutoutEdge = 128
private const val Pixels = CutoutEdge * CutoutEdge
internal class CutoutStore(context: Context) {
    private val directory = File(context.noBackupFilesDir, "background-mattes")
    private val cache = object : LinkedHashMap<Pair<String, Int>, CutoutFrame>(12, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Int>, CutoutFrame>?) = size > 12
    }
    private val headers = android.util.LruCache<String, MatteIndex>(4)

    @Synchronized
    fun frame(id: String, time: Long): CutoutFrame? {
        if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return null
        val file = File(directory, "$id.mask")
        return runCatching {
            val header = headers.get(id) ?: MatteIndex.open(file).also { headers.put(id, it) }
            val index = header.indexAt(time)
            val key = id to index
            cache[key] ?: header.read(file, id, index).also { cache[key] = it }
        }.getOrNull()
    }

    suspend fun analyze(
        context: Context, uri: Uri?, photo: Bitmap?, start: Long, end: Long, asset: VideoAsset?,
        progress: (Int) -> Unit,
    ): String {
        val id = UUID.randomUUID().toString()
        check(directory.isDirectory || directory.mkdirs())
        val pending = File(directory, "$id.pending")
        val (width, height) = previewDimensions(photo?.width ?: requireNotNull(asset).width,
            photo?.height ?: requireNotNull(asset).height, MatteEdge)
        val times = if (photo != null) longArrayOf(0L) else {
            val all = frameTimestamps(context, requireNotNull(uri), end * 1000 - 1, start * 1000)
            all.filter { it in start * 1000 until end * 1000 }.toLongArray()
                .let { it.takeIf { samples -> samples.isNotEmpty() } ?: longArrayOf(closestDepthTime(all, start * 1000)) }
        }
        val mode = if (photo == null) SelfieSegmenterOptions.STREAM_MODE else SelfieSegmenterOptions.SINGLE_IMAGE_MODE
        var usePeople: Boolean? = null
        var objects: SubjectSegmenter? = null
        var offline = false
        var previous: ByteArray? = null
        var found = false
        val segmenter = Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(mode).build())
        try {
            MatteIndex.write(pending, width, height, times) { append ->
                var index = 0
                var lastPercent = -1
                fun process(bitmap: Bitmap) {
                    val people = if (usePeople == false) null else {
                        val result = Tasks.await(segmenter.process(InputImage.fromBitmap(bitmap, 0)), 30, TimeUnit.SECONDS)
                        sampleConfidence(result.buffer.asFloatBuffer(), result.width, result.height, width, height)
                    }
                    // Tiny false positives from the selfie model can otherwise lock the
                    // entire video to a few pixels of a car or another non-person object.
                    if (usePeople == null) usePeople = people?.hasConfidentPerson() == true
                    val coverage = if (usePeople == true) requireNotNull(people) else {
                        val subject = if (offline) null else try {
                            val client = objects ?: SubjectSegmentation.getClient(
                                SubjectSegmenterOptions.Builder().enableForegroundConfidenceMask().build()
                            ).also { objects = it }
                            val result = Tasks.await(client.process(InputImage.fromBitmap(bitmap, 0)), 30, TimeUnit.SECONDS)
                            result.foregroundConfidenceMask?.let { sampleConfidence(it, bitmap.width, bitmap.height, width, height) }
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            // Play services may still be downloading the optional subject module.
                            android.util.Log.i("Cutout", "Using local foreground estimation", error)
                            offline = true
                            null
                        }
                        if (subject != null && subject.hasSubject()) subject else {
                            val small = Bitmap.createScaledBitmap(bitmap, CutoutEdge, CutoutEdge, true)
                            val pixels = IntArray(Pixels)
                            small.getPixels(pixels, 0, CutoutEdge, 0, 0, CutoutEdge, CutoutEdge)
                            if (small !== bitmap) small.recycle()
                            val coarse = subjectMatte(pixels, previous).also { previous = it }
                            refineSubject(coarse, pixels, bitmap, width, height)
                        }
                    }
                    if (!found) found = coverage.hasSubject()
                    append(coverage)
                    val percent = ++index * 100 / times.size
                    if (percent != lastPercent) progress(percent)
                    lastPercent = percent
                }
                if (photo != null) {
                    val scaled = Bitmap.createScaledBitmap(photo, width, height, true)
                    try { process(scaled) } finally { if (scaled !== photo) scaled.recycle() }
                } else {
                    val video = requireNotNull(uri)
                    decodeRelightFrames(context, video, DepthSize(width, height), times.size, 0,
                        beforeSample = { currentCoroutineContext().ensureActive() }, requestedUs = times) { process(it) }
                    if (index < times.size) MediaMetadataRetriever().use { reader ->
                        reader.setDataSource(context, video)
                        while (index < times.size) {
                            currentCoroutineContext().ensureActive()
                            val frame = checkNotNull(reader.getScaledFrameAtTime(times[index],
                                MediaMetadataRetriever.OPTION_CLOSEST, width, height))
                            try { process(frame) } finally { frame.recycle() }
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            check(found) { "No clear subject" }
            check(pending.renameTo(File(directory, "$id.mask")))
            return id
        } finally {
            objects?.close()
            segmenter.close()
            pending.delete()
        }
    }
}

internal fun GradeSettings.withCutoutMatte(show: Boolean): GradeSettings =
    if (show && cutout != null) copy(cutout = cutout.copy(showMatte = true)) else this

private fun sampleConfidence(probabilities: FloatBuffer, width: Int, height: Int, w: Int, h: Int) =
    ByteArray(w * h) { p ->
        val x = ((p % w + .5f) * width / w - .5f).coerceIn(0f, width - 1f)
        val y = ((p / w + .5f) * height / h - .5f).coerceIn(0f, height - 1f)
        val left = x.toInt()
        val right = minOf(width - 1, left + 1)
        fun row(start: Int): Float {
            val a = probabilities.get(start + left)
            return a + (probabilities.get(start + right) - a) * (x - left)
        }
        val top = row(y.toInt() * width)
        val bottom = row(minOf(height - 1, y.toInt() + 1) * width)
        ((top + (bottom - top) * (y - y.toInt())).coerceIn(0f, 1f) * 255f).roundToInt().toByte()
    }

// Joint upsampling keeps the offline matte boundary on the full-resolution color edge.
private fun refineSubject(mask: ByteArray, coarse: IntArray, frame: Bitmap, width: Int, height: Int): ByteArray {
    val scaled = Bitmap.createScaledBitmap(frame, width, height, true)
    val colors = IntArray(width * height)
    scaled.getPixels(colors, 0, width, 0, 0, width, height)
    if (scaled !== frame) scaled.recycle()
    return ByteArray(colors.size) { i ->
        val x = ((i % width + .5f) * CutoutEdge / width - .5f).coerceIn(0f, CutoutEdge - 1f)
        val y = ((i / width + .5f) * CutoutEdge / height - .5f).coerceIn(0f, CutoutEdge - 1f)
        val top = y.toInt() * CutoutEdge
        val bottom = minOf(top + CutoutEdge, mask.size - CutoutEdge)
        val left = x.toInt()
        val right = minOf(left + 1, CutoutEdge - 1)
        val value = mask[top + left]
        if (value == mask[bottom + left] && value == mask[top + right] && value == mask[bottom + right]) {
            return@ByteArray value
        }
        var sum = 0f
        var weight = 0f
        for (row in y.toInt()..minOf(y.toInt() + 1, CutoutEdge - 1)) {
            for (col in x.toInt()..minOf(x.toInt() + 1, CutoutEdge - 1)) {
                val at = row * CutoutEdge + col
                val a = colors[i]
                val b = coarse[at]
                val dr = (a ushr 16 and 255) - (b ushr 16 and 255)
                val dg = (a ushr 8 and 255) - (b ushr 8 and 255)
                val db = (a and 255) - (b and 255)
                val w = (1f - kotlin.math.abs(x - col)) * (1f - kotlin.math.abs(y - row)) /
                    (576f + dr * dr + dg * dg + db * db)
                sum += (mask[at].toInt() and 255) * w
                weight += w
            }
        }
        (sum / weight).roundToInt().toByte()
    }
}
