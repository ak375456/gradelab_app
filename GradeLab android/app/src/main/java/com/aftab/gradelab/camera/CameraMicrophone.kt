package com.aftab.gradelab.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.os.Handler
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10

internal data class CameraMicReading(
    val leftDb: Float, val rightDb: Float? = null, val name: String? = null, val routeId: Int? = null,
)

private const val AudioRate = 48_000

/** AudioRecord is the only microphone open at a time. The meter observes the recording PCM. */
internal class CameraAudioInput private constructor(private val source: AudioRecord) : AutoCloseable {
    val channels get() = source.channelCount
    val rate get() = source.sampleRate
    private var left = 0
    private var right = 0
    private var frames = 0L
    private var originUs: Long? = null
    private val timestamp = AudioTimestamp()

    fun positionUs() = (originUs ?: SystemClock.elapsedRealtimeNanos() / 1_000) + frames * 1_000_000 / rate

    fun read(buffer: ByteBuffer, maximum: Int): Int {
        buffer.clear()
        val length = minOf(buffer.capacity(), maximum).let { it - it % (2 * channels) }
        if (length == 0) return 0
        val bytes = source.read(buffer, length, AudioRecord.READ_NON_BLOCKING)
        if (bytes < 0) error("Camera microphone read failed ($bytes)")
        if (bytes == 0) return 0
        val count = bytes / (2 * channels)
        if (originUs == null) {
            val now = SystemClock.elapsedRealtimeNanos() / 1_000
            val reported = if (source.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS) {
                timestamp.nanoTime / 1_000 - timestamp.framePosition * 1_000_000 / rate
            } else now - count * 1_000_000L / rate
            originUs = reported
        }
        buffer.order(ByteOrder.nativeOrder())
        for (frame in 0 until count) {
            val index = frame * channels * 2
            left = maxOf(left, abs(buffer.getShort(index).toInt()))
            if (channels == 2) right = maxOf(right, abs(buffer.getShort(index + 2).toInt()))
        }
        frames += count
        return bytes
    }

    fun reading(): CameraMicReading {
        val route = source.routedDevice
        val hardwareChannels = source.activeRecordingConfiguration?.format?.channelCount
        val result = CameraMicReading(peakDb(left), peakDb(right).takeIf { channels == 2 && hardwareChannels != 1 },
            route?.productName?.toString(), route?.id)
        left = 0
        right = 0
        return result
    }

    override fun close() {
        runCatching { source.stop() }
        source.release()
    }

    companion object {
        @SuppressLint("MissingPermission")
        fun open(): CameraAudioInput? {
            for (mask in listOf(AudioFormat.CHANNEL_IN_STEREO, AudioFormat.CHANNEL_IN_MONO)) {
                val encoding = AudioFormat.ENCODING_PCM_16BIT
                val minimum = AudioRecord.getMinBufferSize(AudioRate, mask, encoding)
                if (minimum <= 0) continue
                var source: AudioRecord? = null
                try {
                    source = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, AudioRate, mask, encoding, maxOf(minimum * 2, 16_384))
                    if (source.state != AudioRecord.STATE_INITIALIZED) continue
                    source.startRecording()
                    if (source.recordingState != AudioRecord.RECORDSTATE_RECORDING) continue
                    val route = source.routedDevice
                    if (source.channelCount == 2 && (source.activeRecordingConfiguration?.format?.channelCount == 1 ||
                            route?.channelCounts?.contentEquals(intArrayOf(1)) == true)) continue
                    val input = CameraAudioInput(source)
                    source = null
                    return input
                } catch (_: RuntimeException) {
                    // Some routes only work in mono, even when stereo initialization succeeds.
                } finally {
                    source?.let {
                        runCatching { it.stop() }
                        it.release()
                    }
                }
            }
            return null
        }
    }
}

private fun peakDb(peak: Int) = (20 * log10(peak.coerceAtLeast(1) / 32768f)).coerceIn(-60f, 0f)

internal class CameraMicrophone(private val worker: Handler, private val report: (CameraMicReading?) -> Unit) {
    private var input: CameraAudioInput? = null
    private val samples = ByteBuffer.allocateDirect(24_576)

    fun preview(enabled: Boolean) {
        if (!enabled) stop()
        else if (input == null) {
            input = CameraAudioInput.open()
            if (input != null) worker.post(tick)
        }
    }

    fun stop() {
        worker.removeCallbacks(tick)
        input?.close()
        input = null
        report(null)
    }

    private val tick = object : Runnable {
        override fun run() {
            val source = input ?: return
            try {
                source.read(samples, samples.capacity())
                report(source.reading())
                worker.postDelayed(this, 90)
            } catch (_: RuntimeException) {
                stop()
            }
        }
    }
}
