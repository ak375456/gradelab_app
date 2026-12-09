package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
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
) {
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
private const val HeaderSize = 24L
private const val Magic = 0x474C4231
private const val MaxFrames = 1200

internal data class CutoutFrame(val id: String, val index: Int, val coverage: ByteArray)

internal class CutoutStore(context: Context) {
    private val directory = File(context.noBackupFilesDir, "background-mattes")
    private val cache = object : LinkedHashMap<Pair<String, Int>, CutoutFrame>(12, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Int>, CutoutFrame>?) = size > 12
    }
    private val headers = mutableMapOf<String, Triple<Long, Long, Int>>()

    @Synchronized
    fun frame(id: String, time: Long): CutoutFrame? {
        if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) return null
        val file = File(directory, "$id.mask")
        val header = headers[id] ?: runCatching {
            RandomAccessFile(file, "r").use { data ->
                require(data.readInt() == Magic)
                val start = data.readLong()
                val step = data.readLong()
                val count = data.readInt()
                require(start >= 0 && step > 0 && count in 1..MaxFrames && data.length() == HeaderSize + count * Pixels)
                Triple(start, step, count).also { headers[id] = it }
            }
        }.getOrNull() ?: return null
        val (start, step, count) = header
        val index = ((time - start + step / 2) / step).coerceIn(0, count - 1L).toInt()
        val key = id to index
        return cache[key] ?: runCatching {
            RandomAccessFile(file, "r").use { data ->
                data.seek(HeaderSize + index * Pixels)
                CutoutFrame(id, index, ByteArray(Pixels).also(data::readFully)).also { cache[key] = it }
            }
        }.getOrNull()
    }

    suspend fun analyze(
        context: Context, uri: Uri?, photo: Bitmap?, start: Long, end: Long, progress: (Int) -> Unit,
    ): String {
        val id = UUID.randomUUID().toString()
        check(directory.isDirectory || directory.mkdirs())
        val pending = File(directory, "$id.pending")
        val step = maxOf(100L, (end - start) / (MaxFrames - 1L) + 1L)
        val count = if (photo != null) 1 else ((end - start - 1).coerceAtLeast(0) / step + 1).toInt()
        val mode = if (photo == null) SelfieSegmenterOptions.STREAM_MODE else SelfieSegmenterOptions.SINGLE_IMAGE_MODE
        val segmenter = Segmentation.getClient(SelfieSegmenterOptions.Builder().setDetectorMode(mode).enableRawSizeMask().build())
        try {
            MediaMetadataRetriever().use { reader ->
                if (photo == null) reader.setDataSource(context, requireNotNull(uri))
                RandomAccessFile(pending, "rw").use { data ->
                    data.writeInt(Magic)
                    data.writeLong(start)
                    data.writeLong(step)
                    data.writeInt(count)
                    for (index in 0 until count) {
                        currentCoroutineContext().ensureActive()
                        val bitmap = photo ?: checkNotNull(reader.getScaledFrameAtTime(
                            (start + index * step) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST, 512, 512,
                        ))
                        try {
                            val result = Tasks.await(segmenter.process(InputImage.fromBitmap(bitmap, 0)), 30, TimeUnit.SECONDS)
                            val probabilities = result.buffer.asFloatBuffer()
                            val width = result.width
                            val height = result.height
                            val coverage = ByteArray(Pixels) { p ->
                                val x = ((p % CutoutEdge + .5f) * width / CutoutEdge).toInt()
                                val y = ((p / CutoutEdge + .5f) * height / CutoutEdge).toInt()
                                (probabilities.get(y * width + x).coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                            }
                            data.write(coverage)
                        } finally {
                            if (photo == null) bitmap.recycle()
                        }
                        progress((index + 1) * 100 / count)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            check(pending.renameTo(File(directory, "$id.mask")))
            return id
        } finally {
            segmenter.close()
            pending.delete()
        }
    }
}
