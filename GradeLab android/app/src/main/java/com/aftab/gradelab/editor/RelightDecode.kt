package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Use presentation times, including B-frames and variable rates, rather than assuming a fixed fps. */
internal fun closestDepthTime(times: LongArray, target: Long): Long {
    val index = times.binarySearch(target)
    if (index >= 0) return times[index]
    val next = -index - 1
    if (next == 0) return times.first()
    if (next == times.size) return times.last()
    return if (target - times[next - 1] <= times[next] - target) times[next - 1] else times[next]
}

/**
 * Decode dense samples in one pass. The callback borrows one reusable bitmap.
 * A sparse timeline or unsupported decoder falls back to the retriever at the
 * first unwritten sample. Errors in the consumer must still fail the analysis.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun decodeRelightFrames(
    context: Context, uri: Uri, size: DepthSize, count: Int, stepMs: Long, startMs: Long = 0,
    beforeSample: suspend () -> Unit, requestedUs: LongArray? = null, consume: suspend (Bitmap) -> Unit,
) {
    if (count < 3 || stepMs > 500L) return
    // EGL is thread-local, including when thermal protection suspends this job.
    Executors.newSingleThreadExecutor { Thread(it, "Relight decode") }.asCoroutineDispatcher().use { dispatcher ->
        withContext(dispatcher) {
            val decoder = try {
                val times = requestedUs ?: frameTimestamps(context, uri, (startMs + (count - 1) * stepMs) * 1000, startMs * 1000)
                if (times.size > count * 16) return@withContext
                DepthDecoder(context, uri, size, times)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("Relight", "Using individual frame reads", error)
                return@withContext
            }
            decoder.use {
                repeat(count) { index ->
                    beforeSample()
                    val frame = try {
                        decoder.read(requestedUs?.get(index) ?: ((startMs + index * stepMs) * 1000))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.w("Relight", "Resuming with individual frame reads at sample $index", error)
                        return@withContext
                    }
                    consume(frame)
                }
            }
        }
    }
}

@UnstableApi
private class DepthDecoder(
    context: Context, uri: Uri, private val size: DepthSize, private val times: LongArray,
) : AutoCloseable {
    private val extractor = MediaExtractor()
    private var egl: PhotoContext? = null
    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var program: GlProgram? = null
    private var codec: MediaCodec? = null
    private val ready = Semaphore(0)
    private val transform = FloatArray(16)
    private val info = MediaCodec.BufferInfo()
    private val pixels = ByteBuffer.allocateDirect(size.width * size.height * 4)
    private val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    private var inputEnded = false
    private var lastTimeUs = Long.MIN_VALUE

    init {
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }
            val format = extractor.getTrackFormat(track)
            // Preserve the platform's existing tone mapping for HDR sources.
            val transfer = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0)
            require(transfer != MediaFormat.COLOR_TRANSFER_HLG && transfer != MediaFormat.COLOR_TRANSFER_ST2084)
            extractor.selectTrack(track)
            if (times.first() > 0) extractor.seekTo(times.first(), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            egl = PhotoContext(maxOf(size.width, size.height))
            val id = GlUtil.createExternalTexture()
            texture = SurfaceTexture(id).apply {
                setOnFrameAvailableListener({ ready.release() }, Handler(Looper.getMainLooper()))
            }
            surface = Surface(texture)
            program = GlProgram(Vertex, Fragment).apply {
                setBufferAttribute("position", GlUtil.getNormalizedCoordinateBounds(), 4)
                setSamplerTexIdUniform("source", id, 0)
            }
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format)
            val decoder = if (name != null) MediaCodec.createByCodecName(name)
                else MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            decoder.configure(format, surface, null, 0)
            decoder.start()
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    suspend fun read(requestUs: Long): Bitmap {
        val target = closestDepthTime(times, requestUs)
        if (target == lastTimeUs) return bitmap
        val decoder = requireNotNull(codec)
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (SystemClock.elapsedRealtime() < deadline) {
            currentCoroutineContext().ensureActive()
            if (!inputEnded) {
                val slot = decoder.dequeueInputBuffer(0)
                if (slot >= 0) {
                    val length = extractor.readSampleData(requireNotNull(decoder.getInputBuffer(slot)), 0)
                    if (length < 0) {
                        decoder.queueInputBuffer(slot, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputEnded = true
                    } else {
                        decoder.queueInputBuffer(slot, 0, length, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val output = decoder.dequeueOutputBuffer(info, 2000)
            if (output < 0) continue
            val use = info.size > 0 && info.presentationTimeUs >= target
            decoder.releaseOutputBuffer(output, use)
            if (use) {
                check(info.presentationTimeUs == target && ready.tryAcquire(1, TimeUnit.SECONDS))
                lastTimeUs = target
                return draw()
            }
            check(info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0)
        }
        error("Timed out decoding Relight sample")
    }

    private fun draw(): Bitmap {
        requireNotNull(texture).apply {
            updateTexImage()
            getTransformMatrix(transform)
        }
        requireNotNull(program).apply {
            use()
            setFloatsUniform("matrix", transform)
            bindAttributesAndUniforms()
        }
        GLES20.glViewport(0, 0, size.width, size.height)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        pixels.clear()
        GLES20.glReadPixels(0, 0, size.width, size.height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        GlUtil.checkGlError()
        pixels.rewind()
        bitmap.copyPixelsFromBuffer(pixels)
        return bitmap
    }

    override fun close() {
        try {
            codec?.release()
        } finally {
            extractor.release()
            surface?.release()
            texture?.release()
            bitmap.recycle()
            egl?.close()
        }
    }

    private companion object {
        const val Vertex = """
            attribute vec4 position;
            uniform mat4 matrix;
            varying vec2 uv;
            void main() {
                gl_Position = position;
                // glReadPixels starts at the bottom, Bitmap starts at the top.
                vec2 upright = vec2(position.x, -position.y) * 0.5 + 0.5;
                uv = (matrix * vec4(upright, 0.0, 1.0)).xy;
            }
        """
        const val Fragment = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES source;
            varying vec2 uv;
            void main() {
                gl_FragColor = texture2D(source, uv);
            }
        """
    }
}
