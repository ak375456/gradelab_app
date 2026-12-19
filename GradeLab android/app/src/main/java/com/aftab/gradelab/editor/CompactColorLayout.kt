package com.aftab.gradelab.editor

internal const val CompactTraceHeight = 76f
internal const val ViewerToolbarHeight = 48f
internal const val CompactColorMinimumHeight = 416f

internal fun compactCurveHeight(expanded: Boolean) = if (expanded) 250f else 178f

internal fun colorPreviewKey(expanded: Boolean) =
    if (expanded) "expanded_preview_fraction" else "preview_fraction"

/** Height excludes the project header and footer. Only the picture and inspector share this space. */
internal data class CompactColorLayout(val height: Float, val video: Boolean, val scopes: Boolean, val expanded: Boolean,
                                      val curves: Boolean = false) {
    val movable = (height - ViewerToolbarHeight - DividerDp - (if (video) 96f else 0f)).coerceAtLeast(0f)
    // In small windows leave the scope in the scrollable inspector rather than squeezing out the controls.
    val dockScope = scopes && !expanded && movable >= CompactTraceHeight + ScopeChromeDp + 260f
    val available = movable - if (dockScope) CompactTraceHeight + ScopeChromeDp else 0f

    fun preview(fraction: Float): PaneSize {
        // The compact Curves header and channel strip each use a 48dp touch row.
        val controls = if (curves) compactCurveHeight(expanded) + 104f else 220f
        val maximum = available - minOf(controls, maxOf(available * .65f, available - 120f))
        val automatic = if (expanded) minOf(180f, height * .28f) else height * .46f
        val stored = if (fraction.isFinite() && fraction > 0f) fraction * available else 0f
        return PaneSize(minOf(120f, maximum), maximum, automatic, stored)
    }
}
