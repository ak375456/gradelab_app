package com.aftab.gradelab.editor

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
private fun editorTips() = LocalContext.current.getSharedPreferences("editor_tips", Context.MODE_PRIVATE)

@Composable
internal fun CompactColorIntroduction(openSettings: () -> Unit) {
    val tips = editorTips()
    val key = "compact_color_introduction_seen"
    var seen by remember(tips) { mutableStateOf(tips.getBoolean(key, false)) }
    if (seen) return
    fun acknowledge() {
        seen = true
        tips.edit { putBoolean(key, true) }
    }
    AlertDialog(
        onDismissRequest = ::acknowledge,
        title = { Text(stringResource(R.string.compact_intro)) },
        text = { Text(stringResource(R.string.compact_intro_detail), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = ::acknowledge) { Text(stringResource(R.string.grade_help_dismiss)) } },
        dismissButton = { TextButton(onClick = { acknowledge(); openSettings() }) {
            Text(stringResource(R.string.compact_settings))
        } },
    )
}

internal val CurveChannel.guidance get() = when (this) {
    CurveChannel.Master -> R.string.guide_master
    CurveChannel.Red -> R.string.guide_red
    CurveChannel.Green -> R.string.guide_green
    CurveChannel.Blue -> R.string.guide_blue
    CurveChannel.HueVsHue -> R.string.guide_hue_hue
    CurveChannel.HueVsSaturation -> R.string.guide_hue_sat
    CurveChannel.HueVsLuma -> R.string.guide_hue_luma
    CurveChannel.LumaVsSaturation -> R.string.guide_luma_sat
    CurveChannel.SaturationVsSaturation -> R.string.guide_sat_sat
    CurveChannel.SaturationVsLuma -> R.string.guide_sat_luma
}

@Composable
internal fun CurvesGuide(channel: CurveChannel) {
    val tips = editorTips()
    val key = "curves_guide_expanded"
    var expanded by remember(tips) { mutableStateOf(tips.getBoolean(key, true)) }
    Column(Modifier.fillMaxWidth()) {
        LayerNote(stringResource(channel.guidance))
        TextButton(onClick = {
            expanded = !expanded
            tips.edit { putBoolean(key, expanded) }
        }, contentPadding = PaddingValues(horizontal = 2.dp), modifier = Modifier.semantics { selected = expanded }) {
            WorkspaceGlyph(WorkspaceGlyphKind.Help, Accent, Modifier.size(18.dp))
            Text(stringResource(if (expanded) R.string.curve_guide_hide else R.string.curve_guide_show),
                Modifier.padding(horizontal = 6.dp))
            WorkspaceGlyph(WorkspaceGlyphKind.ChevronDown, Accent, Modifier.size(14.dp).rotate(if (expanded) 180f else 0f))
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                listOf(R.string.curve_guide_choose, R.string.curve_edit_hint, R.string.curve_guide_select,
                    R.string.curve_guide_pick, R.string.curve_guide_reset).forEachIndexed { index, text ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.semantics(mergeDescendants = true) {}) {
                        Text((index + 1).toString(), color = Accent, style = MaterialTheme.typography.labelMedium)
                        LayerNote(stringResource(text))
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideRow(title: Int, detail: Int, icon: WorkspaceGlyphKind? = null, step: Int = 0) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (icon != null) WorkspaceGlyph(icon, if (icon == WorkspaceGlyphKind.Keyframe) TextSecondary else Accent,
                Modifier.size(18.dp))
            else Box(Modifier.fillMaxSize().background(Accent, CircleShape), contentAlignment = Alignment.Center) {
                Text(step.toString(), color = androidx.compose.ui.graphics.Color.Black, style = MaterialTheme.typography.labelMedium)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            LayerNote(stringResource(detail))
        }
    }
}

@Composable
private fun GuideHeading(label: Int) {
    Text(stringResource(label), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun KeyframeGuide() {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.keyframe_guide), style = MaterialTheme.typography.bodyMedium)
        GuideHeading(R.string.guide_three_steps)
        GuideRow(R.string.guide_park, R.string.guide_park_detail, step = 1)
        GuideRow(R.string.guide_tap, R.string.guide_tap_detail, step = 2)
        GuideRow(R.string.guide_change, R.string.guide_change_detail, step = 3)
        KeyframeExample()
        GuideHeading(R.string.guide_diamonds)
        GuideRow(R.string.keyframe_off, R.string.guide_off, WorkspaceGlyphKind.Keyframe)
        GuideRow(R.string.keyframe_animated, R.string.guide_between, WorkspaceGlyphKind.KeyframeAnimated)
        GuideRow(R.string.keyframe_present, R.string.guide_here, WorkspaceGlyphKind.KeyframeSet)
        GuideHeading(R.string.guide_timing)
        GuideRow(R.string.keyframe_animation, R.string.guide_lane, WorkspaceGlyphKind.Timeline)
        GuideRow(R.string.keyframe_remove_animation, R.string.guide_remove, WorkspaceGlyphKind.Undo)
        GuideRow(R.string.reset, R.string.guide_reset, WorkspaceGlyphKind.Redo)
        GuideRow(R.string.guide_clip, R.string.guide_clip_detail, WorkspaceGlyphKind.Split)
    }
}

/** This sample is independent of the project and its undo history. */
@Composable
private fun KeyframeExample() {
    var time by rememberSaveable { mutableIntStateOf(0) }
    var keys by rememberSaveable { mutableStateOf(listOf<Int>()) }
    val here = time in keys
    val status = when {
        here -> R.string.keyframe_present
        keys.isNotEmpty() -> R.string.keyframe_animated
        else -> R.string.keyframe_off
    }
    val glyph = when {
        here -> WorkspaceGlyphKind.KeyframeSet
        keys.isNotEmpty() -> WorkspaceGlyphKind.KeyframeAnimated
        else -> WorkspaceGlyphKind.Keyframe
    }
    Column(Modifier.fillMaxWidth().background(Accent.copy(alpha = .09f), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(stringResource(R.string.guide_practice), style = MaterialTheme.typography.titleSmall)
        LayerNote(stringResource(R.string.guide_practice_detail))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val label = stringResource(R.string.guide_playhead)
            Slider(time.toFloat(), { time = it.roundToInt() }, Modifier.weight(1f).semantics { contentDescription = label },
                valueRange = 0f..4f, steps = 3)
            val action = stringResource(if (here) R.string.remove_keyframe else R.string.add_keyframe)
            IconButton(onClick = { keys = if (here) keys - time else keys + time },
                modifier = Modifier.semantics { contentDescription = action }) {
                val tint = if (here) Destructive else if (keys.isEmpty()) TextSecondary else Accent
                WorkspaceGlyph(glyph, tint, Modifier.size(20.dp))
            }
        }
        Text(stringResource(status), style = MaterialTheme.typography.labelMedium, color = Accent,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}
