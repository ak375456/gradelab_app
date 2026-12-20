package com.aftab.gradelab.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.AccentContainer
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

@Composable
internal fun MaskShapeTiles(enabled: Boolean, selected: MaskShape? = null, onChoose: (MaskShape) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 318.dp && LocalDensity.current.fontScale <= 1.2f) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MaskShape.entries.chunked(columns).forEach { shapes ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    shapes.forEach { shape ->
                        val active = shape == selected
                        Surface(
                            onClick = { onChoose(shape) },
                            enabled = enabled,
                            modifier = Modifier.weight(1f).heightIn(min = 60.dp).semantics {
                                if (selected != null) this.selected = active
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) AccentContainer else Raised,
                            border = BorderStroke(1.dp, if (active) Accent else Outline),
                        ) {
                            val tint = if (active) Accent else if (enabled) TextPrimary else TextSecondary
                            Column(
                                Modifier.padding(horizontal = 2.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                MaskShapeGlyph(shape, tint, Modifier.size(22.dp))
                                Text(stringResource(shape.label), color = tint,
                                    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MaskShapeGlyph(shape: MaskShape, tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val stroke = Stroke(1.7f * u, cap = StrokeCap.Round)
        val dashed = Stroke(stroke.width, cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * u, 2 * u)))
        val boxOffset = Offset(3 * u, 5 * u)
        val boxSize = Size(18 * u, 14 * u)
        when (shape) {
            MaskShape.Ellipse -> drawCircle(tint, 8 * u, style = dashed)
            MaskShape.Rectangle -> drawRect(tint, boxOffset, boxSize, style = dashed)
            MaskShape.Gradient -> {
                drawRect(tint, boxOffset, boxSize, style = stroke)
                drawLine(tint, boxOffset, boxOffset + Offset(boxSize.width, boxSize.height), stroke.width)
                drawLine(tint, Offset(3 * u, 19 * u), Offset(21 * u, 5 * u), stroke.width)
            }
            MaskShape.Freehand -> {
                val lasso = Path().apply {
                    moveTo(18 * u, 19 * u)
                    cubicTo(23 * u, 15 * u, 20 * u, 11 * u, 16 * u, 12 * u)
                    cubicTo(11 * u, 13 * u, 13 * u, 17 * u, 17 * u, 15 * u)
                    cubicTo(24 * u, 12 * u, 19 * u, 4 * u, 12 * u, 4 * u)
                    cubicTo(1 * u, 4 * u, 1 * u, 17 * u, 12 * u, 16 * u)
                }
                drawPath(lasso, tint, style = stroke)
            }
        }
    }
}

@UnstableApi
@Composable
internal fun MaskGradeWorkspace(
    model: EditorModel, modifier: Modifier, scrollable: Boolean, onGlobalTool: (GradeTool) -> Unit,
    tool: GradeTool, onMaskTool: (GradeTool) -> Unit, compact: Boolean, scopes: @Composable () -> Unit,
) {
    val state = model.state
    val layers = state.grade.masks
    val selection = layers.firstOrNull { it.id == model.stackMaskId }
    val enabled = state.ready && !state.importing && model.canEditSelectedVisual()
    val maskScroll = rememberScrollState()
    val adjustmentScroll = key(tool) { rememberScrollState() }
    fun selectTool(next: GradeTool) {
        model.commitGrade()
        model.setGradeSampleTarget(null)
        if (next != GradeTool.Masks) {
            model.changeMaskDrawing(false)
            model.setMaskMatte(false)
        }
        onMaskTool(next)
    }

    Column(modifier.fillMaxWidth()) {
        if (selection != null) {
            val name = stringResource(R.string.mask_layers_name, layers.indexOf(selection) + 1)
            MaskScopeBar(name) {
                model.commitGrade()
                model.selectStackMask(null)
            }
            MaskToolTabs(tool, ::selectTool)
        } else if (!compact) {
            val tools = GradeTool.entries.filter { !it.timelineOnly || state.timeline != null }
            GradeChoiceStrip(tools, GradeTool.Masks, { it.label }, icon = { it.icon }) { next ->
                model.commitGrade()
                onGlobalTool(next)
            }
        }
        val scroll = if (tool == GradeTool.Masks) maskScroll else adjustmentScroll
        Column(
            Modifier.fillMaxWidth()
                .then(if (scrollable) Modifier.weight(1f).verticalScroll(scroll) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            scopes()
            if (tool == GradeTool.Masks || selection == null) {
                MaskStackInspector(model, layers, selection, enabled, { selectTool(GradeTool.Light) })
            } else {
                MaskGradeAdjustments(model, selection, tool, enabled)
            }
        }
    }
}

@Composable
private fun MaskScopeBar(name: String, onGlobal: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().background(AccentContainer.copy(alpha = .52f))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WorkspaceGlyph(WorkspaceGlyphKind.Mask, Accent, Modifier.size(19.dp))
            Text(stringResource(R.string.mask_editing, name), Modifier.weight(1f), color = Accent,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onGlobal, colors = ButtonDefaults.textButtonColors(containerColor = Raised, contentColor = TextPrimary)) {
                Text(stringResource(R.string.mask_global), style = MaterialTheme.typography.labelLarge)
            }
        }
        HorizontalDivider(color = Accent.copy(alpha = .35f))
    }
}

@Composable
private fun MaskToolTabs(tool: GradeTool, onTool: (GradeTool) -> Unit) {
    val tools = listOf(GradeTool.Light, GradeTool.Color, GradeTool.Balance, GradeTool.Curves, GradeTool.Hsl, GradeTool.Wheels, GradeTool.Masks)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        val labelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
        val measurer = rememberTextMeasurer(cacheSize = tools.size)
        val gap = with(LocalDensity.current) { 3.dp.roundToPx() }
        val tabWidth = (constraints.maxWidth - gap * (tools.size - 1)) / tools.size
        val labels = tools.map { stringResource(it.label) }
        val fits = labels.all { measurer.measure(it, labelStyle).size.width + 2 <= tabWidth }
        if (!fits || maxWidth < 296.dp || LocalDensity.current.fontScale > 1.25f) {
            GradeChoiceStrip(tools, tool, { it.label }, icon = { it.icon }, choose = onTool)
        } else {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (option in tools) {
                    val active = tool == option
                    val shape = RoundedCornerShape(12.dp)
                    val tint = if (active) TextPrimary else TextSecondary
                    Column(
                        Modifier.weight(1f).heightIn(min = 48.dp).clip(shape)
                            .background(if (active) Raised else Color.Transparent)
                            .selectable(active, role = Role.Tab, onClick = { onTool(option) })
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                    ) {
                        WorkspaceGlyph(option.icon, tint, Modifier.size(19.dp))
                        Text(stringResource(option.label), color = tint, maxLines = 1, style = labelStyle)
                    }
                }
            }
        }
    }
}

