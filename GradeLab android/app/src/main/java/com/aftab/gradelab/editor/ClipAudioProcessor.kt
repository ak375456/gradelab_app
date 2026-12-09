package com.aftab.gradelab.editor

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

internal class ClipAudioMeter(val active: (String) -> Boolean, val report: (String, Float) -> Unit)

@UnstableApi
internal class ClipAudioProcessor(
    clip: VideoClip,
    private val audio: ClipAudio,
    private val timelineStartMs: Long,
    private val ducking: ClipDucking? = null,
    private val meter: ClipAudioMeter? = null,
    private val liveAudio: ((String) -> ClipAudio?)? = null,
    private val clipOffsetMs: Long = 0,
) : BaseAudioProcessor() {
    private val id = clip.id
    private val durationMs = clip.durationMs
    private val hasProcessing = audio.gain != 1f || audio.hasFades || audio.balance != 0 || audio.effects.hasProcessing
    private var lastFadeAudio = audio
    private var fade = ClipFadeGain(durationMs, audio)
    private var dsp: AudioDsp? = null
    private var samples = DoubleArray(0)
    private var position = 0L
    private var peak = 0f
    private var meterFrames = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val rate = inputAudioFormat.sampleRate
        val channels = inputAudioFormat.channelCount
        if (rate <= 0 || channels <= 0) return
        position = ((streamMetadata.positionOffsetUs + clipOffsetMs * 1_000).coerceIn(0, durationMs * 1_000) * rate) / 1_000_000
        if (dsp == null || samples.size != channels) {
            samples = DoubleArray(channels)
            dsp = AudioDsp(rate, channels, audio)
        } else if (previousRate != rate) dsp = AudioDsp(rate, channels, audio)
        previousRate = rate
        dsp?.reset()
        peak = 0f
        meterFrames = 0
    }

    private var previousRate = 0

    override fun onReset() {
        dsp = null
        samples = DoubleArray(0)
        previousRate = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 can pump the pipeline with its shared EMPTY_BUFFER, which is also
        // BaseAudioProcessor's initial output buffer.
        if (!inputBuffer.hasRemaining()) return
        val rate = inputAudioFormat.sampleRate
        val pipeline = requireNotNull(dsp)
        val channels = samples.size
        val frames = inputBuffer.remaining() / (channels * Short.SIZE_BYTES)
        if (frames == 0) return
        val byteCount = frames * channels * Short.SIZE_BYTES
        val output = replaceOutputBuffer(byteCount).order(ByteOrder.nativeOrder())
        inputBuffer.order(ByteOrder.nativeOrder())
        val draft = liveAudio?.invoke(id)
        val basic = draft ?: audio
        val activeMeter = meter?.takeIf { it.active(id) }
        if (!hasProcessing && activeMeter == null && draft == null) {
            val limit = inputBuffer.limit()
            inputBuffer.limit(inputBuffer.position() + byteCount)
            output.put(inputBuffer).flip()
            inputBuffer.limit(limit)
            position += frames
            return
        }
        pipeline.setBalance(basic.balance)
        if (lastFadeAudio.fadeInMs != basic.fadeInMs || lastFadeAudio.fadeOutMs != basic.fadeOutMs) {
            lastFadeAudio = basic
            fade = ClipFadeGain(durationMs, basic)
        }
        val activeDucking = ducking?.current()
        val meterInterval = (rate * .075).toInt().coerceAtLeast(1)
        repeat(frames) {
            val fadeGain = if (basic.hasFades) fade.getGainFactorAtSamplePosition(position, rate) else 1f
            val automation = activeDucking?.gainAt(timelineStartMs + position * 1000.0 / rate) ?: 1.0
            val gain = basic.gain * fadeGain * automation
            var inputPeak = 0.0
            for (channel in 0 until channels) {
                val sample = inputBuffer.short / 32768.0 * gain
                samples[channel] = sample
                inputPeak = maxOf(inputPeak, abs(sample))
            }
            pipeline.beginFrame(inputPeak)
            for (channel in 0 until channels) {
                val sample = pipeline.process(samples[channel], channel)
                if (activeMeter != null) peak = maxOf(peak, abs(sample).toFloat())
                output.putShort((sample * 32768).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            position++
            if (activeMeter != null && ++meterFrames >= meterInterval) {
                activeMeter.report(id, peak)
                meterFrames = 0
                peak = 0f
            }
        }
        output.flip()
    }
}

/** Splits processing at the edit points without splitting the decoder's input stream. */
@UnstableApi
internal class ContinuousClipAudioProcessor(
    private val endsMs: List<Long>,
    private val processors: List<ClipAudioProcessor>,
) : BaseAudioProcessor() {
    private var ends = LongArray(0)
    private var part = 0
    private var frame = 0L
    private var metadata = AudioProcessor.StreamMetadata.DEFAULT

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        processors.forEach { it.configure(inputAudioFormat) }
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        metadata = streamMetadata
        val rate = inputAudioFormat.sampleRate
        ends = LongArray(endsMs.size) { (endsMs[it] * rate + 500L) / 1_000L }
        frame = streamMetadata.positionOffsetUs.coerceAtLeast(0) * rate / 1_000_000L
        part = ends.indexOfFirst { frame < it }.takeIf { it >= 0 } ?: ends.lastIndex
        startPart(streamMetadata.positionOffsetUs)
    }

    override fun onReset() {
        processors.forEach { it.reset() }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val stride = inputAudioFormat.bytesPerFrame
        if (inputBuffer.remaining() < stride) return
        val originalLimit = inputBuffer.limit()
        val output = replaceOutputBuffer(inputBuffer.remaining())
        try {
            while (originalLimit - inputBuffer.position() >= stride) {
                if (part < ends.lastIndex && frame >= ends[part]) {
                    part++
                    startPart(endsMs[part - 1] * 1_000L)
                }
                val available = (originalLimit - inputBuffer.position()) / stride
                val frames = if (part == ends.lastIndex) available
                else minOf(available.toLong(), ends[part] - frame).toInt()
                inputBuffer.limit(inputBuffer.position() + frames * stride)
                val processor = processors[part]
                processor.queueInput(inputBuffer)
                output.put(processor.output)
                frame += frames
            }
        } finally {
            inputBuffer.limit(originalLimit)
        }
        output.flip()
    }

    private fun startPart(positionUs: Long) {
        val partStartUs = if (part == 0) 0L else endsMs[part - 1] * 1_000L
        processors[part].flush(metadata.buildUpon().setPositionOffsetUs((positionUs - partStartUs).coerceAtLeast(0)).build())
    }
}
