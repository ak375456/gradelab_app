package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.NumberFormat
import kotlin.math.roundToInt

private data class CanvasPreset(val label: Int, val ratio: String, val size: ExportDimensions)

private val CanvasPresets = listOf(
    CanvasPreset(R.string.canvas_vertical, "9:16", ExportDimensions(1080, 1920)),
    CanvasPreset(R.string.canvas_landscape, "16:9", ExportDimensions(1920, 1080)),
    CanvasPreset(R.string.canvas_portrait, "4:5", ExportDimensions(1080, 1350)),
    CanvasPreset(R.string.canvas_square, "1:1", ExportDimensions(1080, 1080)),
)

@UnstableApi
@Composable
internal fun CanvasWorkspace(model: EditorModel) {
    val state = model.state
    val canvas = state.videoCanvas ?: return
    val settings = state.canvas
    val focus = LocalFocusManager.current
    val enabled = state.ready && !state.importing && state.export == null && state.maskTracking == null
    val current = ExportDimensions(canvas.width, canvas.height)
    var width by rememberSaveable(current.width, current.height) { mutableStateOf(current.width.toString()) }
    var height by rememberSaveable(current.width, current.height) { mutableStateOf(current.height.toString()) }
    var lockAspect by rememberSaveable(state.source?.uri) { mutableStateOf(false) }
    var aspect by rememberSaveable(current.width, current.height) { mutableStateOf(current.width / current.height.toFloat()) }
    var rateMenu by rememberSaveable { mutableStateOf(false) }
    var customColor by rememberSaveable { mutableStateOf(false) }
    val draft = canvasDimensions(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0)
    val editedSize = width != current.width.toString() || height != current.height.toString()
    val fps = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(canvas.exportFps)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.canvas_summary, canvas.width, canvas.height, fps),
            color = TextSecondary, style = MaterialTheme.typography.labelLarge)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CanvasPresets.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { preset ->
                        CanvasPresetTile(preset, current == preset.size, enabled, Modifier.weight(1f)) {
                            focus.clearFocus()
                            model.setCanvasSize(preset.size)
                        }
                    }
                }
            }
        }
        SwitchRow(R.string.shape_lock_aspect, lockAspect, enabled) { locked ->
            lockAspect = locked
            if (locked) {
                val size = draft ?: current
                aspect = size.width / size.height.toFloat()
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CanvasDimensionField(width, { value ->
                width = value
                if (lockAspect) height = value.toIntOrNull()?.let { (2 * (it / aspect / 2).roundToInt()).toString() }.orEmpty()
            }, R.string.canvas_width, enabled, Modifier.weight(1f))
            CanvasDimensionField(height, { value ->
                height = value
                if (lockAspect) width = value.toIntOrNull()?.let { (2 * (it * aspect / 2).roundToInt()).toString() }.orEmpty()
            }, R.string.canvas_height, enabled, Modifier.weight(1f))
            TextButton(onClick = {
                focus.clearFocus()
                draft?.let(model::setCanvasSize)
            },
                enabled = enabled && editedSize && draft != null) { Text(stringResource(R.string.apply)) }
        }
        if (editedSize && draft == null) {
            Text(stringResource(R.string.canvas_size_range), color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = {
            focus.clearFocus()
            model.setCanvasSize(null)
        }, enabled = enabled && settings.size != null) {
            Text(stringResource(R.string.canvas_match_source))
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.canvas_frame_rate), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box {
                TextButton(onClick = { rateMenu = true }, enabled = enabled) {
                    Text(canvasRateLabel(settings.frameRate))
                    WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 4.dp).size(12.dp))
                }
                GradeLabMenu(expanded = rateMenu, onDismissRequest = { rateMenu = false }) {
                    for (rate in ExportFrameRate.entries) {
                        GradeLabMenuItem(text = { Text(canvasRateLabel(rate)) },
                            checked = rate == settings.frameRate,
                            onClick = {
                                rateMenu = false
                                model.setCanvasFrameRate(rate)
                            })
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(settings.exportFollowsCanvas,
            enabled = enabled, role = Role.Switch, onValueChange = model::setCanvasExportDefault),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.canvas_export_default), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Switch(checked = settings.exportFollowsCanvas, onCheckedChange = null, enabled = enabled)
        }
        Text(stringResource(R.string.canvas_background), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CanvasColorChoice(R.string.canvas_black, CanvasBlack, settings.background == CanvasBlack, enabled,
                Modifier.weight(1f)) { model.setCanvasBackground(CanvasBlack) }
            CanvasColorChoice(R.string.canvas_white, -1, settings.background == -1, enabled,
                Modifier.weight(1f)) { model.setCanvasBackground(-1) }
            CanvasColorChoice(R.string.canvas_custom, settings.background, settings.background != CanvasBlack && settings.background != -1, enabled,
                Modifier.weight(1f)) { customColor = true }
        }
    }
    if (customColor) {
        EditorColorDialog(stringResource(R.string.canvas_background), settings.background, { customColor = false },
            supportsOpacity = false) { color ->
            customColor = false
            model.setCanvasBackground(color)
        }
    }
}

@Composable
private fun CanvasDimensionField(value: String, change: (String) -> Unit, label: Int, enabled: Boolean, modifier: Modifier) {
    OutlinedTextField(value, { change(it.filter(Char::isDigit).take(4)) }, modifier,
        label = { Text(stringResource(label)) }, enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
private fun canvasRateLabel(rate: ExportFrameRate): String =
    rate.fps?.let { stringResource(R.string.canvas_fps, it.toInt()) } ?: stringResource(R.string.canvas_source_rate)

@Composable
private fun CanvasPresetTile(preset: CanvasPreset, selected: Boolean, enabled: Boolean, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val tint = if (selected) Accent else TextSecondary
    Row(modifier.heightIn(min = 55.dp).clip(shape).background(if (selected) Accent.copy(alpha = .13f) else Panel)
        .selectable(selected, enabled, Role.RadioButton, onClick = choose).padding(horizontal = 9.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(22.dp)) {
            val edge = maxOf(preset.size.width, preset.size.height)
            val rect = Size(size.width * preset.size.width / edge, size.height * preset.size.height / edge) * .84f
            drawRoundRect(tint, Offset((size.width - rect.width) / 2, (size.height - rect.height) / 2), rect,
                CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        }
        Column {
            Text(stringResource(preset.label), color = tint, style = MaterialTheme.typography.labelLarge)
            Text(preset.ratio, color = TextSecondary, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun CanvasColorChoice(label: Int, color: Int, selected: Boolean, enabled: Boolean, modifier: Modifier, choose: () -> Unit) {
    val shape = RoundedCornerShape(9.dp)
    Row(modifier.heightIn(min = 48.dp).clip(shape)
        .background(if (selected) Accent.copy(alpha = .13f) else Panel)
        .clickable(enabled = enabled, role = Role.Button, onClick = choose)
        .semantics { this.selected = selected }.padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(15.dp).background(Color(color), CircleShape).border(1.dp, Outline, CircleShape))
        Text(stringResource(label), color = if (selected) Accent else TextSecondary,
            style = MaterialTheme.typography.labelMedium)
    }
}