@UnstableApi
@Composable
private fun MaskStackInspector(
    model: EditorModel, layers: List<MaskedGrade>, selection: MaskedGrade?, enabled: Boolean, openLight: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MaskSectionTitle(R.string.mask_add)
        MaskShapeTiles(enabled && layers.size < MaxGradeMasks) { model.addStackMask(shape = it) }
    }
    if (layers.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            MaskSectionTitle(R.string.masks)
            MaskHint(R.string.mask_stack_order)
        }
    }
    layers.forEachIndexed { index, layer ->
        val active = selection?.id == layer.id
        val label = stringResource(R.string.mask_layers_name, index + 1)
        Surface(
            onClick = {
                model.commitGrade()
                model.selectStackMask(layer.id)
            },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().semantics { selected = active },
            shape = RoundedCornerShape(12.dp),
            color = if (active) AccentContainer.copy(alpha = .55f) else Panel,
            contentColor = TextPrimary,
            border = BorderStroke(1.dp, if (active) Accent.copy(alpha = .55f) else Outline),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                MaskShapeGlyph(layer.mask.shape, if (active) Accent else TextSecondary, Modifier.size(22.dp))
                val shape = stringResource(layer.mask.shape.label)
                val subtitle = if (layer.isGradeNeutral()) stringResource(R.string.mask_neutral_shape, shape) else shape
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                    Text(label, style = MaterialTheme.typography.titleSmall)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                IconButton(enabled = enabled, onClick = {
                    model.commitGrade()
                    model.editStackMask(layer.id) { it.copy(enabled = !it.enabled) }
                    model.commitGrade()
                }) {
                    val action = stringResource(if (layer.enabled) R.string.mask_hide_layer else R.string.mask_show_layer, label)
                    WorkspaceGlyph(
                        if (layer.enabled) WorkspaceGlyphKind.Eye else WorkspaceGlyphKind.EyeOff,
                        TextSecondary, Modifier.size(22.dp).semantics { contentDescription = action },
                    )
                }
            }
        }
    }
    if (selection == null) {
        Text(stringResource(R.string.mask_empty_detail), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        return
    }
    val clip = model.state.timeline?.findClip(model.state.selectedClip.orEmpty())?.item?.clip
    val hasGrade = !selection.isGradeNeutral() || clip?.animation?.tracks?.keys.orEmpty().any {
        (it is MaskLayerControl || it is CurveProperty) && it.maskLayerId == selection.id
    }
    val mask = selection.mask
    val id = selection.id

    HorizontalDivider(color = Outline.copy(alpha = .6f))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            MaskSectionTitle(R.string.mask_layers_name, layers.indexOf(selection) + 1)
        }
        MaskLayerMenu(model, layers, selection, enabled)
    }
    if (!hasGrade) {
        Surface(
            color = AccentContainer.copy(alpha = .52f),
            contentColor = TextPrimary,
            border = BorderStroke(1.dp, Accent.copy(alpha = .35f)),
            shape = RoundedCornerShape(12.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.mask_neutral_title), style = MaterialTheme.typography.titleSmall)
                    MaskHint(R.string.mask_neutral_hint)
                }
                TextButton(onClick = openLight, enabled = enabled) { Text(stringResource(R.string.light)) }
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MaskAction(R.string.mask_show, Modifier.weight(1f), WorkspaceGlyphKind.Wheel,
            enabled = enabled && !model.state.comparing, active = model.state.maskMatte) {
            model.setMaskMatte(!model.state.maskMatte)
        }
        MaskAction(R.string.mask_overlay, Modifier.weight(1f), WorkspaceGlyphKind.Compare,
            enabled = enabled, active = model.showMaskOverlay, onClick = model::toggleMaskOverlay)
    }
    MaskSidePicker(mask.inverted, enabled) {
        model.commitGrade()
        model.adjustMask { mask -> mask.copy(inverted = it) }
        model.commitGrade()
    }
    if (mask.shape == MaskShape.Freehand || model.drawingMask) FreehandPathInspector(model, mask.path, enabled)
    val position = model.state.timeline?.editingPosition(model.state.playheadMs, model.state.selectedClip)
    val media = position?.clip?.let { model.state.assets[it.assetId] }
    if (position != null && media?.type in setOf(TimelineMedia.Footage, TimelineMedia.Overlay)) {
        MaskTrackingControls(model, position, requireNotNull(media).frameMs, mask, enabled && !model.drawingMask)
    }

    MaskHint(if (mask.shape == MaskShape.Gradient) R.string.mask_gradient_handle_detail else R.string.mask_position_hint)
    val resolved = mask.resolvedAt(position?.sourceMs ?: 0)
    val fields = buildList {
        add(MaskField.CenterX)
        add(MaskField.CenterY)
        if (mask.shape != MaskShape.Gradient) {
            add(MaskField.Width)
            add(MaskField.Height)
        }
        add(MaskField.Rotation)
        if (mask.shape == MaskShape.Rectangle) add(MaskField.Corners)
        add(MaskField.Feather)
        add(MaskField.Opacity)
        if (mask.shape != MaskShape.Gradient) add(MaskField.Scale)
    }
    for (field in fields) key(field) {
        val label = when (field) {
            MaskField.Width -> if (mask.shape == MaskShape.Freehand) R.string.mask_scale_x else R.string.mask_width
            MaskField.Height -> if (mask.shape == MaskShape.Freehand) R.string.mask_scale_y else R.string.mask_height
            MaskField.Opacity -> R.string.mask_strength
            MaskField.CenterX -> R.string.mask_position_x
            MaskField.CenterY -> R.string.mask_position_y
            else -> field.label
        }
        val property = MaskGeometryControl(id, field)
        val withMotion = (field == MaskField.CenterX || field == MaskField.CenterY) && mask.motion.points.isNotEmpty()
        if (withMotion) {
            MaskValueSlider(label, field.get(resolved), field.limit, property.default, enabled, degrees = false,
                onValue = { number -> model.adjustMask { field.set(it, number) } }, onFinished = model::commitGrade)
        } else {
            KeyframeControl(model, property, enabled) { editable, diamond ->
                MaskValueSlider(label, field.get(mask), field.limit, property.default, editable,
                    degrees = field == MaskField.Rotation, onValue = { model.adjust(property, it) },
                    onFinished = model::commitGrade, keyframe = diamond)
            }
        }
    }
    MaskColorSelection(model, selection, enabled)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MaskAction(R.string.mask_reset_grade, Modifier.weight(1f), enabled = enabled && hasGrade) {
            model.resetStackMaskGrade(id)
        }
        MaskAction(R.string.mask_delete, Modifier.weight(1f), enabled = enabled, destructive = true) {
            model.removeStackMask(id)
        }
    }
}

