package com.aftab.gradelab.editor

import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoMetadataTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun readsActualHevcRecordingWithColorAndDepth() {
        val file = File("src/main/res/raw/onboarding_before.mp4")
        val result = file.inputStream().use { movieMetadata(it.channel, 4042) }!!
        assertEquals("HEVC", result.codec)
        assertEquals("BT.709", result.primaries)
        assertEquals("BT.709", result.transfer)
        assertEquals("BT.709", result.matrix)
        assertEquals("SDR", result.dynamicRange)
        assertEquals(8, result.bitDepth)
        assertTrue(result.bitrate!! in 1_230_000L..1_232_000L)
    }

    @Test fun excludesAudioFromVideoBitrateAndLeavesUntaggedFieldsEmpty() {
        val file = File("src/androidTest/assets/split-overlay-audio.mp4")
        val result = file.inputStream().use { movieMetadata(it.channel, 2500) }!!
        assertEquals("H.264", result.codec)
        assertEquals(1, result.audioTracks)
        assertEquals(6262L, result.bitrate)
        assertNull(result.primaries)
        assertNull(result.matrix)
        assertNull(result.transfer)
        assertNull(result.created)
    }

    @Test fun movieHeaderTimeAndIndependentHdrColorTags() {
        val recorded = Instant.parse("2025-08-01T03:04:05Z")
        val seconds = recorded.epochSecond + 2_082_844_800L
        for (version in 0..1) {
            val header = ByteBuffer.allocate(12).putInt(version shl 24).apply {
                if (version == 1) putLong(seconds) else putInt(seconds.toInt())
            }.array()
            val color = ByteBuffer.allocate(11).put("nclx".toByteArray()).putShort(12)
                .putShort(if (version == 1) 16 else 18).putShort(9).array()
            val codec = ByteArray(23).apply { this[0] = 1; this[17] = 2 }
            val result = inspect(movie(header, box("colr", color) + box("hvcC", codec)))!!
            assertEquals(recorded, result.created)
            assertEquals("Display P3", result.primaries)
            assertEquals("BT.2020 NCL", result.matrix)
            assertEquals(10, result.bitDepth)
            assertEquals(if (version == 1) "HDR · PQ" else "HDR · HLG", result.dynamicRange)
        }
        assertEquals(recorded, videoCaptureDate("20250801T030405.000Z"))
        assertEquals(recorded, videoCaptureDate("20250801T050405+02:00"))
        assertNull(videoCaptureDate("19700101T000000Z"))
        assertNull(videoCaptureDate("missing"))
    }

    @Test fun shortOrInvalidBoxesCannotReadAcrossBoundaries() {
        val short = movie(ByteArray(4), box("colr", "nclx".toByteArray()) + box("hvcC", byteArrayOf(1)))
        val details = inspect(short)!!
        assertNull(details.created)
        assertNull(details.bitDepth)
        assertNull(details.matrix)
        assertNull(inspect(short.copyOf(short.size - 1)))
    }

    private fun inspect(bytes: ByteArray) = files.newFile().apply { writeBytes(bytes) }
        .inputStream().use { movieMetadata(it.channel, 2000) }

    private fun movie(header: ByteArray, tags: ByteArray): ByteArray {
        val data = box("stsd", ByteArray(8) + box("hvc1", ByteArray(78) + tags))
        return box("moov", box("mvhd", header) + box("trak", box("mdia", box("minf", box("stbl", data)))))
    }

    private fun box(type: String, data: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + data.size).putInt(8 + data.size).put(type.toByteArray()).put(data).array()
}
