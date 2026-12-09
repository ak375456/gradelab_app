package com.aftab.gradelab.editor

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class ClipAudioTest {
    @Test
    fun muteAndBalanceKeepTheSavedVolumeIndependent() {
        val centered = ClipAudio(volume = 80)
        assertEquals(0.8f, centered.leftGain, 0.0001f)
        assertEquals(0.8f, centered.rightGain, 0.0001f)
        val left = centered.copy(balance = -50)
        assertEquals(0.8f, left.leftGain, 0.0001f)
        assertEquals(0.5656854f, left.rightGain, 0.0001f)
        val muted = left.copy(muted = true)
        assertEquals(0f, muted.leftGain, 0f)
        assertEquals(0f, muted.rightGain, 0f)
        assertEquals(left, muted.copy(muted = false))
    }

    @Test
    fun fadeReachesSilenceAtBothEdgesAndSkipsTheUnityRange() {
        val fade = ClipFadeGain(6_000, ClipAudio(fadeInMs = 1_000, fadeOutMs = 2_000))
        assertEquals(0f, fade.getGainFactorAtSamplePosition(0, 48_000), 0f)
        assertEquals(0.5f, fade.getGainFactorAtSamplePosition(24_000, 48_000), 0.0001f)
        assertEquals(1f, fade.getGainFactorAtSamplePosition(96_000, 48_000), 0f)
        assertEquals(192_001L, fade.isUnityUntil(96_000, 48_000))
        assertEquals(C.TIME_UNSET, fade.isUnityUntil(192_001, 48_000))
        assertEquals(0.5f, fade.getGainFactorAtSamplePosition(240_000, 48_000), 0.0001f)
        assertEquals(0f, fade.getGainFactorAtSamplePosition(287_999, 48_000), 0f)
    }

    @Test
    fun media3PcmProcessorContinuesTheFadeFromTheSeekOffset() {
        val processor = GainProcessor(ClipFadeGain(4_000, ClipAudio(fadeInMs = 1_000, fadeOutMs = 1_000)))
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        fun gainAt(offsetUs: Long): Pair<Short, Short> {
            processor.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(offsetUs).build())
            val pcm = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            pcm.putShort(10_000).putShort((-10_000).toShort()).flip()
            processor.queueInput(pcm)
            val frame = processor.output
            return frame.short to frame.short
        }
        assertEquals(5_000.toShort() to (-5_000).toShort(), gainAt(500_000))
        assertEquals(10_000.toShort() to (-10_000).toShort(), gainAt(2_000_000))
        val tail = gainAt(3_500_000)
        assertEquals(5_000f, tail.first.toFloat(), 1f)
        assertEquals(-5_000f, tail.second.toFloat(), 1f)
    }

    @Test
    fun trimAndTransitionAudioAcceptsMedia3EmptyBufferBeforePcm() {
        val clip = VideoClip("clip", "source", 0, 5_000)
        val processor = ClipAudioProcessor(clip, clip.audio, 1_000)
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(AudioProcessor.StreamMetadata.DEFAULT)

        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())

        val pcm = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
        pcm.putShort(12_000).putShort((-12_000).toShort()).flip()
        processor.queueInput(pcm)
        assertFalse(pcm.hasRemaining())
        val output = processor.output
        assertEquals(12_000.toShort(), output.short)
        assertEquals((-12_000).toShort(), output.short)

        processor.queueEndOfStream()
        processor.queueInput(AudioProcessor.EMPTY_BUFFER)
        assertTrue(processor.isEnded)
    }

    @Test
    fun joinedTransitionAudioPreservesEverySampleAndKeepsClipControlsAtTheCut() {
        val left = VideoClip("left", "source", 0, 8)
        val right = VideoClip("right", "source", 8, 24)
        val softer = right.audio.copy(volume = 50, fadeInMs = 4)
        var live: ClipAudio? = null
        val processor = ContinuousClipAudioProcessor(
            listOf(8L, 24L),
            listOf(
                ClipAudioProcessor(left, left.audio, 0),
                ClipAudioProcessor(right, right.audio, 8, liveAudio = { live }),
            ),
        )
        processor.configure(AudioProcessor.AudioFormat(1_000, 2, C.ENCODING_PCM_16BIT))

        fun render(startUs: Long, frames: Int): List<Int> {
            processor.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(startUs).build())
            processor.queueInput(AudioProcessor.EMPTY_BUFFER)
            val pcm = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
            repeat(frames) { pcm.putShort(12_000).putShort(-12_000) }
            pcm.flip()
            processor.queueInput(pcm)
            assertFalse(pcm.hasRemaining())
            val samples = processor.output.asShortBuffer()
            return List(samples.remaining()) { samples.get().toInt() }
        }

        assertEquals(List(10) { listOf(12_000, -12_000) }.flatten(), render(4_000, 10))
        live = softer
        assertEquals(listOf(12_000, -12_000, 0, 0, 1_500, -1_500), render(7_000, 3))
        assertEquals(listOf(3_000, -3_000, 4_500, -4_500), render(10_000, 2))
    }

    @Test
    fun trimKeepsAuthoredFadesAndSplitKeepsOnlyTheOutsideEdges() {
        val asset = VideoAsset("source", "Test", 8_000, 33, 1280, 720, true)
        val audio = ClipAudio(volume = 70, muted = true, balance = 40, fadeInMs = 900, fadeOutMs = 1600)
        val timeline = VideoTimeline(listOf(asset.fullClip("clip").copy(audio = audio)))
        val trimmed = timeline.trim("clip", 1000, 3000, asset)
        val clip = trimmed.clips.single()
        assertEquals(audio, clip.audio)
        assertEquals(1000, clip.audio.normalized(ClipAudio.maxFadeAt(clip.durationMs)).fadeOutMs)

        val split = trimmed.split(1200, "tail", asset.frameMs)
        assertEquals(audio.copy(fadeOutMs = 0), split.clips.first().audio)
        assertEquals(audio.copy(fadeInMs = 0), split.clips.last().audio)
        assertFalse(timeline.matchesPlayback(timeline.update("clip") { it.copy(audio = ClipAudio.Default) }))
    }

    @Test
    fun previewCanRegisterMonoStereoAndSurroundMatricesTogether() {
        for (channels in 1..8) {
            val matrix = stereoMixMatrix(channels)
            assertEquals(channels, matrix.inputChannelCount)
            assertEquals(2, matrix.outputChannelCount)
        }
        assertEquals(1f, stereoMixMatrix(1).getMixingCoefficient(0, 0), 0f)
        assertEquals(1f, stereoMixMatrix(1).getMixingCoefficient(0, 1), 0f)
        assertTrue(stereoMixMatrix(2).isIdentity)
        assertTrue(stereoMixMatrix(3).getMixingCoefficient(2, 0) > 0f)
        assertEquals(1f, stereoMixMatrix(8).getMixingCoefficient(1, 1), 0f)
    }

    @Test
    fun samplePositionAtSeekUsesTheClipRelativeFade() {
        val audio = ClipAudio(volume = 50, fadeInMs = 400)
        val clip = VideoClip("clip", "asset", 0L, 1_000L, audio = audio)
        var live: ClipAudio? = null
        val processor = ClipAudioProcessor(clip, audio, 0, liveAudio = { live })
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))

        fun sampleAt(positionUs: Long): Int {
            processor.flush(AudioProcessor.StreamMetadata.Builder().setPositionOffsetUs(positionUs).build())
            val input = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder())
            input.putShort(16_000)
            input.putShort(16_000)
            input.flip()
            processor.queueInput(input)
            return processor.output.order(ByteOrder.nativeOrder()).short.toInt()
        }

        assertEquals(0, sampleAt(0))
        assertEquals(4_000, sampleAt(200_000))
        assertEquals(8_000, sampleAt(400_000))
        live = audio.copy(volume = 20)
        assertEquals(3_200, sampleAt(400_000))
    }
}
