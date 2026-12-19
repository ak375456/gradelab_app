package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.*

private val Gold = Color(0xFFFFC45B)
private val Rose = Color(0xFFFF8CB5)
private val Violet = Color(0xFFBA9CFF)
private val Mint = Color(0xFF57DEC0)
private val Cyan = Color(0xFF66D4E6)

internal val GradeTool.compactTint get() = when (this) {
    GradeTool.Light, GradeTool.Relight -> Gold
    GradeTool.Color, GradeTool.Skin, GradeTool.Balance, GradeTool.Wheels, GradeTool.Hsl -> Rose
    GradeTool.Palette, GradeTool.CinemaDNA, GradeTool.Curves, GradeTool.Warper -> Violet
    GradeTool.Layers, GradeTool.Noise, GradeTool.Scene, GradeTool.Match -> Cyan
    GradeTool.Masks, GradeTool.Local -> Accent
    GradeTool.FilmLab, GradeTool.Vignette, GradeTool.Effects, GradeTool.Looks -> Mint
}

internal val Adjustment.compactTint get() = when (this) {
    Adjustment.Exposure, Adjustment.Highlights, Adjustment.Temperature -> Gold
    Adjustment.Contrast, Adjustment.Blacks -> Violet
    Adjustment.Whites -> Color.White
    Adjustment.Saturation -> Cyan
    Adjustment.Shadows, Adjustment.ShadowYellowBlue, Adjustment.MidtoneYellowBlue, Adjustment.HighlightYellowBlue -> Accent
    Adjustment.Tint, Adjustment.ShadowCyanRed, Adjustment.MidtoneCyanRed, Adjustment.HighlightCyanRed -> Rose
    Adjustment.Vibrance, Adjustment.ShadowMagentaGreen, Adjustment.MidtoneMagentaGreen, Adjustment.HighlightMagentaGreen -> Mint
}

