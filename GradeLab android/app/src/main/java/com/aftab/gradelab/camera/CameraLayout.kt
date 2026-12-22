package com.aftab.gradelab.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aftab.gradelab.R
import com.aftab.gradelab.editor.WorkspaceGlyph
import com.aftab.gradelab.editor.WorkspaceGlyphKind
import com.aftab.gradelab.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

internal sealed interface CameraPanel
internal enum class CameraTool : CameraPanel { Zoom, Lens, Looks, Guides, Format, Scope, Audio, Storage, Heat }

/** The surface and its guide canvas share one slot. Changing tools only replaces the contents of the dock. */
@Composable
internal fun CameraLayout(
    clean: Boolean, modifier: Modifier, header: @Composable () -> Unit,
    viewer: @Composable (Modifier) -> Unit, tools: @Composable () -> Unit, record: @Composable (Boolean) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val side = maxWidth >= 520.dp && maxWidth > maxHeight * 1.2f
        val sideWidth = if (!side) 0.dp else if (clean) 100.dp else (maxWidth * .43f).coerceIn(288.dp, 400.dp)
        val bar = if (clean) 0.dp else 56.dp
        val bottom = if (clean && side) maxHeight else minOf(84.dp, maxHeight * .32f)
        val desired = 116.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.42f)
        val dock = when {
            clean -> 0.dp
            side -> with(LocalDensity.current) {
                (constraints.maxHeight - bottom.roundToPx() - bar.roundToPx()).coerceAtLeast(0).toDp()
            }
            else -> minOf(desired, (maxHeight - bottom - bar).coerceAtLeast(0.dp) * .65f)
        }
        val strip = if (side) Modifier.width(sideWidth) else Modifier.fillMaxWidth()
        if (!clean) Box(strip.align(Alignment.TopEnd).height(bar), contentAlignment = Alignment.Center) { header() }
        // Round each inset exactly like the corresponding row, including at fractional screen densities.
        viewer(Modifier.fillMaxSize().padding(
            top = if (side) 0.dp else bar, end = sideWidth, bottom = if (side) 0.dp else bottom,
        ).padding(bottom = if (side) 0.dp else dock).clipToBounds())
        Column(strip.align(Alignment.BottomEnd).widthIn(max = 640.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!clean) Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().height(dock).clipToBounds()
                .testTag("camera-tools").padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                tools()
            }
            Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().height(bottom).clipToBounds(),
                contentAlignment = Alignment.Center) { record(side && clean) }
        }
    }
}

