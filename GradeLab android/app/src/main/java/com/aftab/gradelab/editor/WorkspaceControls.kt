package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.feedback.SettingsSupport
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

internal enum class WorkspaceGlyphKind {
    Timeline, Title, Audio, Color, Transform, Speed, Transition, Canvas, Photo, Folder, Undo, Redo, PreviousFrame, NextFrame,
    Back, More, Help, Fit, Compare, Scopes, ChevronDown, Split, Trim, Plus, Minus, Keyframe, KeyframeAnimated, KeyframeSet, BothDirections,
    Lock, Unlock, Eye, EyeOff, Eyedropper, Volume, VolumeOff, Snap, Marker, AddMarker, FilledMarker, Copy, Paste, Delete, Share, Check, Stop,
    Light, Temperature, Curves, Hsl, Wheel, Look, Mask, Warper, Noise, Vignette, Effects, Shape, Matte, None, Layers, Raise, Lower,
}

internal enum class WorkspaceMode(val title: Int, val icon: WorkspaceGlyphKind) {
    Timeline(R.string.timeline, WorkspaceGlyphKind.Timeline),
    Text(R.string.workspace_text, WorkspaceGlyphKind.Title),
    Shape(R.string.shape_track, WorkspaceGlyphKind.Shape),
    Audio(R.string.clip_audio, WorkspaceGlyphKind.Audio),
    Color(R.string.color, WorkspaceGlyphKind.Color),
    Transform(R.string.workspace_transform, WorkspaceGlyphKind.Transform),
    Reframe(R.string.reframe_tool, WorkspaceGlyphKind.Fit),
    SceneCamera(R.string.scene_camera, WorkspaceGlyphKind.Canvas),
    Speed(R.string.clip_speed, WorkspaceGlyphKind.Speed),
    Stabilize(R.string.stabilize, WorkspaceGlyphKind.Fit),
    Transition(R.string.transition, WorkspaceGlyphKind.Transition),
    Canvas(R.string.canvas_tool, WorkspaceGlyphKind.Canvas),
    BackgroundRemoval(R.string.cutout_title, WorkspaceGlyphKind.Mask),
    LayerMask(R.string.layer_mask_title, WorkspaceGlyphKind.Mask),
    Matte(R.string.matte_tool, WorkspaceGlyphKind.Matte),
}