@Composable
private fun ParameterIcon(item: Adjustment) {
    val tint = item.compactTint
    val size = Modifier.size(19.dp)
    when (item) {
        Adjustment.Temperature -> WorkspaceGlyph(WorkspaceGlyphKind.Temperature, tint, size)
        Adjustment.Tint -> WorkspaceGlyph(WorkspaceGlyphKind.Eyedropper, tint, size)
        Adjustment.Highlights -> WorkspaceGlyph(WorkspaceGlyphKind.Light, tint, size)
        else -> Canvas(size) {
            val u = this.size.minDimension / 24f
            fun line(x: Float, y: Float, x2: Float, y2: Float) =
                drawLine(tint, Offset(x*u, y*u), Offset(x2*u, y2*u), 1.8f*u, StrokeCap.Round)
            fun ring() = drawCircle(tint, 9.6f*u, style = Stroke(1.7f*u))
            when (item) {
                Adjustment.Exposure -> {
                    ring()
                    line(7f, 9f, 13f, 9f)
                    line(10f, 6f, 10f, 12f)
                    line(11f, 16f, 17f, 16f)
                }
                Adjustment.Contrast -> {
                    ring()
                    drawArc(tint, 90f, 180f, true, Offset(2.4f*u, 2.4f*u), Size(19.2f*u, 19.2f*u))
                }
                Adjustment.Whites -> ring()
                Adjustment.Blacks -> drawCircle(tint, 10f*u)
                Adjustment.Shadows -> drawPath(Path().apply {
                    moveTo(10f*u, 2f*u)
                    cubicTo(-3f*u, 6f*u, 2f*u, 25f*u, 15f*u, 21f*u)
                    quadraticTo(20f*u, 20f*u, 22f*u, 15f*u)
                    cubicTo(13f*u, 18f*u, 6f*u, 10f*u, 10f*u, 2f*u)
                    close()
                }, tint)
                Adjustment.Saturation -> drawPath(Path().apply {
                    moveTo(12f*u, 1f*u)
                    cubicTo(11f*u, 4f*u, 4f*u, 10f*u, 4f*u, 15f*u)
                    cubicTo(4f*u, 25f*u, 20f*u, 25f*u, 20f*u, 15f*u)
                    cubicTo(20f*u, 10f*u, 13f*u, 4f*u, 12f*u, 1f*u)
                }, tint)
                Adjustment.Vibrance -> {
                    fun star(x: Float, y: Float, r: Float) = drawPath(Path().apply {
                        moveTo(x*u, (y-r)*u)
                        quadraticTo(x*u, y*u, (x+r)*u, y*u)
                        quadraticTo(x*u, y*u, x*u, (y+r)*u)
                        quadraticTo(x*u, y*u, (x-r)*u, y*u)
                        quadraticTo(x*u, y*u, x*u, (y-r)*u)
                    }, tint)
                    star(10f, 14f, 10f)
                    star(18f, 5f, 5f)
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun ExpandColorButton(expanded: Boolean, toggle: () -> Unit) {
    val label = stringResource(if (expanded) R.string.color_restore else R.string.color_expand)
    IconButton(onClick = toggle, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        Canvas(Modifier.size(19.dp)) {
            val u = size.minDimension / 24f
            for (side in listOf(-1, 1)) {
                fun point(offset: Float) = (12f + side * offset) * u
                val tip = point(if (expanded) 2f else 9f)
                val tail = point(if (expanded) 9f else 2f)
                val bend = point(if (expanded) 8f else 3f)
                fun segment(x: Float, y: Float) = drawLine(TextSecondary, Offset(tip, tip), Offset(x, y), 2f*u, StrokeCap.Round)
                segment(tail, tail)
                segment(tip, bend)
                segment(bend, tip)
            }
        }
    }
}

@Composable
private fun <T> ColorSelector(
    label: String, options: List<T>, current: T, title: (T) -> Int, enabled: Boolean,
    icon: @Composable (T) -> Unit, choose: (T) -> Unit, keyframeHelp: (() -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val text = stringResource(title(current))
    Box {
        Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled, role = Role.Button) { menu = true }
            .semantics { contentDescription = label; stateDescription = text }
            .heightIn(min = 48.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            icon(current)
            Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleSmall,
                color = if (enabled) TextPrimary else TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.size(14.dp))
        }
        GradeLabMenu(menu, { menu = false }) {
            for (item in options) {
                GradeLabMenuItem(text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(title(item)), Modifier.weight(1f, fill = false))
                        if (isProChoice(item)) ProBadge(Modifier.padding(start = 6.dp))
                    }
                }, leadingIcon = { icon(item) }, checked = item == current, onClick = {
                    menu = false
                    if (item != current) choose(item)
                })
            }
            if (keyframeHelp != null) {
                GradeLabMenuDivider()
                MenuAction(R.string.keyframe_help, WorkspaceGlyphKind.Keyframe) { menu = false; keyframeHelp() }
            }
        }
    }
}

@Composable
internal fun CompactColorBar(
    tool: GradeTool, adjustment: Adjustment, video: Boolean, enabled: Boolean, animated: Set<GradeTool>,
    expanded: Boolean, toggle: (() -> Unit)?, chooseTool: (GradeTool) -> Unit, chooseParameter: (Adjustment) -> Unit,
) {
    var help by rememberSaveable { mutableStateOf(false) }
    val hasParameter = tool == GradeTool.Light || tool == GradeTool.Color
    val tools = remember(video) { GradeTool.entries.filter { video || !it.timelineOnly } }
    val parameters = remember(tool) { Adjustment.entries.filter { it.tool == tool } }
    val parameter: @Composable () -> Unit = {
        ColorSelector(stringResource(R.string.color_adjustment), parameters, adjustment, { it.label }, enabled,
            icon = { ParameterIcon(it) }, choose = chooseParameter)
    }
    BoxWithConstraints(Modifier.fillMaxWidth().background(Panel).padding(start = 6.dp, end = 4.dp)) {
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.titleSmall
        val inline = !hasParameter || with(LocalDensity.current) {
            val titles = measurer.measure(stringResource(tool.label), style, softWrap = false).size.width +
                measurer.measure(stringResource(adjustment.label), style, softWrap = false).size.width
            titles.toDp() + 132.dp + (if (toggle != null) 48.dp else 0.dp) <= maxWidth
        }
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    ColorSelector(stringResource(R.string.color_tool_selector), tools, tool, { it.label }, true,
                        icon = { item ->
                            Box(Modifier.size(28.dp).background(item.compactTint.copy(alpha = .12f), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center) {
                                WorkspaceGlyph(item.icon, item.compactTint, Modifier.size(18.dp))
                                if (item in animated) Spacer(Modifier.align(Alignment.TopEnd).size(6.dp).background(Accent, CircleShape))
                            }
                        }, choose = chooseTool, keyframeHelp = if (video) ({ help = true }) else null)
                }
                if (inline && hasParameter) parameter()
                if (toggle != null) ExpandColorButton(expanded, toggle)
            }
            if (!inline) parameter()
        }
    }
    HorizontalDivider(color = Outline.copy(alpha = .7f))
    if (help) KeyframeHelpDialog { help = false }
}

@Composable
internal fun rememberColorSize(layout: CompactColorLayout): PanePreference {
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(context, layout.expanded, layout.available) {
        PanePreference(context.getSharedPreferences("compact_color_layout", 0),
            colorPreviewKey(layout.expanded), layout.available)
    }
}
