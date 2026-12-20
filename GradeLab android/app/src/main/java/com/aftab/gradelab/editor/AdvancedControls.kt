package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class AdvancedTool { Curves, Wheels, HSL }

private val ScopeColors = listOf(Color(0xFFFF7380), Color(0xFF64D890), Color(0xFF68AFFE))
private val WheelHueSpectrum = GradeSpectra.hue(0f, 360f)
private val WheelDiscColors = List(25) { GradeSpectra.hueColor(it * 15f, .9f, .9f) }
private val HslHueRange = -90f..90f

@UnstableApi
@Composable
internal fun AdvancedPanel(model: EditorModel, grade: AdvancedGrade, tool: AdvancedTool, enabled: Boolean) {
    var channel by rememberSaveable { mutableStateOf(CurveChannel.Master) }
    var range by rememberSaveable { mutableStateOf(WheelRange.Shadows) }
    var band by rememberSaveable { mutableStateOf(HueBand.Red) }

    when (tool) {
        AdvancedTool.Curves -> {
            val curve = grade.curves[channel] ?: channel.neutral
            val color = when (channel) {
                CurveChannel.Master -> Accent
                CurveChannel.Red -> ScopeColors[0]
                CurveChannel.Green -> ScopeColors[1]
                CurveChannel.Blue -> ScopeColors[2]
                else -> Accent
            }
            KeyframeControl(model, CurveProperty(channel), enabled) { editable, diamond ->
                val compact = LocalCompactCurveHeight.current != null
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        GradeChoiceStrip(CurveChannel.entries, channel, { it.label }, enabled) {
                            model.commitGrade()
                            model.setGradeSampleTarget(null)
                            channel = it
                        }
                    }
                    if (compact) diamond?.invoke()
                }
                if (channel.requiresPro) ProPreviewNote(stringResource(R.string.ui_color_curves))
                if (channel.shape == CurveShape.Cyclic) GradeEyedropper(model, GradeSampleTarget.Curve(channel), enabled)
                if (!compact && diamond != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(channel.label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        diamond()
                    }
                }
                key(channel, model.state.selectedClip) {
                    ToneCurveEditor(curve, color, editable, { model.adjustCurve(channel, it) }, model::commitGrade, channel)
                }
            }
        }
        AdvancedTool.Wheels -> {
            WheelRangeSelector(range, enabled) {
                model.commitGrade()
                range = it
            }
            val wheel = grade.wheels[range] ?: WheelGrade()
            key(range, model.state.selectedClip) {
                WheelControls(model, range, wheel, enabled)
            }
        }
        AdvancedTool.HSL -> {
            val state = model.state
            val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
            HslSwatches(band, enabled, animated = { candidate ->
                clip?.animation?.tracks?.keys?.any { it is HslProperty && it.band == candidate } == true
            }) {
                model.commitGrade()
                band = it
            }
            key(band, model.state.selectedClip) {
                HslControls(model, band, grade.hsl[band] ?: HslGrade(), enabled)
            }
        }
    }
}

@Composable
@UnstableApi
private fun HslControls(model: EditorModel, band: HueBand, hsl: HslGrade, enabled: Boolean) {
    val hue = remember(band) { GradeSpectra.hue(band.center + HslHueRange.start, band.center + HslHueRange.endInclusive) }
    val saturation = remember(band) { GradeSpectra.saturation(band.center) }
    val lightness = remember(band) { GradeSpectra.lightness(band.center) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(band.label), style = MaterialTheme.typography.titleSmall)
        val hueProperty = HslProperty(band, HslAxis.Hue)
        val saturationProperty = HslProperty(band, HslAxis.Saturation)
        val lightnessProperty = HslProperty(band, HslAxis.Lightness)
        AnimatedGradeSlider(
            model, hueProperty, hsl.hue, HslHueRange, GradeValueFormat.Degrees, enabled,
            { model.adjust(hueProperty, it) }, hue,
        )
        AnimatedGradeSlider(
            model, saturationProperty, hsl.saturation, -100f..100f, GradeValueFormat.Signed, enabled,
            { model.adjust(saturationProperty, it) }, saturation,
        )
        AnimatedGradeSlider(
            model, lightnessProperty, hsl.luminance, -100f..100f, GradeValueFormat.Signed, enabled,
            { model.adjust(lightnessProperty, it) }, lightness,
        )
        ResetAdvanced(enabled && !hsl.isNeutral) {
            model.adjustHsl(band, HslGrade())
            model.commitGrade()
        }
    }
}

