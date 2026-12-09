package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.SurfaceHigh
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.DecimalFormat
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val SpeedPresets = listOf(125, 250, 500, 750, 1_000, 1_500, 2_000, 4_000, 8_000)

internal fun clipSpeedLabel(speed: Int): String = DecimalFormat("0.###").format(speed / 1_000.0) + "×"

@UnstableApi
@Composable
internal fun SpeedPanel(model: EditorModel) {
    val state = model.state
    val timeline = state.timeline ?: return
    val selection = state.selectedClip?.let(timeline::findClip)
    val clip = selection?.item?.clip
    val asset = clip?.let { state.assets[it.assetId] }
    val available = state.ready && !state.importing && state.export == null && state.maskTracking == null
    val editable = available && selection != null && !selection.track.settings.hidden && timeline.canEditClip(selection.item.clip.id)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        when {
            clip?.freezeSourceMs != null -> FreezeControls(model, clip, editable)
            clip != null && asset?.type in listOf(TimelineMedia.Footage, TimelineMedia.Overlay, TimelineMedia.Audio) -> {
                var mode by rememberSaveable(clip.id) {
                    mutableStateOf(if (clip.speedPoints.isEmpty()) SpeedControlMode.Constant else SpeedControlMode.Ramp)
                }
                GradeSegmentedSelector(SpeedControlMode.entries, mode, { it.title }, available) {
                    mode = it
                }
                if (mode == SpeedControlMode.Ramp) {
                    SpeedRampControls(model, selection.item, editable)
                } else {
                    ConstantSpeedControls(model, clip, editable)
                }
                if (asset?.hasAudio == true && !clip.reversed) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.speed_audio), Modifier.weight(1f))
                        Selector(RetimedAudio.entries, clip.retimedAudio, { it.label }, editable) {
                            model.setRetimedAudio(clip.id, it)
                        }
                    }
                }
                if (asset != null && asset.type in listOf(TimelineMedia.Footage, TimelineMedia.Overlay) && !clip.audioOnly) {
                    HorizontalDivider(color = Outline.copy(alpha = .5f))
                    val supportsHdrPicture = model.canPrepareHdrPicture(asset)
                    val canPrepare = editable && supportsHdrPicture
                    SpeedToggle(stringResource(R.string.speed_reverse), clip.reversed, editable && (supportsHdrPicture || clip.reversed)) {
                        model.setReverse(clip.id, it)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.speed_interpolation), Modifier.weight(1f))
                        Selector(
                            if (supportsHdrPicture) FrameInterpolation.entries else listOf(clip.frameInterpolation, FrameInterpolation.Sampling).distinct(),
                            clip.frameInterpolation, { it.label }, editable,
                        ) { model.setFrameInterpolation(clip.id, it) }
                    }
                    if (clip.opticalFlow) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.speed_flow_quality), Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium)
                            Selector(OpticalFlowQuality.entries, clip.opticalFlowQuality, { it.title }, canPrepare) {
                                model.setOpticalFlowQuality(clip.id, it)
                            }
                        }
                    }
                    if (clip.reversed) {
                        Text(stringResource(R.string.speed_reverse_muted), color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall)
                    } else if (clip.opticalFlow && clip.retimedPicture == null) {
                        Text(stringResource(R.string.speed_flow_ready), color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider(color = Outline.copy(alpha = .5f))
                    TextButton(
                        enabled = editable && state.frameVisible && selection.item.contains(state.playheadMs),
                        onClick = { model.addInlineFreeze(clip.id) },
                    ) { Text(stringResource(R.string.freeze_frame)) }
                    for (freeze in clip.visibleFreezes()) InlineFreezeControls(model, clip, freeze, editable)
                    if (!supportsHdrPicture) {
                        Text(stringResource(R.string.speed_requires_hdr_encoder), color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            else -> Text(stringResource(R.string.clip_speed_select), Modifier.padding(vertical = 10.dp),
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private enum class SpeedControlMode(val title: Int) {
    Constant(R.string.speed_constant), Ramp(R.string.speed_ramp),
}

@Composable
private fun SpeedToggle(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, Modifier.semantics { contentDescription = label }, enabled = enabled)
    }
}

@UnstableApi
@Composable
internal fun RetimingProgress(progress: Int, cancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.speed_preparing), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
        }
        LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

@UnstableApi
@Composable
private fun ConstantSpeedControls(model: EditorModel, clip: VideoClip, enabled: Boolean) {
    val rateLabel = stringResource(R.string.clip_speed)
    var slider by rememberSaveable(clip.id, clip.speed) { mutableFloatStateOf(log2(clip.speed / 1_000f)) }
    fun draftRate() = (2f.pow(slider) * 1_000).roundToInt().coerceIn(ClipSpeedRange)
    val rate = draftRate()
    val duration = clip.withConstantSpeed(rate).durationMs
    fun apply(speed: Int) {
        model.setClipSpeed(clip.id, speed)
        val saved = model.state.timeline?.findClip(clip.id)?.item?.clip?.speed ?: clip.speed
        slider = log2(saved / 1_000f)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(rateLabel, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Text(clipSpeedLabel(rate), color = Accent, fontFamily = FontFamily.Monospace)
        if (clip.speedPoints.isNotEmpty()) {
            TextButton(enabled = enabled, onClick = { apply(rate) }) {
                Text(stringResource(R.string.speed_apply_constant))
            }
        } else {
            TextButton(enabled = enabled && clip.speed != NormalClipSpeed, onClick = { apply(NormalClipSpeed) }) {
                Text(stringResource(R.string.reset))
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (preset in SpeedPresets) {
            val selected = rate == preset
            Text(
                clipSpeedLabel(preset),
                Modifier.clip(CircleShape)
                    .background(if (selected) SurfaceHigh else Color.Transparent)
                    .selectable(selected, enabled, role = Role.RadioButton, onClick = { apply(preset) })
                    .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 13.dp),
                color = when {
                    !enabled -> TextSecondary.copy(alpha = .55f)
                    selected -> TextPrimary
                    else -> TextSecondary
                },
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
    EditorSlider(slider, { slider = it }, -3f..3f, Modifier.semantics { contentDescription = rateLabel }, enabled,
        onValueChangeFinished = { apply(draftRate()) }, resetValue = 0f)
    SpeedDuration(stringResource(R.string.clip_speed_duration), duration)
}

@UnstableApi
@Composable
private fun FreezeControls(model: EditorModel, clip: VideoClip, enabled: Boolean) {
    val label = stringResource(R.string.freeze_duration)
    var seconds by rememberSaveable(clip.id, clip.durationMs) { mutableFloatStateOf(clip.durationMs / 1_000f) }
    val max = (FreezeDurationRange.last - clip.startMs).coerceAtLeast(1) / 1_000f
    val min = (FreezeDurationRange.first / 1_000f).coerceAtMost(max)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.freeze_frame), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        val canDelete = (model.state.timeline?.trackRows()?.sumOf { it.items.size } ?: 0) > 1
        EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.freeze_remove), enabled && canDelete) {
            model.removeClip(clip.id)
        }
    }
    SpeedDuration(label, (seconds * 1_000).roundToLong())
    EditorSlider(seconds.coerceIn(min, max), { seconds = it }, min..max, Modifier.semantics { contentDescription = label },
        enabled && max > min, onValueChangeFinished = {
            model.setFreezeDuration(clip.id, (seconds * 1_000).roundToLong())
            seconds = (model.state.timeline?.findClip(clip.id)?.item?.clip?.durationMs ?: clip.durationMs) / 1_000f
        }, resetValue = DefaultFreezeMs / 1_000f)
}

@Composable
internal fun SpeedDuration(label: String, durationMs: Long) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        Text(durationLabel(durationMs), color = TextPrimary, style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace)
    }
}

@UnstableApi
@Composable
private fun InlineFreezeControls(model: EditorModel, clip: VideoClip, freeze: InlineFreeze, enabled: Boolean) {
    var seconds by rememberSaveable(clip.id, freeze.sourceMs, freeze.durationMs) { mutableFloatStateOf(freeze.durationMs / 1000f) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.speed_hold_at, editTime(freeze.sourceMs - clip.startMs)), Modifier.weight(1f))
        EditorIconButton(WorkspaceGlyphKind.Delete, stringResource(R.string.freeze_remove), enabled) {
            model.changeInlineFreeze(clip.id, freeze.sourceMs, null)
        }
    }
    SpeedDuration(stringResource(R.string.freeze_duration), (seconds * 1000).roundToLong())
    EditorSlider(seconds, { seconds = it }, .25f..10f, Modifier.fillMaxWidth(), enabled,
        onValueChangeFinished = {
            model.changeInlineFreeze(clip.id, freeze.sourceMs, (seconds * 1000).roundToLong())
            seconds = (model.state.timeline?.findClip(clip.id)?.item?.clip?.inlineFreezes
                ?.find { it.sourceMs == freeze.sourceMs }?.durationMs ?: freeze.durationMs) / 1000f
        }, resetValue = DefaultFreezeMs / 1_000f)
}
