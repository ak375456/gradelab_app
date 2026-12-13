package com.aftab.gradelab.editor

import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class CubeExporterTest {
    @Test fun spatialEffectsAreExcludedAndLookIsOptional() {
        val original = GradeSettings(look = BundledLook("custom.cube"), intensity = 46,
            localMask = LocalMask(), finishing = mapOf(FinishControl.Fade to 40f,
                FinishControl.Vignette to 80f, FinishControl.Grain to 60f, FinishControl.NoiseLuma to 30f))
        val global = original.cubeGrade(true)
        assertEquals(original.look, global.look)
        assertEquals(46, global.intensity)
        assertNull(global.localMask)
        assertEquals(mapOf(FinishControl.Fade to 40f), global.finishing)
        assertEquals(Look.None, original.cubeGrade(false).look)
        assertEquals(Look.None, original.copy(intensity = 0).cubeGrade(true).look)
        assertNull(proGradeRequirement(original.cubeGrade(false)))
        assertNotNull(original.localMask)
    }

    @Test fun sixDecimalTextRoundTripsEveryChannelThroughImporter() {
        val size = 33
        val count = size * size * size
        val pixels = ByteBuffer.allocate(count * 8)
        for (i in 0 until count * 3) {
            val index = i / 3 * 8 + i % 3
            pixels.put(index, (i shr 8).toByte())
            pixels.put(index + 4, i.toByte())
        }
        val text = CubeExporter.encode(pixels, size)
        val compiled = ByteBuffer.wrap(CubeLook.compile(text.inputStream())).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(size, compiled.getShort(6).toInt())
        for (i in 0 until count * 3) assertEquals(i.toShort(), compiled.getShort(LookAtlas.HeaderBytes + 2 * i))
    }
}