@Composable
internal fun CameraHeader(
    info: CameraInfo?, pro: Boolean, busy: Boolean, hot: Boolean, critical: Boolean,
    canReset: Boolean, reset: () -> Unit, close: () -> Unit, changeMode: (Boolean) -> Unit, open: (CameraTool) -> Unit, hide: () -> Unit,
) {
    BoxWithConstraints(Modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("camera-header")) {
        val compact = maxWidth < (if (hot) 422.dp else 370.dp) || LocalDensity.current.fontScale > 1.15f
        val modeWidth = (maxWidth - if (hot) 244.dp else 196.dp).coerceIn(48.dp, 84.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = close, enabled = !busy) {
                Icon(Icons.Default.Close, stringResource(R.string.export_close))
            }
            if (compact) {
                Text(stringResource(if (pro) R.string.camera_manual else R.string.camera_simple),
                    Modifier.widthIn(min = 48.dp, max = modeWidth).heightIn(min = 48.dp).clip(CircleShape)
                        .background(Outline).clickable(role = Role.Button) { changeMode(!pro) }
                        .padding(horizontal = 5.dp, vertical = 12.dp),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            } else CameraChoiceStrip(listOf(false, true), pro, {
                stringResource(if (it) R.string.camera_manual else R.string.camera_simple)
            }, compact = true, onSelect = changeMode)
            if (hot) CameraIcon(WorkspaceGlyphKind.Temperature, R.string.camera_heat,
                tint = if (critical) RecordRed else Color(0xFFFFCE75)) { open(CameraTool.Heat) }
            BoxWithConstraints(Modifier.weight(1f).height(48.dp).clickable(!busy && info != null, role = Role.Button) {
                open(CameraTool.Format)
            }, contentAlignment = Alignment.Center) {
                info?.format?.let { format ->
                    val resolution = if (format.height == 2160) "4K" else "${format.height}p"
                    val summary = stringResource(when (format.profile) {
                        CameraProfile.Hlg -> R.string.camera_format_hlg_summary
                        CameraProfile.P3 -> R.string.camera_format_p3_summary
                        CameraProfile.Sdr -> R.string.camera_format_summary
                    }, format.codec.title)
                    val title = stringResource(R.string.camera_format)
                    val rate = stringResource(R.string.camera_resolution_rate, format.width, format.height, format.fps)
                    val description = Modifier.semantics { contentDescription = "$title, $rate, $summary" }
                    if (maxWidth < 100.dp) {
                        Text("$resolution\n${format.fps}", description, style = MaterialTheme.typography.labelMedium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, softWrap = false,
                            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp))
                    } else Row(Modifier.padding(horizontal = 4.dp).border(1.dp, Outline, RoundedCornerShape(12.dp))
                        .then(description)
                        .padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("$resolution · ${format.fps}", Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false,
                            autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 14.sp))
                        WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 4.dp).size(13.dp))
                    }
                }
            }
            CameraIcon(WorkspaceGlyphKind.Undo, R.string.camera_reset, enabled = canReset, click = reset)
            CameraIcon(WorkspaceGlyphKind.EyeOff, R.string.camera_hide_controls, click = hide)
        }
    }
}

@Composable
internal fun CameraToolRows(
    dismiss: () -> Unit, title: @Composable RowScope.() -> Unit,
    closeLabel: Int = R.string.done, body: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = title)
            CameraIcon(WorkspaceGlyphKind.Check, closeLabel, tint = Color.White, click = dismiss)
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), content = body)
    }
}

