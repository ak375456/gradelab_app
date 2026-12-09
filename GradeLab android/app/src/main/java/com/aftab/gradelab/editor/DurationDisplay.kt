package com.aftab.gradelab.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.aftab.gradelab.R
import java.text.NumberFormat
import kotlin.math.roundToInt

internal enum class DurationDisplayFormat(val label: Int) {
    Milliseconds(R.string.duration_milliseconds),
    Decimal(R.string.duration_decimal),
    Frames(R.string.duration_frames);

    fun format(ms: Long, fps: Double? = null): String {
        if (ms < 0) return "—"
        val seconds = ms / 1_000
        val remainder = ms % 1_000
        if (this == Decimal) {
            val number = NumberFormat.getNumberInstance().apply {
                isGroupingUsed = false
                minimumFractionDigits = 2
                maximumFractionDigits = 3
            }
            return "${number.format(ms / 1_000.0)} s"
        }
        if (this == Frames && fps != null && fps.isFinite() && fps in 1.0..1_000.0) {
            val frames = (remainder * fps / 1_000).roundToInt()
            return if (frames >= fps.roundToInt()) "${seconds + 1} s 00 f"
                else "$seconds s ${frames.toString().padStart(2, '0')} f"
        }
        return when {
            remainder == 0L -> "$seconds s"
            seconds == 0L -> "$remainder ms"
            else -> "$seconds s $remainder ms"
        }
    }
}

internal val LocalDurationFormat = compositionLocalOf { DurationDisplayFormat.Milliseconds }
internal val LocalDurationFrameRate = compositionLocalOf<Double?> { null }

@Composable
internal fun durationLabel(ms: Long): String = LocalDurationFormat.current.format(ms, LocalDurationFrameRate.current)
