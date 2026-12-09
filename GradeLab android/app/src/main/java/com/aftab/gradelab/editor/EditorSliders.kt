package com.aftab.gradelab.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextPrimary
import kotlin.math.abs

internal data class GradeRail(val colors: List<Color>?, val neutral: Float)

private val SliderThumbWidth = 12.dp
internal val GradeThumbWidth = 20.dp

/** Keep control positions in sync with editor actions such as undo, scrubbing and clip selection. */
@Composable
internal fun EditorSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    gradeRail: GradeRail? = null,
    resetValue: Float? = gradeRail?.neutral,
) {
    val state = remember(valueRange) { SliderState(value = value, trackRange = valueRange) }
    state.value = value
    val thumbWidth = if (gradeRail == null) SliderThumbWidth else GradeThumbWidth
    val resets = if (enabled && resetValue != null) {
        val resetLabel = stringResource(R.string.reset)
        val doubleTapSlop = android.view.ViewConfiguration.get(LocalContext.current).scaledDoubleTapSlop.toFloat()
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        fun apply(amount: Float) {
            onValueChange(amount)
            onValueChangeFinished?.invoke()
        }
        val onReset = { apply(resetValue.coerceIn(valueRange)) }
        val currentReset = rememberUpdatedState(onReset)
        val currentApply = rememberUpdatedState<(Float) -> Unit>(::apply)
        Modifier.semantics {
            customActions = listOf(CustomAccessibilityAction(resetLabel) {
                currentReset.value()
                true
            })
        }.pointerInput(valueRange, thumbWidth, rtl, doubleTapSlop) {
            val inset = thumbWidth.roundToPx() / 2f
            awaitEachGesture {
                val firstDown = awaitFirstDown(pass = PointerEventPass.Initial)
                if (firstDown.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) {
                    return@awaitEachGesture
                }
                var down = firstDown
                while (true) {
                    // Claim tap-ups before Material applies them. Downs and motion still go
                    // to the built-in drag handler and any enclosing scroll container.
                    val up = waitForUpOrCancellation(PointerEventPass.Initial) ?: break
                    up.consume()
                    val next = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
                        awaitFirstDown(pass = PointerEventPass.Initial)
                    }
                    if (next != null && next.type == down.type &&
                        (next.type != PointerType.Mouse || currentEvent.buttons.isPrimaryPressed) &&
                        (next.position - down.position).getDistance() <= doubleTapSlop
                    ) {
                        val secondUp = waitForUpOrCancellation(PointerEventPass.Initial) ?: break
                        secondUp.consume()
                        currentReset.value()
                        break
                    }
                    val x = if (rtl) size.width - down.position.x else down.position.x
                    val fraction = ((x - inset) / (size.width - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    currentApply.value(valueRange.start + (valueRange.endInclusive - valueRange.start) * fraction)
                    if (next == null || (next.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed)) {
                        break
                    }
                    down = next
                }
            }
        }
    } else Modifier
    Slider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier.then(resets),
        enabled = enabled,
        onValueChangeFinished = onValueChangeFinished,
        thumb = { if (gradeRail == null) SliderHandle(enabled) else GradeSliderHandle(enabled) },
        track = {
            val end = valueRange.fraction(it.value)
            if (gradeRail == null) {
                val zero = if (valueRange.start < 0f && valueRange.endInclusive > 0f) valueRange.fraction(0f) else 0f
                SliderRail(zero, end, enabled)
            } else {
                GradeSliderRail(gradeRail.colors, valueRange.fraction(gradeRail.neutral), end, enabled)
            }
        },
    )
}

@Composable
internal fun EditorRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val state = remember(valueRange) { RangeSliderState(value.start, value.endInclusive, trackRange = valueRange) }
    if (value.start > state.endValue) state.endValue = value.endInclusive
    state.startValue = value.start
    state.endValue = value.endInclusive
    RangeSlider(
        state = state, onValueChange = onValueChange, modifier = modifier, enabled = enabled,
        startThumb = { SliderHandle(enabled) },
        endThumb = { SliderHandle(enabled) },
        track = { SliderRail(valueRange.fraction(it.startValue), valueRange.fraction(it.endValue), enabled) },
    )
}

private fun ClosedFloatingPointRange<Float>.fraction(value: Float): Float =
    ((value - start) / (endInclusive - start).coerceAtLeast(.0001f)).coerceIn(0f, 1f)

@Composable
private fun SliderHandle(enabled: Boolean) {
    Box(Modifier.size(SliderThumbWidth).background(if (enabled) Color.White else Outline, CircleShape))
}

@Composable
private fun SliderRail(start: Float, end: Float, enabled: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(4.dp)) {
        val center = size.height / 2f
        drawLine(Outline, Offset(0f, center), Offset(size.width, center), 3.dp.toPx(), StrokeCap.Round)
        if (enabled && start != end) {
            drawLine(Accent, Offset(start * size.width, center), Offset(end * size.width, center),
                3.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun GradeSliderHandle(enabled: Boolean) {
    Canvas(Modifier.size(GradeThumbWidth)) {
        drawCircle(Background, alpha = .55f, radius = 9.dp.toPx(), center = center + Offset(0f, 1.dp.toPx()))
        drawCircle(if (enabled) Color(0xFF53565B) else Outline, radius = 9.dp.toPx())
        drawCircle(if (enabled) TextPrimary else Color(0xFF7B7E85), radius = 7.dp.toPx())
    }
}

@Composable
private fun GradeSliderRail(colors: List<Color>?, neutral: Float, value: Float, enabled: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        if (size.width <= 0f) return@Canvas
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun x(fraction: Float) = (if (rtl) 1f - fraction else fraction) * size.width
        val height = if (colors == null) 4.dp.toPx() else 5.dp.toPx()
        val top = center.y - height / 2
        val corners = CornerRadius(height / 2)
        val railSize = Size(size.width, height)
        val neutralX = x(neutral)
        val valueX = x(value)
        if (colors == null) {
            drawRoundRect(Outline, Offset(0f, top), railSize, corners)
        } else {
            val spectrum = Brush.horizontalGradient(colors, startX = x(0f), endX = x(1f))
            drawRoundRect(spectrum, Offset(0f, top), railSize, corners, alpha = if (enabled) 1f else .4f)
        }
        if (enabled && neutralX != valueX) {
            drawRoundRect(
                if (colors == null) Accent else Color.White.copy(alpha = .18f),
                Offset(minOf(neutralX, valueX), top), Size(abs(valueX - neutralX), height), corners,
            )
        }
        if (neutral > 0f && neutral < 1f) {
            drawLine(TextPrimary.copy(alpha = if (enabled) .6f else .25f),
                Offset(neutralX, center.y - 5.dp.toPx()), Offset(neutralX, center.y + 5.dp.toPx()), 1.dp.toPx())
        }
    }
}