private fun MaskedGrade.isGradeNeutral() = mask.adjustments.isEmpty() && advanced == AdvancedGrade()

@UnstableApi
@Composable
private fun MaskLayerMenu(model: EditorModel, layers: List<MaskedGrade>, layer: MaskedGrade, enabled: Boolean) {
    var open by remember { mutableStateOf(false) }
    val optionsLabel = stringResource(R.string.mask_options)
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) {
            WorkspaceGlyph(WorkspaceGlyphKind.More, TextSecondary, Modifier.size(20.dp).semantics {
                contentDescription = optionsLabel
            })
        }
        GradeLabMenu(expanded = open, onDismissRequest = { open = false }) {
            val index = layers.indexOf(layer)
            if (layers.size < MaxGradeMasks) {
                GradeLabMenuItem(text = { Text(stringResource(R.string.mask_duplicate)) }, onClick = {
                    open = false
                    model.addStackMask(layer)
                })
            }
            if (index > 0) GradeLabMenuItem(text = { Text(stringResource(R.string.mask_layer_earlier)) }, onClick = {
                open = false
                model.moveStackMask(layer.id, -1)
            })
            if (index < layers.lastIndex) GradeLabMenuItem(text = { Text(stringResource(R.string.mask_layer_later)) }, onClick = {
                open = false
                model.moveStackMask(layer.id, 1)
            })
            MaskShape.entries.filter { it != layer.mask.shape }.forEach { shape ->
                GradeLabMenuItem(text = { Text(stringResource(shape.label)) }, onClick = {
                    open = false
                    model.commitGrade()
                    model.resetMaskDrawing()
                    if (shape == MaskShape.Freehand && layer.mask.vertices.isEmpty()) model.changeMaskDrawing(true)
                    else {
                        model.adjustMask { it.copy(shape = shape) }
                        model.commitGrade()
                    }
                })
            }
        }
    }
}

