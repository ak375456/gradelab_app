package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
import java.util.UUID
import kotlin.math.roundToInt

internal enum class RelightSection(val label: Int, val glyph: WorkspaceGlyphKind) {
    Lights(R.string.relight_lights, WorkspaceGlyphKind.Light),
    Adjust(R.string.relight_adjust, WorkspaceGlyphKind.Hsl),
    Scene(R.string.relight_scene, WorkspaceGlyphKind.Canvas),
}

@Stable
internal class RelightWorkspace {
    var section by mutableStateOf(RelightSection.Lights)
    var selectedId by mutableStateOf<String?>(null)
    var guides by mutableStateOf(true)

    fun selected(settings: RelightSettings): SceneLight? =
        settings.lights.firstOrNull { it.id == selectedId } ?: settings.lights.firstOrNull()

    fun adjust(id: String) {
        selectedId = id
        section = RelightSection.Adjust
    }
}

private val LightKind.glyph: WorkspaceGlyphKind
    get() = when (this) {
        LightKind.Directional -> WorkspaceGlyphKind.Light
        LightKind.Point -> WorkspaceGlyphKind.Wheel
        LightKind.Spot -> WorkspaceGlyphKind.Fit
    }

private enum class LightingPreset(val label: Int) {
    SoftKey(R.string.relight_soft_key),
    WarmSunset(R.string.relight_warm_sunset),
    CoolMoonlight(R.string.relight_cool_moonlight),
    SideLight(R.string.relight_side_light),
    TopLight(R.string.relight_top_light),
    RimLight(R.string.relight_rim_light),
    Dramatic(R.string.relight_dramatic),
    SoftFill(R.string.relight_soft_fill);

    fun lights(): List<SceneLight> = when (this) {
        SoftKey -> listOf(SceneLight(kind = LightKind.Point, x = .72f, y = .26f, intensity = .8f,
            distance = .48f, radius = .74f, softness = .84f))
        WarmSunset -> listOf(SceneLight(azimuth = 65f, elevation = 15f, intensity = .9f, temperature = warmthKelvin(.82f)),
            SceneLight(kind = LightKind.Point, x = .22f, y = .22f, intensity = .26f, temperature = warmthKelvin(-.38f), radius = .80f))
        CoolMoonlight -> listOf(SceneLight(azimuth = -38f, elevation = 58f, intensity = .72f, temperature = warmthKelvin(-.85f)))
        SideLight -> listOf(SceneLight(azimuth = 78f, elevation = 10f, intensity = 1.15f, softness = .28f))
        TopLight -> listOf(SceneLight(azimuth = 0f, elevation = 65f, intensity = .92f, softness = .55f))
        RimLight -> listOf(SceneLight(azimuth = 116f, elevation = 25f, intensity = 1.2f, temperature = warmthKelvin(.3f), softness = .64f))
        Dramatic -> listOf(SceneLight(kind = LightKind.Spot, x = .24f, y = .18f, intensity = 1.35f,
            distance = .55f, radius = .34f, softness = .34f).aimAt(MaskUv(.5f, .47f)))
        SoftFill -> listOf(SceneLight(azimuth = 0f, elevation = 0f, intensity = .38f, softness = 1f))
    }
}

