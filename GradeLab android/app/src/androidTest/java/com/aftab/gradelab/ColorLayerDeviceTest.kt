package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class ColorLayerDeviceTest {
    private val looks = LookLibrary(InstrumentationRegistry.getInstrumentation().targetContext)
    private val light = AdjustmentLayer("Light", linked = true, exposure = 1f)
    private val contrast = AdjustmentLayer("Contrast", contrast = 75f)
    private val frame = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
    private fun render(grade: GradeSettings) = gradedComparisonFrame(frame, grade, looks, false).getPixel(32, 32)

    @Test fun orderedLayersAndOpacityChangePixels() {
        fun red(vararg layers: AdjustmentLayer) = Color.red(render(GradeSettings(adjustmentLayers = layers.toList())))
        assertNotEquals(red(light, contrast), red(contrast, light))
        assertEquals(red(), red(light.copy(enabled = false)))
        assertEquals(red(), red(light.copy(opacity = 0f)))
        assertTrue(red(light.copy(opacity = .5f)) in red() + 1 until red(light))
        assertTrue(red(*Array(6) { light.copy(exposure = .1f) }) > red(light.copy(exposure = .4f)))
    }

    @Test fun layersAndFilmPersistAndRender() {
        val layers = listOf(light, contrast)
        val film = FilmPrint(FilmStock.Tungsten)
        assertEquals(layers, AdjustmentLayer.read(JSONArray(JSONArray(layers.map { it.json() }).toString())))
        assertEquals(film, FilmPrint.read(JSONObject(film.json().toString())))
        val grade = GradeSettings(filmPrint = film, adjustmentLayers = layers)
        assertEquals(render(grade.resolvingFilm()), render(grade))
        assertNotEquals(render(GradeSettings()), render(grade))
        assertTrue(CubeExporter.render(grade.cubeGrade(true), 17, looks).isNotEmpty())
    }
}
