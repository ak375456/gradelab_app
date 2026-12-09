package com.aftab.gradelab.camera

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.editor.ScopeDisplay
import com.aftab.gradelab.editor.ScopeFrame
import com.aftab.gradelab.editor.ScopeMode
import com.aftab.gradelab.editor.ScopePlot
import com.aftab.gradelab.editor.ViewerAssist
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

internal enum class CameraGrid(val label: Int, val lines: List<Float>) {
    Off(R.string.scope_assist_off, emptyList()),
    Thirds(R.string.camera_grid_thirds, listOf(1f / 3, 2f / 3)),
    Quarters(R.string.camera_grid_quarters, listOf(.25f, .5f, .75f)),
    Golden(R.string.camera_grid_golden, listOf(.382f, .618f)),
}

internal enum class CameraFrameGuide(val title: String, val ratio: Float?) {
    Off("", null), Square("1:1", 1f), Portrait("4:5", .8f), Wide("16:9", 16f / 9), Cinema("2.39:1", 2.39f),
}

internal enum class CameraPeaking(val label: Int, val color: Color) {
    Cyan(R.string.camera_cyan, Color.Cyan),
    Red(R.string.camera_red, Color(0xFFFF463B)),
    Yellow(R.string.camera_yellow, Color.Yellow),
    White(R.string.camera_white, Color.White),
}

internal data class CameraGuides(
    val grid: CameraGrid = CameraGrid.Off,
    val frame: CameraFrameGuide = CameraFrameGuide.Off,
    val center: Boolean = false,
    val safeArea: Boolean = false,
    val level: Boolean = false,
    val scope: Boolean = true,
    val scopeMode: ScopeMode = ScopeMode.Histogram,
    val scopeIntensity: Int = 90,
    val assist: ScopeDisplay = ScopeDisplay(),
    val peaking: Boolean = false,
    val peakingColor: CameraPeaking = CameraPeaking.Cyan,
    val peakingSensitivity: Int = 45,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CameraGuideSheet(guides: CameraGuides, change: (CameraGuides) -> Unit, close: () -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = Panel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.camera_guides), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = close) { Text(stringResource(R.string.done)) }
            }
            CameraSection(R.string.camera_grid)
            CameraChoiceStrip(CameraGrid.entries, guides.grid, { stringResource(it.label) }) { change(guides.copy(grid = it)) }
            CameraSection(R.string.camera_frame_guide)
            CameraChoiceStrip(CameraFrameGuide.entries, guides.frame, {
                if (it.ratio == null) stringResource(R.string.scope_assist_off) else it.title
            }) { change(guides.copy(frame = it)) }
            CameraToggle(R.string.camera_crosshair, guides.center) { change(guides.copy(center = it)) }
            CameraToggle(R.string.camera_safe_area, guides.safeArea) { change(guides.copy(safeArea = it)) }
            CameraToggle(R.string.camera_level, guides.level) { change(guides.copy(level = it)) }
            CameraToggle(R.string.camera_live_scope, guides.scope) { change(guides.copy(scope = it)) }
            if (guides.scope) {
                CameraChoiceStrip(ScopeMode.entries, guides.scopeMode, { stringResource(it.label) }) {
                    change(guides.copy(scopeMode = it))
                }
                CameraSection(R.string.camera_scope_intensity)
                CameraRuler(stringResource(R.string.camera_scope_intensity), guides.scopeIntensity.toDouble(),
                    CameraRulerScale.steps(20.0..100.0, 5.0, 4), format = { "${it.roundToInt()}%" }) {
                    change(guides.copy(scopeIntensity = it.roundToInt()))
                }
            }
            CameraSection(R.string.camera_viewer_assist)
            CameraChoiceStrip(ViewerAssist.entries, guides.assist.assist, { stringResource(it.label) }) {
                change(guides.copy(assist = guides.assist.copy(assist = it)))
            }
            if (guides.assist.assist == ViewerAssist.Zebras) {
                CameraRuler(stringResource(R.string.scope_zebra_threshold), guides.assist.threshold * 100.0,
                    CameraRulerScale.steps(50.0..100.0, 1.0, 10), format = { "${it.roundToInt()}%" }) {
                    change(guides.copy(assist = guides.assist.copy(threshold = it.toFloat() / 100f)))
                }
            }
            CameraPeakingControls(guides, change)
        }
    }
}

