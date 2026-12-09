package com.aftab.gradelab.editor

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineWaveformTest {
    @Test
    fun peaksUseTheLouderStereoChannelInEachTimestampBucket() {
        val peaks = WaveformPeaks(8_000_000L, bucketMs = 40)
        val samples = ShortBuffer.wrap(shortArrayOf(0, 32767, -8192, 0, 1024, -16384, -32768, 0))
        peaks.append(samples, channels = 2, rate = 25, presentationUs = 7_960_000L)

        assertEquals(.25f, peaks.values[0], 0f)
        assertEquals(.5f, peaks.values[1], 0f)
        assertEquals(1f, peaks.values[2], 0f)
        assertEquals(0f, peaks.values[3], 0f)
    }

    @Test
    fun samplesPastTheChunkAreIgnoredAndOverlappingBuffersRetainThePeak() {
        val peaks = WaveformPeaks(0L)
        val end = (WaveformChunkMs - WaveformBucketMs) * 1_000L
        peaks.append(ShortBuffer.wrap(shortArrayOf(8192, -32768)), channels = 1, rate = 200, presentationUs = end)
        peaks.append(ShortBuffer.wrap(shortArrayOf(4096)), channels = 1, rate = 200, presentationUs = end)

        assertEquals(.25f, peaks.values.last(), 0f)
        assertEquals(0f, peaks.values.first(), 0f)
    }

    @Test
    fun prerollPacketsReachTheCodecAndOnlyInRangePcmContributes() {
        val window = WaveformDecodeWindow(firstSampleUs = -23_220, endUs = 8_000_000)
        assertTrue(window.includesInput(track = 0, sourceUs = -23_220))
        assertTrue(window.includesInput(track = 0, sourceUs = -1))
        assertFalse(window.includesInput(track = -1, sourceUs = -1))
        assertFalse(window.includesInput(track = 0, sourceUs = 8_000_000))
        assertEquals(0L, window.codecTime(-23_220))
        assertEquals(0L, window.sourceTime(window.codecTime(0)))

        val peaks = WaveformPeaks(0, durationMs = 20)
        val firstOutputTime = window.codecTime(-5_000)
        val samples = ShortBuffer.wrap(shortArrayOf(-32768, 16384, 8192, 0))
        peaks.append(samples, channels = 1, rate = 200, presentationUs = window.sourceTime(firstOutputTime))
        assertArrayEquals(floatArrayOf(.5f, .25f, 0f, 0f), peaks.values, 0f)
    }

    @Test
    fun floatingPointPcmKeepsQuietSignalsAndIgnoresInvalidSamples() {
        val peaks = WaveformPeaks(0L, durationMs = 10)
        val bytes = ByteBuffer.allocate(4 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
        bytes.putFloat(Float.NaN).putFloat(-.018f).putFloat(Float.POSITIVE_INFINITY).putFloat(.43f).flip()
        peaks.appendPcm(bytes, AudioFormat.ENCODING_PCM_FLOAT, channels = 2, rate = 200, presentationUs = 0)
        assertArrayEquals(floatArrayOf(.018f, .43f), peaks.values, 0f)
    }

    @Test
    fun overviewShowsTheBodyAndKeepsTransientPeaksAcrossChunkEdges() {
        val count = (WaveformChunkMs / WaveformBucketMs).toInt()
        val before = FloatArray(count).apply {
            this[count - 3] = .2f
            this[count - 2] = .9f
            this[count - 1] = .1f
        }
        val after = floatArrayOf(.2f, .5f, .2f)
        val plot = waveformColumns(listOf(before, after), firstChunk = 0,
            sourceStartMs = 7_985.0, sourceEndMs = 8_015.0, columns = 2)
        assertArrayEquals(floatArrayOf(.9f, .5f), plot.peaks, 0.0001f)
        assertArrayEquals(floatArrayOf(.4f, .3f), plot.bodies, 0.0001f)
    }

    @Test
    fun closeUpsInterpolateAndTrimsLeaveOutPeaksBeyondTheVisibleAudio() {
        val chunks = listOf(floatArrayOf(1f, .2f, .6f, 1f))
        val plotted = waveformColumns(chunks, firstChunk = 0, sourceStartMs = 5.0, sourceEndMs = 15.0, columns = 4)
        assertArrayEquals(floatArrayOf(.2f, .3f, .5f, .6f), plotted.peaks, 0.0001f)
        assertArrayEquals(plotted.peaks, plotted.bodies, 0f)
    }

}