@UnstableApi
@Composable
internal fun RelightPanel(model: EditorModel, enabled: Boolean, workspace: RelightWorkspace) {
    val state = model.state
    val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
    val kind = clip?.assetId?.let { state.assets[it]?.type }
    if (clip == null || (kind != TimelineMedia.Footage && kind != TimelineMedia.Overlay)) {
        Text(stringResource(R.string.relight_video_only), color = TextSecondary)
        return
    }
    val settings = state.grade.relight
    var renaming by remember(clip.id) { mutableStateOf<String?>(null) }
    val progress = model.relightProgress
    val light = workspace.selected(settings)
    val editable = enabled && progress == null && state.export == null && state.maskTracking == null
    fun commit(change: (RelightSettings) -> RelightSettings) {
        model.commitGrade()
        model.editRelight(change)
        model.commitGrade()
    }
    fun setup(change: (RelightSettings) -> RelightSettings) {
        if (settings.analysis == null) model.analyzeRelight(model.relightPreviewHigh, change)
        else commit(change)
    }
    fun updateLight(id: String, change: (SceneLight) -> SceneLight) {
        model.editRelight { scene ->
            scene.copy(lights = scene.lights.map { if (it.id == id) change(it) else it })
        }
    }
    settings.lights.firstOrNull { it.id == renaming }?.let { item ->
        val defaultName = stringResource(R.string.relight_light_name, settings.lights.indexOf(item) + 1)
        var name by remember(item.id) { mutableStateOf(item.name.ifBlank { defaultName }) }
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text(stringResource(R.string.relight_rename)) },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text(defaultName) }) },
            confirmButton = { TextButton(enabled = editable && name.isNotBlank(), onClick = {
                commit { scene -> scene.copy(lights = scene.lights.map { if (it.id == item.id) it.copy(name = name.trim()) else it }) }
                renaming = null
            }) { Text(stringResource(R.string.done)) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } })
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RelightTabs(workspace)
        if (progress != null) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (model.relightPaused) R.string.relight_paused else R.string.relight_progress, progress), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = model::cancelRelight) { Text(stringResource(R.string.cancel)) }
                }
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
        when (workspace.section) {
            RelightSection.Lights -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.relight_add_light), Modifier.weight(1f), color = TextPrimary,
                        style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.relight_count, settings.lights.size, MaxSceneLights),
                        color = TextSecondary, style = MaterialTheme.typography.labelMedium)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (type in LightKind.entries) {
                        RelightAddTile(type, Modifier.weight(1f), editable && settings.lights.size < MaxSceneLights) {
                            val newLight = SceneLight(kind = type).let {
                                if (type == LightKind.Spot) it.aimAt(MaskUv(.5f, .45f)) else it
                            }
                            setup { current -> current.copy(lights = current.lights + newLight, enabled = true) }
                            workspace.adjust(newLight.id)
                        }
                    }
                }
                if (settings.lights.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(horizontal = 8.dp)) {
                        for ((index, item) in settings.lights.withIndex()) {
                            RelightLightRow(item, index, item.id == light?.id, editable, choose = { workspace.adjust(item.id) },
                                actions = {
                                    RelightLightMenu(item, editable, settings.lights.size < MaxSceneLights,
                                        rename = { renaming = item.id },
                                        duplicate = {
                                            val copyId = UUID.randomUUID().toString()
                                            model.duplicateRelightLight(item.id, copyId)
                                            workspace.adjust(copyId)
                                        },
                                        toggle = {
                                            updateLight(item.id) { it.copy(enabled = !it.enabled) }
                                            model.commitGrade()
                                        },
                                        reset = { model.resetRelightLight(item.id) },
                                        delete = { commit { it.copy(lights = it.lights.filterNot { it.id == item.id }) } })
                                })
                        }
                    }
                } else if (progress == null && settings.analysis == null) {
                    Text(stringResource(R.string.relight_start_hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.relight_presets), color = TextPrimary, style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (preset in LightingPreset.entries) {
                        TextButton(onClick = {
                            val lights = preset.lights()
                            setup { it.copy(lights = lights, strength = 1f, enabled = true) }
                            workspace.adjust(lights.first().id)
                        }, enabled = editable, modifier = Modifier.clip(CircleShape).background(Raised).heightIn(min = 48.dp)) {
                            Text(stringResource(preset.label), maxLines = 1)
                        }
                    }
                }
            }
            RelightSection.Adjust -> if (light == null) {
                if (progress == null) TextButton(onClick = { workspace.section = RelightSection.Lights }) {
                    Text(stringResource(R.string.relight_choose_light))
                }
            } else {
                val index = settings.lights.indexOfFirst { it.id == light.id }
                RelightAdjustPanel(model, light, index, editable, workspace.guides, rename = { renaming = light.id },
                    change = { updateLight(light.id, it) }, finished = model::commitGrade)
            }
            RelightSection.Scene -> {
                var coverage by remember(clip.id, model.relightPreviewHigh) { mutableStateOf(0) }
                LaunchedEffect(clip.id, clip.startMs, clip.endMs, model.relightPreviewHigh, model.depthRevision, state.export == null) {
                    coverage = model.relightCoverage(clip, model.relightPreviewHigh)
                }
                RelightScenePanel(model, settings, editable, workspace, progress == null, coverage,
                    clear = { model.clearRelightAnalysis(clip) }, analyze = {
                    model.analyzeRelight(model.relightPreviewHigh)
                }, change = model::editRelight, finished = model::commitGrade)
            }
        }
    }
}

