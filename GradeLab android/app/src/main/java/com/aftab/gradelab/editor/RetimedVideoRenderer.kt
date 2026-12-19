package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.StatFs
import android.os.SystemClock
import android.view.Surface
import androidx.core.graphics.scale
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt

@UnstableApi
internal suspend fun renderRetimedPicture(
    context: Context, uri: Uri, asset: VideoAsset, picture: RetimedPicture, output: File,
    canvasFps: Double, progress: (Int) -> Unit,
): VideoAsset {
    val fps = maxOf(canvasFps, asset.exportFps).roundToInt().coerceIn(24, 60)
    val size = previewDimensions(asset.width, asset.height, 1920)
    val width = (size.width and -2).coerceAtLeast(2)
    val height = (size.height and -2).coerceAtLeast(2)
    val durationMs = (picture.endMs - picture.startMs) * picture.scale
    val durationUs = durationMs * 1_000
    val count = exportFrameAtOrAfter(durationUs, fps.toDouble()).coerceAtLeast(1)
    val bitrate = (width * height * fps / 7).coerceIn(2_000_000, 25_000_000)
    val expectedBytes = bitrate.toLong() * durationMs / 8_000
    val directory = requireNotNull(output.parentFile)
    check(StatFs(directory.absolutePath).availableBytes > expectedBytes + 64L * 1_024 * 1_024) {
        "Not enough storage to prepare the retimed picture"
    }
    val encoded = VideoAsset(picture.assetId, asset.name, durationMs, (1_000.0 / fps).roundToInt().toLong(),
        width, height, false, nominalFrameRate = fps.toDouble(), videoMime = MediaFormat.MIMETYPE_VIDEO_AVC)

    val firstUs = picture.startMs * 1_000
    val lastUs = picture.endMs * 1_000 - 1
    val times = frameTimestamps(context, uri, lastUs)
    MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(context, uri)
        FrameBitmaps(retriever, times, width, height, picture.reversed, firstUs, lastUs,
            quality = picture.quality, allowBatches = maxOf(asset.width, asset.height) <= 2_560).use { frames ->
            val info = MediaCodec.BufferInfo()
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }
            val codecName = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(format)
            val encoder = if (codecName != null) MediaCodec.createByCodecName(codecName)
            else MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = encoder.createInputSurface()
                try {
                    encoder.start()
                    val muxer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                    var track = -1
                    var samples = 0
                    try {
                        fun drain(wait: Boolean): Boolean {
                            while (true) {
                                when (val index = encoder.dequeueOutputBuffer(info, if (wait) 10_000L else 0L)) {
                                    MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                        check(track < 0)
                                        track = muxer.addTrack(encoder.outputFormat)
                                        muxer.start()
                                    }
                                    else -> if (index >= 0) {
                                        try {
                                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                                muxer.writeSampleData(track, requireNotNull(encoder.getOutputBuffer(index)), info)
                                                samples++
                                            }
                                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                                        } finally {
                                            encoder.releaseOutputBuffer(index, false)
                                        }
                                    }
                                }
                            }
                        }

                        BitmapEncoderSurface(surface, width, height).use { window ->
                            var lastProgress = -1
                            for (frame in 0L until count) {
                                currentCoroutineContext().ensureActive()
                                val pts = exportFrameTimeUs(frame, fps.toDouble())
                                val offset = pts / picture.scale
                                val source = if (picture.reversed) lastUs - offset else firstUs + offset
                                drain(false)
                                val held = picture.sourceHolds.firstOrNull { source / 1_000L in it }
                                val decoded = if (held != null) {
                                    frames.at((held.first * 1_000).coerceIn(firstUs, lastUs), FrameInterpolation.Sampling, exact = true)
                                } else frames.at(source.coerceIn(firstUs, lastUs),
                                    picture.interpolation.takeIf { picture.scale > 1 } ?: FrameInterpolation.Sampling)
                                currentCoroutineContext().ensureActive()
                                window.draw(decoded, pts)
                                val percentage = (frame * 100 / count).toInt()
                                if (percentage != lastProgress) progress(percentage)
                                lastProgress = percentage
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        encoder.signalEndOfInputStream()
                        val deadline = SystemClock.elapsedRealtime() + 10_000L
                        while (!drain(true)) {
                            currentCoroutineContext().ensureActive()
                            check(SystemClock.elapsedRealtime() < deadline) { "Timed out encoding retimed frames" }
                        }
                        check(samples > 0)
                        info.set(0, 0, durationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        muxer.writeSampleData(track, ByteBuffer.allocate(0), info)
                        muxer.stop()
                    } finally {
                        muxer.release()
                    }
                } finally {
                    surface.release()
                }
            } finally {
                encoder.release()
            }
        }
    }
    return encoded
}