@Composable
internal fun CameraToolTitle(label: Int, modifier: Modifier = Modifier) {
    Text(stringResource(label), modifier.padding(start = 6.dp), style = MaterialTheme.typography.titleSmall,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun CameraTabs(labels: List<Int>, active: Int, select: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        for (label in labels) {
            val current = active == label
            Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Tab) { select(label) }
                .semantics { selected = current }, contentAlignment = Alignment.Center) {
                Text(stringResource(label), Modifier.background(if (current) AccentContainer else Color.Transparent, CircleShape)
                    .padding(horizontal = 11.dp, vertical = 7.dp), color = if (current) Accent else TextSecondary,
                    style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun CameraQuickTools(
    ready: Boolean, enabled: Boolean, graded: Boolean, zoom: Float, guides: CameraGuides,
    frame: () -> com.aftab.gradelab.editor.ScopeFrame?, open: (CameraTool) -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable
        fun shortcut(tool: CameraTool, title: Int, icon: WorkspaceGlyphKind, selected: Boolean, available: Boolean) {
            Row(Modifier.weight(1f).height(48.dp).clip(CircleShape)
                .clickable(available, role = Role.Button) { open(tool) }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                val ink = if (!available) TextSecondary.copy(alpha = .45f) else if (selected) Accent else Color.White
                WorkspaceGlyph(icon, ink, Modifier.size(19.dp))
                Text(stringResource(title), color = ink, style = MaterialTheme.typography.labelLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        shortcut(CameraTool.Looks, R.string.camera_looks, WorkspaceGlyphKind.Look, graded, ready)
        shortcut(CameraTool.Guides, R.string.camera_guides, WorkspaceGlyphKind.Fit,
            guides != CameraGuides(scope = guides.scope), enabled)
        if (guides.scope) CameraScopeCard(frame(), guides, false, { open(CameraTool.Scope) },
            { open(CameraTool.Guides) }, Modifier.weight(.94f).height(48.dp))
        Box(Modifier.widthIn(min = 58.dp).height(48.dp).clickable(enabled, role = Role.Button) { open(CameraTool.Zoom) },
            contentAlignment = Alignment.Center) {
            Text(cameraZoomText(zoom), Modifier.border(1.dp, Accent, CircleShape).padding(horizontal = 14.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelLarge, color = Accent, maxLines = 1)
        }
    }
}

/** Observe outside presses without consuming taps for focus, pinch, record or the dashboard. */
internal class CameraZoomTouch {
    var rail: LayoutCoordinates? = null
    var root: LayoutCoordinates? = null
    var held by mutableStateOf(false)
    var interaction by mutableIntStateOf(0)

    fun observe(dismiss: () -> Unit) = Modifier.onGloballyPositioned { root = it }.pointerInput(this) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val point = root?.localToRoot(down.position)
            if (point == null || rail?.takeIf { it.isAttached }?.boundsInRoot()?.contains(point) != true) {
                dismiss()
            } else {
                held = true
                try {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                } finally {
                    held = false
                    interaction++
                }
            }
        }
    }
}

internal fun cameraZoomStops(range: ClosedFloatingPointRange<Float>): List<Float> =
    listOf(range.start, 1f, 2f, 3f, 5f).filter { it in range }.distinct().sorted()

@Composable
internal fun CameraZoomBar(
    info: CameraInfo, zoom: Float, ready: Boolean, touch: CameraZoomTouch,
    select: (Float) -> Unit, lens: () -> Unit, dismiss: () -> Unit,
) {
    val range = info.zoomRange
    val current by rememberUpdatedState(zoom)
    val update by rememberUpdatedState(select)
    LaunchedEffect(touch.held, touch.interaction, zoom) {
        if (!touch.held) {
            delay(2_000)
            dismiss()
        }
    }
    val presets = remember(range) { cameraZoomStops(range) }
    val nearest = presets.minBy { abs(it - zoom) }
    val active = if (abs(nearest - zoom) < .05f) nearest else zoom
    val stops = if (active == nearest) presets else (presets + zoom).sorted()
    Row(Modifier.fillMaxWidth().height(54.dp).onGloballyPositioned { touch.rail = it },
        verticalAlignment = Alignment.CenterVertically) {
        if (info.hasBack && info.hasFront) IconButton(onClick = lens, enabled = ready) {
            Icon(Icons.Default.Refresh, stringResource(R.string.camera_lens))
        }
        val label = stringResource(R.string.framing_zoom)
        Box(Modifier.weight(1f).fillMaxHeight().pointerInput(range) {
            var value = current
            detectHorizontalDragGestures(onDragStart = { value = current }) { change, delta ->
                change.consume()
                value = (value + delta / 70.dp.toPx()).coerceIn(range)
                update(((value * 10).roundToInt() / 10f).coerceIn(range))
            }
        }.semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(zoom, range)
            setProgress { value ->
                if (value.isFinite()) update(value.coerceIn(range))
                value.isFinite()
            }
        }) {
            Row(Modifier.fillMaxSize()) {
                for (stop in stops) {
                    val selected = stop == active
                    Box(Modifier.weight(1f).fillMaxHeight().clickable(role = Role.Button) {
                        touch.interaction++
                        select(stop)
                    }.padding(bottom = 13.dp), contentAlignment = Alignment.Center) {
                        Text(cameraZoomText(stop),
                            Modifier.widthIn(min = 36.dp).background(if (selected) Accent else Color.Transparent, CircleShape)
                                .padding(horizontal = 3.dp, vertical = 4.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = if (selected) Background else Color.White, maxLines = 1,
                            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(13.dp).align(Alignment.BottomCenter)) {
                val pitch = size.width / (stops.size * 6)
                val index = stops.indexOf(active) * 6 + 3
                for (i in 1 until stops.size * 6) {
                    val x = pitch * i
                    drawLine(if (i == index) Accent else Outline, Offset(x, 0f),
                        Offset(x, if (i % 6 == 3) size.height else size.height * .55f), (if (i == index) 2 else 1).dp.toPx())
                }
            }
        }
    }
}
