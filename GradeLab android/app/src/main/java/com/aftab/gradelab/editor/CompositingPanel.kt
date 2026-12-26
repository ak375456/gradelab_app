package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.SurfaceHigh
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToLong

private enum class ShapeTab(val label: Int) {
    Geometry(R.string.shape_track), Transform(R.string.workspace_transform), Appearance(R.string.shape_appearance),
}

private enum class ShapeLook(val label: Int) {
    Fill(R.string.shape_fill), Gradient(R.string.mask_gradient), Stroke(R.string.shape_stroke),
    Shadow(R.string.shape_shadow), Glow(R.string.shape_glow),
}

@UnstableApi
@Composable
internal fun ShapeWorkspace(model: EditorModel, transformOnly: Boolean = false) {
    val state = model.state
    val timeline = state.timeline ?: return
    val item = state.selectedClip?.let(timeline::findClip)?.item
    val clip = item?.clip
    val authored = clip?.shapeLayer
    val shapes = timeline.trackRows().filter { it.kind == TimelineMedia.Shape }.flatMap { it.items }
    val canAdd = state.ready && !state.importing && state.export == null
    val enabled = clip != null && model.canEditCompositing(clip.id)
    var add by rememberSaveable { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(ShapeTab.Geometry) }
    var appearance by rememberSaveable { mutableStateOf(ShapeLook.Fill) }

    CompositingColumn {
        if (!transformOnly) FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(enabled = canAdd, onClick = { add = true }) { Text(stringResource(R.string.shape_add)) }
                GradeLabMenu(add, { add = false }) {
                    for (kind in ShapeKind.entries) {
                        GradeLabMenuItem(text = { Text(stringResource(kind.label)) }, onClick = {
                            add = false
                            model.addShape(kind)
                        }, leadingIcon = { Text(kind.symbol, color = Accent, style = MaterialTheme.typography.titleMedium) })
                    }
                }
            }
            if (shapes.isNotEmpty()) {
                val selected = shapes.firstOrNull { it.clip.id == clip?.id }
                TextSelector(shapes, selected, { entry ->
                    entry?.clip?.shapeLayer?.let { shape -> stringResource(shape.kind.label) }
                        ?: stringResource(R.string.shape_select)
                }, canAdd) { entry -> entry?.let { model.selectClip(it.clip.id) } }
            }
        }
        if (clip == null || authored == null) {
            ShapeTiles(null, canAdd) { model.addShape(it) }
            return@CompositingColumn
        }
        val layer = clip.shapeAt(state.playheadMs - item.timeMs) ?: authored
        if (!transformOnly) GradeChoiceStrip(ShapeTab.entries, tab, { it.label }, choose = { tab = it })
        when (if (transformOnly) ShapeTab.Transform else tab) {
            ShapeTab.Geometry -> {
                ShapeTiles(layer.kind, enabled) { kind ->
                    model.editShape(clip.id) { current -> current.copy(kind = kind) }
                }
                ShapeDuration(model, clip, enabled)
                SwitchRow(R.string.shape_lock_aspect, authored.lockAspect, enabled) { locked ->
                    model.editShape(clip.id) { it.copy(lockAspect = locked) }
                }
                val fields = buildList {
                    add(ShapeField.Scale)
                    add(ShapeField.Width)
                    add(ShapeField.Height)
                    if (layer.kind == ShapeKind.Rectangle) add(ShapeField.Corner)
                    if (layer.kind == ShapeKind.Star || layer.kind == ShapeKind.Polygon) add(ShapeField.Points)
                    if (layer.kind == ShapeKind.Star) add(ShapeField.Inner)
                }
                ShapeSliders(model, clip, layer, fields, enabled)
            }
            ShapeTab.Transform -> {
                SwitchRow(R.string.shape_lock_aspect, authored.lockAspect, enabled) { locked ->
                    model.editShape(clip.id) { it.copy(lockAspect = locked) }
                }
                val fields = buildList {
                    addAll(listOf(ShapeField.X, ShapeField.Y, ShapeField.Scale))
                    if (!authored.lockAspect) addAll(listOf(ShapeField.ScaleX, ShapeField.ScaleY))
                    addAll(listOf(ShapeField.Rotation, ShapeField.AnchorX, ShapeField.AnchorY, ShapeField.Opacity))
                }
                ShapeSliders(model, clip, layer, fields, enabled)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.shape_blend), Modifier.weight(1f))
                    TextSelector(VisualBlend.entries, authored.blend, { stringResource(it.title) }, enabled) { blend ->
                        model.editShape(clip.id) { it.copy(blend = blend) }
                    }
                }
            }
            ShapeTab.Appearance -> {
                GradeChoiceStrip(ShapeLook.entries, appearance, { it.label }, choose = { appearance = it })
                val (inks, fields) = when (appearance) {
                    ShapeLook.Fill -> listOf(ShapeInk.Fill) to listOf(ShapeField.FillOpacity, ShapeField.Opacity)
                    ShapeLook.Gradient -> listOf(ShapeInk.GradientStart, ShapeInk.GradientEnd) to listOf(ShapeField.Angle)
                    ShapeLook.Stroke -> listOf(ShapeInk.Stroke) to listOf(ShapeField.Stroke)
                    ShapeLook.Shadow -> listOf(ShapeInk.Shadow) to
                        listOf(ShapeField.ShadowOpacity, ShapeField.ShadowBlur, ShapeField.ShadowX, ShapeField.ShadowY)
                    ShapeLook.Glow -> listOf(ShapeInk.Glow) to listOf(ShapeField.GlowOpacity, ShapeField.GlowRadius)
                }
                if (appearance == ShapeLook.Gradient) SwitchRow(R.string.mask_gradient, authored.gradient, enabled) { gradient ->
                    model.editShape(clip.id) {
                        val updated = it.copy(gradient = gradient)
                        if (gradient && ShapeInk.GradientStart !in it.inks) updated.with(ShapeInk.GradientStart, it[ShapeInk.Fill])
                        else updated
                    }
                }
                if (appearance != ShapeLook.Gradient || authored.gradient) {
                    for (ink in inks) key(clip.id, ink) { ShapeColor(model, clip, ink, layer[ink], enabled) }
                    ShapeSliders(model, clip, layer, fields, enabled)
                }
            }
        }
    }
}

