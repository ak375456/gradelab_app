package com.aftab.gradelab.editor

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LookAtlasTest {
    @Test
    fun samplesStayRedFastestAndBlueMovesBetweenTiles() {
        val bytes = ByteBuffer.allocate(16 + 8 * 6).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("GLUT".encodeToByteArray()).putShort(1).putShort(2).putInt(8).putInt(0)
        for (blue in 0..1) {
            for (green in 0..1) {
                for (red in 0..1) {
                    bytes.putShort((red * 65535).toShort())
                    bytes.putShort((green * 65535).toShort())
                    bytes.putShort((blue * 65535).toShort())
                }
            }
        }

        val atlas = LookAtlas.decode(bytes.array())
        assertEquals(2, atlas.edge)
        assertEquals(2, atlas.columns)
        assertEquals(0xff0000ff.toInt(), atlas.pixels.getInt(4))
        assertEquals(0x00ff00ff, atlas.pixels.getInt(atlas.width * 4))
        assertEquals(0x0000ffff, atlas.pixels.getInt(8))
        assertEquals(0xffffffff.toInt(), atlas.pixels.getInt((atlas.width * 2 - 1) * 4))
        assertEquals(0xff4080bf.toInt(), atlas.sample(.25f, .5f, .75f, photo = false))
        assertEquals(0xffff0000.toInt(), atlas.sample(1f, 0f, 0f, photo = true))
    }

    @Test
    fun legacyLookNamesResolveToTheSameAssetsAsFilenameIds() {
        for ((legacy, filename) in listOf(
            "WarmCinema" to "Warm_Cinema.cube", "TealOrange" to "Teal_Orange.cube", "SoftFilm" to "Soft_Film.cube",
        )) {
            assertEquals(BundledLook(filename), Look.restore(legacy))
            assertEquals(BundledLook(filename), Look.restore(filename))
        }
        assertEquals(BundledLook("Serenity.CUBE"), Look.restore("Serenity.CUBE"))
        assertEquals(Look.None, Look.restore(""))
    }

    @Test
    fun bundledCubesDecodeAndSampleThroughTheSharedAtlas() {
        val files = File("src/main/assets/looks").listFiles { file -> file.extension == "gclut" }.orEmpty()
        assertTrue("Expected the full bundled LUT catalog", files.size >= 55)
        for (file in files) {
            val atlas = LookAtlas.decode(file.readBytes())
            assertEquals(file.name, 255, atlas.sample(.25f, .5f, .75f, photo = false) ushr 24)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTruncatedPayload() {
        val bytes = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("GLUT".encodeToByteArray()).putShort(1).putShort(2).putInt(8).putInt(0)
        LookAtlas.decode(bytes.array())
    }
}
