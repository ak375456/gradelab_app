package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class SelectiveColorDeviceTest {
    private val looks = LookLibrary(InstrumentationRegistry.getInstrumentation().targetContext)
    private val swatch = PaletteColor.original(listOf(.75f, .5f, .375f)).copy(hue = 210f)
    private val palette = GradeSettings(palette = listOf(swatch))
    private val guarded = palette.copy(skinProtection = SkinProtection(1f))

    @Test fun projectValuesRoundTrip() {
        val skin = requireNotNull(guarded.skinProtection)
        assertEquals(skin, SkinProtection.read(JSONArray(skin.json().toString())))
        assertEquals(guarded.palette, PaletteColor.read(JSONArray(JSONArray(guarded.palette.map { it.json() }).toString())))
        assertTrue(PaletteColor.read(null).isEmpty())
        assertNull(SkinProtection.read(null))
    }

    @Test fun gradedFramesAndCustomLutsAgree() {
        val frame = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.rgb(191, 128, 96))
        fun sample(grade: GradeSettings): List<Float> {
            val data = CubeExporter.render(grade, 17, looks)
            val cube = ByteBuffer.wrap(CubeLook.compile(data.inputStream())).order(ByteOrder.LITTLE_ENDIAN)
            cube.position(LookAtlas.HeaderBytes + 6 * (12 + 8 * 17 + 6 * 289))
            val rgb = List(3) { (cube.short.toInt() and 65535) / 65535f }
            val preview = gradedComparisonFrame(frame, grade, looks, false).getPixel(8, 8)
            val values = listOf(Color.red(preview), Color.green(preview), Color.blue(preview))
            for (c in 0..2) assertEquals(values[c] / 255f, rgb[c], .012f)
            return rgb
        }
        val edited = sample(palette)
        for (c in 0..2) assertEquals(swatch.target[c], edited[c], .0001f)
        val skin = sample(guarded)
        assertEquals(.375f, skin[0] - skin[2], .0001f)
        fun luma(rgb: List<Float>) = rgb[0] * .2126f + rgb[1] * .7152f + rgb[2] * .0722f
        assertEquals(luma(edited), luma(skin), .0001f)
    }

    @Test fun photoProtectionWorksWithoutDnaOrPalette() {
        val frame = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.rgb(183, 125, 92))
        val mono = GradeSettings(adjustments = mapOf(Adjustment.Saturation to -100f))
        val grade = mono.copy(skinProtection = SkinProtection(1f))
        fun preview(settings: GradeSettings) = gradedComparisonFrame(frame, settings, looks, true).getPixel(8, 8)
        val before = preview(mono)
        assertEquals(Color.red(before).toFloat(), Color.blue(before).toFloat(), 2f)
        val after = preview(grade)
        assertTrue(Color.red(after) - Color.blue(after) > 60)
        frame.eraseColor(Color.BLUE)
        assertEquals(preview(mono), preview(grade))
    }
}
