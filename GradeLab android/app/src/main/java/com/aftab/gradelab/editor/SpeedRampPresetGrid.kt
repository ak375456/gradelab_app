package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.SurfaceHigh
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

@Composable
internal fun SpeedRampPresetGrid(
    clip: VideoClip, enabled: Boolean, onCustom: () -> Unit, onPreset: (SpeedRampPreset?) -> Unit,
) {
    val matched = remember(clip.startMs, clip.endMs, clip.speedPoints) { clip.matchingSpeedRampPreset() }
    val hasRamp = clip.speedPoints.isNotEmpty()
    val titles = listOf(R.string.speed_ramp_none, R.string.speed_ramp_custom) + SpeedRampPreset.entries.map { it.title }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = when {
            maxWidth < 260.dp || LocalDensity.current.fontScale >= 1.5f -> 2
            maxWidth >= 520.dp -> 4
            else -> 3
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.speed_ramp_presets), color = TextSecondary,
                style = MaterialTheme.typography.titleSmall)
            for (row in titles.indices.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (tile in row) {
                        val preset = if (tile >= 2) SpeedRampPreset.entries[tile - 2] else null
                        val selected = when (tile) {
                            0 -> !hasRamp
                            1 -> hasRamp && matched == null
                            else -> preset == matched
                        }
                        val label = stringResource(titles[tile])
                        val description = preset?.let { stringResource(it.description) }
                        RampPresetTile(label, description, selected, enabled, Modifier.weight(1f), onClick = {
                            if (tile == 1) onCustom() else onPreset(preset)
                        }) {
                            if (preset == null) {
                                val icon = if (tile == 0) WorkspaceGlyphKind.None else WorkspaceGlyphKind.Hsl
                                WorkspaceGlyph(icon, if (tile == 0) TextSecondary else Accent, Modifier.size(24.dp))
                            } else {
                                val rates = remember(preset, clip.startMs, clip.endMs, clip.reversed) {
                                    preset.previewRates(clip)
                                }
                                RampPresetCurve(rates, enabled)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun RampPresetTile(
    label: String,
    description: String?,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    graphic: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(9.dp)
    Column(
        modifier.clip(shape).selectable(selected, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (description == null) Modifier else Modifier.semantics { stateDescription = description }),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().height(54.dp)
                .background(if (selected) SurfaceHigh else Raised, shape)
                .border(1.dp, if (selected) Accent else Color.Transparent, shape)
                .padding(horizontal = 9.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) { graphic() }
        Text(label, Modifier.padding(top = 4.dp, bottom = 3.dp),
            color = if (selected) TextPrimary else TextSecondary, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun RampPresetCurve(rates: List<Double>, enabled: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        fun y(rate: Double) = size.height * (1f - speedFraction(rate))
        val edge = .5.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        for (line in listOf(edge, size.height - edge)) {
            drawLine(Outline, Offset(0f, line), Offset(size.width, line), edge, pathEffect = dash)
        }
        val normal = y(1.0)
        drawLine(Outline, Offset(0f, normal), Offset(size.width, normal), 1.dp.toPx())
        val path = Path()
        rates.forEachIndexed { index, rate ->
            val x = edge + (size.width - 2 * edge) * index / rates.lastIndex
            val at = y(rate).coerceIn(edge, (size.height - edge).coerceAtLeast(edge))
            if (index == 0) path.moveTo(x, at) else path.lineTo(x, at)
        }
        drawPath(path, if (enabled) Accent else TextSecondary,
            style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