@Composable
internal fun CameraPeakingControls(guides: CameraGuides, change: (CameraGuides) -> Unit) {
    CameraToggle(R.string.camera_peaking, guides.peaking) { change(guides.copy(peaking = it)) }
    if (guides.peaking) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (color in CameraPeaking.entries) {
                val label = stringResource(color.label)
                Box(Modifier.size(48.dp).clip(CircleShape)
                    .border(1.dp, if (guides.peakingColor == color) color.color else Outline, CircleShape)
                    .clickable(role = Role.RadioButton) { change(guides.copy(peakingColor = color)) }
                    .semantics { contentDescription = label; selected = guides.peakingColor == color },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.size(17.dp).background(color.color, CircleShape))
                }
            }
        }
        CameraRuler(stringResource(R.string.camera_peaking_strength), guides.peakingSensitivity.toDouble(),
            CameraRulerScale.steps(0.0..100.0, 5.0, 4), format = { "${it.roundToInt()}%" }) {
            change(guides.copy(peakingSensitivity = it.roundToInt()))
        }
    }
}

@Composable
internal fun CameraSection(label: Int) {
    Text(stringResource(label), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun <T> CameraChoiceStrip(
    choices: List<T>, selection: T, label: @Composable (T) -> String, modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(Outline.copy(alpha = .35f))
        .horizontalScroll(rememberScrollState()).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (choice in choices) {
            val active = selection == choice
            Text(label(choice), Modifier.clip(RoundedCornerShape(13.dp))
                .background(if (active) Outline else Color.Transparent)
                .clickable(role = Role.RadioButton) { onSelect(choice) }.semantics { selected = active }
                .heightIn(min = 42.dp).padding(horizontal = 12.dp, vertical = 11.dp),
                color = if (active) MaterialTheme.colorScheme.onSurface else TextSecondary,
                style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
internal fun CameraToggle(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    val title = stringResource(label)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, Modifier.semantics { contentDescription = title })
    }
}

@Composable
internal fun CameraCompositionGuides(
    guides: CameraGuides, level: Float?, modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val color = Color.White.copy(alpha = .58f)
        val hair = 1.dp.toPx()
        for (line in guides.grid.lines) {
            val x = size.width * line
            val y = size.height * line
            drawLine(color, Offset(x, 0f), Offset(x, size.height), hair)
            drawLine(color, Offset(0f, y), Offset(size.width, y), hair)
        }
        guides.frame.ratio?.let { ratio ->
            val w = minOf(size.width, size.height * ratio)
            val h = w / ratio
            drawRect(color, Offset((size.width - w) / 2f, (size.height - h) / 2f), Size(w, h), style = Stroke(hair))
        }
        if (guides.safeArea) drawRect(color, Offset(size.width * .05f, size.height * .05f),
            Size(size.width * .9f, size.height * .9f), style = Stroke(hair, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
        if (guides.center) {
            drawLine(color, center - Offset(10.dp.toPx(), 0f), center + Offset(10.dp.toPx(), 0f), hair)
            drawLine(color, center - Offset(0f, 10.dp.toPx()), center + Offset(0f, 10.dp.toPx()), hair)
        }
        if (level != null) {
            val length = minOf(size.width * .35f, 96.dp.toPx())
            val center = Offset(size.width / 2f, size.height * .63f)
            val tint = if (abs(level % 90f) < .8f || abs(level % 90f) > 89.2f) Color(0xFF76EB98) else Color.White
            drawLine(color, center - Offset(length * .65f, 0f), center - Offset(length * .48f, 0f), hair)
            drawLine(color, center + Offset(length * .48f, 0f), center + Offset(length * .65f, 0f), hair)
            rotate(level, center) {
                drawLine(tint, center - Offset(length * .42f, 0f), center + Offset(length * .42f, 0f), 2.dp.toPx())
            }
        }
    }
}

@Composable
internal fun cameraHorizon(enabled: Boolean, rotation: Int): Float? {
    val context = LocalContext.current
    var level by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(context, enabled, rotation) {
        level = null
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val x = event.values[0]
                val y = event.values[1]
                level = if (hypot(x, y) < 2.5f) null else
                    ((((atan2(x, y) * 180f / PI.toFloat()) - rotation) * 2).roundToInt() / 2f)
            }
        }
        if (enabled && sensor != null) manager.registerListener(listener, sensor, 40_000)
        onDispose { manager.unregisterListener(listener) }
    }
    return level
}

@Composable
internal fun CameraScopeCard(
    frame: ScopeFrame?, guides: CameraGuides, expanded: Boolean, toggle: () -> Unit, openSettings: () -> Unit, modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.width(if (expanded) 206.dp else 122.dp).clip(shape).background(Background.copy(alpha = .91f))
        .border(1.dp, Outline, shape).clickable(role = Role.Button, onClick = toggle).padding(7.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (expanded) stringResource(guides.scopeMode.label) else "Rec.709",
                Modifier.weight(1f).then(if (expanded) Modifier.clickable(role = Role.Button, onClick = openSettings) else Modifier),
                fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            Text(if (expanded) "↙" else "↗", color = Accent)
        }
        val plot = Modifier.fillMaxWidth().height(if (expanded) 86.dp else 44.dp)
        if (frame != null) ScopePlot(frame, guides.scopeMode, guides.scopeIntensity / 100f, plot, fill = true)
        else Box(plot)
    }
}