@Composable
@UnstableApi
private fun WheelControls(model: EditorModel, range: WheelRange, wheel: WheelGrade, enabled: Boolean) {
    val strengthSpectrum = remember(wheel.hue) { GradeSpectra.saturation(wheel.hue) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val hue = WheelProperty(range, WheelAxis.Hue)
        val strength = WheelProperty(range, WheelAxis.Strength)
        val brightness = WheelProperty(range, WheelAxis.Brightness)
        WheelPicker(wheel, enabled, { angle, amount ->
            model.adjustWheel(range, wheel.copy(hue = angle, strength = amount))
        }, model::commitGrade, Modifier.align(Alignment.CenterHorizontally))
        AnimatedGradeSlider(
            model, hue, wheel.hue, 0f..360f, GradeValueFormat.Degrees, enabled,
            { model.adjust(hue, it.roundToInt().toFloat()) }, WheelHueSpectrum,
        )
        AnimatedGradeSlider(
            model, strength, wheel.strength / 100f, 0f..1f, GradeValueFormat.Percent,
            enabled, { model.adjust(strength, (it * 100f).roundToInt().toFloat()) }, strengthSpectrum,
        )
        AnimatedGradeSlider(
            model, brightness, wheel.brightness, -100f..100f, GradeValueFormat.Signed, enabled,
            { model.adjust(brightness, it) }, GradeSpectra.luminance,
        )
        ResetAdvanced(enabled && wheel != WheelGrade()) {
            model.adjustWheel(range, WheelGrade())
            model.commitGrade()
        }
    }
}

@Composable
internal fun ResetAdvanced(enabled: Boolean, action: () -> Unit) {
    TextButton(onClick = action, enabled = enabled) { Text(stringResource(R.string.reset)) }
}

@Composable
internal fun ReadoutSlider(
    label: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    reading: String,
    enabled: Boolean,
    change: (Float) -> Unit,
    commit: () -> Unit,
    resetValue: Float,
) {
    val name = stringResource(label)
    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, Modifier.weight(1f))
            Text(reading, fontFamily = FontFamily.Monospace, color = Accent)
        }
        EditorSlider(value, change, range, enabled = enabled, onValueChangeFinished = commit,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = name
                stateDescription = reading
            }, resetValue = resetValue)
    }
}

@Composable
internal fun WheelPicker(
    wheel: WheelGrade, enabled: Boolean, change: (Float, Float) -> Unit, commit: () -> Unit, modifier: Modifier,
) {
    val onChange by rememberUpdatedState(change)
    val onCommit by rememberUpdatedState(commit)
    val label = stringResource(R.string.wheel_picker)
    fun select(position: Offset, center: Offset, radius: Float) {
        val delta = position - center
        val hue = ((atan2(delta.y, delta.x) * 180f / PI.toFloat()) + 360f) % 360f
        onChange(hue, (delta.getDistance() / radius * 100).coerceIn(0f, 100f))
    }
    Canvas(
        modifier.size(190.dp).semantics { contentDescription = label }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = minOf(center.x, center.y) - 7.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (radius <= 0f || (down.position - center).getDistance() > radius) return@awaitEachGesture
                    var changed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.any { it.id != down.id && it.pressed }) break
                            val touch = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (touch.isConsumed) break
                            val moved = (touch.position - down.position).getDistance() >= viewConfiguration.touchSlop
                            if (touch.pressed && !moved && !changed) continue
                            touch.consume()
                            changed = true
                            select(touch.position, center, radius)
                            if (!touch.pressed) break
                        }
                    } finally {
                        if (changed) onCommit()
                    }
                }
            },
    ) {
        val radius = size.minDimension / 2f - 7.dp.toPx()
        if (radius <= 0f) return@Canvas
        drawCircle(Brush.sweepGradient(WheelDiscColors), radius, alpha = if (enabled) 1f else .45f)
        drawCircle(Brush.radialGradient(listOf(Raised, Color.Transparent), radius = radius), radius)
        drawCircle(Color.White.copy(alpha = .3f), radius, style = Stroke(1.dp.toPx()))
        val angle = wheel.hue * PI.toFloat() / 180f
        val marker = center + Offset(cos(angle), sin(angle)) * (radius * wheel.strength / 100f)
        drawCircle(Color.Black.copy(alpha = .35f), 7.dp.toPx(), marker + Offset(0f, 1.dp.toPx()))
        drawCircle(Color.White, 6.dp.toPx(), marker, alpha = if (enabled) 1f else .55f)
    }
}

@UnstableApi
@Composable
internal fun GradeEyedropper(
    model: EditorModel, target: GradeSampleTarget, enabled: Boolean, iconOnly: Boolean = false,
) {
    val active = model.sampleTarget == target
    val available = active || (enabled && model.state.frameVisible && !model.state.comparing)
    val label = stringResource(if (active) R.string.cancel else R.string.grade_eyedropper)
    val toggle = { model.setGradeSampleTarget(if (active) null else target) }
    if (iconOnly) {
        IconButton(
            onClick = toggle, enabled = available,
            modifier = Modifier.size(48.dp).semantics {
                contentDescription = label
                selected = active
            },
        ) {
            WorkspaceGlyph(WorkspaceGlyphKind.Eyedropper, if (active) Accent else LocalContentColor.current, Modifier.size(19.dp))
        }
    } else {
        TextButton(onClick = toggle, enabled = available) { Text(label) }
    }
}
