package com.aftab.gradelab.editor

/** All dimensions are dp inside the editor, after the header, insets and any full-width tool strip. */
internal enum class TabletLayout { PhoneColumns, Columns, Stacked }

internal fun tabletLayout(
    width: Float, height: Float, landscape: Boolean, compactHeight: Boolean = false,
): TabletLayout? = when {
    landscape && !compactHeight && width >= 740 && height >= 440 -> TabletLayout.Columns
    landscape && width >= 560 && height >= 260 -> TabletLayout.PhoneColumns
    !landscape && width >= 600 && height >= 640 -> TabletLayout.Stacked
    else -> null
}

internal data class PaneSize(val minimum: Float, val maximum: Float, val automatic: Float, val preferred: Float) {
    val value = (if (preferred > 0f) preferred else automatic).coerceIn(minimum, maximum)
}

internal const val PhoneTrackDp = 36
internal const val PhoneViewerDp = 40f
internal const val PhoneDividerDp = 12f
internal const val DividerDp = 20f
internal const val TimelineChromeDp = 85f // ruler, separator, actions
internal const val ScopeChromeDp = 56f // selector, settings, padding

internal data class TabletPanes(
    val inspector: PaneSize?,
    val preview: PaneSize?,
    val tracks: PaneSize?,
    val scope: PaneSize?,
)

/** Reserve space for the other panes before applying a saved size from a larger window. */
internal fun TabletLayout.panes(
    width: Float, height: Float, video: Boolean, timeline: Boolean, scopes: Boolean, rowsHeight: Float,
    toolsWidth: Float = 0f, previewHeight: Float = 0f, tracksHeight: Float = 0f, scopeHeight: Float = 0f,
): TabletPanes {
    if (this == TabletLayout.PhoneColumns) {
        // Keep both the transport and inspector usable even after resizing a wider window.
        val minimum = minOf(260f, width * .34f)
        val maximum = minOf(440f, width * .6f, width - DividerDp - 300f).coerceAtLeast(minimum)
        val inspector = PaneSize(minimum, maximum, (width * .37f).coerceIn(300f, 360f), toolsWidth)
        val tracks = if (video && timeline) {
            val row = PhoneTrackDp.toFloat()
            val chrome = PhoneViewerDp + 48f + PhoneDividerDp + TimelineChromeDp
            val maximumTracks = minOf(height * .42f, height - chrome - 64f).coerceAtLeast(row)
            PaneSize(row, maximumTracks, row, tracksHeight)
        } else null
        return TabletPanes(inspector, null, tracks, null)
    }
    val wide = this == TabletLayout.Columns
    val inspector = if (wide) PaneSize(320f, minOf(620f, width - DividerDp - 400f), 360f, toolsWidth) else null
    val minPicture = if (wide) 136f else 168f
    val minInspector = if (wide) 0f else 166f
    val showTracks = video && (wide || timeline)
    val viewerControls = 48f + (if (video) 48f else 0f) + (if (video && !showTracks) 48f else 0f)
    val minTracks = 76f
    val trackChrome = if (showTracks) TimelineChromeDp + DividerDp else 0f
    val maxCombined = height - minInspector - viewerControls - trackChrome - (if (wide) 0f else DividerDp)
    // Short landscape windows keep scopes in the scrollable inspector.
    val scopeBudget = maxCombined - minPicture - (if (showTracks) minTracks else 0f) - DividerDp - ScopeChromeDp
    val scope = if (scopes && scopeBudget >= 90f) {
        PaneSize(90f, minOf(scopeBudget, height * .35f), if (wide) 124f else 148f, scopeHeight)
    } else null
    val available = maxCombined - (scope?.let { it.value + ScopeChromeDp + DividerDp } ?: 0f)
    val preview = if (wide) null else PaneSize(minPicture,
        minOf(height * .72f, available - if (showTracks) minTracks else 0f),
        height * (if (showTracks) .36f else .46f), previewHeight)
    val tracks = if (showTracks) PaneSize(minTracks,
        minOf(height * .48f, available - (preview?.value ?: minPicture)),
        rowsHeight.coerceIn(90f, height * .28f), tracksHeight) else null
    return TabletPanes(inspector, preview, tracks, scope)
}