@UnstableApi
@Composable
private fun MaskColorSelection(model: EditorModel, selection: MaskedGrade, enabled: Boolean) {
    val qualifier = selection.qualifier
    val colorSelectionLabel = stringResource(R.string.mask_color_selection)
    val id = selection.id
    fun edit(change: (MaskedGrade) -> MaskedGrade) = model.editStackMask(id, change)
    Surface(color = Panel, shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.mask_color_selection), style = MaterialTheme.typography.titleSmall)
                MaskHint(R.string.mask_color_selection_hint)
            }
            Switch(checked = qualifier != null, onCheckedChange = { checked ->
                model.commitGrade()
                model.setGradeSampleTarget(null)
                edit { it.copy(qualifier = if (checked) MaskQualifier() else null) }
                model.commitGrade()
            }, enabled = enabled, modifier = Modifier.semantics { contentDescription = colorSelectionLabel })
        }
    }
    if (qualifier == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { MaskHint(R.string.mask_pick_color_hint) }
        GradeEyedropper(model, GradeSampleTarget.Qualifier(id), enabled)
    }
    // A tap can finish after another slider changes. Merge into the latest mask.
    fun update(change: MaskQualifier.() -> MaskQualifier) = edit { layer ->
        layer.copy(qualifier = layer.qualifier?.change())
    }
    @Composable
    fun setting(label: Int, value: Float, reset: Float, range: ClosedFloatingPointRange<Float> = 0f..1f,
                change: MaskQualifier.(Float) -> MaskQualifier) {
        GradeSlider(stringResource(label), value, range, GradeValueFormat.Percent, enabled,
            { value -> update { change(value) } }, model::commitGrade, neutral = reset)
    }
    GradeSlider(stringResource(R.string.hue), qualifier.hue * 360, 0f..360f, GradeValueFormat.Degrees,
        enabled, { value -> update { copy(hue = value / 360) } },
        model::commitGrade, GradeSpectra.hue(0f, 360f))
    val defaults = MaskQualifier()
    setting(R.string.mask_qualifier_hue_range, qualifier.width, defaults.width, .02f..0.5f) { copy(width = it) }
    setting(R.string.mask_qualifier_sat_min, qualifier.saturation, 0f) {
        copy(saturation = minOf(it, saturationMax))
    }
    setting(R.string.mask_qualifier_sat_max, qualifier.saturationMax, 1f) {
        copy(saturationMax = maxOf(it, saturation))
    }
    setting(R.string.mask_qualifier_luma_min, qualifier.lumaMin, 0f) {
        withLumaBounds(minOf(it, lumaMax), lumaMax)
    }
    setting(R.string.mask_qualifier_luma_max, qualifier.lumaMax, 1f) {
        withLumaBounds(lumaMin, maxOf(it, lumaMin))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.mask_qualifier_invert), Modifier.weight(1f))
        Switch(checked = qualifier.inverted, enabled = enabled, onCheckedChange = { checked ->
            update { copy(inverted = checked) }
            model.commitGrade()
        })
    }
    setting(R.string.mask_qualifier_softness, qualifier.softness, defaults.softness) { copy(softness = it) }
}