/** Use real presentation times for variable-rate footage and B-frames. */
internal suspend fun frameTimestamps(context: Context, uri: Uri, throughUs: Long, fromUs: Long = 0): LongArray {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
        }
        extractor.selectTrack(track)
        if (fromUs > 0) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val times = mutableListOf<Long>()
        while (extractor.sampleTrackIndex >= 0) {
            currentCoroutineContext().ensureActive()
            val time = extractor.sampleTime
            times += time
            if (time > throughUs && extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) break
            if (!extractor.advance()) break
        }
        return times.distinct().sorted().toLongArray().also { check(it.isNotEmpty()) }
    } finally {
        extractor.release()
    }
}

private data class RetimeFrame(
    val first: Bitmap, val second: Bitmap = first, val flow: OpticalFlow? = null, val fraction: Float = 0f,
)

private class FrameBitmaps(
    private val retriever: MediaMetadataRetriever,
    private val times: LongArray,
    private val width: Int,
    private val height: Int,
    private val reversed: Boolean,
    firstUs: Long,
    lastUs: Long,
    private val quality: OpticalFlowQuality,
    allowBatches: Boolean,
) : AutoCloseable {
    private val smallest = times.indexOfFirst { it >= firstUs }.coerceAtLeast(0)
    private val largest = times.indexOfLast { it <= lastUs }.coerceAtLeast(0)
    private val lower = smallest.coerceAtMost(largest)
    private val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.ARGB_8888 }
    private val batch = LinkedHashMap<Int, Bitmap>(8, .75f, true)
    private var canBatch = allowBatches &&
        (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0) >= times.size
    private var pair = -1
    private var flow: OpticalFlow? = null
    private var firstPixels: IntArray? = null
    private var secondPixels: IntArray? = null

    fun at(time: Long, mode: FrameInterpolation, exact: Boolean = false): RetimeFrame {
        if (exact) {
            val index = times.binarySearch(time - 499L).let { if (it >= 0) it else -it - 1 }.coerceIn(lower, largest)
            return RetimeFrame(load(index))
        }
        val interpolate = mode != FrameInterpolation.Sampling
        val hit = times.binarySearch(time)
        val index = (if (hit >= 0) hit else if (reversed && !interpolate) -hit - 1 else -hit - 2).coerceIn(lower, largest)
        if (!interpolate || hit >= 0 || index == largest || time <= times[index]) return RetimeFrame(load(index))
        val first = load(index)
        val second = load(index + 1)
        val t = ((time - times[index]).toDouble() / (times[index + 1] - times[index])).toFloat()
        if (mode == FrameInterpolation.Blending) return RetimeFrame(first, second, fraction = t)
        if (pair != index) {
            val a = firstPixels ?: IntArray(width * height).also { firstPixels = it }
            val b = secondPixels ?: IntArray(width * height).also { secondPixels = it }
            first.getPixels(a, 0, width, 0, 0, width, height)
            second.getPixels(b, 0, width, 0, 0, width, height)
            flow = OpticalFlow(a, b, width, height, quality)
            pair = index
        }
        val motion = requireNotNull(flow)
        return if (motion.usable) RetimeFrame(first, second, motion, t)
        else RetimeFrame(if (t < .5f) first else second)
    }

    private fun cache(index: Int, image: Bitmap) {
        batch.put(index, image)?.recycle()
        if (batch.size > 8) batch.remove(batch.keys.first())?.recycle()
    }

    private fun load(index: Int): Bitmap {
        batch[index]?.let { return it }
        if (canBatch) {
            val first = if (reversed) (index - 3).coerceAtLeast(lower) else index
            val count = if (reversed) index - first + 1 else (largest - first + 1).coerceAtMost(4)
            val frames = runCatching { retriever.getFramesAtIndex(first, count, params) }.getOrNull()
            frames?.forEachIndexed { offset, image ->
                val i = first + offset
                if (batch.containsKey(i)) image.recycle() else cache(i, sized(image))
            }
            batch[index]?.let { return it }
            canBatch = false
        }
        val decoded = retriever.getScaledFrameAtTime(times[index], MediaMetadataRetriever.OPTION_CLOSEST, width, height, params)
            ?: error("Could not decode frame at ${times[index]} µs")
        return sized(decoded).also { cache(index, it) }
    }

    private fun sized(bitmap: Bitmap): Bitmap {
        if (bitmap.width == width && bitmap.height == height && bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        val readable = if (bitmap.config != Bitmap.Config.ARGB_8888) {
            requireNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)).also { bitmap.recycle() }
        } else bitmap
        val scaled = readable.scale(width, height)
        if (scaled !== readable) readable.recycle()
        return scaled
    }

    override fun close() {
        batch.values.forEach(Bitmap::recycle)
        batch.clear()
    }
}

