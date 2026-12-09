package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.nio.ByteBuffer
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.CodecSpecificDataUtil
import androidx.media3.effect.GradeLabHdrPipeline

class AppleLogTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test
    fun findsTheAppleLogExtensionInHevcAndProResSampleEntries() {
        for (codec in listOf("hvc1", "apcn")) {
            assertEquals(AppleLogProfile.AppleLog, profile(movie(videoTrack(codec, "com.apple.rec2020.apple-log"))))
            assertEquals(AppleLogProfile.AppleLog2, profile(movie(
                videoTrack(codec, "com.apple.apple-wide-gamut.apple-log", primaries = 2),
            )))
        }
    }

    @Test
    fun ignoresColorTagsWithoutTheLogExtensionAndRequiresTheBt2020Matrix() {
        assertNull(profile(movie(videoTrack("hvc1", tag = null))))
        assertNull(profile(movie(videoTrack("hvc1", "com.apple.rec2020.apple-log", matrix = 1))))
    }

    @Test
    fun skipsAnUnrecognizedLogTagToFindAValidVideoTrack() {
        val unknown = videoTrack("hvc1", "com.apple.rec2020.fake-logx")
        val valid = videoTrack("apch", "com.apple.rec2020.apple-log")
        assertEquals(AppleLogProfile.AppleLog, profile(movie(unknown, valid)))
    }

    @Test
    fun readsTheMovieInsideAFileDescriptorRange() {
        val prefix = ByteArray(24)
        val valid = movie(videoTrack("hvc1", "com.apple.rec2020.apple-log"))
        assertEquals(AppleLogProfile.AppleLog, profile(prefix + valid, start = prefix.size.toLong()))
        assertNull(profile(prefix + valid))
    }

    @Test
    fun ignoresAFileDescriptorRangeThatDoesNotContainTheWholeMovie() {
        val valid = movie(videoTrack("hvc1", "com.apple.rec2020.apple-log"))
        assertNull(profile(valid, end = valid.size.toLong() - 1))
    }

    @Test
    fun carriesExplicitVideoRangeFromTheColorBox() {
        val log = "com.apple.rec2020.apple-log"
        for (fullRange in listOf(true, false, null)) {
            val media = files.newFile().apply { writeBytes(movie(videoTrack("hvc1", log, fullRange = fullRange))) }
            assertEquals(fullRange, media.inputStream().use { appleLogMedia(it.channel)?.fullRange })
        }
    }

    @Test
    fun preservesMp4Vp9ProfileForDecoderSelection() {
        val profileTwo = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_VP9)
            .setInitializationData(CodecSpecificDataUtil.buildVp9CodecPrivateInitializationData(2, 10, 10, 1)).build()
        assertEquals("vp09.2.10", GradeLabHdrPipeline.withVp9Profile(profileTwo).codecs)
        val explicit = profileTwo.buildUpon().setCodecs("vp09.02.11.10").build()
        assertEquals(explicit.codecs, GradeLabHdrPipeline.withVp9Profile(explicit).codecs)
    }

    private fun profile(bytes: ByteArray, start: Long = 0, end: Long = bytes.size.toLong()): AppleLogProfile? {
        val file = files.newFile().apply { writeBytes(bytes) }
        return file.inputStream().use { appleLogProfile(it.channel, start, end) }
    }

    private fun videoTrack(
        codec: String, tag: String?, primaries: Int = 9, matrix: Int = 9, fullRange: Boolean? = null,
    ): ByteArray {
        val color = ByteBuffer.allocate(if (fullRange == null) 10 else 11).apply {
            put((if (fullRange == null) "nclc" else "nclx").encodeToByteArray())
            putShort(primaries.toShort())
            putShort(2)
            putShort(matrix.toShort())
            if (fullRange != null) put(if (fullRange) 128.toByte() else 0)
        }.array()
        val log = tag?.let { atom("logs", it.encodeToByteArray()) } ?: byteArrayOf()
        val entry = atom(codec, ByteArray(78) + atom("colr", color) + log)
        val description = atom("stsd", ByteBuffer.allocate(8).putInt(0).putInt(1).array() + entry)
        return atom("trak", atom("mdia", atom("minf", atom("stbl", description))))
    }

    private fun movie(vararg tracks: ByteArray) = atom("ftyp", "qt  ".encodeToByteArray()) + atom("moov", *tracks)

    private fun atom(type: String, vararg contents: ByteArray): ByteArray {
        val length = contents.sumOf(ByteArray::size) + 8
        return ByteBuffer.allocate(length).apply {
            putInt(length)
            put(type.encodeToByteArray())
            for (content in contents) put(content)
        }.array()
    }
}
