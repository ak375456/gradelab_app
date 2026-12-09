package com.aftab.gradelab.camera

import android.graphics.ImageFormat
import android.hardware.DataSpace
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.aftab.gradelab.editor.ProResColor
import com.aftab.gradelab.editor.ProResFrames
import com.aftab.gradelab.editor.ProResMovie
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

/** Encodes the original Camera2 surface and the exact audio sampled by the meter. */
internal class CameraRecording(
    private val file: File,
    private val format: CameraVideoFormat,
    quality: CameraQuality,
    private val rotation: Int,
    private val withAudio: Boolean,
    private val byteLimit: Long,
    private val meter: (CameraMicReading?) -> Unit,
    private val interrupted: (CameraError) -> Unit,
) {
    private val video: MediaCodec?
    private val images: ImageReader?
    private val profile = format.codec.proRes
    private val color = if (format.profile == CameraProfile.P3) ProResColor.P3 else ProResColor.Rec709
    val surface: Surface
    private var thread: Thread? = null
    @Volatile private var stopping = false
    @Volatile private var saved = false

    init {
        if (profile != null) {
            video = null
            images = ImageReader.newInstance(format.width, format.height, ImageFormat.YUV_420_888, 4)
            surface = images.surface
        } else {
            images = null
            val spec = format.encoderFormat(quality)
            val name = MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(spec)
                ?: error("No encoder supports the selected camera format")
            val encoder = MediaCodec.createByCodecName(name)
            var inputSurface: Surface? = null
            try {
                encoder.configure(spec, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = encoder.createInputSurface()
                encoder.start()
                surface = inputSurface
                video = encoder
            } catch (error: Exception) {
                encoder.release()
                inputSurface?.release()
                throw error
            }
        }
    }

    fun start() {
        check(thread == null)
        thread = Thread(::encode, "GradeLabCameraEncode").also { it.start() }
    }

    fun stop(): Boolean {
        stopping = true
        val worker = thread
        if (worker == null) {
            releaseVideo()
            return false
        }
        worker.join(4_500)
        return !worker.isAlive && saved
    }

    private fun releaseVideo() {
        video?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
            surface.release()
        }
        images?.close()
    }

    private fun encode() {
        val startedUs = SystemClock.elapsedRealtimeNanos() / 1_000
        var input: CameraAudioInput? = null
        var audio: MediaCodec? = null
        try {
            input = if (withAudio) CameraAudioInput.open() ?: error("Could not open the recording microphone") else null
            if (input != null) audio = createAudioEncoder(input)
            if (profile != null) {
                val encoder = ProResFrames.openEncoder(format.width, format.height, format.fps.toDouble(),
                    profile.ordinal, color.ordinal)
                try {
                    val hasVideo = ProResMovie(file.path, fastStart = false).use { movie ->
                        val track = movie.video(format.width, format.height, format.fps.toDouble(), profile, color, rotation)
                        val output = RecordingOutput(null, movie, audio != null, startedUs, track)
                        drain(output, input, audio, encoder)
                        output.hasVideo
                    }
                    saved = hasVideo && file.length() > 0
                } finally {
                    ProResFrames.closeEncoder(encoder)
                }
            } else {
                val multiplexer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    multiplexer.setOrientationHint(rotation)
                    val output = RecordingOutput(multiplexer, null, audio != null, startedUs)
                    drain(output, input, audio)
                    if (output.started) {
                        multiplexer.stop()
                        saved = output.hasVideo && file.length() > 0
                    }
                } finally {
                    multiplexer.release()
                }
            }
        } catch (error: Exception) {
            Log.w("GradeLabCamera", "Camera encoding failed", error)
            interrupted(CameraError.Recording)
        } finally {
            input?.close()
            audio?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            releaseVideo()
            if (!saved) file.delete()
            meter(null)
        }
    }

    private fun drain(output: RecordingOutput, input: CameraAudioInput?, audio: MediaCodec?, encoder: Long = 0L) {
        val videoInfo = MediaCodec.BufferInfo()
        val audioInfo = MediaCodec.BufferInfo()
        val pcm = ByteBuffer.allocateDirect(16_384)
        var audioBuffer = -1
        var videoDone = false
        var audioDone = audio == null
        var stopAt = 0L
        var nextMeter = 0L
        while (!videoDone || !audioDone) {
            val now = SystemClock.elapsedRealtime()
            if (stopping && stopAt == 0L) {
                stopAt = now + 3_500
                video?.signalEndOfInputStream()
            }
            if (stopAt != 0L && now >= stopAt) break
            if (!videoDone) {
                videoDone = if (video != null) output.drain(video, videoInfo, picture = true) else {
                    val image = requireNotNull(images).acquireNextImage()
                    if (image == null) stopAt != 0L else {
                        image.use {
                            require(it.width == format.width && it.height == format.height && it.planes.size == 3)
                            val time = it.timestamp / 1_000
                            val (y, u, v) = it.planes
                            val fullRange = android.os.Build.VERSION.SDK_INT >= 33 &&
                                DataSpace.getRange(it.dataSpace) == DataSpace.RANGE_FULL
                            val data = ProResFrames.encodeCameraYuv(encoder, y.buffer.slice(), u.buffer.slice(), v.buffer.slice(),
                                y.rowStride, u.rowStride, v.rowStride, y.pixelStride, u.pixelStride, v.pixelStride,
                                time, fullRange)
                            output.sample(ByteBuffer.wrap(data), true, time, data.size, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        }
                        false
                    }
                }
            }
            if (audio != null && input != null && !audioDone) {
                audioDone = output.drain(audio, audioInfo, picture = false)
                if (!audioDone && audioBuffer != AudioEndQueued) {
                    if (audioBuffer < 0) audioBuffer = audio.dequeueInputBuffer(0)
                    if (audioBuffer >= 0) {
                        if (stopAt != 0L) {
                            audio.queueInputBuffer(audioBuffer, 0, 0, input.positionUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            audioBuffer = AudioEndQueued
                        } else {
                            val target = requireNotNull(audio.getInputBuffer(audioBuffer))
                            val bytes = input.read(pcm, target.capacity())
                            if (bytes > 0) {
                                val frames = bytes / (input.channels * 2)
                                val timeUs = input.positionUs() - frames * 1_000_000L / input.rate
                                target.clear()
                                pcm.position(0).limit(bytes)
                                target.put(pcm)
                                audio.queueInputBuffer(audioBuffer, 0, bytes, timeUs, 0)
                                audioBuffer = -1
                            }
                        }
                    }
                }
                if (now >= nextMeter) {
                    meter(input.reading())
                    nextMeter = now + 90
                }
            }
            if (stopAt == 0L && output.encodedBytes >= byteLimit) {
                stopping = true
                interrupted(CameraError.Storage)
            }
            SystemClock.sleep(4)
        }
    }

    private class RecordingOutput(
        private val muxer: MediaMuxer?, private val movie: ProResMovie?,
        private val withAudio: Boolean, private val startedUs: Long, private var videoTrack: Int = -1,
    ) {
        private var audioTrack = -1
        private var cameraZero: Long? = null
        private var timelineZero = startedUs
        private val pending = ArrayDeque<Sample>()
        private var pendingBytes = 0L
        var started = videoTrack >= 0 && !withAudio
            private set
        var hasVideo = false
            private set
        var encodedBytes = 0L
            private set

        fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo, picture: Boolean): Boolean {
            while (true) {
                when (val index = codec.dequeueOutputBuffer(info, 0)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        val track = if (movie != null) {
                            val csd = requireNotNull(format.getByteBuffer("csd-0")).duplicate()
                            movie.audio(format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), ByteArray(csd.remaining()).also(csd::get))
                        } else requireNotNull(muxer).addTrack(format)
                        if (picture) videoTrack = track else audioTrack = track
                        if (!started && videoTrack >= 0 && (!withAudio || audioTrack >= 0)) {
                            muxer?.start()
                            started = true
                            flush()
                        }
                    }
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val data = requireNotNull(codec.getOutputBuffer(index))
                                data.position(info.offset).limit(info.offset + info.size)
                                sample(data, picture, info.presentationTimeUs, info.size, info.flags)
                            }
                        } finally {
                            codec.releaseOutputBuffer(index, false)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                    }
                }
            }
        }

        fun sample(data: ByteBuffer, picture: Boolean, time: Long, size: Int, flags: Int) {
            if (picture && cameraZero == null) {
                cameraZero = time
                if (abs(time - startedUs) < 2_000_000L) timelineZero = time
            }
            encodedBytes += size
            if (started && cameraZero != null) {
                flush()
                write(data, picture, time, size, flags)
            } else {
                pendingBytes += size
                check(pendingBytes <= 24L * 1024 * 1024) { "Camera tracks did not start together" }
                pending += Sample(ByteArray(size).also(data::get), picture, time, flags)
            }
        }

        private fun flush() {
            if (cameraZero == null) return
            while (pending.isNotEmpty()) {
                val sample = pending.removeFirst()
                write(ByteBuffer.wrap(sample.bytes), sample.picture, sample.time, sample.bytes.size, sample.flags)
            }
            pendingBytes = 0
        }

        private fun write(data: ByteBuffer, picture: Boolean, time: Long, size: Int, flags: Int) {
            val position = time - if (picture) requireNotNull(cameraZero) else timelineZero
            if (position < 0) return
            val info = MediaCodec.BufferInfo().apply { set(data.position(), size, position, flags) }
            val track = if (picture) videoTrack else audioTrack
            if (movie != null) {
                val bytes = if (data.hasArray() && data.arrayOffset() == 0 && data.position() == 0 &&
                    data.array().size == size) data.array() else ByteArray(size).also(data::get)
                movie.write(track, bytes, position, flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
            } else requireNotNull(muxer).writeSampleData(track, data, info)
            if (picture) hasVideo = true
        }

        private data class Sample(val bytes: ByteArray, val picture: Boolean, val time: Long, val flags: Int)
    }

    private companion object {
        const val AudioEndQueued = -10_000

        fun createAudioEncoder(input: CameraAudioInput): MediaCodec {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, input.rate, input.channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, if (input.channels == 2) 192_000 else 128_000)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            try {
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                encoder.start()
                return encoder
            } catch (error: RuntimeException) {
                encoder.release()
                throw error
            }
        }
    }
}
