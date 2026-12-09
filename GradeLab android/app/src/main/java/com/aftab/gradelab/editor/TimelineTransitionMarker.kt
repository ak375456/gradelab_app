package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import kotlin.math.roundToLong

@Composable
internal fun BoxScope.TimelineTransitionMarker(
    x: Float, width: Float, scale: Double, cut: TransitionCut, transition: ClipTransition?, halfMs: Long,
    limits: LongRange?, frameMs: Long, selected: Boolean, enabled: Boolean, resizable: Boolean,
    onOpen: () -> Unit, onGrab: () -> Unit, onResize: (Long) -> Unit,
) {
    val time = timelineClock(cut.timeMs, tenths = true)
    val label = if (transition == null) stringResource(R.string.transition_add_at, time)
        else stringResource(R.string.transition_edit_at, stringResource(transition.style.label), time)
    var draft by remember(transition?.durationMs) { mutableStateOf<Long?>(null) }
    val savedHalf = (halfMs * scale).toFloat()
    val half = draft?.let { (it * scale / 2).toFloat() } ?: savedHalf
    val tint = if (selected) Accent else TextPrimary
    if (half >= 2f || draft != null) {
        val start = (x - half).coerceIn(0f, width)
        val end = (x + half).coerceIn(0f, width)
        if (end > start) {
            Box(Modifier.align(Alignment.CenterStart).offset(x = start.dp).width((end - start).dp).height(23.dp)
                .background(tint.copy(alpha = if (selected) .20f else .12f), RoundedCornerShape(4.dp))
                .border(1.dp, tint.copy(alpha = .55f), RoundedCornerShape(4.dp)))
        }
        if (selected && resizable && limits != null && transition != null && savedHalf >= 24f) {
            val density = LocalDensity.current.density
            val durationLabel = stringResource(R.string.transition_adjust_duration)
            for (direction in listOf(-1, 1)) {
                val at = x + direction * half
                if (x + direction * savedHalf in 0f..width) {
                    Box(Modifier.align(Alignment.CenterStart).offset(x = (at - 10f).dp).size(20.dp, 40.dp)
                        .semantics { contentDescription = durationLabel }
                        .pointerInput(cut.outgoingId, direction, scale, transition.durationMs, limits) {
                            var absolute = 0.0
                            detectHorizontalDragGestures(
                                onDragStart = { absolute = 0.0; onGrab() },
                                onDragCancel = { draft = null },
                                onDragEnd = { draft?.let(onResize); draft = null },
                            ) { change, amount ->
                                absolute += amount * direction * 2 / density / scale
                                draft = snapTransitionDuration(transition.durationMs + absolute.roundToLong(), limits, frameMs)
                                change.consume()
                            }
                        }, contentAlignment = Alignment.Center) {
                        Box(Modifier.size(3.dp, 17.dp).background(tint, RoundedCornerShape(2.dp)))
                    }
                }
            }
        }
    }
    Box(Modifier.align(Alignment.CenterStart).offset(x = (x - 20f).dp).size(40.dp)
        .clickable(enabled = enabled, role = Role.Button, onClick = onOpen)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(5.dp)
        Box(Modifier.size(22.dp).clip(shape).background(if (selected) Accent else Raised)
            .border(1.dp, if (selected) Accent else Outline, shape), contentAlignment = Alignment.Center) {
            WorkspaceGlyph(if (transition == null) WorkspaceGlyphKind.Plus else WorkspaceGlyphKind.Transition,
                if (selected) Color.Black else TextPrimary, Modifier.fillMaxSize(.63f))
        }
    }
}
