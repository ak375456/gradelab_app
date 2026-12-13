package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class CubeExportDeviceTest {
    private val looks = LookLibrary(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun cube(grade: GradeSettings, size: Int): ByteBuffer {
        val data = CubeExporter.render(grade, size, looks)
        val result = ByteBuffer.wrap(CubeLook.compile(data.inputStream())).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(size, result.getShort(6).toInt())
        result.position(LookAtlas.HeaderBytes)
        return result
    }

    @Test fun identityHasRedFirstAndSixteenBitPrecision() {
        for (size in CubeExporter.sizes) {
            val result = cube(GradeSettings(), size)
            for (i in 0 until size * size * size) {
                var position = i
                for (c in 0..2) {
                    val expected = (position % size) / (size - 1f)
                    val actual = (result.short.toInt() and 65535) / 65535f
                    if (abs(actual - expected) > 0.00002f) fail("Grid $size sample $i channel $c was $actual, expected $expected")
                    position /= size
                }
            }
            assertFalse(result.hasRemaining())
        }
    }

    @Test fun gradeMatchesRec709Preview() {
        val dna = requireNotNull(CinemaDNA.match(IntArray(10) { Color.GRAY }, IntArray(10) { Color.rgb(75, 120, 185) }))
        val grade = GradeSettings(adjustments = mapOf(Adjustment.MidtoneCyanRed to 30f),
            look = looks.bundled.first().look, intensity = 45, cinemaDNA = dna, finishing = mapOf(FinishControl.Fade to 30f))
        val result = cube(grade, 17)
        val input = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        for (level in listOf(0, 4, 8, 12, 16)) {
            val gray = (level * 255 + 8) / 16
            input.eraseColor(Color.rgb(gray, gray, gray))
            val preview = gradedComparisonFrame(input, grade, looks, photo = false).getPixel(8, 8)
            result.position(LookAtlas.HeaderBytes + 6 * level * (1 + 17 + 289))
            for (channel in listOf(Color.red(preview), Color.green(preview), Color.blue(preview))) {
                assertEquals(channel / 255f, (result.short.toInt() and 65535) / 65535f, 0.012f)
            }
        }
    }

    @Test(expected = CubeExporter.MissingLook::class)
    fun missingLookDoesNotSilentlyExportNeutral() {
        CubeExporter.render(GradeSettings(look = BundledLook("missing-lut.cube")), 17, looks)
    }
}