@UnstableApi
@Composable
private fun MaskGradeAdjustments(model: EditorModel, selection: MaskedGrade, tool: GradeTool, enabled: Boolean) {
    val id = selection.id
    val mask = selection.mask
    when (tool) {
        GradeTool.Balance -> BalancePanel(model, mask.adjustments, enabled) { MaskLayerControl(id, it) }
        GradeTool.Light, GradeTool.Color -> {
            val parameters = Adjustment.entries.filter { it.tool == if (tool == GradeTool.Light) GradeTool.Light else GradeTool.Color }
            var parameter by rememberSaveable(tool) { mutableStateOf(parameters.first()) }
            GradeChoiceStrip(parameters, parameter, { it.label }, enabled) {
                model.commitGrade()
                parameter = it
            }
            val value = (mask.adjustments[parameter] ?: 0f) * parameter.displaySign
            val property = MaskLayerControl(id, parameter)
            AnimatedGradeSlider(model, property, value, -parameter.limit..parameter.limit, parameter.valueFormat, enabled,
                { model.adjust(property, it * parameter.displaySign) }, GradeSpectra.forAdjustment(parameter))
        }
        GradeTool.Curves -> {
            var channel by rememberSaveable { mutableStateOf(CurveChannel.Master) }
            GradeChoiceStrip(CurveChannel.entries, channel, { it.label }, enabled) {
                model.commitGrade()
                model.setGradeSampleTarget(null)
                channel = it
            }
            if (channel.shape == CurveShape.Cyclic) GradeEyedropper(model, GradeSampleTarget.Curve(channel, id), enabled)
            KeyframeControl(model, CurveProperty(channel, id), enabled) { editable, diamond ->
                if (diamond != null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(channel.label), Modifier.weight(1f))
                    diamond()
                }
                androidx.compose.runtime.key(id, channel) {
                    ToneCurveEditor(selection.advanced.curves[channel] ?: channel.neutral, Accent, editable,
                        { model.adjustCurve(channel, it, id) }, model::commitGrade, channel)
                }
            }
        }
        GradeTool.Hsl -> {
            var band by rememberSaveable { mutableStateOf(HueBand.Red) }
            HslSwatches(band, enabled, animated = { false }) { model.commitGrade(); band = it }
            val hsl = selection.advanced.hsl[band] ?: HslGrade()
            for (axis in HslAxis.entries) {
                val property = MaskLayerControl(id, HslProperty(band, axis))
                val (value, spectrum) = when (axis) {
                    HslAxis.Hue -> hsl.hue to GradeSpectra.hue(band.center - 90, band.center + 90)
                    HslAxis.Saturation -> hsl.saturation to GradeSpectra.saturation(band.center)
                    HslAxis.Lightness -> hsl.luminance to GradeSpectra.lightness(band.center)
                }
                val hue = axis == HslAxis.Hue
                AnimatedGradeSlider(model, property, value, if (hue) -90f..90f else -100f..100f,
                    if (hue) GradeValueFormat.Degrees else GradeValueFormat.Signed, enabled,
                    { model.adjust(property, it) }, spectrum)
            }
        }
        GradeTool.Wheels -> {
            var range by rememberSaveable { mutableStateOf(WheelRange.Shadows) }
            WheelRangeSelector(range, enabled) { model.commitGrade(); range = it }
            val wheel = selection.advanced.wheels[range] ?: WheelGrade()
            val hue = MaskLayerControl(id, WheelProperty(range, WheelAxis.Hue))
            val strength = MaskLayerControl(id, WheelProperty(range, WheelAxis.Strength))
            val brightness = MaskLayerControl(id, WheelProperty(range, WheelAxis.Brightness))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                WheelPicker(wheel, enabled, { angle, amount ->
                    model.adjust(hue, angle)
                    model.adjust(strength, amount)
                }, model::commitGrade, Modifier)
            }
            AnimatedGradeSlider(model, hue, wheel.hue, 0f..360f, GradeValueFormat.Degrees, enabled,
                { model.adjust(hue, it) }, GradeSpectra.hue(0f, 360f))
            AnimatedGradeSlider(model, strength, wheel.strength / 100, 0f..1f, GradeValueFormat.Percent, enabled,
                { model.adjust(strength, it * 100) }, GradeSpectra.saturation(wheel.hue))
            AnimatedGradeSlider(model, brightness, wheel.brightness, -100f..100f, GradeValueFormat.Signed, enabled,
                { model.adjust(brightness, it) }, GradeSpectra.luminance)
        }
        else -> Unit
    }
}

