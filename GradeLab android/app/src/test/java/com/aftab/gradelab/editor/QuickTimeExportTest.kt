package com.aftab.gradelab.editor

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickTimeExportTest {
    @Test
    fun fastStartMovesTheMovieAtomAndRebasesTheSampleOffsets() {
        val dir = Files.createTempDirectory("gradelab-mov").toFile()
        try {
            val source = File(dir, "source.mp4")
            val samples = byteArrayOf(14, 26, 48, 62)
            val fileType = atom("ftyp", "isom".encodeToByteArray() + ByteArray(12))
            val media = atom("mdat", samples)
            val offset = ByteBuffer.allocate(12).putInt(0).putInt(1).putInt(fileType.size + 8).array()
            val table = atom("stbl", atom("stco", offset))
            val movie = atom("moov", atom("trak", atom("mdia", atom("minf", table))))
            source.writeBytes(fileType + media + movie)
            for (fast in listOf(false, true)) {
                val output = File(dir, "$fast.mov")
                writeQuickTime(source, output, fast) {}
                val bytes = output.readBytes()
                val ascii = bytes.decodeToString()
                assertEquals("qt  ", ascii.substring(8, 12))
                val moov = ascii.indexOf("moov")
                val mdat = ascii.indexOf("mdat")
                assertEquals(fast, moov < mdat)
                val co64 = ascii.indexOf("co64")
                assertTrue(co64 > moov)
                val sampleOffset = ByteBuffer.wrap(bytes).getLong(co64 + 12).toInt()
                assertEquals(mdat + 4, sampleOffset)
                assertArrayEquals(samples, bytes.copyOfRange(sampleOffset, sampleOffset + samples.size))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun wrapsAacInTheQuickTimeSoundDescription() {
        val dir = Files.createTempDirectory("gradelab-mov-audio").toFile()
        try {
            val source = File(dir, "source.mp4")
            val output = File(dir, "output.mov")
            val descriptor = atom("esds", byteArrayOf(0, 0, 0, 0, 3))
            val audioDescription = atom("mp4a", ByteArray(28) + descriptor)
            val stsd = atom("stsd", ByteBuffer.allocate(8).putInt(0).putInt(1).array() + audioDescription)
            val hierarchy = atom("moov", atom("trak", atom("mdia", atom("minf", atom("stbl", stsd)))))
            source.writeBytes(atom("mdat", byteArrayOf(1,2)) + hierarchy)
            writeQuickTime(source, output, fastStart = true) {}
            val file = output.readBytes()
            val text = file.decodeToString()
            assertTrue(text.indexOf("wave") in 1 until text.indexOf("esds"))
            val audio = text.indexOf("mp4a")
            assertEquals(1, ByteBuffer.wrap(file).getShort(audio + 12).toInt())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun atom(kind: String, bytes: ByteArray) =
        ByteBuffer.allocate(bytes.size + 8).putInt(bytes.size + 8).put(kind.encodeToByteArray()).put(bytes).array()
}
