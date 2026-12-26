package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.purchases.ProGold
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
internal fun LayerNote(text: String) {
    Text(text, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
}

@UnstableApi
@Composable
internal fun AdjustmentLayersPanel(model: EditorModel, enabled: Boolean) {
    val state = model.state
    val layers = state.grade.adjustmentLayers
    val clips = remember(state.timeline) { state.timeline?.editableColorClips().orEmpty() }
    val eligible = clips.filter { it.clip.grade.adjustmentLayers.size < MaxAdjustmentLayers }
    var selection by remember { mutableStateOf<String?>(null) }
    val current = layers.find { it.id == selection } ?: layers.lastOrNull()
    var adding by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    var menu by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<AdjustmentLayer?>(null) }
    var renaming by remember { mutableStateOf<AdjustmentLayer?>(null) }
    var name by remember { mutableStateOf("") }
    val defaultName = stringResource(R.string.adjustment_name, layers.size + 1)
    fun write(items: List<AdjustmentLayer>) {
        model.setAdjustmentLayers(items)
        model.commitGrade()
    }
    fun add(group: List<PlacedClip> = emptyList()) {
        adding = false
        choosing = false
        val linked = group.size > 1
        val layer = AdjustmentLayer(defaultName, linked = linked)
        if (linked) {
            model.editLayers(group.associate { it.clip.id to it.clip.grade.adjustmentLayers + layer })
            model.commitGrade()
        } else write(layers + layer)
        selection = layer.id
    }
    fun change(value: AdjustmentLayer, remove: Boolean = false, commit: Boolean = true) {
        fun revised(items: List<AdjustmentLayer>) = items.mapNotNull {
            if (it.id != value.id) it else if (remove) null else value
        }
        if (value.linked) {
            model.editLayers(clips.filter { item ->
                item.clip.grade.adjustmentLayers.any { it.id == value.id && it.linked }
            }.associate { it.clip.id to revised(it.clip.grade.adjustmentLayers) })
        } else model.setAdjustmentLayers(revised(layers))
        if (commit) model.commitGrade()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.adjustment_layers), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Box {
                TextButton(enabled = enabled && layers.size < MaxAdjustmentLayers, onClick = {
                    if (eligible.size > 1) adding = true else add()
                }) { Text(stringResource(R.string.timeline_menu_add)) }
                GradeLabMenu(adding, { adding = false }) {
                    GradeLabMenuItem({ Text(stringResource(R.string.adjustment_this)) }, { add() })
                    GradeLabMenuItem({ Text(stringResource(R.string.adjustment_choose)) }, {
                        adding = false
                        chosen = setOfNotNull(state.selectedClip)
                        choosing = true
                    })
                    GradeLabMenuItem({ Text(stringResource(R.string.adjustment_link, eligible.size)) }, { add(eligible) })
                }
            }
        }
        val scope = rememberCoroutineScope()
        var analyzing by remember { mutableStateOf(false) }
        var failed by remember(state.selectedClip) { mutableStateOf(false) }
        FilledTonalButton(enabled = enabled && !analyzing && layers.size < MaxAdjustmentLayers, onClick = {
            analyzing = true
            failed = false
            scope.launch {
                try {
                    val layer = model.autoGrade()
                    if (layer == null) failed = true else {
                        write(layers + layer)
                        selection = layer.id
                    }
                } finally {
                    analyzing = false
                }
            }
        }) { Text(stringResource(if (analyzing) R.string.match_analyzing else R.string.auto_grade)) }
        if (failed) LayerNote(stringResource(R.string.auto_grade_failed))
        if (layers.isEmpty()) LayerNote(stringResource(R.string.adjustment_intro))
        layers.forEachIndexed { index, layer ->
            Row(Modifier.fillMaxWidth().background(if (current == layer) Accent.copy(alpha = .18f) else Panel,
                RoundedCornerShape(10.dp)), verticalAlignment = Alignment.CenterVertically) {
                val visibility = stringResource(if (layer.enabled) R.string.mask_hide_layer else R.string.mask_show_layer, layer.name)
                IconButton(onClick = { change(layer.copy(enabled = !layer.enabled)) }, enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = visibility }) {
                    WorkspaceGlyph(if (layer.enabled) WorkspaceGlyphKind.Eye else WorkspaceGlyphKind.EyeOff,
                        LocalContentColor.current, Modifier.size(18.dp))
                }
                Row(Modifier.weight(1f).heightIn(min = 48.dp).selectable(current == layer, enabled) { selection = layer.id },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(layer.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium)
                    Text("${(100 * layer.opacity).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                Box {
                    val label = stringResource(R.string.adjustment_options)
                    IconButton({ menu = layer.id }, Modifier.semantics { contentDescription = label }, enabled = enabled) {
                        WorkspaceGlyph(WorkspaceGlyphKind.More, LocalContentColor.current, Modifier.size(18.dp))
                    }
                    GradeLabMenu(menu == layer.id, { menu = null }) {
                        GradeLabMenuItem({ Text(stringResource(R.string.grade_preset_rename)) },
                            { name = layer.name; renaming = layer; menu = null })
                        fun move(step: Int) {
                            menu = null
                            write(layers.toMutableList().apply { add(index + step, removeAt(index)) })
                        }
                        GradeLabMenuItem({ Text(stringResource(R.string.adjustment_up)) }, { move(-1) }, enabled = index > 0)
                        GradeLabMenuItem({ Text(stringResource(R.string.adjustment_down)) }, { move(1) }, enabled = index < layers.lastIndex)
                        if (layer.linked) GradeLabMenuItem({ Text(stringResource(R.string.adjustment_unlink)) }, {
                            val copy = layer.detached()
                            write(layers.map { if (it == layer) copy else it })
                            selection = copy.id
                            menu = null
                        })
                        GradeLabMenuItem({ Text(stringResource(R.string.delete)) }, { deleting = layer; menu = null }, destructive = true)
                    }
                }
            }
        }
        if (current != null) key(current.id) {
            if (current.linked) LayerNote(stringResource(R.string.adjustment_linked))
            AdjustmentControls(current, enabled && current.enabled, { change(it, commit = false) }, model::commitGrade)
        }
        if (layers.size >= MaxAdjustmentLayers) LayerNote(stringResource(R.string.adjustment_limit))
    }
    if (choosing) {
        val group = eligible.filter { it.clip.id in chosen }
        AlertDialog(onDismissRequest = { choosing = false }, title = { Text(stringResource(R.string.adjustment_choose)) },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp)) {
                    items(eligible, key = { it.clip.id }) { item ->
                        val id = item.clip.id
                        val active = id in chosen
                        val title = "%.1fs  ·  %s".format(item.timeMs / 1000f, state.assets[item.clip.assetId]?.name.orEmpty())
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(active, id != state.selectedClip, Role.Checkbox) {
                            chosen = if (it) chosen + id else chosen - id
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Checkbox(active, null, enabled = id != state.selectedClip)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ add(group) }, enabled = group.size > 1) {
                Text(stringResource(R.string.adjustment_link_selection, group.size))
            } },
            dismissButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.cancel)) } })
    }
    renaming?.let { layer ->
        AlertDialog(onDismissRequest = { renaming = null }, title = { Text(stringResource(R.string.grade_preset_rename)) },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { change(layer.copy(name = name.trim())); renaming = null },
                enabled = name.isNotBlank()) { Text(stringResource(R.string.timeline_save_track_name)) } },
            dismissButton = { TextButton({ renaming = null }) { Text(stringResource(R.string.cancel)) } })
    }
    deleting?.let { layer ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(layer.name) },
            text = { Text(stringResource(if (layer.linked) R.string.adjustment_delete_linked else R.string.adjustment_delete)) },
            confirmButton = { TextButton({ change(layer, remove = true); deleting = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
internal fun AdjustmentControls(
    layer: AdjustmentLayer, enabled: Boolean, change: (AdjustmentLayer) -> Unit, commit: () -> Unit,
) {
    GradeSlider(stringResource(R.string.mask_opacity), layer.opacity, 0f..1f, GradeValueFormat.Percent,
        enabled, { change(layer.copy(opacity = it)) }, commit, neutral = 1f)
    GradeSlider(stringResource(R.string.exposure), layer.exposure, -2f..2f, GradeValueFormat.ExposureEv,
        enabled, { change(layer.copy(exposure = it)) }, commit)
    GradeSlider(stringResource(R.string.contrast), layer.contrast, -100f..100f, GradeValueFormat.Signed,
        enabled, { change(layer.copy(contrast = it)) }, commit)
    GradeSlider(stringResource(R.string.temperature), layer.temperature, -100f..100f, GradeValueFormat.Signed,
        enabled, { change(layer.copy(temperature = it)) }, commit, GradeSpectra.forAdjustment(Adjustment.Temperature))
    GradeSlider(stringResource(R.string.tint), layer.sliderTint, -100f..100f, GradeValueFormat.Signed,
        enabled, { change(layer.copy(tint = greenAxisTint(it))) }, commit, GradeSpectra.forAdjustment(Adjustment.Tint))
    GradeSlider(stringResource(R.string.saturation), layer.saturation, -100f..100f, GradeValueFormat.Signed,
        enabled, { change(layer.copy(saturation = it)) }, commit, GradeSpectra.saturation(0f))
}

@UnstableApi
@Composable
internal fun FilmLabPanel(model: EditorModel, enabled: Boolean) {
    FilmLabControls(model.state.grade.filmPrint, enabled, model::setFilmPrint, model::commitGrade)
}

@Composable
internal fun FilmTextureNotice(film: FilmPrint?, enabled: Boolean, change: (FilmPrint?) -> Unit, commit: () -> Unit) {
    if (film == null || ProBilling.get(LocalContext.current).hasPro) return
    val effects = film.textureFeatures()
    if (effects.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(ProGold.copy(alpha = .07f), RoundedCornerShape(12.dp))
        .padding(horizontal = 12.dp).padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProBadge()
            Text("${stringResource(R.string.film_lab)} · ${film.stock.title}", style = MaterialTheme.typography.titleSmall)
        }
        LayerNote(stringResource(R.string.ui_this_stock_adds_1_s_separately_from, effects.map { stringResource(it.title) }.joinToString()))
        RemovalTextButton(enabled = enabled, onClick = { change(film.withoutTexture()); commit() },
            modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ui_remove_pro_texture)) }
    }
}

