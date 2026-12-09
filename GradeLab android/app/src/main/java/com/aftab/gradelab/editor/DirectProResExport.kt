package com.aftab.gradelab.editor

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.metrics.LogSessionId
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.effect.DefaultVideoFrameProcessor
import androidx.media3.muxer.BufferInfo
import androidx.media3.muxer.Muxer
import androidx.media3.muxer.MuxerException
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Uses Media3's normal render and audio scheduler with an RGB texture output and a MOV muxer. */
@OptIn(ExperimentalApi::class)
@UnstableApi
internal class DirectProResExport(
    private val settings: ExportSettings.Video,
    private val durationUs: Long,
    private val active: () -> Boolean,
) {
    private val profile = if (settings.codec == VideoCodec.ProRes422HQ) ProResProfile.HQ else ProResProfile.Standard
    private val color = when (settings.color) {
        VideoColor.Hlg -> ProResColor.Hlg
        VideoColor.Hdr10 -> ProResColor.Pq
        VideoColor.Sdr -> ProResColor.Rec709
    }

    private data class Packet(val timeUs: Long, val bytes: ByteArray)
    private val packets = ArrayBlockingQueue<Packet>(5)
    private var nativeEncoder = 0L
    private var lastFrame = Long.MIN_VALUE
    @Volatile private var ended = false
    @Volatile private var closed = false

    fun configure(builder: Transformer.Builder, audioFactory: Codec.EncoderFactory) {
        check(ProResEncoder.isAvailable) { "The ProRes library could not be loaded" }
        builder.setPortraitEncodingEnabled(true)
            .setVideoMimeType(ProResMime)
            .setVideoFrameProcessorFactory(DefaultVideoFrameProcessor.Factory.Builder().setTextureOutput(
                { producer, texture, timeUs, _ ->
                    try {
                        if (active() && !closed && timeUs > lastFrame) {
                            check(texture.width == settings.size.width && texture.height == settings.size.height)
                            if (nativeEncoder == 0L) {
                                nativeEncoder = ProResFrames.openEncoder(texture.width, texture.height, settings.fps,
                                    profile.ordinal, color.ordinal)
                            }
                            val data = ProResFrames.encodeFramebuffer(nativeEncoder, timeUs)
                            lastFrame = timeUs
                            val packet = Packet(timeUs, data)
                            // Bound RAM even if the file is slow. Media3 drains audio and video
                            // on its worker while the GL thread is making the next picture.
                            var attempts = 0
                            var queued = false
                            while (!queued && active() && !closed && attempts++ < 100) {
                                queued = packets.offer(packet, 100, TimeUnit.MILLISECONDS)
                            }
                            check(queued || !active() || closed) { "ProRes output stopped accepting frames" }
                        }
                    } catch (error: Exception) {
                        throw VideoFrameProcessingException(error, timeUs)
                    } finally {
                        producer.releaseOutputTexture(timeUs)
                    }
                }, 1,
            ).build())
            .setEncoderFactory(object : Codec.EncoderFactory by audioFactory {
                override fun videoNeedsEncoding() = true

                override fun createForVideoEncoding(format: Format, logSessionId: LogSessionId?): Codec =
                    TextureEncoder(format.buildUpon().setSampleMimeType(ProResMime).setFrameRate(settings.fps.toFloat()).build())
            })
            .setMuxerFactory(object : Muxer.Factory {
                override fun create(path: String): Muxer = ProResMuxer(ProResMovie(path, settings.fastStart, durationUs))
                override fun getSupportedSampleMimeTypes(trackType: Int): ImmutableList<String> = when (trackType) {
                    C.TRACK_TYPE_VIDEO -> ImmutableList.of(ProResMime)
                    C.TRACK_TYPE_AUDIO -> ImmutableList.of(MimeTypes.AUDIO_AAC)
                    else -> ImmutableList.of()
                }
            })
    }

    private inner class TextureEncoder(private val format: Format) : Codec {
        // Texture output ignores the surface. Media3 still uses it to describe the encoder format.
        private val unusedTexture = SurfaceTexture(false)
        private val placeholder = Surface(unusedTexture)
        private val info = MediaCodec.BufferInfo()
        private var current: ByteBuffer? = null

        override fun getName() = "GradeLab ProRes"
        override fun getConfigurationFormat() = format
        override fun getInputFormat() = format
        override fun getOutputFormat() = format
        override fun getInputSurface() = placeholder
        override fun maybeDequeueInputBuffer(inputBuffer: DecoderInputBuffer) = false
        override fun queueInputBuffer(inputBuffer: DecoderInputBuffer) = error("Texture encoder has no byte input")
        override fun signalEndOfInputStream() { ended = true }
        override fun isEnded() = ended && packets.isEmpty() && current == null

        override fun getOutputBuffer(): ByteBuffer? {
            if (current == null) {
                val packet = packets.poll() ?: return null
                current = ByteBuffer.wrap(packet.bytes)
                info.set(0, packet.bytes.size, packet.timeUs, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            }
            return current
        }

        override fun getOutputBufferInfo() = info.takeIf { current != null }
        override fun releaseOutputBuffer(render: Boolean) { current = null }
        override fun releaseOutputBuffer(renderPresentationTimeUs: Long) { current = null }

        override fun release() {
            closed = true
            placeholder.release()
            unusedTexture.release()
            packets.clear()
            if (nativeEncoder != 0L) {
                ProResFrames.closeEncoder(nativeEncoder)
                nativeEncoder = 0L
            }
        }
    }

    private inner class ProResMuxer(private val movie: ProResMovie) : Muxer {
        override fun addTrack(format: Format): Int = operation {
            if (format.sampleMimeType == ProResMime) {
                movie.video(format.width, format.height, settings.fps, profile, color, format.rotationDegrees)
            } else {
                require(format.sampleMimeType == MimeTypes.AUDIO_AAC)
                movie.audio(format.sampleRate, format.channelCount, format.initializationData.first())
            }
        }

        override fun writeSampleData(trackId: Int, byteBuffer: ByteBuffer, bufferInfo: BufferInfo) = operation {
            if (bufferInfo.size > 0) {
                val bytes = ByteArray(bufferInfo.size)
                byteBuffer.duplicate().get(bytes)
                movie.write(trackId, bytes, bufferInfo.presentationTimeUs, bufferInfo.flags and C.BUFFER_FLAG_KEY_FRAME != 0)
            }
        }

        override fun addMetadataEntry(metadataEntry: Metadata.Entry) = Unit
        override fun close() = operation { movie.close() }

        private inline fun <T> operation(write: () -> T): T = try {
            write()
        } catch (error: Exception) {
            throw MuxerException("Could not write ProRes MOV", error)
        }
    }
}