@UnstableApi
@Composable
internal fun FreehandMaskOverlay(
    gestureKey: Any?, layout: MaskPreviewLayout, finish: (List<MaskUv>) -> Unit,
    brushRadius: Float? = null, tint: Color = Accent, labelId: Int = R.string.mask_draw_hint,
) {
    val complete by rememberUpdatedState(finish)
    val currentLayout by rememberUpdatedState(layout)
    var line by remember { mutableStateOf(emptyList<Offset>()) }
    val label = stringResource(labelId)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }.pointerInput(gestureKey) {
        val minimum = 3.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown()
            val image = currentLayout.project(size.width.toFloat(), size.height.toFloat())
            val origin = MaskUv(down.position.x, down.position.y)
            if (!image.contains(origin)) return@awaitEachGesture
            val points = mutableListOf(down.position)
            down.consume()
            line = points.toList()
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) break
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    change.consume()
                    if ((change.position - points.last()).getDistance() >= minimum) {
                        points += change.position
                        if (points.size > MaxMaskVertices * 2) {
                            val reduced = points.filterIndexed { index, _ -> index % 2 == 0 || index == points.lastIndex }
                            points.clear()
                            points.addAll(reduced)
                        }
                        line = points.toList()
                    }
                    if (!change.pressed) {
                        val stride = maxOf(1, (points.size + MaxMaskVertices - 1) / MaxMaskVertices)
                        complete(points.filterIndexed { i, _ -> i % stride == 0 }.map {
                            val uv = image.toSource(MaskUv(it.x, it.y))
                            MaskUv(uv.x.coerceIn(0f, 1f), uv.y.coerceIn(0f, 1f))
                        })
                        break
                    }
                }
            } finally {
                line = emptyList()
            }
        }
    }) {
        val image = layout.project(size.width, size.height)
        val origin = image.toScreen(MaskUv(0f, 0f))
        val across = image.toScreen(MaskUv(1f, 0f)) - origin
        val down = image.toScreen(MaskUv(0f, 1f)) - origin
        val diameter = if (brushRadius == null) 2.dp.toPx() else 2 * brushRadius *
            minOf(kotlin.math.hypot(across.x, across.y), kotlin.math.hypot(down.x, down.y))
        val color = if (brushRadius == null) tint else tint.copy(alpha = .55f)
        if (line.size >= 2) drawPath(Path().apply {
            moveTo(line.first().x, line.first().y)
            line.drop(1).forEach { lineTo(it.x, it.y) }
        }, color, style = Stroke(diameter, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (line.size == 1 && brushRadius != null) drawCircle(color, diameter / 2, line.single())
    }
}