@Composable
internal fun WorkspaceModeBar(
    mode: WorkspaceMode, colorActions: @Composable () -> Unit, openLayers: () -> Unit, select: (WorkspaceMode) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Background)) {
        HorizontalDivider(color = Outline.copy(alpha = .55f))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val scroll = rememberScrollState()
            Row(
                Modifier.weight(1f).drawWithContent {
                    drawContent()
                    val rtl = layoutDirection == LayoutDirection.Rtl
                    if (if (rtl) scroll.canScrollForward else scroll.canScrollBackward) {
                        drawRect(Brush.horizontalGradient(listOf(Background, Color.Transparent), endX = 14.dp.toPx()))
                    }
                    if (if (rtl) scroll.canScrollBackward else scroll.canScrollForward) {
                        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Background), startX = size.width - 16.dp.toPx()))
                    }
                }.horizontalScroll(scroll).selectableGroup()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkspaceMode.entries.forEach { item ->
                    val selected = item == mode
                    val tint = if (selected) Accent else TextSecondary
                    Column(
                        Modifier.widthIn(min = 51.dp).heightIn(min = 48.dp).revealGradeChoice(selected)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) Accent.copy(alpha = .16f) else Color.Transparent)
                            .selectable(selected, role = Role.Tab, onClick = { select(item) })
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WorkspaceGlyph(item.icon, tint, Modifier.size(18.dp))
                            if (isProChoice(item)) ProBadge(Modifier.padding(start = 4.dp))
                        }
                        Text(stringResource(item.title), color = tint, style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            VerticalDivider(Modifier.height(26.dp), color = Outline)
            if (mode == WorkspaceMode.Color) colorActions() else {
                val layersLabel = stringResource(R.string.grade_layers)
                IconButton(onClick = openLayers, modifier = Modifier.size(48.dp)) {
                    WorkspaceGlyph(WorkspaceGlyphKind.Layers, TextPrimary, Modifier.size(22.dp)
                        .semantics { contentDescription = layersLabel })
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceGlyph(kind: WorkspaceGlyphKind, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = size.minDimension / 24f
        val stroke = unit * 1.7f
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        fun line(x: Float, y: Float, ex: Float, ey: Float) =
            drawLine(tint, point(x, y), point(ex, ey), stroke, StrokeCap.Round)
        fun outline(x: Float, y: Float, w: Float, h: Float) =
            drawRect(tint, point(x, y), Size(w * unit, h * unit), style = Stroke(stroke))
        fun ring(x: Float, y: Float, radius: Float) =
            drawCircle(tint, radius * unit, point(x, y), style = Stroke(stroke))
        when (kind) {
            WorkspaceGlyphKind.Raise, WorkspaceGlyphKind.Lower -> {
                val tip = if (kind == WorkspaceGlyphKind.Raise) 3f else 21f
                val shoulder = if (kind == WorkspaceGlyphKind.Raise) 10f else 14f
                line(12f, 3f, 12f, 21f)
                line(5f, shoulder, 12f, tip)
                line(19f, shoulder, 12f, tip)
            }
            WorkspaceGlyphKind.Layers -> {
                val top = Path().apply {
                    moveTo(12f * unit, 2f * unit)
                    lineTo(23f * unit, 8f * unit)
                    lineTo(12f * unit, 14f * unit)
                    lineTo(1f * unit, 8f * unit)
                    close()
                }
                drawPath(top, tint)
                for (y in listOf(12f, 16f)) {
                    line(2f, y, 12f, y + 6f)
                    line(12f, y + 6f, 22f, y)
                }
            }
            WorkspaceGlyphKind.Shape -> {
                ring(9f, 9f, 5.5f)
                outline(10f, 10f, 10f, 10f)
            }
            WorkspaceGlyphKind.Matte -> {
                outline(3f, 5f, 18f, 14f)
                drawCircle(tint, 4f * unit, point(12f, 12f))
            }
            WorkspaceGlyphKind.Speed -> {
                drawArc(tint, 145f, 250f, false, point(3f, 3f),
                    Size(18f * unit, 18f * unit), style = Stroke(stroke, cap = StrokeCap.Round))
                line(12f, 12f, 17f, 8f)
                drawCircle(tint, 1.4f * unit, point(12f, 12f))
            }
            WorkspaceGlyphKind.Eyedropper -> {
                line(9f, 6f, 18f, 15f)
                val dropper = Path().apply {
                    moveTo(11f * unit, 8f * unit)
                    lineTo(16f * unit, 3f * unit)
                    quadraticTo(17.5f * unit, 1.5f * unit, 19f * unit, 3f * unit)
                    lineTo(21f * unit, 5f * unit)
                    quadraticTo(22.5f * unit, 6.5f * unit, 21f * unit, 8f * unit)
                    lineTo(16f * unit, 13f * unit)
                    lineTo(8f * unit, 21f * unit)
                    lineTo(3f * unit, 21f * unit)
                    lineTo(3f * unit, 16f * unit)
                    close()
                }
                drawPath(dropper, tint, style = Stroke(stroke))
            }
            WorkspaceGlyphKind.Warper -> {
                ring(12f, 12f, 2f)
                for (index in 0..5) {
                    val angle = index * kotlin.math.PI / 3
                    ring(12f + (kotlin.math.cos(angle) * 7f).toFloat(),
                        12f + (kotlin.math.sin(angle) * 7f).toFloat(), 2f)
                }
            }
            WorkspaceGlyphKind.Noise -> {
                ring(12f, 12f, 9f)
                for (index in 0..5) {
                    val a = index * kotlin.math.PI / 3
                    val b = a + 1.0
                    line(12f + (kotlin.math.cos(a) * 9f).toFloat(), 12f + (kotlin.math.sin(a) * 9f).toFloat(),
                        12f + (kotlin.math.cos(b) * 4f).toFloat(), 12f + (kotlin.math.sin(b) * 4f).toFloat())
                }
            }
            WorkspaceGlyphKind.Vignette -> {
                outline(3f, 5f, 18f, 14f)
                ring(12f, 12f, 4f)
            }
            WorkspaceGlyphKind.Effects -> {
                line(10f, 3f, 10f, 21f)
                line(2f, 12f, 18f, 12f)
                line(6f, 8f, 14f, 16f)
                line(6f, 16f, 14f, 8f)
                line(20f, 3f, 20f, 9f)
                line(17f, 6f, 23f, 6f)
            }
            WorkspaceGlyphKind.Light -> {
                ring(12f, 12f, 4f)
                line(12f, 2.5f, 12f, 5f)
                line(12f, 19f, 12f, 21.5f)
                line(2.5f, 12f, 5f, 12f)
                line(19f, 12f, 21.5f, 12f)
                line(5.3f, 5.3f, 7f, 7f)
                line(17f, 17f, 18.7f, 18.7f)
                line(5.3f, 18.7f, 7f, 17f)
                line(17f, 7f, 18.7f, 5.3f)
            }
            WorkspaceGlyphKind.Temperature -> {
                val tube = Path().apply {
                    moveTo(8f * unit, 14.5f * unit)
                    lineTo(8f * unit, 5.5f * unit)
                    cubicTo(8f * unit, 1.5f * unit, 13f * unit, 1.5f * unit, 13f * unit, 5.5f * unit)
                    lineTo(13f * unit, 14.5f * unit)
                    cubicTo(17f * unit, 17f * unit, 15f * unit, 22f * unit, 10.5f * unit, 22f * unit)
                    cubicTo(6f * unit, 22f * unit, 4f * unit, 17f * unit, 8f * unit, 14.5f * unit)
                }
                drawPath(tube, tint, style = Stroke(stroke, cap = StrokeCap.Round))
                line(10.5f, 9f, 10.5f, 17f)
                drawCircle(tint, 1.5f * unit, point(10.5f, 17.5f))
                for (y in listOf(5.5f, 8.5f, 11.5f)) line(16.5f, y, 20f, y)
            }
            WorkspaceGlyphKind.Curves -> {
                ring(5f, 5f, 2.3f)
                ring(19f, 19f, 2.3f)
                val curve = Path().apply {
                    moveTo(5f * unit, 7.3f * unit)
                    cubicTo(5.5f * unit, 16f * unit, 18.5f * unit, 8f * unit, 19f * unit, 16.7f * unit)
                }
                drawPath(curve, tint, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            WorkspaceGlyphKind.Hsl -> {
                for ((index, x) in listOf(15f, 8f, 13f).withIndex()) {
                    val y = 6f + index * 6f
                    line(3f, y, x - 2.5f, y)
                    line(x + 2.5f, y, 21f, y)
                    ring(x, y, 2.4f)
                }
            }
            WorkspaceGlyphKind.Wheel -> {
                drawArc(tint, 90f, 180f, true, point(3f, 3f), Size(18f * unit, 18f * unit))
                ring(12f, 12f, 9f)
            }
            WorkspaceGlyphKind.Look -> {
                outline(3f, 4f, 18f, 16f)
                for (x in listOf(7f, 12f, 17f)) {
                    line(x, 4f, x, 7f)
                    line(x, 17f, x, 20f)
                }
                line(3f, 8f, 21f, 8f)
                line(3f, 16f, 21f, 16f)
            }
            WorkspaceGlyphKind.Mask -> {
                drawOval(tint, point(3.5f, 5f), Size(17f * unit, 14f * unit), style = Stroke(
                    width = stroke, cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.1f * unit, 2.6f * unit)),
                ))
            }
            WorkspaceGlyphKind.Lock, WorkspaceGlyphKind.Unlock -> {
                outline(5f, 11f, 14f, 10f)
                val open = kind == WorkspaceGlyphKind.Unlock
                drawArc(tint, 180f, 180f, false, point(if (open) 10f else 8f, 3f), Size(unit * 8f, unit * 10f),
                    style = Stroke(stroke, cap = StrokeCap.Round))
                if (!open) line(8f, 8f, 8f, 11f)
            }
            WorkspaceGlyphKind.Eye, WorkspaceGlyphKind.EyeOff -> {
                val eye = Path().apply {
                    moveTo(2f * unit, 12f * unit)
                    quadraticTo(12f * unit, 0f, 22f * unit, 12f * unit)
                    quadraticTo(12f * unit, 24f * unit, 2f * unit, 12f * unit)
                    close()
                }
                drawPath(eye, tint, style = Stroke(stroke))
                ring(12f, 12f, 3f)
                if (kind == WorkspaceGlyphKind.EyeOff) line(4f, 4f, 20f, 20f)
            }
            WorkspaceGlyphKind.Volume, WorkspaceGlyphKind.VolumeOff -> {
                outline(3f, 9f, 4f, 6f)
                line(7f, 9f, 12f, 5f)
                line(12f, 5f, 12f, 19f)
                line(12f, 19f, 7f, 15f)
                if (kind == WorkspaceGlyphKind.Volume) {
                    drawArc(tint, -50f, 100f, false, point(7f, 4f), Size(13f * unit, 16f * unit), style = Stroke(stroke))
                    drawArc(tint, -50f, 100f, false, point(9f, 7f), Size(7f * unit, 10f * unit), style = Stroke(stroke))
                } else {
                    line(16f, 9f, 21f, 15f)
                    line(21f, 9f, 16f, 15f)
                }
            }
            WorkspaceGlyphKind.Snap -> {
                line(12f, 3f, 12f, 21f)
                line(3f, 8f, 8f, 12f)
                line(8f, 12f, 3f, 16f)
                line(21f, 8f, 16f, 12f)
                line(16f, 12f, 21f, 16f)
            }
            WorkspaceGlyphKind.FilledMarker -> {
                drawPath(androidx.compose.ui.graphics.Path().apply {
                    moveTo(6 * unit, 4 * unit)
                    lineTo(18 * unit, 4 * unit)
                    lineTo(18 * unit, 19 * unit)
                    lineTo(12 * unit, 15 * unit)
                    lineTo(6 * unit, 19 * unit)
                    close()
                }, tint)
            }
            WorkspaceGlyphKind.Marker, WorkspaceGlyphKind.AddMarker -> {
                line(6f, 4f, 18f, 4f)
                line(18f, 4f, 18f, 19f)
                line(18f, 19f, 12f, 15f)
                line(12f, 15f, 6f, 19f)
                line(6f, 19f, 6f, 4f)
                if (kind == WorkspaceGlyphKind.AddMarker) {
                    drawCircle(tint, 5f * unit, point(18f, 5f))
                    val ink = Color.Black
                    drawLine(ink, point(15.5f, 5f), point(20.5f, 5f), stroke)
                    drawLine(ink, point(18f, 2.5f), point(18f, 7.5f), stroke)
                }
            }
            WorkspaceGlyphKind.Copy, WorkspaceGlyphKind.Paste -> {
                outline(7f, 7f, 13f, 13f)
                line(4f, 4f, 16f, 4f)
                line(4f, 4f, 4f, 16f)
                if (kind == WorkspaceGlyphKind.Paste) line(10f, 11f, 17f, 11f)
            }
            WorkspaceGlyphKind.Delete -> {
                line(4f, 7f, 20f, 7f)
                outline(7f, 8f, 10f, 12f)
                line(9f, 4f, 15f, 4f)
            }
            WorkspaceGlyphKind.Stop -> {
                drawRect(tint, point(6f, 6f), Size(unit * 12f, unit * 12f))
            }
            WorkspaceGlyphKind.None -> {
                ring(12f, 12f, 8f)
                line(6.35f, 6.35f, 17.65f, 17.65f)
            }
            WorkspaceGlyphKind.Share -> {
                line(12f, 3f, 12f, 14f)
                line(8f, 7f, 12f, 3f)
                line(12f, 3f, 16f, 7f)
                line(5f, 11f, 5f, 20f)
                line(5f, 20f, 19f, 20f)
                line(19f, 20f, 19f, 11f)
            }
            WorkspaceGlyphKind.Check -> {
                line(4f, 12f, 9f, 17f)
                line(9f, 17f, 20f, 6f)
            }
            WorkspaceGlyphKind.Back -> {
                line(15f, 5f, 8f, 12f)
                line(8f, 12f, 15f, 19f)
            }
            WorkspaceGlyphKind.Help -> {
                ring(12f, 12f, 9.6f)
                val hook = Path().apply {
                    moveTo(9.4f * unit, 9.1f * unit)
                    cubicTo(9.6f * unit, 5.7f * unit, 15f * unit, 5.9f * unit, 15f * unit, 9.2f * unit)
                    cubicTo(15f * unit, 11.5f * unit, 12f * unit, 11.4f * unit, 12f * unit, 13.6f * unit)
                }
                drawPath(hook, tint, style = Stroke(stroke, cap = StrokeCap.Round))
                drawCircle(tint, 1.05f * unit, point(12f, 16.8f))
            }
            WorkspaceGlyphKind.More -> {
                for (x in listOf(5f, 12f, 19f)) drawCircle(tint, 1.45f * unit, point(x, 12f))
            }
            WorkspaceGlyphKind.ChevronDown -> {
                line(5f, 9f, 12f, 16f)
                line(12f, 16f, 19f, 9f)
            }
            WorkspaceGlyphKind.Fit -> {
                for (x in listOf(4f, 20f)) {
                    for (y in listOf(4f, 20f)) {
                        line(x, y, if (x < 12f) x + 4f else x - 4f, y)
                        line(x, y, x, if (y < 12f) y + 4f else y - 4f)
                    }
                }
            }
            WorkspaceGlyphKind.Compare -> {
                outline(8f, 8f, 12f, 12f)
                line(4f, 4f, 16f, 4f)
                line(16f, 4f, 16f, 8f)
                line(4f, 4f, 4f, 16f)
                line(4f, 16f, 8f, 16f)
            }
            WorkspaceGlyphKind.Scopes -> {
                outline(3f, 5f, 18f, 14f)
                line(5f, 15f, 9f, 10f)
                line(9f, 10f, 13f, 14f)
                line(13f, 14f, 19f, 7f)
            }
            WorkspaceGlyphKind.Plus, WorkspaceGlyphKind.Minus -> {
                line(5f, 12f, 19f, 12f)
                if (kind != WorkspaceGlyphKind.Minus) line(12f, 5f, 12f, 19f)
            }
            WorkspaceGlyphKind.Keyframe, WorkspaceGlyphKind.KeyframeAnimated, WorkspaceGlyphKind.KeyframeSet -> {
                val diamond = Path().apply {
                    moveTo(12 * unit, 3 * unit)
                    lineTo(21 * unit, 12 * unit)
                    lineTo(12 * unit, 21 * unit)
                    lineTo(3 * unit, 12 * unit)
                    close()
                }
                if (kind == WorkspaceGlyphKind.KeyframeSet) drawPath(diamond, tint)
                else drawPath(diamond, tint, style = Stroke(stroke))
                if (kind == WorkspaceGlyphKind.KeyframeAnimated) drawCircle(tint, 2.6f * unit, point(12f, 12f))
            }
            WorkspaceGlyphKind.Split -> {
                ring(7f, 7f, 3f)
                ring(7f, 17f, 3f)
                line(9.5f, 8.5f, 20f, 18f)
                line(9.5f, 15.5f, 20f, 6f)
            }
            WorkspaceGlyphKind.Trim -> {
                line(4f, 5f, 4f, 19f)
                line(20f, 5f, 20f, 19f)
                line(4f, 12f, 20f, 12f)
                line(8f, 9f, 5f, 12f)
                line(5f, 12f, 8f, 15f)
                line(16f, 9f, 19f, 12f)
                line(19f, 12f, 16f, 15f)
            }
            WorkspaceGlyphKind.Timeline -> {
                outline(3f, 6f, 18f, 12f)
                line(9f, 6f, 9f, 18f)
                line(15f, 6f, 15f, 18f)
            }
            WorkspaceGlyphKind.Title -> {
                line(3f, 18f, 7.5f, 6f)
                line(7.5f, 6f, 12f, 18f)
                line(4.7f, 14f, 10.3f, 14f)
                ring(17.4f, 14.5f, 3.2f)
                line(20.6f, 11.3f, 20.6f, 18f)
            }
            WorkspaceGlyphKind.Audio -> {
                listOf(3f, 6f, 9f, 6f, 3f).forEachIndexed { index, h ->
                    val x = 4f + index * 4f
                    line(x, 12f - h, x, 12f + h)
                }
            }
            WorkspaceGlyphKind.Color -> {
                ring(12f, 8f, 5f)
                ring(8f, 15f, 5f)
                ring(16f, 15f, 5f)
            }
            WorkspaceGlyphKind.Transform -> {
                line(7f, 3f, 7f, 17f)
                line(7f, 17f, 21f, 17f)
                line(3f, 7f, 17f, 7f)
                line(17f, 7f, 17f, 21f)
            }
            WorkspaceGlyphKind.Transition -> {
                outline(3f, 6f, 18f, 12f)
                line(3f, 6f, 21f, 18f)
                line(3f, 18f, 21f, 6f)
            }
            WorkspaceGlyphKind.Canvas -> {
                outline(2.5f, 5f, 19f, 14f)
                line(6f, 11f, 6f, 8f)
                line(6f, 8f, 9f, 8f)
                line(18f, 13f, 18f, 16f)
                line(18f, 16f, 15f, 16f)
            }
            WorkspaceGlyphKind.Photo -> {
                outline(3f, 5f, 18f, 14f)
                ring(8f, 9f, 1f)
                line(5f, 17f, 11f, 12f)
                line(11f, 12f, 17f, 17f)
                line(15f, 15f, 19f, 11f)
            }
            WorkspaceGlyphKind.Folder -> {
                outline(3f, 8f, 18f, 11f)
                line(3f, 8f, 3f, 5f)
                line(3f, 5f, 9f, 5f)
                line(9f, 5f, 12f, 8f)
            }
            WorkspaceGlyphKind.Undo, WorkspaceGlyphKind.Redo -> {
                val redo = kind == WorkspaceGlyphKind.Redo
                fun x(value: Float) = if (redo) 24f - value else value
                line(x(4f), 10f, x(9f), 5f)
                line(x(4f), 10f, x(9f), 15f)
                line(x(4f), 10f, x(15f), 10f)
                if (redo) returnArc(tint, unit, stroke, 3f, 90f, 180f)
                else returnArc(tint, unit, stroke, 9f, -90f, 180f)
            }
            WorkspaceGlyphKind.PreviousFrame, WorkspaceGlyphKind.NextFrame -> {
                val previous = kind == WorkspaceGlyphKind.PreviousFrame
                fun x(value: Float) = if (previous) 24f - value else value
                line(x(6f), 5f, x(6f), 19f)
                line(x(6f), 5f, x(16f), 12f)
                line(x(16f), 12f, x(6f), 19f)
                line(x(18f), 5f, x(18f), 19f)
            }
            WorkspaceGlyphKind.BothDirections -> {
                line(3f, 12f, 21f, 12f)
                line(3f, 12f, 8f, 7f)
                line(3f, 12f, 8f, 17f)
                line(21f, 12f, 16f, 7f)
                line(21f, 12f, 16f, 17f)
            }
        }
    }
}

private fun DrawScope.returnArc(tint: Color, unit: Float, stroke: Float, left: Float, startAngle: Float, sweep: Float) {
    drawArc(tint, startAngle, sweep, false, Offset(left * unit, 10f * unit), Size(12f * unit, 9f * unit),
        style = Stroke(stroke, cap = StrokeCap.Round))
}

@Composable
internal fun EditorSettingsDialog(
    compact: Boolean,
    changeCompact: (Boolean) -> Unit,
    dismiss: () -> Unit,
    timeline: TimelinePreferences,
    openFeedback: () -> Unit,
    updateTimeline: (TimelinePreferences) -> Unit,
) {
    var customStep by rememberSaveable { mutableStateOf(false) }
    var keyframeHelp by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.settings)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val paywallIntro = stringResource(R.string.ui_make_every_frame_your_own_with_gradelab)
                val pro = com.aftab.gradelab.purchases.ProBilling.get(androidx.compose.ui.platform.LocalContext.current)
                TextButton(onClick = {
                    dismiss()
                    pro.requestedFeature = paywallIntro
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (pro.hasPro) R.string.ui_gradelab_pro_manage_membership else R.string.pro_open))
                }
                if (pro.canTestFreeVersion) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = pro.testingFreeVersion, enabled = !pro.purchasing,
                            role = Role.Switch, onValueChange = pro::previewFreeVersion,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.ui_test_free_version))
                            Text(stringResource(R.string.ui_preview_free_limits_without_changing_your_purchase), color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = pro.testingFreeVersion, onCheckedChange = null, enabled = !pro.purchasing)
                    }
                }
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.color_workspace_title))
                    Row(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp))
                        .padding(3.dp).selectableGroup()) {
                        for (option in listOf(true, false)) {
                            val selected = option == compact
                            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
                                .background(if (selected) Accent.copy(alpha = .16f) else Color.Transparent)
                                .selectable(selected, role = Role.RadioButton) { changeCompact(option) }
                                .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                                Text(stringResource(if (option) R.string.color_workspace_compact else R.string.color_workspace_classic),
                                    color = if (selected) Accent else TextSecondary, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    Text(stringResource(R.string.compact_color_detail), color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.timeline_frames_per_press), Modifier.weight(1f))
                    val presets = listOf(1, 2, 5, 10, 20, 30)
                    Box {
                        var open by rememberSaveable { mutableStateOf(false) }
                        TextButton(onClick = { open = true }) {
                            Text(pluralStringResource(R.plurals.timeline_frame_count, timeline.frameStep, timeline.frameStep))
                            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary,
                                Modifier.padding(start = 5.dp).size(14.dp))
                        }
                        GradeLabMenu(open, { open = false }) {
                            for (step in (presets + timeline.frameStep).distinct().sorted()) {
                                GradeLabMenuItem(
                                    text = { Text(pluralStringResource(R.plurals.timeline_frame_count, step, step)) },
                                    checked = step == timeline.frameStep,
                                    onClick = {
                                        open = false
                                        updateTimeline(timeline.copy(frameStep = step))
                                    },
                                )
                            }
                            GradeLabMenuDivider()
                            GradeLabMenuItem(text = { Text(stringResource(R.string.timeline_custom_frame_step)) }, onClick = {
                                open = false
                                customStep = true
                            })
                        }
                    }
                }
                HorizontalDivider()
                TimelineSettingToggle(R.string.timeline_clip_names, timeline.showClipNames) {
                    updateTimeline(timeline.copy(showClipNames = it))
                }
                TimelineSettingToggle(R.string.timeline_clip_durations, timeline.showClipDurations) {
                    updateTimeline(timeline.copy(showClipDurations = it))
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.duration_display), Modifier.weight(1f))
                    Box {
                        var open by rememberSaveable { mutableStateOf(false) }
                        TextButton(onClick = { open = true }) {
                            Text(stringResource(timeline.durationFormat.label))
                            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary,
                                Modifier.padding(start = 5.dp).size(14.dp))
                        }
                        GradeLabMenu(open, { open = false }) {
                            DurationDisplayFormat.entries.forEach { format ->
                                GradeLabMenuItem(text = { Text(stringResource(format.label)) },
                                    checked = format == timeline.durationFormat, onClick = {
                                        open = false
                                        updateTimeline(timeline.copy(durationFormat = format))
                                    })
                            }
                        }
                    }
                }
                TimelineSettingToggle(R.string.canvas_outline_preference, timeline.showCanvasOutline) {
                    updateTimeline(timeline.copy(showCanvasOutline = it))
                }
                TextButton(onClick = { keyframeHelp = true }) { Text(stringResource(R.string.keyframe_help)) }
                HorizontalDivider()
                Text(stringResource(R.string.supported_media), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                SettingsSupport(openFeedback)
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.done)) } },
    )
    if (keyframeHelp) KeyframeHelpDialog { keyframeHelp = false }
    if (customStep) {
        var entry by rememberSaveable { mutableStateOf(timeline.frameStep.toString()) }
        val step = entry.toIntOrNull()?.takeIf { it in FrameStepRange }
        AlertDialog(
            onDismissRequest = { customStep = false },
            title = { Text(stringResource(R.string.timeline_custom_frame_step)) },
            text = {
                OutlinedTextField(entry, { entry = it.filter(Char::isDigit).take(3) },
                    label = { Text(stringResource(R.string.timeline_frames_per_press)) },
                    supportingText = { Text(stringResource(R.string.timeline_frame_step_range)) },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            },
            confirmButton = {
                TextButton(enabled = step != null, onClick = {
                    step?.let { updateTimeline(timeline.copy(frameStep = it)) }
                    customStep = false
                }) { Text(stringResource(R.string.apply)) }
            },
            dismissButton = {
                TextButton(onClick = { customStep = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun TimelineSettingToggle(label: Int, checked: Boolean, change: (Boolean) -> Unit) {
    val title = stringResource(label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(checked, change, modifier = Modifier.semantics { contentDescription = title })
    }
}
