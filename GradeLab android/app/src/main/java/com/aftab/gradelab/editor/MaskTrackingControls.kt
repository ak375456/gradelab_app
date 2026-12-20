package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun MaskTrackingControls(
    model: EditorModel,
    position: ClipPosition,
    frameMs: Long,
    mask: LocalMask,
    enabled: Boolean,
    layerId: String? = null,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val maskId = model.stackMaskId
        val clip = position.clip
        val hasGeometry = clip.animation.tracks.keys.any { it.isMaskGeometry(maskId, layerId != null) }
        val tracked = mask.motion.points.isNotEmpty()
        var pending by remember(clip.id, maskId, layerId) { mutableStateOf<Set<TrackDirection>>(emptySet()) }
        var clearing by remember(clip.id, maskId, layerId) { mutableStateOf(false) }
        fun request(direction: TrackDirection?) {
            model.holdTimelinePlayback()
            if (tracked || hasGeometry) pending = direction?.let { setOf(it) } ?: TrackDirection.entries.toSet()
            else model.startMaskTracking(direction, layerId)
        }
        if (clearing || pending.isNotEmpty()) {
            fun dismiss() { clearing = false; pending = emptySet() }
            AlertDialog(onDismissRequest = ::dismiss,
                title = { Text(stringResource(if (clearing) R.string.mask_geometry_clear else R.string.mask_replace)) },
                text = { Text(stringResource(if (clearing) R.string.mask_geometry_detail else R.string.mask_replace_detail)) },
                confirmButton = { TextButton(enabled = enabled, onClick = {
                    if (clearing) model.clearMaskMotion(layerId)
                    else model.startMaskTracking(pending.singleOrNull(), layerId)
                    dismiss()
                }) { Text(stringResource(if (clearing) R.string.mask_geometry_clear else R.string.mask_replace)) } },
                dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) } })
        }
        MaskSectionTitle(R.string.mask_tracking_section)
        if (mask.shape == MaskShape.Gradient) {
            MaskHint(R.string.mask_tracking_gradient_hint)
        } else {
            MaskHint(R.string.mask_tracking_reference_hint)
            val complete = mask.shape != MaskShape.Freehand || mask.vertices.size >= 3
            val backward = trackWindow(position.clip, position.sourceMs, frameMs, TrackDirection.Backward) != null
            val forward = trackWindow(position.clip, position.sourceMs, frameMs, TrackDirection.Forward) != null
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MaskAction(R.string.mask_backward, Modifier.weight(1f), WorkspaceGlyphKind.PreviousFrame,
                    enabled = enabled && complete && backward) { request(TrackDirection.Backward) }
                MaskAction(R.string.mask_forward, Modifier.weight(1f), WorkspaceGlyphKind.NextFrame,
                    enabled = enabled && complete && forward) { request(TrackDirection.Forward) }
            }
            MaskAction(R.string.mask_track_both, Modifier.fillMaxWidth(), WorkspaceGlyphKind.BothDirections,
                enabled = enabled && complete && backward && forward) { request(null) }
            model.trackingContinuation?.takeIf { it.clipId == clip.id && it.maskId == maskId && it.layerId == layerId }?.let {
                val ahead = it.direction == TrackDirection.Forward
                MaskHint(R.string.mask_continue_hint)
                TextButton(onClick = { request(it.direction) }, enabled = enabled && complete && (if (ahead) forward else backward)) {
                    Text(stringResource(if (ahead) R.string.mask_continue_forward else R.string.mask_continue_backward))
                }
            }
            if (!complete) MaskHint(R.string.mask_tracking_freehand_hint)
        }
        if (tracked || hasGeometry) {
            if (tracked) MaskHint(R.string.mask_tracking_saved)
            TextButton(onClick = { clearing = true }, enabled = enabled) {
                Text(stringResource(R.string.mask_geometry_clear))
            }
        }
    }
}

@Composable
internal fun MaskTrackingDialog(state: MaskTrackingProgress, cancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(stringResource(when {
            state.graphic -> R.string.graphic_tracking_title
            state.both -> R.string.mask_track_both
            else -> state.direction.label
        })) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.cancelling || state.samples == 0) {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearWavyProgressIndicator(progress = { state.fraction }, modifier = Modifier.fillMaxWidth())
                }
                if (state.cancelling) {
                    Text(stringResource(R.string.mask_tracking_canceling))
                } else {
                    Text(
                        pluralStringResource(
                            R.plurals.mask_tracking_progress, state.samples, (state.fraction * 100).roundToInt(), state.samples,
                        ),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = cancel, enabled = !state.cancelling) {
                Text(stringResource(if (state.graphic) R.string.cancel else R.string.mask_tracking_stop))
            }
        },
    )
}
