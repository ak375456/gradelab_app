package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

internal val Adjustment.displaySign: Float
    get() = if (this == Adjustment.Tint) -1f else 1f

internal val Adjustment.valueFormat: GradeValueFormat
    get() = if (this == Adjustment.Exposure) GradeValueFormat.Exposure else GradeValueFormat.Signed

internal enum class GradeValueFormat {
    Signed, Exposure, ExposureEv, Degrees, Percent, Multiplier, Kelvin;

    @Composable
    fun format(value: Float): String = when (this) {
        Signed -> if (value == 0f) "0" else stringResource(R.string.signed_adjustment, value.roundToInt())
        Exposure -> if (value == 0f) "0" else stringResource(R.string.grade_exposure_scale, value)
        ExposureEv -> stringResource(R.string.relight_exposure_value, value)
        Kelvin -> stringResource(R.string.camera_temperature, value.roundToInt())
        Degrees -> stringResource(R.string.degrees, value.roundToInt())
        Multiplier -> stringResource(R.string.reframe_zoom_value, value)
        Percent -> if (value > 0f && value < .005f) "<1%" else stringResource(R.string.intensity_percent, (value * 100f).roundToInt())
    }
}

internal object GradeSpectra {
    private val temperature = listOf(Color(0xFF3361FF), Color(0xFFB8C4D1), Color(0xFFFFC933))
    private val tint = listOf(Color(0xFF45D166), Color(0xFFC2C4C7), Color(0xFFE852CC))
    val luminance = listOf(Color(0xFF333333), Color(0xFFF2F2F2))
    private val redSaturation = saturation(0f)

    fun forAdjustment(adjustment: Adjustment): List<Color>? = when (adjustment) {
        Adjustment.ShadowCyanRed, Adjustment.MidtoneCyanRed, Adjustment.HighlightCyanRed -> listOf(Color.Cyan, Color(0xFFC2C4C7), Color.Red)
        Adjustment.ShadowMagentaGreen, Adjustment.MidtoneMagentaGreen, Adjustment.HighlightMagentaGreen -> tint.reversed()
        Adjustment.ShadowYellowBlue, Adjustment.MidtoneYellowBlue, Adjustment.HighlightYellowBlue -> temperature.reversed()
        Adjustment.Temperature -> temperature
        Adjustment.Tint -> tint
        Adjustment.Saturation, Adjustment.Vibrance -> redSaturation
        Adjustment.Exposure, Adjustment.Highlights, Adjustment.Shadows, Adjustment.Whites, Adjustment.Blacks -> luminance
        Adjustment.Contrast -> null
    }

    fun hueColor(degrees: Float, saturation: Float, brightness: Float): Color =
        Color.hsv((degrees % 360f + 360f) % 360f, saturation, brightness)

    fun hue(start: Float, end: Float): List<Color> =
        List(25) { hueColor(start + (end - start) * it / 24f, .85f, .95f) }

    fun saturation(hue: Float): List<Color> = listOf(Color(0xFF949494), hueColor(hue, .95f, .95f))

    fun lightness(hue: Float): List<Color> =
        listOf(Color(0xFF292929), hueColor(hue, .8f, .85f), Color(0xFFF2F2F2))
}

@Composable
internal fun GradeSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: GradeValueFormat,
    enabled: Boolean,
    onValue: (Float) -> Unit,
    onFinished: () -> Unit,
    spectrum: List<Color>? = null,
    neutral: Float = 0f,
    showReadout: Boolean = true,
    premium: Boolean = false,
    detail: String? = null,
    accessory: (@Composable () -> Unit)? = null,
) {
    val reading = format.format(value)
    Column(Modifier.fillMaxWidth()) {
        if (showReadout || accessory != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(label, Modifier.weight(1f, fill = false), color = TextPrimary, style = MaterialTheme.typography.titleSmall)
                        if (premium) ProBadge()
                    }
                    if (detail != null) Text(detail, color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                }
                Text(
                    reading,
                    color = if (value == neutral || !enabled) TextSecondary else Accent,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelLarge,
                )
                accessory?.invoke()
            }
        }
        EditorSlider(
            value = value,
            onValueChange = onValue,
            onValueChangeFinished = onFinished,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = listOfNotNull(reading, detail).joinToString(", ")
            },
            gradeRail = GradeRail(spectrum, neutral),
        )
        val low = format.format(range.start)
        val high = format.format(range.endInclusive)
        val middle = if (neutral > range.start && neutral < range.endInclusive) format.format(neutral) else ""
        val scaleModifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).clearAndSetSemantics {}
        val style = MaterialTheme.typography.labelSmall
        val tint = TextSecondary.copy(alpha = .85f)
        val labels: @Composable () -> Unit = {
            Text(low, color = tint, style = style)
            if (middle.isNotEmpty()) Text(middle, color = tint, style = style)
            Text(high, color = tint, style = style)
        }
        if (format == GradeValueFormat.ExposureEv && middle.isNotEmpty()) {
            val fraction = (neutral - range.start) / (range.endInclusive - range.start)
            Layout(content = labels, modifier = scaleModifier) { measurables, constraints ->
                val width = constraints.maxWidth
                val (first, reference, last) = measurables.map {
                    it.measure(constraints.copy(minWidth = 0, maxWidth = width / 3))
                }
                val inset = (GradeThumbWidth.toPx() / 2).coerceAtMost(width / 2f)
                val tick = inset + (width - 2 * inset) * fraction
                val referenceX = (tick - reference.width / 2f).roundToInt()
                    .coerceIn(first.width, width - last.width - reference.width)
                layout(width, maxOf(first.height, reference.height, last.height)) {
                    first.placeRelative(0, 0)
                    reference.placeRelative(referenceX, 0)
                    last.placeRelative(width - last.width, 0)
                }
            }
        } else {
            Row(scaleModifier, horizontalArrangement = Arrangement.SpaceBetween, content = { labels() })
        }
    }
}