@Composable
private fun ShapeTiles(selected: ShapeKind?, enabled: Boolean, choose: (ShapeKind) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (kind in ShapeKind.entries) {
            val active = selected == kind
            val label = stringResource(kind.label)
            Column(
                Modifier.widthIn(min = 65.dp).heightIn(min = 62.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (active) SurfaceHigh else Color.Transparent)
                    .selectable(active, enabled = enabled, role = Role.RadioButton, onClick = { choose(kind) })
                    .padding(horizontal = 3.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(kind.symbol, color = if (active) Accent else TextPrimary, style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.clearAndSetSemantics { })
                Text(label, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@UnstableApi
@Composable
private fun ShapeSliders(model: EditorModel, clip: VideoClip, shape: ShapeLayer, fields: List<ShapeField>, enabled: Boolean) {
    for (field in fields) key(field) {
        val format = when (field) {
            ShapeField.Rotation, ShapeField.Angle -> GradeValueFormat.Degrees
            ShapeField.Points, ShapeField.Stroke, ShapeField.ShadowBlur, ShapeField.ShadowX, ShapeField.ShadowY,
            ShapeField.GlowRadius -> GradeValueFormat.Signed
            else -> GradeValueFormat.Percent
        }
        AnimatedGradeSlider(model, field, shape[field], field.range, format, enabled, { value ->
            val changes = if (shape.lockAspect && (field == ShapeField.Width || field == ShapeField.Height)) {
                val size = LinkedSize(shape[ShapeField.Width], shape[ShapeField.Height]).scaledBy(value / shape[field], field.range)
                listOf(ShapeField.Width to size.width, ShapeField.Height to size.height)
            } else listOf(field to value)
            model.setCompositingFields(clip.id, changes)
        }, neutral = field.default)
    }
}

@UnstableApi
@Composable
private fun ShapeColor(model: EditorModel, clip: VideoClip, ink: ShapeInk, argb: Int, enabled: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = stringResource(ink.label)
    KeyframeControl(model, ink, enabled) { editable, diamond ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { open = true }, enabled = editable, modifier = Modifier.semantics { contentDescription = label }) {
                Box(Modifier.size(24.dp).background(Color(argb), CircleShape))
            }
            diamond?.invoke()
        }
    }
    if (open) EditorColorDialog(label, argb, { open = false }) {
        model.setShapeInk(clip.id, ink, it)
        open = false
    }
}

@UnstableApi
@Composable
private fun ShapeDuration(model: EditorModel, clip: VideoClip, enabled: Boolean) {
    val label = stringResource(R.string.shape_duration)
    var seconds by rememberSaveable(clip.id, clip.durationMs) { mutableFloatStateOf(clip.durationMs / 1_000f) }
    SpeedDuration(label, (seconds * 1_000).roundToLong())
    val max = maxOf(30f, seconds, clip.durationMs / 1_000f)
    EditorSlider(seconds, { seconds = it }, .1f..max, Modifier.semantics { contentDescription = label }, enabled,
        onValueChangeFinished = {
            model.setShapeDuration(clip.id, (seconds * 1_000).roundToLong())
            seconds = (model.state.timeline?.findClip(clip.id)?.item?.clip?.durationMs ?: clip.durationMs) / 1_000f
        }, resetValue = DefaultGraphicDuration / 1_000f)
}

@UnstableApi
@Composable
internal fun LayerMaskWorkspace(model: EditorModel) {
    val state = model.state
    val selection = state.selectedClip?.let { state.timeline?.findClip(it) }
    CompositingColumn {
        if (selection == null || !selection.isVisual() || selection.track.kind.isGraphic) {
            Text(stringResource(R.string.layer_mask_select), color = TextSecondary)
            return@CompositingColumn
        }
        val item = selection.item
        val clip = item.clip
        val enabled = model.canEditCompositing(clip.id)
        val mask = clip.layerMaskAt(state.playheadMs - item.timeMs, resolveMotion = false)
        val drawing = model.maskOutlineDraft?.let { it.layer && it.clipId == clip.id } == true
        MaskSectionTitle(R.string.layer_mask_title)
        MaskShapeTiles(enabled, if (drawing) MaskShape.Freehand else mask?.kind?.shape) { shape ->
            val kind = LayerMaskKind.entries.first { it.shape == shape }
            if (kind == LayerMaskKind.Freehand && clip.layerMask?.path?.points.isNullOrEmpty()) model.drawLayerMask(clip.id)
            else {
                model.resetMaskDrawing()
                model.setLayerMask(clip.id, (clip.layerMask ?: LayerMask()).copy(kind = kind, enabled = true))
            }
        }
        if (mask != null) {
            SwitchRow(R.string.layer_mask_title, mask.enabled, enabled) {
                model.setLayerMask(clip.id, clip.layerMask?.copy(enabled = it))
            }
            MaskSidePicker(mask.inverted, enabled && mask.enabled) { inverted ->
                model.setLayerMask(clip.id, clip.layerMask?.copy(inverted = inverted))
            }
        }
        if (drawing || mask?.kind == LayerMaskKind.Freehand) {
            FreehandPathInspector(model, mask?.path ?: FreehandPath(), enabled, clip.id)
        }
        if (mask != null) {
            val position = state.timeline?.editingPosition(state.playheadMs, clip.id)
            val asset = state.assets[clip.assetId]
            if (position?.clip?.id == clip.id && asset?.type in setOf(TimelineMedia.Footage, TimelineMedia.Overlay)) {
                MaskTrackingControls(model, position, requireNotNull(asset).frameMs, mask.geometry(),
                    enabled && mask.enabled && !drawing, layerId = clip.id)
            }
            MaskHint(R.string.mask_position_hint)
            if (mask.kind != LayerMaskKind.Linear) SwitchRow(R.string.shape_lock_aspect, mask.lockAspect, enabled && mask.enabled) { locked ->
                model.setLayerMask(clip.id, clip.layerMask?.copy(lockAspect = locked))
            }
            val fields = LayerMaskField.entries.filter { mask.kind != LayerMaskKind.Linear ||
                (it != LayerMaskField.Width && it != LayerMaskField.Height && it != LayerMaskField.Scale) }
            for (field in fields) key(field) {
                val degrees = field == LayerMaskField.Rotation
                val scale = if (degrees) 1f else 100f
                val label = when (field) {
                    LayerMaskField.X -> R.string.mask_position_x
                    LayerMaskField.Y -> R.string.mask_position_y
                    else -> field.label
                }
                KeyframeControl(model, field, enabled && mask.enabled) { editable, diamond ->
                    MaskValueSlider(label, mask[field] * scale, field.range.start * scale..field.range.endInclusive * scale,
                        field.default * scale, editable, degrees, onValue = { signed ->
                            val value = signed / scale
                            val changes = if (mask.lockAspect && (field == LayerMaskField.Width || field == LayerMaskField.Height)) {
                                val size = LinkedSize(mask[LayerMaskField.Width], mask[LayerMaskField.Height])
                                    .scaledBy(value / mask[field], field.range)
                                listOf(LayerMaskField.Width to size.width, LayerMaskField.Height to size.height)
                            } else listOf(field to value)
                            model.setCompositingFields(clip.id, changes)
                        }, onFinished = model::commitGrade, keyframe = diamond)
                }
            }
            MaskAction(R.string.mask_delete, Modifier.fillMaxWidth(), enabled = enabled, destructive = true) {
                model.setLayerMask(clip.id, null)
            }
        }
    }
}

@UnstableApi
@Composable
internal fun TrackMatteWorkspace(model: EditorModel) {
    val resources = LocalResources.current
    val state = model.state
    val timeline = state.timeline ?: return
    val selected = state.selectedClip?.let(timeline::findClip)
    var sourcesOpen by rememberSaveable { mutableStateOf(false) }
    CompositingColumn {
        Text(stringResource(R.string.matte_title), style = MaterialTheme.typography.titleSmall)
        if (selected == null || !selected.isVisual()) {
            Text(stringResource(R.string.matte_select), color = TextSecondary)
            return@CompositingColumn
        }
        val clip = selected.item.clip
        val enabled = model.canEditCompositing(clip.id)
        val matte = clip.trackMatte
        val sources = timeline.trackRows().flatMap { row ->
            row.items.mapNotNull { item ->
                if (timeline.canUseMatte(clip.id, item.clip.id)) LayerSelection(row, item) else null
            }
        }
        val chosen = matte?.let { configuration -> sources.firstOrNull { it.item.clip.id == configuration.sourceId } }
        val trackAbove = timeline.trackRows().let { rows ->
            rows.getOrNull(rows.indexOfFirst { it.id == selected.track.id } - 1)
        }
        val above = sources.firstOrNull { it.track.id == trackAbove?.id && it.item.endMs > selected.item.timeMs &&
            it.item.timeMs < selected.item.endMs } ?: sources.firstOrNull { it.track.id == trackAbove?.id }
        if (sources.isEmpty() && matte == null) Text(stringResource(R.string.matte_no_source), color = TextSecondary)
        fun name(id: String): String {
            val item = timeline.findClip(id)?.item ?: return ""
            return item.clip.shapeLayer?.let { resources.getString(it.kind.label) }
                ?: item.clip.textLayer?.text?.lineSequence()?.firstOrNull()?.take(40)
                ?: state.assets[item.clip.assetId]?.name.orEmpty()
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.matte_source), Modifier.weight(1f), color = TextSecondary)
            Box(Modifier.weight(1.3f)) {
                TextButton(enabled = enabled && sources.isNotEmpty(), onClick = { sourcesOpen = true }) {
                    Text(matte?.let { name(it.sourceId) } ?: stringResource(R.string.matte_none),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                GradeLabMenu(sourcesOpen, { sourcesOpen = false }) {
                    for (source in sources) {
                        val id = source.item.clip.id
                        GradeLabMenuItem(text = {
                            Column {
                                Text(name(id), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(stringResource(R.string.matte_source_entry, stringResource(source.track.kind.trackLabel),
                                    editTime(source.item.timeMs), editTime(source.item.endMs)),
                                    style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            }
                        }, checked = matte?.sourceId == id, onClick = {
                            sourcesOpen = false
                            model.setTrackMatte(clip.id, matte?.copy(sourceId = id) ?: TrackMatte(id))
                        })
                    }
                }
            }
        }
        if (matte == null && above != null) {
            TextButton(enabled = enabled, onClick = { model.setTrackMatte(clip.id, TrackMatte(above.item.clip.id)) }) {
                Text(stringResource(R.string.matte_layer_above))
            }
        }
        if (matte != null) {
            GradeSegmentedSelector(TrackMatteMode.entries, matte.mode, { it.label }, enabled) {
                model.setTrackMatte(clip.id, matte.copy(mode = it))
            }
            if (chosen != null && (chosen.track.settings.hidden || chosen.item.timeMs > selected.item.timeMs ||
                    chosen.item.endMs < selected.item.endMs)) {
                val message = when {
                    chosen.track.settings.hidden -> R.string.matte_source_hidden
                    matte.mode == TrackMatteMode.Alpha -> R.string.matte_source_partial_alpha
                    else -> R.string.matte_source_partial_inverted
                }
                Text(stringResource(message), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            SwitchRow(R.string.matte_show_source, matte.showSource, enabled) {
                model.setTrackMatte(clip.id, matte.copy(showSource = it))
            }
            SwitchRow(R.string.matte_inspect, model.isInspectingMatte, enabled) { inspecting ->
                model.inspectTrackMatte(clip.id.takeIf { inspecting })
            }
            RemovalTextButton(enabled = enabled, onClick = { model.setTrackMatte(clip.id, null) }) {
                Text(stringResource(R.string.matte_remove))
            }
        }
    }
}

@Composable
internal fun SwitchRow(label: Int, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    val text = stringResource(label)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, change, Modifier.semantics { contentDescription = text }, enabled = enabled)
    }
}

@Composable
private fun CompositingColumn(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}