@Composable
private fun RelightTabs(workspace: RelightWorkspace) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val showIcons = maxWidth >= 380.dp * LocalDensity.current.fontScale
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel)
        .selectableGroup().padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (section in RelightSection.entries) {
            val selected = workspace.section == section
            val tint = if (selected) Accent else TextSecondary
            Row(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (selected) AccentContainer else Color.Transparent)
                    .selectable(selected, role = Role.Tab) { workspace.section = section }
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showIcons) WorkspaceGlyph(section.glyph, tint, Modifier.size(15.dp))
                Text(stringResource(section.label), color = tint, style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun RelightAddTile(type: LightKind, modifier: Modifier, enabled: Boolean, action: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val tint = if (enabled) TextPrimary else TextSecondary
    Column(
        modifier.heightIn(min = 64.dp).clip(shape).background(Raised).border(1.dp, Outline, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = action).padding(horizontal = 3.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
    ) {
        WorkspaceGlyph(type.glyph, if (enabled) Accent else TextSecondary, Modifier.size(18.dp))
        Text(stringResource(type.label), color = tint, style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun RelightLightRow(
    light: SceneLight, index: Int, selected: Boolean, enabled: Boolean,
    choose: () -> Unit, actions: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (selected) AccentContainer else Color.Transparent)
            .selectable(selected, enabled, role = Role.Button, onClick = choose)
            .heightIn(min = 48.dp).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(light.relightTint().copy(alpha = if (light.enabled) 1f else .45f), CircleShape))
            Text(light.name.ifBlank { stringResource(R.string.relight_light_name, index + 1) }, Modifier.weight(1f), overflow = TextOverflow.Ellipsis,
                color = TextPrimary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            Text(stringResource(light.kind.label), color = TextSecondary, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
private fun RelightLightMenu(
    light: SceneLight, enabled: Boolean, canDuplicate: Boolean,
    rename: () -> Unit, duplicate: () -> Unit, toggle: () -> Unit, reset: () -> Unit, delete: () -> Unit,
) {
    var menu by remember(light.id) { mutableStateOf(false) }
    Box {
        EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.relight_light_options), enabled) { menu = true }
        GradeLabMenu(menu, { menu = false }) {
            MenuAction(R.string.grade_preset_rename, WorkspaceGlyphKind.Title) { menu = false; rename() }
            MenuAction(R.string.timeline_duplicate, WorkspaceGlyphKind.Copy, canDuplicate) { menu = false; duplicate() }
            MenuAction(if (light.enabled) R.string.relight_disable_light else R.string.relight_enable_light,
                if (light.enabled) WorkspaceGlyphKind.EyeOff else WorkspaceGlyphKind.Eye) { menu = false; toggle() }
            MenuAction(R.string.reset, WorkspaceGlyphKind.Undo) { menu = false; reset() }
            GradeLabMenuDivider()
            MenuAction(R.string.relight_remove_light, WorkspaceGlyphKind.Delete, destructive = true) { menu = false; delete() }
        }
    }
}

@UnstableApi
@Composable
private fun RelightAdjustPanel(
    model: EditorModel, light: SceneLight, index: Int, enabled: Boolean, guides: Boolean, rename: () -> Unit,
    change: ((SceneLight) -> SceneLight) -> Unit, finished: () -> Unit,
) {
    var advanced by remember(light.id) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(12.dp).background(light.relightTint(), CircleShape).border(1.dp, Outline, CircleShape))
        Text(light.name.ifBlank { stringResource(R.string.relight_light_name, index + 1) }, Modifier.weight(1f),
            color = TextPrimary, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        EditorIconButton(WorkspaceGlyphKind.Title, stringResource(R.string.relight_rename), enabled, rename)
        EditorIconButton(if (light.enabled) WorkspaceGlyphKind.Eye else WorkspaceGlyphKind.EyeOff,
            stringResource(if (light.enabled) R.string.relight_disable_light else R.string.relight_enable_light), enabled) {
            change { it.copy(enabled = !it.enabled) }
            finished()
        }
    }
    GradeSegmentedSelector(LightKind.entries, light.kind, { it.label }, enabled) { kind ->
        if (kind != light.kind) {
            change {
                val switched = it.copy(kind = kind)
                if (kind == LightKind.Spot && it.aimX == null) switched.aimAt(MaskUv(.5f, .45f)) else switched
            }
            finished()
        }
    }
    if (guides) Text(stringResource(when (light.kind) {
        LightKind.Directional -> R.string.relight_direction_hint
        LightKind.Point -> R.string.relight_point_hint
        LightKind.Spot -> R.string.relight_spot_hint
    }), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    key(light.id) {
        RelightGroup(R.string.light) {
            RelightLightSlider(model, light, RelightField.Intensity, enabled)
            if (light.intensity < 0f) Text(stringResource(R.string.relight_negative_fill),
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            RelightLightSlider(model, light, RelightField.Exposure, enabled, GradeValueFormat.ExposureEv)
            RelightLightSlider(model, light, RelightField.Softness, enabled)
            val masks = model.state.grade.masks
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.relight_mask), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                val ids = listOf(null) + masks.map { it.id }
                TextSelector(ids, light.maskId?.takeIf { it in ids }, { id ->
                    if (id == null) stringResource(R.string.relight_whole_frame)
                    else {
                        val index = ids.indexOf(id)
                        stringResource(R.string.relight_mask_option, index, stringResource(masks[index - 1].mask.shape.label))
                    }
                }, enabled && masks.isNotEmpty()) { id ->
                    change { it.copy(maskId = id) }
                    finished()
                }
            }
            val selectedMask = masks.find { it.id == light.maskId }
            if (masks.isEmpty() || selectedMask?.enabled == false) {
                Text(stringResource(if (masks.isEmpty()) R.string.relight_mask_hint else R.string.relight_mask_disabled),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        RelightGroup(R.string.color) {
            RelightLightSlider(model, light, RelightField.Temperature, enabled, GradeValueFormat.Kelvin,
                spectrum = listOf(Color(0xFFFFA445), Color.White, Color(0xFF93B8FF)))
            TemperaturePresets(light.kelvin, enabled) { kelvin ->
                model.adjust(RelightLightProperty(light.id, RelightField.Temperature), kelvin)
                model.commitGrade()
            }
            RelightLightSlider(model, light, RelightField.Tint, enabled, spectrum = GradeSpectra.forAdjustment(Adjustment.Tint))
            RelightColorFilter(model, light, enabled)
        }
        RelightGroup(if (light.kind == LightKind.Directional) R.string.relight_direction else R.string.relight_placement) {
            if (light.kind == LightKind.Directional) {
                RelightLightSlider(model, light, RelightField.Azimuth, enabled, GradeValueFormat.Degrees)
                RelightLightSlider(model, light, RelightField.Elevation, enabled, GradeValueFormat.Degrees)
            } else {
                RelightLightSlider(model, light, RelightField.X, enabled)
                RelightLightSlider(model, light, RelightField.Y, enabled)
                RelightLightSlider(model, light, RelightField.Distance, enabled)
                RelightLightSlider(model, light, if (light.kind == LightKind.Spot) RelightField.Reach else RelightField.Radius, enabled)
                RelightLightSlider(model, light, RelightField.Falloff, enabled)
                if (light.kind == LightKind.Spot) {
                    RelightLightSlider(model, light, RelightField.AimX, enabled)
                    RelightLightSlider(model, light, RelightField.AimY, enabled)
                    var editing by remember { mutableStateOf(false) }
                    TextButton(enabled = enabled, onClick = { editing = true }) { Text(stringResource(R.string.relight_enter_aim)) }
                    if (editing) RelightAimDialog(light.aimOnPicture(), { editing = false }) {
                        model.setRelightAim(light.id, it)
                        editing = false
                    }
                    RelightLightSlider(model, light, RelightField.Cone, enabled)
                    RelightLightSlider(model, light, RelightField.Feather, enabled)
                }
            }
        }
        RelightGroup(R.string.shadows) {
            val shadow = RelightLightProperty(light.id, RelightField.ShadowResponse)
            val state = model.state
            val animated = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
                ?.animation?.frames(shadow)?.isNotEmpty() == true
            GradeSegmentedSelector(listOf(false, true), light.shadowResponse > 0f,
                { if (it) R.string.relight_shading else R.string.relight_only }, enabled) { shading ->
                if (shading != (light.shadowResponse > 0f)) {
                    model.adjust(shadow, if (shading) .5f else 0f)
                    finished()
                }
            }
            if (light.shadowResponse > 0f || animated) RelightLightSlider(model, light, RelightField.ShadowResponse, enabled)
            Text(stringResource(R.string.relight_shading_hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel)
            .clickable(role = Role.Button) { advanced = !advanced }.heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.relight_advanced), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, Accent, Modifier.size(16.dp).rotate(if (advanced) 180f else 0f))
        }
        if (advanced) {
            RelightLightSlider(model, light, RelightField.Specular, enabled)
            RelightLightSlider(model, light, RelightField.Roughness, enabled)
            RelightLightSlider(model, light, RelightField.LightWrap, enabled)
            Text(stringResource(R.string.relight_surface_hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RelightGroup(title: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(title).uppercase(), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
        content()
    }
}

@UnstableApi
@Composable
private fun RelightColorFilter(model: EditorModel, light: SceneLight, enabled: Boolean) {
    val property = RelightFilter(light.id)
    val label = stringResource(R.string.relight_filter)
    var picking by remember { mutableStateOf(false) }
    KeyframeControl(model, property, enabled) { editable, diamond ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                .clickable(enabled = editable, role = Role.Button) { picking = true }.heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Box(Modifier.size(30.dp).background(Color(light.filter), CircleShape).border(1.dp, Outline, CircleShape))
            }
            if (light.filter != -1) EditorIconButton(WorkspaceGlyphKind.Undo, stringResource(R.string.reset), editable) {
                model.setRelightFilter(property, -1)
            }
            diamond?.invoke()
        }
    }
    if (picking) EditorColorDialog(label, light.filter, { picking = false }, supportsOpacity = false) {
        model.setRelightFilter(property, it)
        picking = false
    }
}

@Composable
private fun RelightAimDialog(aim: MaskUv, dismiss: () -> Unit, save: (MaskUv) -> Unit) {
    fun initial(value: Float) = ((value * 1000f).roundToInt() / 10f).toString()
    fun parse(value: String) = value.trim().replace(',', '.').toFloatOrNull()?.div(100f)?.takeIf { it in RelightAimRange }
    var x by remember { mutableStateOf(initial(aim.x)) }
    var y by remember { mutableStateOf(initial(aim.y)) }
    val horizontal = parse(x)
    val vertical = parse(y)
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.relight_enter_aim)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.relight_aim_range), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(x, { x = it }, label = { Text(stringResource(R.string.relight_aim_x)) },
                    suffix = { Text("%") }, singleLine = true, isError = horizontal == null)
                OutlinedTextField(y, { y = it }, label = { Text(stringResource(R.string.relight_aim_y)) },
                    suffix = { Text("%") }, singleLine = true, isError = vertical == null)
            }
        },
        confirmButton = { TextButton(enabled = horizontal != null && vertical != null, onClick = {
            if (horizontal != null && vertical != null) save(MaskUv(horizontal, vertical))
        }) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } })
}

@UnstableApi
@Composable
private fun RelightLightSlider(
    model: EditorModel, light: SceneLight, field: RelightField, enabled: Boolean,
    format: GradeValueFormat = GradeValueFormat.Percent, spectrum: List<Color>? = null,
) {
    val property = RelightLightProperty(light.id, field)
    AnimatedGradeSlider(model, property, field.read(light), field.range, format, enabled,
        { model.adjust(property, it) }, spectrum, neutral = property.default)
}

@UnstableApi
@Composable
private fun RelightScenePanel(
    model: EditorModel, settings: RelightSettings, enabled: Boolean, workspace: RelightWorkspace, idle: Boolean, coverage: Int, clear: () -> Unit, analyze: () -> Unit,
    change: ((RelightSettings) -> RelightSettings) -> Unit, finished: () -> Unit,
) {
    val defaults = RelightSettings()
    if (idle) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(horizontal = 12.dp, vertical = 8.dp)) {
            var confirm by remember { mutableStateOf(false) }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                title = { Text(stringResource(R.string.relight_clear)) },
                text = { Text(stringResource(R.string.relight_clear_confirm)) },
                confirmButton = { TextButton(onClick = { confirm = false; clear() }) { Text(stringResource(R.string.relight_clear)) } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } })
            Text(if (coverage == 0) stringResource(R.string.relight_scene_waiting)
                else stringResource(R.string.relight_cached, coverage),
                color = TextPrimary, style = MaterialTheme.typography.titleSmall)
            GradeSegmentedSelector(listOf(false, true), model.relightPreviewHigh,
                { if (it) R.string.relight_high_size else R.string.relight_fast_size }, enabled) {
                model.selectRelightQuality(it)
            }
            if (coverage < 100 || settings.analysis == null || settings.highQuality != model.relightPreviewHigh) {
                TextButton(onClick = analyze, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(when (coverage) {
                        0 -> R.string.relight_analyze
                        100 -> R.string.relight_use_quality
                        else -> R.string.relight_continue
                    }))
                }
            }
            if (coverage > 0) TextButton(onClick = { confirm = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.relight_clear), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    RelightToggle(R.string.relight_show_guides, workspace.guides, true) { workspace.guides = it }
    val editable = enabled && settings.analysis != null
    RelightToggle(R.string.relight_scene_enabled, settings.enabled, editable) {
        change { scene -> scene.copy(enabled = it) }
        finished()
    }
    if (settings.analysis != null) {
        RelightDial(R.string.relight_strength, settings.strength, defaults.strength, editable, finished) {
            change { scene -> scene.copy(strength = it) }
        }
        RelightDial(R.string.relight_form, settings.form, defaults.form, editable, finished) {
            change { scene -> scene.copy(form = it) }
        }
        RelightDial(R.string.relight_protect_highlights, settings.highlightProtection, defaults.highlightProtection, editable, finished) {
            change { scene -> scene.copy(highlightProtection = it) }
        }
        RelightDial(R.string.relight_protect_blacks, settings.blackProtection, defaults.blackProtection, editable, finished) {
            change { scene -> scene.copy(blackProtection = it) }
        }
        TextButton(enabled = editable, onClick = {
            change { scene -> defaults.copy(analysis = scene.analysis, lights = scene.lights, highQuality = scene.highQuality) }
            finished()
        }) { Text(stringResource(R.string.relight_reset_scene)) }
    }
}

