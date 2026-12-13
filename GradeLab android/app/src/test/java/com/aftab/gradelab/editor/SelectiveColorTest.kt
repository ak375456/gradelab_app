package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class SelectiveColorTest {
    @Test fun samplingIsStableAndDoesNotAlterUneditedColors() {
        val pixels = intArrayOf(0xff000000.toInt(), 0xff434657.toInt(), 0xffb57e55.toInt(),
            0xff51c782.toInt(), 0xffeaffff.toInt(), 0x00ff0000)
        val sampled = PaletteColor.extract(pixels, false)
        assertEquals(5, sampled.size)
        assertEquals(sampled, PaletteColor.extract(pixels.reversedArray(), false))
        assertTrue(sampled.all { it.delta().all { value -> value == 0f } })
        assertTrue(PaletteColor.extract(IntArray(8), false).isEmpty())
        assertEquals(1, PaletteColor.extract(IntArray(4000) { 0xffaaaaaa.toInt() }, true).size)
    }

    @Test fun swatchEditingAndPresetPreserveSourceAndSkinSettings() {
        val swatch = PaletteColor.original(listOf(1f, 0f, 0f))
        val edited = swatch.copy(hue = 240f)
        assertEquals(swatch.source, edited.source)
        assertEquals(listOf(0f, 0f, 1f), edited.target)
        val grade = GradeSettings(skinProtection = SkinProtection(.8f), palette = listOf(edited))
        assertEquals(grade, grade.asGradePreset())
        assertEquals(grade, grade.cubeGrade(false))
    }
}
