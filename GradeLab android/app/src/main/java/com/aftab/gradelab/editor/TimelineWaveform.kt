package com.aftab.gradelab.editor

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

internal const val WaveformChunkMs = 8_000L
internal const val WaveformBucketMs = 5L

/** Decode only the timeline region that is currently visible. */
internal suspend fun readWaveform(
    context: Context, uri: Uri, startMs: Long, durationMs: Long = WaveformChunkMs, bucketMs: Long = WaveformBucketMs,
    budgetMs: Long = 4_000L,
): FloatArray? {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: return null
        val format = extractor.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
        extractor.selectTrack(track)
        val startUs = startMs * 1_000L
        val endUs = (startMs + durationMs) * 1_000L
        // Decode through encoder priming at the source head. Later windows still seek with preroll.
        if (startUs > 200_000L) extractor.seekTo(startUs - 200_000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val window = WaveformDecodeWindow(extractor.sampleTime, endUs)
        val peaks = WaveformPeaks(startUs, durationMs, bucketMs)
        if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
            val pcm = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            if (!supportsWaveformPcm(pcm)) return null
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val bytes = ByteBuffer.allocateDirect(format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                .coerceIn(64 * 1024, 4 * 1024 * 1024)).order(ByteOrder.nativeOrder())
            val deadline = SystemClock.elapsedRealtime() + budgetMs
            while (window.includesInput(extractor.sampleTrackIndex, extractor.sampleTime)) {
                currentCoroutineContext().ensureActive()
                if (SystemClock.elapsedRealtime() >= deadline) return null
                bytes.clear()
                val size = extractor.readSampleData(bytes, 0)
                if (size < 0) break
                bytes.position(0)
                bytes.limit(size)
                peaks.appendPcm(bytes, pcm, channels, rate, extractor.sampleTime)
                extractor.advance()
            }
            return peaks.values
        }
        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            return decodePeaks(extractor, codec, format, peaks, window, budgetMs)
        } finally {
            codec.release()
        }
    } finally {
        extractor.release()
    }
}

private suspend fun decodePeaks(
    extractor: MediaExtractor,
    codec: MediaCodec,
    format: MediaFormat,
    peaks: WaveformPeaks,
    window: WaveformDecodeWindow,
    budgetMs: Long,
): FloatArray? {
    val info = MediaCodec.BufferInfo()
    val deadline = SystemClock.elapsedRealtime() + budgetMs
    val endOfStream = MediaCodec.BUFFER_FLAG_END_OF_STREAM
    var inputDone = false
    var queuedAudio = false
    var decodedAudio = false
    var encoding = AudioFormat.ENCODING_PCM_16BIT
    var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    while (SystemClock.elapsedRealtime() < deadline) {
        currentCoroutineContext().ensureActive()
        if (!inputDone) {
            val input = codec.dequeueInputBuffer(0)
            if (input >= 0) {
                val time = extractor.sampleTime
                val length = if (window.includesInput(extractor.sampleTrackIndex, time)) {
                    extractor.readSampleData(requireNotNull(codec.getInputBuffer(input)), 0)
                } else -1
                if (length < 0) {
                    codec.queueInputBuffer(input, 0, 0, window.codecTime(window.endUs), endOfStream)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(input, 0, length, window.codecTime(time), 0)
                    queuedAudio = true
                    extractor.advance()
                }
            }
        }
        val output = codec.dequeueOutputBuffer(info, 3_000)
        if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val pcm = codec.outputFormat
            encoding = pcm.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            if (!supportsWaveformPcm(encoding)) return null
            channels = pcm.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            rate = pcm.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else if (output >= 0) {
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val bytes = requireNotNull(codec.getOutputBuffer(output))
                    bytes.position(info.offset)
                    bytes.limit(info.offset + info.size)
                    peaks.appendPcm(bytes, encoding, channels, rate, window.sourceTime(info.presentationTimeUs))
                    decodedAudio = true
                }
            } finally {
                codec.releaseOutputBuffer(output, false)
            }
            if (info.flags and endOfStream != 0) return peaks.values.takeIf { !queuedAudio || decodedAudio }
        }
    }
    return null
}

private fun supportsWaveformPcm(encoding: Int): Boolean =
    encoding == AudioFormat.ENCODING_PCM_16BIT || encoding == AudioFormat.ENCODING_PCM_FLOAT

/** A packet can exist before time zero. Use its track to distinguish it from end-of-stream. */
internal class WaveformDecodeWindow(firstSampleUs: Long, val endUs: Long) {
    private val codecOffsetUs = firstSampleUs.coerceAtMost(0L)

    fun includesInput(track: Int, sourceUs: Long): Boolean = track >= 0 && sourceUs < endUs
    fun codecTime(sourceUs: Long): Long = sourceUs - codecOffsetUs
    fun sourceTime(codecUs: Long): Long = codecUs + codecOffsetUs
}

internal class WaveformPeaks(
    private val startUs: Long, durationMs: Long = WaveformChunkMs, bucketMs: Long = WaveformBucketMs,
) {
    private val bucketUs = bucketMs * 1_000L
    private val durationUs = durationMs * 1_000L
    val values = FloatArray(((durationMs + bucketMs - 1) / bucketMs).toInt())

    fun appendPcm(bytes: ByteBuffer, encoding: Int, channels: Int, rate: Int, presentationUs: Long) {
        bytes.order(ByteOrder.nativeOrder())
        when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> append(bytes.asShortBuffer(), channels, rate, presentationUs)
            AudioFormat.ENCODING_PCM_FLOAT -> appendFloats(bytes.asFloatBuffer(), channels, rate, presentationUs)
        }
    }

    fun append(samples: ShortBuffer, channels: Int, rate: Int, presentationUs: Long) {
        appendFrames(samples.remaining(), channels, rate, presentationUs) { index ->
            abs(samples[samples.position() + index].toInt()) / 32768f
        }
    }

    private fun appendFloats(samples: FloatBuffer, channels: Int, rate: Int, presentationUs: Long) {
        appendFrames(samples.remaining(), channels, rate, presentationUs) { index ->
            val sample = samples[samples.position() + index]
            if (sample.isFinite()) abs(sample).coerceAtMost(1f) else 0f
        }
    }

    private inline fun appendFrames(
        samples: Int, channels: Int, rate: Int, presentationUs: Long, magnitude: (Int) -> Float,
    ) {
        if (channels <= 0 || rate <= 0) return
        for (frame in 0 until samples / channels) {
            val timeUs = presentationUs - startUs + frame * 1_000_000L / rate
            if (timeUs < 0) continue
            if (timeUs >= durationUs) break
            val bin = (timeUs / bucketUs).toInt()
            var peak = values[bin]
            val start = frame * channels
            for (channel in 0 until channels) peak = maxOf(peak, magnitude(start + channel))
            values[bin] = peak
        }
    }
}
