package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class CompactColorLayoutTest {
    @Test fun compactAndExpandedUseDifferentKeysAndKeepThePictureVisible() {
        val normal = CompactColorLayout(700f, video = true, scopes = false, expanded = false)
        val expanded = normal.copy(expanded = true)
        assertNotEquals(colorPreviewKey(false), colorPreviewKey(true))
        assertTrue(expanded.preview(0f).value < normal.preview(0f).value)
        assertEquals(180f, expanded.preview(0f).value, .01f)
        assertEquals(120f, normal.preview(.01f).value, .01f)
        assertEquals(220f, normal.available - normal.preview(.99f).value, .01f)
    }

    @Test fun savedSizeIsProportionalAcrossVideoAndPhotoAndRespectsScopeSpace() {
        val photo = CompactColorLayout(810f, video = false, scopes = false, expanded = false)
        val video = photo.copy(video = true)
        val scoped = video.copy(scopes = true)
        for (layout in listOf(photo, video, scoped)) {
            assertEquals(.42f, layout.preview(.42f).value / layout.available, .001f)
        }
        assertTrue(scoped.dockScope)
        assertEquals(CompactTraceHeight + ScopeChromeDp, video.available - scoped.available, .01f)
        assertEquals(video.available, scoped.copy(expanded = true).available, .01f)
        assertFalse(scoped.copy(expanded = true).dockScope)
        assertFalse(scoped.copy(height = 420f).dockScope)
    }

    @Test fun compactSizesAreSafeAfterResizeOrInvalidPreferences() {
        for (height in listOf(416f, 470f, 572f, 695f, 886f, 1200f)) {
            for (video in listOf(false, true)) for (expanded in listOf(false, true)) {
                val layout = CompactColorLayout(height, video, true, expanded)
                assertEquals(layout.preview(0f).value, layout.preview(Float.NaN).value, .01f)
                assertEquals(layout.preview(0f).value, layout.preview(Float.POSITIVE_INFINITY).value, .01f)
                for (fraction in listOf(-1f, .1f, .3f, .7f, 2f)) {
                    val picture = layout.preview(fraction).value
                    assertTrue(picture > 0f)
                    assertTrue(layout.available - picture >= minOf(220f, layout.available * .65f) - .01f)
                }
            }
        }
    }

    @Test fun curvesKeepBothChannelControlsAndGraphVisibleOnPhone() {
        for (expanded in listOf(false, true)) {
            val layout = CompactColorLayout(678f, video = true, scopes = false, expanded, curves = true)
            val reserved = compactCurveHeight(expanded) + 104f
            assertTrue(layout.available - layout.preview(0f).value >= reserved)
            assertTrue(layout.preview(.99f).value >= 120f)
        }
    }

    @Test fun everyCompactParameterHasAnAccentAndToolGroupsMatch() {
        val params = Adjustment.entries.filter { it.tool == GradeTool.Light || it.tool == GradeTool.Color }
        assertEquals(10, params.size)
        assertEquals(7, params.map { it.compactTint }.distinct().size)
        assertEquals(GradeTool.Light.compactTint, Adjustment.Exposure.compactTint)
        assertEquals(GradeTool.Color.compactTint, Adjustment.Tint.compactTint)
        assertEquals(GradeTool.Curves.compactTint, GradeTool.Warper.compactTint)
    }
}
