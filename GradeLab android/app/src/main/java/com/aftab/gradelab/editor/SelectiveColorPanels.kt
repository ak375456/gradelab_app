package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
internal fun SkinProtectionPanel(
    settings: SkinProtection?, enabled: Boolean, update: (SkinProtection) -> Unit, commit: () -> Unit,
) {
    val skin = settings ?: SkinProtection()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.skin_protection), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = { update(SkinProtection()); commit() }, enabled = enabled && settings != null) {
                Text(stringResource(R.string.reset))
            }
        }
        GradeSlider(stringResource(R.string.skin_amount), skin.amount, 0f..1f, GradeValueFormat.Percent, enabled,
            { update(skin.copy(amount = it)) }, commit)
        GradeSlider(stringResource(R.string.skin_hue), skin.hue, 5f..45f, GradeValueFormat.Degrees, enabled,
            { update(skin.copy(hue = it)) }, commit, spectrum = GradeSpectra.hue(5f, 45f), neutral = 22f)
        GradeSlider(stringResource(R.string.mask_qualifier_hue_range), skin.width, 6f..36f, GradeValueFormat.Degrees, enabled,
            { update(skin.copy(width = it)) }, commit, neutral = 22f)
        Text(stringResource(R.string.skin_detail), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

private fun List<Float>.chip() = Color(this[0].coerceIn(0f, 1f), this[1].coerceIn(0f, 1f), this[2].coerceIn(0f, 1f))
private fun List<Float>.hex() = joinToString("", prefix = "#") { "%02X".format((it * 255).roundToInt().coerceIn(0, 255)) }

@Composable
internal fun PalettePanel(
    saved: List<PaletteColor>, enabled: Boolean, sample: suspend () -> List<PaletteColor>,
    update: (List<PaletteColor>) -> Unit, commit: () -> Unit,
) {
    // Undo can remove the stored grade without recreating the panel.
    var samples by remember { mutableStateOf(saved.map { PaletteColor.original(it.source) }) }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var request by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(saved.isEmpty()) }
    LaunchedEffect(request) {
        if (saved.isEmpty()) {
            loading = true
            samples = sample()
            selected = 0
            loading = false
        }
    }
    val colors = saved.ifEmpty { samples }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (loading) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.palette_loading), Modifier.padding(start = 10.dp))
            }
        } else if (colors.isEmpty()) {
            Text(stringResource(R.string.palette_error), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { request++ }, enabled = enabled) { Text(stringResource(R.string.palette_sample)) }
        } else {
            val i = selected.coerceIn(colors.indices)
            val color = colors[i]
            val original = PaletteColor.original(color.source)
            fun edit(value: PaletteColor) = update(colors.toMutableList().apply { set(i, value) })
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                colors.forEachIndexed { index, item ->
                    val label = stringResource(R.string.palette_swatch, index + 1, item.source.hex(), item.target.hex())
                    Column(Modifier.weight(1f).height(56.dp)
                        .selectable(i == index, enabled, Role.Tab) { selected = index }
                        .semantics { contentDescription = label }
                        .border(2.dp, if (index == i) Accent else Color.Transparent, RoundedCornerShape(12.dp))
                        .padding(3.dp).clip(RoundedCornerShape(9.dp)).border(1.dp, Outline, RoundedCornerShape(9.dp))) {
                        Box(Modifier.fillMaxWidth().height(13.dp).background(item.source.chip()))
                        Box(Modifier.fillMaxSize().background(item.target.chip()))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${color.source.hex()} → ${color.target.hex()}", Modifier.weight(1f),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = { edit(original); commit() }, enabled = enabled && color != original) {
                    Text(stringResource(R.string.reset))
                }
            }
            GradeSlider(stringResource(R.string.hue), color.hue, 0f..360f, GradeValueFormat.Degrees, enabled,
                { edit(color.copy(hue = it)) }, commit, GradeSpectra.hue(0f, 360f), original.hue)
            GradeSlider(stringResource(R.string.saturation), color.saturation, 0f..1f, GradeValueFormat.Percent, enabled,
                { edit(color.copy(saturation = it)) }, commit, GradeSpectra.saturation(color.hue), original.saturation)
            GradeSlider(stringResource(R.string.brightness), color.brightness, 0f..1f, GradeValueFormat.Percent, enabled,
                { edit(color.copy(brightness = it)) }, commit, GradeSpectra.luminance, original.brightness)
            GradeSlider(stringResource(R.string.palette_range), color.range, 0f..1f, GradeValueFormat.Percent, enabled,
                { edit(color.copy(range = it)) }, commit, neutral = .4f)
            Text(stringResource(R.string.palette_detail), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                if (saved.isNotEmpty()) { update(emptyList()); commit() }
                request++
            }, enabled = enabled) {
                Text(stringResource(if (saved.isEmpty()) R.string.palette_resample else R.string.palette_reset))
            }
        }
    }
}
