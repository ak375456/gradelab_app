package com.aftab.gradelab.camera

import android.text.format.Formatter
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal enum class CameraAdjustment(val label: Int) : CameraPanel {
    Exposure(R.string.camera_exposure), Iso(R.string.camera_iso), Shutter(R.string.camera_shutter),
    WhiteBalance(R.string.camera_white_balance), Focus(R.string.camera_focus),
}

@Composable
internal fun CameraDashboard(
    state: CameraCaptureState, pro: Boolean, enabled: Boolean,
    select: (CameraAdjustment) -> Unit, modifier: Modifier = Modifier,
) {
    val info = state.info ?: return
    val items = if (pro) listOf(CameraAdjustment.Iso, CameraAdjustment.Shutter, CameraAdjustment.WhiteBalance, CameraAdjustment.Focus)
        else listOf(CameraAdjustment.Exposure, CameraAdjustment.WhiteBalance)
    val shape = RoundedCornerShape(13.dp)
    Row(modifier.fillMaxWidth().clip(shape).background(Panel).border(1.dp, Outline, shape),
        verticalAlignment = Alignment.CenterVertically) {
        for (item in items) {
            if (item != items.first()) Box(Modifier.width(1.dp).height(32.dp).background(Outline))
            val title = stringResource(if (item == CameraAdjustment.WhiteBalance && pro) R.string.camera_wb_short else item.label)
            val value = state.adjustment(item)
            val manual = state.isManual(item)
            Column(Modifier.weight(1f).heightIn(min = 54.dp)
                .clickable(enabled, role = Role.Button) { select(item) }.padding(horizontal = 3.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(title, color = TextSecondary, style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value?.let { cameraFormatter(item, info)(it) } ?: stringResource(R.string.camera_auto),
                    color = if (manual) Accent else MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun WhiteBalancePresets(state: CameraCaptureState, enabled: Boolean, change: (CameraControls) -> Unit) {
    val presets = listOf(R.string.camera_auto to null, R.string.camera_daylight to 5500,
        R.string.camera_cloudy to 6500, R.string.camera_tungsten to 3200)
    val range = state.info?.whiteBalanceRange ?: return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
        for ((label, kelvin) in presets) {
            if (kelvin != null && kelvin !in range) continue
            val active = state.controls.whiteBalanceKelvin == kelvin && (state.controls.whiteBalanceTint ?: 0) == 0
            Box(Modifier.height(48.dp).clickable(enabled, role = Role.RadioButton) {
                change(state.controls.copy(whiteBalanceKelvin = kelvin, whiteBalanceTint = null))
            }.semantics { selected = active }, contentAlignment = Alignment.Center) {
                Text(stringResource(label), Modifier.background(if (active) Accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp), color = if (active) Background else Color.White,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
internal fun CameraManualDrawer(
    state: CameraCaptureState, selected: CameraAdjustment, enabled: Boolean,
    angleMode: Boolean, setAngleMode: (Boolean) -> Unit, relativeAngle: Int?, setRelativeAngle: (Int?) -> Unit,
    flicker: Int?, setFlicker: (Int?) -> Unit, change: (CameraControls) -> Unit, dismiss: () -> Unit,
    focusPeaking: @Composable () -> Unit,
) {
    val info = state.info ?: return
    val exposure = selected in listOf(CameraAdjustment.Exposure, CameraAdjustment.Iso, CameraAdjustment.Shutter)
    val manual = state.isManual(selected)
    val range = state.adjustmentRange(selected)
    val display = if (exposure && !manual) CameraAdjustment.Exposure
        else if (selected == CameraAdjustment.Exposure) CameraAdjustment.Iso else selected
    val selectedRange = state.adjustmentRange(display)
    val canSelectManual = if (exposure) info.isoRange != null else range != null
    val wb = selected == CameraAdjustment.WhiteBalance
    var tab by remember(selected) { mutableIntStateOf(selected.label) }
    val tabs = when {
        wb && range != null -> listOf(R.string.camera_white_balance, R.string.temperature, R.string.camera_tint)
        selected == CameraAdjustment.Focus -> listOf(selected.label, R.string.camera_peaking)
        selected == CameraAdjustment.Shutter && manual -> listOf(selected.label, R.string.camera_speed_units, R.string.camera_flicker)
        else -> emptyList()
    }
    CameraToolRows(dismiss, {
        if (wb && range != null && tab == selected.label) {
            CameraToolTitle(selected.label, Modifier.weight(1f))
            TextButton(enabled = enabled, onClick = { tab = R.string.temperature }) {
                Text(stringResource(R.string.camera_manual))
            }
        } else if (wb && range != null) {
            Box(Modifier.weight(1f)) { CameraTabs(tabs.drop(1), tab) { tab = it } }
            TextButton(onClick = { tab = selected.label }) {
                Text(stringResource(R.string.camera_wb_short))
            }
        } else {
            if (tabs.isNotEmpty()) Box(Modifier.weight(1f)) { CameraTabs(tabs, tab) { tab = it } }
            else CameraToolTitle(selected.label, Modifier.weight(1f))
            if (canSelectManual && enabled) CameraChoiceStrip(listOf(false, true), manual, {
                stringResource(if (it) R.string.camera_manual else R.string.camera_auto)
            }) { useManual ->
                if (useManual != manual) {
                    if (useManual) {
                        val target = if (exposure && selected == CameraAdjustment.Exposure) CameraAdjustment.Iso else selected
                        val limits = state.adjustmentRange(target) ?: return@CameraChoiceStrip
                        val sampled = state.adjustment(target) ?: (limits.start + limits.endInclusive) / 2.0
                        change(state.controls.withAdjustment(target, sampled, info))
                    } else {
                        tab = selected.label
                        if (exposure) {
                            setRelativeAngle(null)
                            setFlicker(null)
                        }
                        change(when {
                            exposure -> state.controls.copy(iso = null, shutterNs = null)
                            selected == CameraAdjustment.Focus -> state.controls.copy(focusDiopters = null)
                            else -> state.controls.copy(whiteBalanceKelvin = null, whiteBalanceTint = null)
                        })
                    }
                }
            }
        }
    }, R.string.camera_close_adjustment) {
        if (wb && range != null && tab == selected.label) {
            WhiteBalancePresets(state, enabled, change)
            return@CameraToolRows
        }
        if (tab == R.string.camera_peaking) {
            focusPeaking()
            return@CameraToolRows
        }
        if (selectedRange == null) {
            Text(stringResource(R.string.camera_manual_unavailable), style = MaterialTheme.typography.bodySmall,
                color = TextSecondary)
            return@CameraToolRows
        }
        val selectedTitle = stringResource(display.label)
        val sampled = state.adjustment(display) ?: (selectedRange.start + selectedRange.endInclusive) / 2.0
        val useAngle = display == CameraAdjustment.Shutter && angleMode
        val format = cameraFormatter(display, info, useAngle)
        val scale = remember(display, selectedRange, useAngle, info.fps, info.evStep) {
            cameraScale(display, selectedRange, useAngle, info.fps, info.evStep)
        }
        if (tab == R.string.camera_speed_units && manual && enabled) {
            CameraChoiceStrip(listOf(false, true), angleMode, {
                stringResource(if (it) R.string.camera_angle_units else R.string.camera_speed_units)
            }) { next ->
                setAngleMode(next)
                if (flicker == null) setRelativeAngle(if (next) shutterAngle(sampled, info.fps).roundToInt() else null)
            }
        }
        if (tab == selected.label || tab == R.string.temperature) CameraRuler(selectedTitle, sampled.coerceIn(selectedRange), scale, enabled, format) { value ->
            if (display == CameraAdjustment.Shutter) {
                setFlicker(null)
                setRelativeAngle(if (useAngle) shutterAngle(value, info.fps).roundToInt() else null)
            }
            change(state.controls.withAdjustment(display, value, info))
        }
        if (tab == R.string.camera_tint) {
            val limits = info.whiteBalanceTintRange
            if (limits != null) {
                val tint = state.controls.whiteBalanceTint ?: state.readings.whiteBalanceTint ?: 0
                val range = limits.first.toDouble()..limits.last.toDouble()
                val label = stringResource(R.string.camera_tint)
                CameraRuler(label, tint.toDouble().coerceIn(range), CameraRulerScale.steps(range, 1.0, 20),
                    enabled, { value -> String.format(Locale.getDefault(), "%+d", value.roundToInt()) }) { value ->
                    change(state.controls.copy(whiteBalanceKelvin = sampled.roundToInt(), whiteBalanceTint = value.roundToInt()))
                }
                Text(stringResource(R.string.camera_tint_hint), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            } else Text(stringResource(R.string.camera_tint_unavailable), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        if (display == CameraAdjustment.Shutter && manual && enabled) {
            if (tab == R.string.camera_speed_units && useAngle) CameraChoiceStrip(listOf(90, 180, 360), relativeAngle ?: -1, { "${it}°" }) { angle ->
                setRelativeAngle(angle)
                setFlicker(null)
                change(state.controls.copy(shutterNs = shutterForAngle(angle, info.fps).roundToLong()))
            }
            val hzOptions = listOf(0, 50, 60).filter { it == 0 || flickerShutter(info.fps, it, selectedRange) != null }
            if (tab == R.string.camera_flicker) {
                CameraChoiceStrip(hzOptions, flicker ?: 0, {
                    if (it == 0) stringResource(R.string.timeline_off) else stringResource(R.string.camera_hz, it)
                }) { hz ->
                    setFlicker(hz.takeIf { it > 0 })
                    if (hz > 0) {
                        setRelativeAngle(null)
                        flickerShutter(info.fps, hz, selectedRange)?.let { change(state.controls.copy(shutterNs = it)) }
                    }
                }
            }
        }
    }
}

internal fun shutterForAngle(angle: Int, fps: Int) = 1e9 * angle / (360.0 * fps)
private fun shutterAngle(ns: Double, fps: Int) = ns * fps * 360 / 1e9

internal fun flickerShutter(fps: Int, hz: Int, range: ClosedFloatingPointRange<Double>): Long? {
    val interval = 1e9 / (hz * 2)
    val upper = (range.endInclusive / interval + 1e-7).toInt().coerceAtMost(8)
    return (1..upper).map { interval * it }.filter { it in range }
        .minByOrNull { abs(it - shutterForAngle(180, fps)) }?.roundToLong()
}

private fun cameraScale(adjustment: CameraAdjustment, range: ClosedFloatingPointRange<Double>, angle: Boolean,
    fps: Int, evStep: Float): CameraRulerScale = when (adjustment) {
    CameraAdjustment.Exposure -> CameraRulerScale.steps(range, evStep.toDouble(), (0.5f / evStep).roundToInt().coerceAtLeast(1))
    CameraAdjustment.Iso -> CameraRulerScale.stops(range, (-6..29).map { (100 * 2.0.pow(it / 3.0)).roundToInt().toDouble() }, 3)
    CameraAdjustment.Shutter -> CameraRulerScale.stops(range,
        if (angle) (5..360 step 5).map { shutterForAngle(it, fps) }
        else ((12..47).map { (16 * 2.0.pow((it - 12) / 3.0)).roundToInt().toDouble() } +
            listOf(fps.toDouble(), fps * 2.0, 50.0, 60.0, 100.0, 120.0)).map { 1e9 / it },
        if (angle) 6 else 4)
    CameraAdjustment.WhiteBalance -> CameraRulerScale.steps(range, 100.0, 5)
    CameraAdjustment.Focus -> CameraRulerScale.steps(range, range.endInclusive / 100.0, 10)
}

internal fun CameraCaptureState.adjustmentRange(item: CameraAdjustment): ClosedFloatingPointRange<Double>? {
    val info = info ?: return null
    return when (item) {
        CameraAdjustment.Exposure -> info.evRange?.let { it.first * info.evStep.toDouble()..it.last * info.evStep.toDouble() }
        CameraAdjustment.Iso -> info.isoRange?.let { it.first.toDouble()..it.last.toDouble() }
        CameraAdjustment.Shutter -> info.shutterRangeNs?.let { it.first.toDouble()..it.last.toDouble() }
        CameraAdjustment.WhiteBalance -> info.whiteBalanceRange?.let { it.first.toDouble()..it.last.toDouble() }
        CameraAdjustment.Focus -> info.focusMaxDiopters?.let { 0.0..it.toDouble() }
    }?.takeIf { it.endInclusive > it.start }
}

private fun CameraCaptureState.isManual(item: CameraAdjustment) = when (item) {
    CameraAdjustment.Exposure, CameraAdjustment.Iso, CameraAdjustment.Shutter -> controls.iso != null || controls.shutterNs != null
    CameraAdjustment.WhiteBalance -> controls.whiteBalanceKelvin != null
    CameraAdjustment.Focus -> controls.focusDiopters != null
}

private fun CameraControls.withAdjustment(adjustment: CameraAdjustment, value: Double, info: CameraInfo): CameraControls = when (adjustment) {
    CameraAdjustment.Exposure -> copy(exposureCompensation = (value / info.evStep).roundToInt())
    CameraAdjustment.Iso -> copy(iso = value.roundToInt())
    CameraAdjustment.Shutter -> copy(shutterNs = value.roundToLong())
    CameraAdjustment.WhiteBalance -> copy(whiteBalanceKelvin = value.roundToInt())
    CameraAdjustment.Focus -> copy(focusDiopters = value.toFloat())
}

private fun CameraCaptureState.adjustment(item: CameraAdjustment): Double? = when (item) {
    CameraAdjustment.Exposure -> controls.exposureCompensation * (info?.evStep ?: 0f).toDouble()
    CameraAdjustment.Iso -> (controls.iso ?: readings.iso)?.toDouble()
    CameraAdjustment.Shutter -> (controls.shutterNs ?: readings.shutterNs)?.toDouble()
    CameraAdjustment.WhiteBalance -> (controls.whiteBalanceKelvin ?: readings.whiteBalanceKelvin)?.toDouble()
    CameraAdjustment.Focus -> (controls.focusDiopters ?: readings.focusDiopters)?.toDouble()
}

@Composable
private fun cameraFormatter(item: CameraAdjustment, info: CameraInfo, angle: Boolean = false): (Double) -> String {
    val context = LocalContext.current
    return when (item) {
        CameraAdjustment.Exposure -> { value -> context.getString(R.string.camera_ev, value) }
        CameraAdjustment.Iso -> { value -> value.roundToInt().toString() }
        CameraAdjustment.Shutter -> { value ->
            if (angle) context.getString(R.string.camera_angle, shutterAngle(value, info.fps).roundToInt())
            else context.getString(R.string.camera_shutter_speed, (1e9 / value.coerceAtLeast(1.0)).roundToInt())
        }
        CameraAdjustment.WhiteBalance -> { value -> context.getString(R.string.camera_temperature, value.roundToInt()) }
        CameraAdjustment.Focus -> { value ->
            "${(100 * value / (info.focusMaxDiopters?.takeIf { it > 0f } ?: 1f)).roundToInt().coerceIn(0, 100)}%"
        }
    }
}

@Composable
internal fun CameraFormatPanel(
    info: CameraInfo, quality: CameraQuality, stabilization: Boolean, select: (CameraVideoFormat) -> Unit,
    changeQuality: (CameraQuality) -> Unit, changeStabilization: (Boolean) -> Unit, dismiss: () -> Unit,
) {
    val format = info.format
    val formats = info.formats
    val profileFormats = formats.filter { it.profile == format.profile }
    val size = format.width to format.height
    val shapeFormats = profileFormats.filter { it.width == format.width && it.height == format.height }
    val tabs = listOf(R.string.camera_profile, R.string.export_resolution, R.string.export_frame_rate,
        R.string.export_codec, R.string.camera_quality) + if (info.canStabilize) listOf(R.string.camera_stabilization) else emptyList()
    var tab by remember { mutableIntStateOf(tabs.first()) }
    CameraToolRows(dismiss, { CameraTabs(tabs, tab) { tab = it } }) {
        if (tab == R.string.camera_profile) {
            CameraChoiceStrip(formats.map { it.profile }.distinct(), format.profile, { stringResource(it.label) }) { profile ->
                formats.filter { it.profile == profile }.minWithOrNull(
                    compareBy<CameraVideoFormat> { if (it.width == format.width && it.height == format.height) 0 else 1 }
                        .thenBy { abs(it.fps - format.fps) }
                        .thenBy { abs(it.width * it.height - format.width * format.height) }
                        .thenBy { if (it.codec == format.codec) 0 else 1 },
                )?.let(select)
            }
            if (format.profile == CameraProfile.P3) {
                Text(stringResource(R.string.camera_display_p3_detail), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
            } else if (formats.none { it.profile == CameraProfile.Hlg }) {
                Text(stringResource(R.string.camera_hlg_unavailable), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
            } else if (format.profile == CameraProfile.Hlg) {
                Text(stringResource(R.string.camera_hlg_detail), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        } else if (tab == R.string.export_resolution) {
            CameraChoiceStrip(profileFormats.map { it.width to it.height }.distinct(), size, { "${it.first} × ${it.second}" }) { next ->
                val options = profileFormats.filter { it.width == next.first && it.height == next.second }
                options.minByOrNull { abs(it.fps - format.fps) * 2 + if (it.codec == format.codec) 0 else 1 }?.let(select)
            }
        } else if (tab == R.string.export_frame_rate) {
            CameraChoiceStrip(shapeFormats.map { it.fps }.distinct(), format.fps, { "${it} fps" }) { next ->
                shapeFormats.firstOrNull { it.fps == next && it.codec == format.codec }
                    ?.let(select) ?: shapeFormats.firstOrNull { it.fps == next }?.let(select)
            }
            val maxRate = shapeFormats.maxOfOrNull { it.fps } ?: format.fps
            if (format.profile == CameraProfile.Hlg && formats.any {
                    it.profile == CameraProfile.Sdr && it.width == format.width && it.height == format.height && it.fps > maxRate
                }) {
                Text(stringResource(R.string.camera_hlg_faster_sdr), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
            }
        } else if (tab == R.string.export_codec) {
            CameraChoiceStrip(shapeFormats.filter { it.fps == format.fps }.map { it.codec }, format.codec, { it.title }) { codec ->
                shapeFormats.firstOrNull { it.codec == codec && it.fps == format.fps }?.let(select)
            }
        } else if (tab == R.string.camera_quality) {
            if (format.codec.proRes == null) {
                CameraChoiceStrip(CameraQuality.entries, quality, { stringResource(it.label) }, onSelect = changeQuality)
            } else {
                Text(stringResource(R.string.camera_prores_detail), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
            }
        } else if (info.canStabilize) {
            CameraToggle(R.string.camera_stabilization, stabilization, change = changeStabilization)
        }
    }
}

@Composable
internal fun CameraMicrophoneCard(
    level: CameraMicReading?, audio: Boolean, enabled: Boolean, toggle: () -> Unit, modifier: Modifier = Modifier, detailed: Boolean = false,
) {
    val stereo = level?.rightDb
    val description = stringResource(if (audio) R.string.camera_microphone else R.string.camera_mic_enable)
    Column(modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(9.dp))
        .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = toggle)
            .semantics { contentDescription = description } else Modifier).padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        if (!audio) Text(stringResource(R.string.camera_no_audio), color = Color(0xFFFFCE75),
            style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (audio) {
            CameraMeterLane(level?.leftDb ?: -60f, if (stereo == null) null else "L")
            if (stereo != null) CameraMeterLane(stereo, "R")
            if (detailed) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (point in listOf("−60", "−10", "0")) Text(point, color = TextSecondary, style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun CameraMeterLane(db: Float, channel: String?) {
    val fraction = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (channel != null) Text(channel, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.weight(1f).height(8.dp)) {
            val starts = floatArrayOf(0f, 50f / 60f, 57f / 60f, 1f)
            val colors = listOf(Color(0xFF49E16E), Color(0xFFFFDA62), Color(0xFFFF535E))
            for (i in colors.indices) {
                val left = starts[i]
                val right = starts[i + 1]
                drawRect(colors[i].copy(alpha = .18f), Offset(size.width * left, 0f), Size(size.width * (right - left), size.height))
                if (fraction > left) drawRect(colors[i], Offset(size.width * left, 0f),
                    Size(size.width * (minOf(fraction, right) - left), size.height))
            }
        }
    }
}

@Composable
internal fun CameraCapacity(
    freeBytes: Long?, seconds: Long?, onInfo: () -> Unit, modifier: Modifier = Modifier, elapsed: String? = null,
) {
    val context = LocalContext.current
    Column(modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onInfo).padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.Center) {
        val minutes = (seconds ?: 0) / 60
        val time = when {
            seconds == null -> "—"
            minutes < 60 -> stringResource(R.string.camera_storage_minutes, minutes)
            else -> stringResource(R.string.camera_storage_time, minutes / 60, minutes % 60)
        }
        if (elapsed != null) Text(elapsed, color = RecordRed, fontFamily = FontFamily.Monospace, maxLines = 1)
        Text(time, maxLines = 1, overflow = TextOverflow.Ellipsis, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge,
            color = if (seconds != null && seconds < 120) Color(0xFFFFCE75) else MaterialTheme.colorScheme.onSurface)
        if (elapsed == null) Text(freeBytes?.let { Formatter.formatShortFileSize(context, it) }.orEmpty(),
            color = TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

internal fun cameraZoomText(zoom: Float): String =
    if (abs(zoom - zoom.roundToInt()) < .04f) "${zoom.roundToInt()}×" else String.format(Locale.ROOT, "%.1f×", zoom)
