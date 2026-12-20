package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background

@Composable
internal fun HslSwatches(
    selected: HueBand, enabled: Boolean, animated: (HueBand) -> Boolean = { false }, choose: (HueBand) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth).selectableGroup(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (band in HueBand.entries) {
                val active = selected == band
                val name = stringResource(band.label)
                val swatch = GradeSpectra.hueColor(band.center, .85f, .96f)
                val hasAnimation = animated(band)
                Canvas(
                    Modifier.size(48.dp).revealGradeChoice(active).clip(CircleShape)
                        .selectable(active, enabled = enabled, role = Role.Tab, onClick = { choose(band) })
                        .semantics { contentDescription = name },
                ) {
                    val alpha = if (enabled) 1f else .45f
                    drawCircle(swatch, 12.dp.toPx(), alpha = alpha)
                    if (active) drawCircle(TextPrimary, 17.dp.toPx(), alpha = alpha, style = Stroke(2.dp.toPx()))
                    if (hasAnimation) {
                        val dot = center + Offset(12.dp.toPx(), -12.dp.toPx())
                        drawCircle(Background, 4.dp.toPx(), dot)
                        drawCircle(Accent, 3.dp.toPx(), dot)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WheelRangeSelector(selected: WheelRange, enabled: Boolean, choose: (WheelRange) -> Unit) {
    GradeSegmentedSelector(WheelRange.entries, selected, { it.label }, enabled, choose = choose)
}

@Composable
internal fun <T> GradeSegmentedSelector(
    options: List<T>, selected: T, label: (T) -> Int, enabled: Boolean,
    compact: Boolean = false, choose: (T) -> Unit,
) {
    val labels = options.map { stringResource(label(it)) }
    val type = MaterialTheme.typography
    val style = (if (compact) type.labelMedium else type.labelLarge).copy(fontWeight = FontWeight.SemiBold)
    val inset = if (compact) 4.dp else 8.dp
    val measurer = rememberTextMeasurer()
    val widest = labels.maxOf { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width }
    val minimumWidth = with(LocalDensity.current) { (widest + 2 * inset.roundToPx()).toDp() }
    val tint = TextPrimary.copy(alpha = if (enabled) 1f else .45f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(48.dp, minimumWidth, (maxWidth - 4.dp) / options.size)
        val scroll = rememberScrollState()
        val widthPx = with(LocalDensity.current) { width.roundToPx() }
        val index = options.indexOf(selected)
        // A nested selector must reveal its own option without scrolling the whole inspector.
        LaunchedEffect(index, widthPx, scroll.viewportSize) {
            val viewport = scroll.viewportSize
            if (index < 0 || viewport == 0) return@LaunchedEffect
            val start = index * widthPx
            val end = start + widthPx
            if (start < scroll.value || end > scroll.value + viewport) {
                scroll.scrollTo((start + (widthPx - viewport) / 2).coerceAtLeast(0))
            }
        }
        Box(Modifier.horizontalScroll(scroll)) {
            Box(Modifier.matchParentSize().padding(vertical = 6.dp).background(Color(0xFF2C2D30), CircleShape))
            Row(Modifier.selectableGroup().padding(horizontal = 2.dp)) {
                for ((index, option) in options.withIndex()) {
                    val active = selected == option
                    Box(
                        Modifier.width(width).heightIn(min = 48.dp).clip(CircleShape)
                            .selectable(active, enabled = enabled, role = Role.Tab, onClick = { choose(option) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            labels[index],
                            Modifier.fillMaxWidth().background(
                                if (active) Color(0xFF6B6D74) else Color.Transparent,
                                CircleShape,
                            ).padding(horizontal = inset, vertical = 7.dp),
                            color = tint, style = style, maxLines = 1, softWrap = false,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
