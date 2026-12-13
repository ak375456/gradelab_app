package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class CinemaDNATest {
    private val gray = intArrayOf(0x202020, 0x505050, 0x808080, 0xb0b0b0, 0xe0e0e0).opaque()
    private val reference = intArrayOf(0x102040, 0x405060, 0x808080, 0xc0b090, 0xffe0b0).opaque()
    private fun IntArray.opaque() = map { it or 0xff000000.toInt() }.toIntArray()

    @Test fun paletteAndIndependentControls() {
        val look = requireNotNull(CinemaDNA.match(gray, reference + intArrayOf(0xff000000.toInt(), 0xff)))
        assertEquals(reference.map { it and 0xffffff }, look.palette)
        assertTrue(look.tint(0)[2] > look.tint(0)[0])
        assertTrue(look.tint(2)[0] > look.tint(2)[2])
        val flat = look.copy(atmosphere = 0f)
        assertEquals(flat.tint(0)[0], flat.tint(2)[0], 0f)
        assertArrayEquals(FloatArray(4), flat.copy(color = 0f).tint(0), 0f)
        assertNull(CinemaDNA.match(gray, IntArray(10)))
    }

    @Test fun matchingAnIdenticalFrameIsNeutral() {
        val look = requireNotNull(CinemaDNA.match(reference, reference))
        assertTrue(look.lift.all { it == 0f })
        assertTrue(look.zones.flatten().all { it == 0f })
        assertEquals(look, GradeSettings(cinemaDNA = look).asGradePreset().cinemaDNA)
    }

    @Test fun monochromeReferencesAndFlatFramesAreStable() {
        val look = requireNotNull(CinemaDNA.match(IntArray(300) { 0xff5077aa.toInt() }, gray))
        assertTrue(look.zones.all { it.last() < 0f })
        assertTrue(look.anchors.zipWithNext().all { (a, b) -> b - a > .1f })
        assertTrue(look.lift.all { it in -.14f.. .14f })
    }
}