@Composable
internal fun FilmLabControls(film: FilmPrint?, enabled: Boolean, change: (FilmPrint?) -> Unit, commit: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.film_lab), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            RemovalTextButton(
                onClick = { change(null); commit() },
                enabled = enabled && film != null,
            ) {
                Text(stringResource(R.string.cutout_brush_remove))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            for (stock in FilmStock.entries) {
                val colors = when (stock) {
                    FilmStock.Daylight -> listOf(0xff183e40, 0xffbd834d, 0xffffe8aa)
                    FilmStock.Tungsten -> listOf(0xff102645, 0xff467796, 0xfff69663)
                    FilmStock.Pastel -> listOf(0xff587273, 0xffd8aaaa, 0xffffecd8)
                    FilmStock.Chrome -> listOf(0xff081d35, 0xff168588, 0xffffca52)
                    FilmStock.Mono -> listOf(0xff151515, 0xff848484, 0xffececec)
                }
                val active = film?.stock == stock
                val preview = film?.takeIf { active } ?: FilmPrint(stock)
                Column(Modifier.width(126.dp).clip(RoundedCornerShape(12.dp)).background(Panel)
                    .border(2.dp, if (active) Accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .selectable(active, enabled, Role.Tab) { if (!active) { change(preview); commit() } }
                    .padding(9.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.fillMaxWidth().height(32.dp).background(Brush.horizontalGradient(colors.map { Color(it) }), RoundedCornerShape(6.dp))) {
                        if (preview.textureFeatures().isNotEmpty()) {
                            ProBadge(Modifier.align(Alignment.TopEnd).padding(3.dp), onImage = true)
                        }
                    }
                    Text(stock.title, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (film == null) {
            LayerNote(if (ProBilling.get(LocalContext.current).hasPro) stringResource(R.string.film_intro)
                else stringResource(R.string.ui_stock_color_and_fade_are_free_each))
        } else {
            val initial = FilmPrint(film.stock)
            if (!ProBilling.get(LocalContext.current).hasPro && film.textureFeatures().isEmpty()) {
                LayerNote(if (film.mix == 0f) stringResource(R.string.ui_mix_is_zero_this_stock_has_no) else stringResource(R.string.ui_color_and_fade_only_free))
            }
            FilmTextureNotice(film, enabled, change, commit)
            GradeSlider(stringResource(R.string.audio_mix), film.mix, 0f..1f, GradeValueFormat.Percent, enabled,
                { change(film.copy(mix = it)) }, commit, neutral = 1f)
            @Composable fun effect(label: Int, value: Float, neutral: Float, edit: (Float) -> FilmPrint) {
                GradeSlider(stringResource(label), value / 100f, 0f..1f, GradeValueFormat.Percent, enabled,
                    { change(edit(it * 100f)) }, commit, neutral = neutral / 100f,
                    premium = label != R.string.finish_fade)
            }
            effect(R.string.finish_fade, film.fade, initial.fade) { film.copy(fade = it) }
            effect(R.string.finish_grain, film.grain, initial.grain) { film.copy(grain = it) }
            effect(R.string.finish_bloom, film.bloom, initial.bloom) { film.copy(bloom = it) }
            effect(R.string.finish_halation, film.halation, initial.halation) { film.copy(halation = it) }
            TextButton(onClick = { change(initial); commit() }, enabled = enabled && film != initial) {
                Text(stringResource(R.string.film_reset))
                ProBadge(Modifier.padding(start = 6.dp))
            }
        }
    }
}
