package com.aftab.gradelab.camera

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class CameraRulerScale(val values: List<Double>, val labelEvery: Int) {
    fun position(value: Double): Float {
        val index = values.binarySearch(value)
        if (index >= 0) return index.toFloat()
        val upper = -index - 1
        if (upper == 0) return 0f
        if (upper >= values.size) return values.lastIndex.toFloat()
        val lower = upper - 1
        return lower + ((value - values[lower]) / (values[upper] - values[lower])).toFloat()
    }

    fun at(position: Float) = values[position.roundToInt().coerceIn(values.indices)]

    companion object {
        fun steps(range: ClosedFloatingPointRange<Double>, step: Double, labelEvery: Int) =
            stops(range, (ceil(range.start / step).toInt()..floor(range.endInclusive / step).toInt())
                .map { it * step }, labelEvery)

        fun stops(range: ClosedFloatingPointRange<Double>, stops: List<Double>, labelEvery: Int) =
            CameraRulerScale(
                (stops.filter { it - range.start > 1e-7 && range.endInclusive - it > 1e-7 } +
                    listOf(range.start, range.endInclusive)).distinct().sorted(),
                labelEvery,
            )
    }
}

@Composable
internal fun CameraRuler(
    label: String, value: Double, scale: CameraRulerScale, enabled: Boolean = true,
    format: (Double) -> String, change: (Double) -> Unit,
) {
    val current by rememberUpdatedState(value.coerceIn(scale.values.first(), scale.values.last()))
    val update by rememberUpdatedState(change)
    val pitch = with(LocalDensity.current) { 18.dp.toPx() }
    val feedback = LocalHapticFeedback.current
    var position by remember(scale) { mutableFloatStateOf(scale.position(current)) }
    var lastValue by remember(scale) { mutableDoubleStateOf(current) }
    val wheel = rememberScrollableState { delta ->
        val previous = position
        position = (position - delta / pitch).coerceIn(0f, scale.values.lastIndex.toFloat())
        val next = scale.at(position)
        if (next != lastValue) {
            lastValue = next
            feedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            update(next)
        }
        (previous - position) * pitch
    }
    LaunchedEffect(scale, value, wheel.isScrollInProgress) {
        if (!wheel.isScrollInProgress) {
            position = scale.position(current)
            lastValue = current
        }
    }
    val shape = RoundedCornerShape(13.dp)
    val ink = if (enabled) Accent else TextSecondary
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(format(value), Modifier.background(ink.copy(alpha = .16f), CircleShape).padding(horizontal = 9.dp, vertical = 5.dp),
            color = ink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelLarge, maxLines = 1)
        val gesture = if (!enabled) Modifier else Modifier
            .scrollable(wheel, Orientation.Horizontal)
            .pointerInput(scale) {
                detectTapGestures { point ->
                    update(scale.at(scale.position(current) + (point.x - size.width / 2f) / 18.dp.toPx()))
                }
            }
        Canvas(
            Modifier.weight(1f).height(48.dp).clip(shape).background(Background).border(1.dp, Outline, shape)
                .then(gesture).semantics {
                    contentDescription = label
                    stateDescription = format(value)
                    val max = scale.values.lastIndex
                    val normalized = if (max > 0) scale.position(current) / max else 0f
                    progressBarRangeInfo = ProgressBarRangeInfo(normalized, 0f..1f, (max - 1).coerceAtLeast(0))
                    if (enabled) setProgress { next ->
                        if (!next.isFinite() || max == 0) false
                        else { update(scale.at(next.coerceIn(0f, 1f) * max)); true }
                    } else disabled()
                },
        ) {
            val middle = size.width / 2f
            val centerIndex = if (wheel.isScrollInProgress) position else scale.position(current)
            val first = floor(centerIndex - middle / pitch).toInt().coerceAtLeast(0)
            val last = ceil(centerIndex + middle / pitch).toInt().coerceAtMost(scale.values.lastIndex)
            paint.textSize = 10.sp.toPx()
            for (index in first..last) {
                val x = middle + (index - centerIndex) * pitch
                val emphasis = index % scale.labelEvery == 0 || index == scale.values.lastIndex
                val opacity = ((middle - abs(x - middle)) / 25.dp.toPx()).coerceIn(.14f, 1f)
                drawLine(TextSecondary.copy(alpha = opacity * if (emphasis) .9f else .42f),
                    Offset(x, 7.dp.toPx()), Offset(x, (if (emphasis) 25 else 17).dp.toPx()), 1.dp.toPx())
                if (emphasis && x in 19.dp.toPx()..(size.width - 19.dp.toPx())) {
                    paint.color = TextSecondary.copy(alpha = opacity).toArgb()
                    drawIntoCanvas { it.nativeCanvas.drawText(format(scale.values[index]), x, size.height - 5.dp.toPx(), paint) }
                }
            }
            drawLine(ink, Offset(middle, 2.dp.toPx()), Offset(middle, 28.dp.toPx()),
                2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}
