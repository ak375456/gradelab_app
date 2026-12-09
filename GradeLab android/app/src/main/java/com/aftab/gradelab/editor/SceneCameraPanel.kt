package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextSecondary

@UnstableApi
@Composable
internal fun SceneCameraPanel(model: EditorModel) {
    val state = model.state
    val timeline = state.timeline ?: return
    val cameras = timeline.cameraRows.flatMap { it.items }.sortedBy(PlacedClip::timeMs)
    val selected = state.selectedClip?.let(timeline::findClip)
    val item = selected?.item?.takeIf { it.clip.sceneCamera != null }
    val enabled = state.ready && !state.importing && state.export == null && state.maskTracking == null
    var showLayers by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.scene_camera), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { showLayers = false; model.addSceneCamera() }, enabled = enabled) {
                WorkspaceGlyph(WorkspaceGlyphKind.Plus, Accent, Modifier.padding(end = 6.dp).size(20.dp))
                Text(stringResource(R.string.scene_camera_add))
            }
        }
        TextSelector(listOf(false, true), showLayers,
            { stringResource(if (it) R.string.scene_camera_layer_depth else R.string.scene_camera_motion) }, true) {
            model.commitGrade()
            showLayers = it
        }
        if (showLayers) {
            Text(stringResource(R.string.scene_camera_depth_hint), color = TextSecondary,
                style = MaterialTheme.typography.bodySmall)
            timeline.trackRows().forEach { row ->
                row.items.filterNot { it.clip.audioOnly }.takeIf { row.kind.isVisual }?.forEach { layer ->
                    val clip = layer.clip
                    val label = clip.textLayer?.text?.lineSequence()?.firstOrNull()?.takeIf(String::isNotBlank)
                        ?: clip.shapeLayer?.let { stringResource(it.kind.label) }
                        ?: state.assets[clip.assetId]?.name
                        ?: stringResource(row.kind.trackLabel)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.scene_camera_layer_start,
                                stringResource(row.kind.trackLabel), editTime(layer.timeMs)),
                                color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                        }
                        CameraDepthMenu(clip.cameraDepth, enabled && model.canEditCompositing(clip.id)) {
                            model.setCameraDepth(clip.id, it)
                        }
                    }
                }
            }
            return@Column
        }
        if (cameras.isEmpty()) {
            Text(stringResource(R.string.scene_camera_empty), color = TextSecondary,
                style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        var chooseCamera by rememberSaveable { mutableStateOf(false) }
        Box {
            TextButton(onClick = { chooseCamera = true }, enabled = enabled) {
                Text(item?.let { stringResource(R.string.scene_camera_at, editTime(it.timeMs)) }
                    ?: stringResource(R.string.scene_camera_select))
                WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 8.dp).size(20.dp))
            }
            GradeLabMenu(chooseCamera, { chooseCamera = false }) {
                cameras.forEach { camera ->
                    GradeLabMenuItem(text = {
                        Text(stringResource(R.string.scene_camera_at, editTime(camera.timeMs)))
                    }, checked = camera.clip.id == item?.clip?.id, onClick = {
                        chooseCamera = false
                        model.selectClip(camera.clip.id)
                    })
                }
            }
        }
        if (item == null) return@Column
        val clip = item.clip
        val current = clip.sceneCameraAt(state.playheadMs - item.timeMs) ?: return@Column
        val editable = enabled && model.canEditSceneCamera(clip.id)
        KeyframeSection(model, editable, propertyFilter = { it is SceneCameraField }, alwaysShow = true)
        for (field in SceneCameraField.entries) {
            if (field == SceneCameraField.Width) HorizontalDivider()
            AnimatedGradeSlider(model, field, current[field], field.range,
                when (field) {
                    SceneCameraField.Zoom -> GradeValueFormat.Multiplier
                    SceneCameraField.Rotation -> GradeValueFormat.Degrees
                    else -> GradeValueFormat.Percent
                },
                editable && item.contains(state.playheadMs), onValue = { model.adjustSceneCamera(clip.id, field, it) },
                neutral = field.default)
        }
    }
}

@Composable
private fun CameraDepthMenu(depth: CameraDepth, enabled: Boolean, change: (CameraDepth) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, enabled = enabled) {
            Text(stringResource(depth.label))
            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, TextSecondary, Modifier.padding(start = 6.dp).size(18.dp))
        }
        GradeLabMenu(open, { open = false }) {
            CameraDepth.entries.forEach { option ->
                GradeLabMenuItem(text = { Text(stringResource(option.label)) }, checked = depth == option, onClick = {
                    open = false
                    change(option)
                })
            }
        }
    }
}