@UnstableApi
private class BitmapEncoderSurface(surface: Surface, private val width: Int, private val height: Int) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var window = EGL14.EGL_NO_SURFACE
    private var context = EGL14.EGL_NO_CONTEXT
    private var program: GlProgram? = null
    private val textures = IntArray(4)
    private val uploaded = arrayOfNulls<Bitmap>(2)
    private var uploadedFlow: OpticalFlow? = null

    init {
        try {
            check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, null, 0, null, 0))
            val attrs = intArrayOf(EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8, 0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE)
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] == 1)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            window = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(context != EGL14.EGL_NO_CONTEXT && window != EGL14.EGL_NO_SURFACE)
            check(EGL14.eglMakeCurrent(display, window, window, context))
            GLES20.glViewport(0, 0, width, height)
            program = GlProgram(Vertex, RetimeMotionShader)
            requireNotNull(program).setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            textures[0] = GlUtil.createTexture(width, height, false)
            textures[1] = GlUtil.createTexture(width, height, false)
            for (index in 2..3) textures[index] = GlUtil.createTexture(1, 1, false)
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    fun draw(frame: RetimeFrame, pts: Long) {
        uploadPicture(0, frame.first)
        val flow = frame.flow
        if (frame.first !== frame.second) uploadPicture(1, frame.second)
        if (flow != null) {
            if (flow !== uploadedFlow) {
                for (index in 2..3) {
                    val field = Bitmap.createBitmap(flow.packedField(index == 3), flow.fieldWidth, flow.fieldHeight,
                        Bitmap.Config.ARGB_8888)
                    try {
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + index)
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[index])
                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, field, 0)
                    } finally {
                        field.recycle()
                    }
                }
                uploadedFlow = flow
            }
        }
        val shader = requireNotNull(program)
        shader.use()
        shader.setSamplerTexIdUniform("uFrame", textures[0], 0)
        shader.setSamplerTexIdUniform("uNext", if (frame.first === frame.second) textures[0] else textures[1], 1)
        shader.setSamplerTexIdUniform("uForward", textures[2], 2)
        shader.setSamplerTexIdUniform("uBackward", textures[3], 3)
        shader.setFloatsUniform("uFrameSize", floatArrayOf(width.toFloat(), height.toFloat()))
        shader.setFloatsUniform("uFieldSize", floatArrayOf(
            (flow?.let { it.fieldWidth * it.step } ?: 1).toFloat(),
            (flow?.let { it.fieldHeight * it.step } ?: 1).toFloat(),
        ))
        shader.setFloatUniform("uTime", if (frame.first === frame.second) -1f else frame.fraction)
        shader.setFloatUniform("uMotionEnabled", if (flow != null) 1f else 0f)
        shader.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
        check(EGLExt.eglPresentationTimeANDROID(display, window, pts * 1_000))
        check(EGL14.eglSwapBuffers(display, window))
    }

    private fun uploadPicture(index: Int, bitmap: Bitmap) {
        if (uploaded[index] === bitmap) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + index)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[index])
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        uploaded[index] = bitmap
    }

    override fun close() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        try {
            program?.delete()
            for (texture in textures) if (texture != 0) GlUtil.deleteTexture(texture)
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            EGL14.eglReleaseThread()
        }
    }

    private companion object {
        const val Vertex = """
            attribute vec4 aPosition;
            varying vec2 vCoordinate;
            void main() {
                gl_Position = aPosition;
                vCoordinate = vec2((aPosition.x + 1.0) * 0.5, (1.0 - aPosition.y) * 0.5);
            }
        """

    }
}