@Composable
private fun RelightDial(
    label: Int, value: Float, reset: Float, enabled: Boolean, finished: () -> Unit,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    format: GradeValueFormat = GradeValueFormat.Percent, spectrum: List<Color>? = null, change: (Float) -> Unit,
) {
    GradeSlider(stringResource(label), value, range, format, enabled, change, finished, spectrum = spectrum, neutral = reset)
}

@Composable
private fun RelightToggle(label: Int, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    val title = stringResource(label)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = TextSecondary)
        Switch(checked, onCheckedChange = change, enabled = enabled, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun TemperaturePresets(current: Float, enabled: Boolean, set: (Float) -> Unit) {
    val choices = remember { listOf(3200 to R.string.relight_tungsten, 4300 to R.string.relight_warm,
        5600 to R.string.relight_daylight, 6500 to R.string.relight_neutral, 8500 to R.string.relight_cool) }
    Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((kelvin, name) in choices) {
            val swatch = remember(kelvin) {
                val rgb = lightColor(kelvin.toFloat())
                val peak = rgb.max()
                Color(swatchChannel(rgb[0] / peak), swatchChannel(rgb[1] / peak), swatchChannel(rgb[2] / peak))
            }
            val selected = kotlin.math.abs(current - kelvin) < 25f
            Row(Modifier.selectable(selected, enabled, Role.RadioButton) { set(kelvin.toFloat()) }
                .padding(vertical = 8.dp).background(if (selected) Accent.copy(alpha = .18f) else Panel, CircleShape)
                .heightIn(min = 32.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(12.dp).background(swatch, CircleShape))
                Text(stringResource(name), color = TextPrimary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
