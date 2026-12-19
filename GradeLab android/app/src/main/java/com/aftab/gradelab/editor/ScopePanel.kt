package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import com.aftab.gradelab.ui.theme.Viewer
import kotlin.math.sqrt

private val Channels = listOf(Color(0xFFFF7380), Color(0xFF64D890), Color(0xFF68AFFE))
private const val DefaultScopeIntensity = .8f

@Composable
internal fun ScopePanel(frame: ScopeFrame?, display: ScopeDisplay, updateDisplay: (ScopeDisplay) -> Unit,
                        docked: Boolean = false, compact: Boolean = false) {
    val pro = com.aftab.gradelab.purchases.ProBilling.get(androidx.compose.ui.platform.LocalContext.current)
    var mode by rememberSaveable { mutableStateOf(ScopeMode.Histogram) }
    androidx.compose.runtime.LaunchedEffect(pro.hasPro) {
        if (!pro.hasPro) mode = ScopeMode.Histogram
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var intensity by rememberSaveable { mutableFloatStateOf(DefaultScopeIntensity) }
    @Composable
    fun Settings() {
        Selector(ViewerAssist.entries, display.assist, { it.label }, true) { updateDisplay(display.copy(assist = it)) }
        if (display.assist == ViewerAssist.Zebras) {
            val threshold = (display.threshold * 100).toInt()
            ReadoutSlider(R.string.scope_zebra_threshold, display.threshold, .5f..1f,
                stringResource(R.string.intensity_percent, threshold), true,
                { updateDisplay(display.copy(threshold = it)) }, {}, resetValue = ScopeDisplay().threshold)
        }
        ReadoutSlider(R.string.look_intensity, intensity, .15f..1f,
            stringResource(R.string.intensity_percent, (intensity * 100).toInt()), true, { intensity = it }, {},
            resetValue = DefaultScopeIntensity)
    }
    if (compact && (settings || expanded)) {
        val dismiss = { settings = false; expanded = false }
        AlertDialog(onDismissRequest = dismiss,
            title = { Text(stringResource(if (settings) R.string.scope_settings else mode.label)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (settings) Settings()
                    else if (frame != null) ScopePlot(frame, mode, intensity, Modifier.fillMaxWidth().height(240.dp))
                    else Text(stringResource(R.string.sampling_scope))
                }
            },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.done)) } },
        )
    }
    val panel = when {
        !docked -> Modifier.fillMaxWidth()
        settings && !compact -> Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        else -> Modifier.fillMaxSize()
    }
    Column(panel.background(Panel).padding(horizontal = 14.dp, vertical = 4.dp)) {
        if (frame?.videoColor?.isHdr == true) Text(stringResource(frame.videoColor.label),
            color = TextSecondary, style = MaterialTheme.typography.labelSmall)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Selector(ScopeMode.entries, mode, { it.label }, true) {
                if (it == ScopeMode.Histogram || pro.requirePro("Monitor your grade with Pro waveform, RGB parade and vectorscope.")) mode = it
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                if (!docked || compact) TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.scope_collapse else R.string.scope_expand))
                }
                EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.scope_settings), true) { settings = !settings }
            }
        }
        if (settings && !compact) Settings()
        if (frame == null) {
            Text(stringResource(R.string.sampling_scope), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            return
        }
        val trace = if (docked && (!settings || compact)) Modifier.weight(1f) else Modifier.height(if (expanded) 155.dp else 66.dp)
        ScopePlot(frame, mode, intensity, trace.fillMaxWidth())
    }
}

@Composable
internal fun ScopePlot(frame: ScopeFrame, mode: ScopeMode, intensity: Float, modifier: Modifier, fill: Boolean = false) {
    Canvas(modifier.background(Viewer)) {
        if (mode == ScopeMode.Vector) {
            val extent = size.minDimension
            drawCircle(Outline, extent * .45f, style = Stroke(1.dp.toPx()))
            drawCircle(Outline, extent * .25f, style = Stroke(.6.dp.toPx()))
            drawLine(Outline, center - Offset(extent * .45f, 0f), center + Offset(extent * .45f, 0f))
            drawLine(Outline, center - Offset(0f, extent * .45f), center + Offset(0f, extent * .45f))
            drawTrace(frame.vector, (size.width - extent) / 2f, extent, Accent, intensity)
        } else {
            for (i in 1..3) {
                val y = size.height * i / 4f
                drawLine(Outline, Offset(0f, y), Offset(size.width, y))
            }
            when (mode) {
                ScopeMode.Histogram -> {
                    val bands = listOf(frame.histogram.red, frame.histogram.green, frame.histogram.blue)
                    val peak = bands.maxOf { it.maxOrNull() ?: 0 }.coerceAtLeast(1)
                    for ((index, band) in bands.withIndex()) {
                        val path = Path()
                        band.forEachIndexed { x, count ->
                            val point = Offset(size.width * x / (band.size - 1), size.height * (1f - count.toFloat() / peak))
                            if (x == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                        }
                        if (fill) {
                            path.lineTo(size.width, size.height)
                            path.lineTo(0f, size.height)
                            path.close()
                            drawPath(path, Channels[index].copy(alpha = intensity * .65f))
                        } else drawPath(path, Channels[index].copy(alpha = intensity), style = Stroke(1.2.dp.toPx()))
                    }
                }
                ScopeMode.Waveform -> drawTrace(frame.waveform, 0f, size.width, Accent, intensity)
                ScopeMode.Parade -> frame.parade.forEachIndexed { index, trace ->
                    val width = size.width / 3f
                    drawTrace(trace, index * width, width, Channels[index], intensity)
                }
                ScopeMode.Vector -> Unit
            }
        }
    }
}

private fun DrawScope.drawTrace(bins: IntArray, left: Float, width: Float, color: Color, intensity: Float) {
    val peak = (bins.maxOrNull() ?: 1).coerceAtLeast(1)
    val stepX = width / TraceBins
    val stepY = size.height / TraceBins
    val radius = minOf(maxOf(stepX, stepY) * .65f, 2.4.dp.toPx()).coerceAtLeast(.7.dp.toPx())
    bins.forEachIndexed { index, value ->
        if (value != 0) {
            val point = Offset(left + (index % TraceBins + .5f) * stepX, size.height - (index / TraceBins + .5f) * stepY)
            val alpha = (.18f + .82f * sqrt(value.toFloat() / peak)) * intensity
            drawCircle(color, radius, point, alpha = alpha)
        }
    }
}
