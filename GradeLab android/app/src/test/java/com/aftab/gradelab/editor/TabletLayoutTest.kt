package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class TabletLayoutTest {
    @Test fun phonesAndSmallSplitWindowsKeepCompactControls() {
        assertNull(tabletLayout(412f, 766f, false))
        assertNull(tabletLayout(892f, 345f, true))
        assertNull(tabletLayout(599f, 960f, false))
        assertNull(tabletLayout(720f, 510f, true))
        assertNull(tabletLayout(1280f, 439f, true))
        assertNull(tabletLayout(800f, 639f, false))
    }

    @Test fun orientationUsesWindowBeforeSubtractingEditorBars() {
        assertEquals(TabletLayout.Stacked, tabletLayout(600f, 640f, false))
        assertEquals(TabletLayout.Stacked, tabletLayout(840f, 760f, false))
        assertEquals(TabletLayout.Columns, tabletLayout(840f, 760f, true))
        assertEquals(TabletLayout.Columns, tabletLayout(740f, 440f, true))
    }

    @Test fun landscapeKeepsVideoTimelineWithOtherToolsAndPortraitReclaimsTheSpace() {
        val wide = TabletLayout.Columns.panes(1280f, 720f, true, false, true, 82f)
        assertEquals(360f, wide.inspector!!.value)
        assertNotNull(wide.scope)
        assertNotNull(wide.tracks)
        assertNull(wide.preview)
        val portrait = TabletLayout.Stacked.panes(800f, 1100f, true, false, true, 82f)
        assertNotNull(portrait.preview)
        assertNotNull(portrait.scope)
        assertNull(portrait.tracks)
        assertNull(portrait.inspector)
        assertNotNull(TabletLayout.Stacked.panes(800f, 1100f, true, true, false, 82f).tracks)
    }

    @Test fun automaticTimelineGrowsWithRowsAndShortWindowsKeepScopesInline() {
        fun tracks(rows: Float) = TabletLayout.Columns.panes(1180f, 700f, true, true, false, rows).tracks!!.value
        assertTrue(tracks(82f) < tracks(164f))
        assertTrue(tracks(1000f) <= 700f * .28f)
        assertNull(TabletLayout.Columns.panes(960f, 490f, true, true, true, 82f).scope)
        val photo = TabletLayout.Columns.panes(960f, 490f, false, true, true, 82f)
        assertNotNull(photo.scope)
        assertNull(photo.tracks)
    }

    @Test fun savedSizesAreBoundedForEveryPaneAfterWindowChanges() {
        for (layout in TabletLayout.entries) {
            val wide = layout == TabletLayout.Columns
            val width = if (wide) 740f else 600f
            val flags = listOf(true, false)
            for (h in (if (wide) 440 else 640)..1600 step 7)
            for (video in flags) for (timeline in flags) for (scopes in flags)
            for (size in listOf(0f, 1f, 2000f)) {
                val panes = layout.panes(width, h.toFloat(), video, timeline, scopes, 1000f, size, size, size, size)
                val controls = if (!video) 48f else if (panes.tracks != null) 96f else 144f
                val tracks = panes.tracks?.let { it.value + TimelineChromeDp + DividerDp } ?: 0f
                val trace = panes.scope?.let { it.value + ScopeChromeDp + DividerDp } ?: 0f
                val available = h - controls - tracks - trace
                if (wide) {
                    assertTrue(width - panes.inspector!!.value - DividerDp >= 400f)
                    assertTrue(available >= 135.99f)
                } else {
                    val preview = panes.preview!!.value
                    assertTrue(preview >= 168f)
                    assertTrue(available - preview - DividerDp >= 165.99f)
                }
            }
        }
    }
}
