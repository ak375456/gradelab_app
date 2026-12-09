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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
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
    var highQuality by mutableStateOf(false)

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
        WarmSunset -> listOf(SceneLight(azimuth = 65f, elevation = 15f, intensity = .9f, warmth = .82f),
            SceneLight(kind = LightKind.Point, x = .22f, y = .22f, intensity = .26f, warmth = -.38f, radius = .80f))
        CoolMoonlight -> listOf(SceneLight(azimuth = -38f, elevation = 58f, intensity = .72f, warmth = -.85f))
        SideLight -> listOf(SceneLight(azimuth = 78f, elevation = 10f, intensity = 1.15f, softness = .28f))
        TopLight -> listOf(SceneLight(azimuth = 0f, elevation = 65f, intensity = .92f, softness = .55f))
        RimLight -> listOf(SceneLight(azimuth = 116f, elevation = 25f, intensity = 1.2f, warmth = .3f, softness = .64f))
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
    val progress = model.relightProgress
    val light = workspace.selected(settings)
    val editable = enabled && progress == null && state.export == null && state.maskTracking == null
    fun commit(change: (RelightSettings) -> RelightSettings) {
        model.commitGrade()
        model.editRelight(change)
        model.commitGrade()
    }
    fun setup(change: (RelightSettings) -> RelightSettings) {
        if (settings.analysis == null) model.analyzeRelight(workspace.highQuality, change)
        else commit(change)
    }
    fun updateLight(id: String, change: (SceneLight) -> SceneLight) {
        model.editRelight { scene ->
            scene.copy(lights = scene.lights.map { if (it.id == id) change(it) else it })
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RelightTabs(workspace)
        if (progress != null) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.relight_progress, progress), Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = model::cancelRelight) { Text(stringResource(R.string.cancel)) }
                }
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
        when (workspace.section) {
            RelightSection.Lights -> {
                Text(stringResource(R.string.relight_add_light), color = TextPrimary, style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (type in LightKind.entries) {
                        RelightAddTile(type, Modifier.weight(1f), editable && settings.lights.size < MaxSceneLights) {
                            val newLight = SceneLight(kind = type).let {
                                if (type == LightKind.Spot) it.aimAt(MaskUv(.5f, .5f)) else it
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
                                        duplicate = {
                                            val copy = item.copy(id = UUID.randomUUID().toString(),
                                                x = (item.x + .04f).coerceAtMost(1f), y = (item.y + .04f).coerceAtMost(1f),
                                                azimuth = if (item.kind == LightKind.Directional) (item.azimuth + 12f).coerceAtMost(180f) else item.azimuth)
                                            commit { it.copy(lights = it.lights + copy) }
                                            workspace.adjust(copy.id)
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
                RelightAdjustPanel(model, light, index, editable, workspace.guides,
                    change = { updateLight(light.id, it) }, finished = model::commitGrade)
            }
            RelightSection.Scene -> {
                RelightScenePanel(settings, editable, workspace, progress == null, analyze = {
                    model.analyzeRelight(workspace.highQuality)
                }, change = model::editRelight, finished = model::commitGrade)
            }
        }
    }
}

@Composable
private fun RelightTabs(workspace: RelightWorkspace) {
    val showIcons = LocalDensity.current.fontScale <= 1.25f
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
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            Text(stringResource(R.string.relight_light_name, index + 1), Modifier.weight(1f),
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
    duplicate: () -> Unit, toggle: () -> Unit, reset: () -> Unit, delete: () -> Unit,
) {
    var menu by remember(light.id) { mutableStateOf(false) }
    Box {
        EditorIconButton(WorkspaceGlyphKind.More, stringResource(R.string.relight_light_options), enabled) { menu = true }
        GradeLabMenu(menu, { menu = false }) {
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
    model: EditorModel, light: SceneLight, index: Int, enabled: Boolean, guides: Boolean,
    change: ((SceneLight) -> SceneLight) -> Unit, finished: () -> Unit,
) {
    var placement by remember(light.id) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(light.relightTint(), CircleShape))
        Text(stringResource(R.string.relight_light_name, index + 1), Modifier.weight(1f),
            color = TextPrimary, style = MaterialTheme.typography.titleSmall)
        TextSelector(LightKind.entries, light.kind, { stringResource(it.label) }, enabled) { kind ->
            change { if (kind == LightKind.Spot) it.copy(kind = kind).aimAt(MaskUv(.5f, .5f)) else it.copy(kind = kind) }
            finished()
        }
    }
    if (guides) Text(stringResource(when (light.kind) {
        LightKind.Directional -> R.string.relight_direction_hint
        LightKind.Point -> R.string.relight_point_hint
        LightKind.Spot -> R.string.relight_spot_hint
    }), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    key(light.id) {
        RelightLightSlider(model, light, RelightField.Intensity, enabled)
        if (light.intensity < 0f) Text(stringResource(R.string.relight_negative_fill),
            color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        RelightLightSlider(model, light, RelightField.Exposure, enabled, GradeValueFormat.ExposureEv)
        RelightLightSlider(model, light, RelightField.Warmth, enabled,
            spectrum = listOf(Color(0xFF759FFF), Color(0xFFD3DAE3), Color(0xFFFDC477)))
        RelightLightSlider(model, light, RelightField.Softness, enabled)
    }
    TextButton(onClick = { placement = !placement }) {
        Text(stringResource(if (placement) R.string.relight_hide_placement else R.string.relight_show_placement))
        WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, Accent, Modifier.padding(start = 6.dp).size(16.dp))
    }
    if (placement) key(light.id, light.kind) {
        if (light.kind != LightKind.Directional) {
            RelightLightSlider(model, light, RelightField.X, enabled)
            RelightLightSlider(model, light, RelightField.Y, enabled)
            RelightLightSlider(model, light, RelightField.Distance, enabled)
            RelightLightSlider(model, light, if (light.kind == LightKind.Point) RelightField.Radius else RelightField.Cone, enabled)
        }
        if (light.kind != LightKind.Point) {
            RelightLightSlider(model, light, RelightField.Azimuth, enabled, GradeValueFormat.Degrees)
            RelightLightSlider(model, light, RelightField.Elevation, enabled, GradeValueFormat.Degrees,
                range = if (light.kind == LightKind.Spot) 0f..90f else RelightField.Elevation.range)
        }
    }
}

@UnstableApi
@Composable
private fun RelightLightSlider(
    model: EditorModel, light: SceneLight, field: RelightField, enabled: Boolean,
    format: GradeValueFormat = GradeValueFormat.Percent, spectrum: List<Color>? = null,
    range: ClosedFloatingPointRange<Float> = field.range,
) {
    val property = RelightLightProperty(light.id, field)
    AnimatedGradeSlider(model, property, field.read(light), range, format, enabled,
        { model.adjust(property, it) }, spectrum, neutral = property.default)
}

@Composable
private fun RelightScenePanel(
    settings: RelightSettings, enabled: Boolean, workspace: RelightWorkspace, idle: Boolean, analyze: () -> Unit,
    change: ((RelightSettings) -> RelightSettings) -> Unit, finished: () -> Unit,
) {
    val defaults = RelightSettings()
    if (idle) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(if (settings.analysis == null) R.string.relight_scene_waiting else R.string.relight_scene_ready),
                color = TextPrimary, style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = analyze, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (settings.analysis == null) R.string.relight_analyze else R.string.relight_reanalyze))
                }
                TextSelector(listOf(false, true), workspace.highQuality,
                    { stringResource(if (it) R.string.relight_high else R.string.relight_fast) }, enabled) {
                    workspace.highQuality = it
                }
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
            change { scene -> defaults.copy(analysis = scene.analysis, lights = scene.lights) }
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
