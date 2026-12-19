package com.aftab.gradelab.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
internal class ShotMatchSession {
    val result = mutableStateOf<ShotMatchResult?>(null)
    val base = mutableStateOf<GradeSettings?>(null)
    val applied = mutableStateOf<GradeSettings?>(null)

    fun reset(model: EditorModel) {
        val original = base.value ?: return
        applied.value?.let { model.applyMatch(it, original) }
        clear()
    }

    fun clear() {
        applied.value = null
        result.value = null
        base.value = null
    }
}

@UnstableApi
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShotMatchPanel(model: EditorModel, enabled: Boolean, session: ShotMatchSession) {
    val state = model.state
    val timeline = state.timeline ?: return
    val position = timeline.editingPosition(state.playheadMs, state.selectedClip)
    val selected = position?.clip
    val candidates = remember(timeline, state.assets, selected?.id) {
        timeline.trackRows().filter { !it.settings.hidden }.flatMap { row ->
            if (row.kind == TimelineMedia.Audio) emptyList() else row.items
                .filter { item -> item.clip.id != selected?.id && state.assets[item.clip.assetId] != null }
        }
    }
    val scope = rememberCoroutineScope()
    var chooseClip by remember { mutableStateOf(false) }
    var referenceId by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf<Bitmap?>(null) }
    var whole by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var analyzing by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(MatchMode.Shot) }
    var components by remember { mutableStateOf(MatchComponent.entries.filter { it != MatchComponent.Curve }.toSet()) }
    var result by session.result
    var base by session.base
    var applied by session.applied
    var strength by remember(selected?.id) { mutableFloatStateOf(1f) }
    var split by remember { mutableStateOf(false) }
    var splitPosition by remember { mutableFloatStateOf(.5f) }
    val chosenReference = candidates.find { it.clip.id == referenceId }
    val referenceAsset = chosenReference?.clip?.assetId?.let(state.assets::get)
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val image = model.readMatchImage(uri)
            failed = image == null
            if (image != null) {
                imported = image
                referenceId = null
                mode = MatchMode.Look
                result = null
            }
        }
    }
    val currentSource = if (state.playing) null else model.lookFrameSource()
    val current by produceState<Bitmap?>(null, currentSource, state.playing) {
        if (!state.playing && currentSource != null) {
            value = null
            val frame = model.lookFrame(currentSource)
            value = frame.original.takeUnless { frame.isReference }
        }
    }
    val reference by produceState<List<Bitmap>>(emptyList(), imported, chosenReference?.clip, whole) {
        value = emptyList()
        val clip = chosenReference?.clip
        value = when {
            imported != null -> listOfNotNull(imported)
            clip != null && referenceAsset != null -> model.matchClipFrames(clip, referenceAsset, whole, clip.sourceTimeAt(clip.durationMs / 2))
            else -> emptyList()
        }
    }
    val displayGrade = if (analyzing || state.playing) null else state.grade
    val graded by produceState<Bitmap?>(null, current, displayGrade, split, currentSource) {
        value = current
        val bitmap = current
        val grade = displayGrade
        if (split && bitmap != null && grade != null) {
            value = model.renderMatchFrame(bitmap, grade, currentSource?.source?.kind == MediaKind.Photo, currentSource?.sourceMs ?: 0L)
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            TextButton(enabled = enabled && candidates.isNotEmpty(), onClick = { chooseClip = true }) {
                Text(stringResource(R.string.match_timeline_clip))
            }
            TextButton(enabled = enabled, onClick = { pickImage.launch("image/*") }) {
                Text(stringResource(R.string.match_import_image))
            }
        }
        if (referenceAsset != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.match_whole_clip), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(whole, onCheckedChange = { whole = it; result = null }, enabled = !analyzing)
        }
        val target = reference.firstOrNull()
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = current != null && target != null, onClick = { split = !split }) {
                Text(stringResource(if (split) R.string.match_compare_side else R.string.match_compare_wipe))
            }
        }
        val gradedFrame = graded
        if (split && gradedFrame != null && target != null) {
            MatchWipe(gradedFrame, target, splitPosition) { splitPosition = it }
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MatchThumbnail(current, stringResource(R.string.match_current), Modifier.weight(1f))
            MatchThumbnail(target, stringResource(R.string.match_reference), Modifier.weight(1f))
        }
        GradeChoiceStrip(MatchMode.entries, mode, { it.label }, enabled && !analyzing) {
            mode = it
            result = null
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            for (component in MatchComponent.entries) FilterChip(
                selected = component in components,
                enabled = enabled && !analyzing,
                onClick = { components = if (component in components) components - component else components + component },
                label = { Text(stringResource(component.label)) },
            )
        }
        TextButton(enabled = enabled && current != null && reference.isNotEmpty() && !analyzing, onClick = {
            val input = current ?: return@TextButton
            val targets = reference
            val grade = model.state.grade
            val matchMode = mode
            analyzing = true
            failed = false
            scope.launch {
                try {
                    val solved = withContext(Dispatchers.Default) {
                        val inputProfile = shotProfile(listOf(input.matchPixels()))
                        val targetProfile = shotProfile(targets.map(Bitmap::matchPixels))
                        if (inputProfile != null && targetProfile != null) solveShotMatch(inputProfile, targetProfile, matchMode) else null
                    }
                    if (model.state.selectedClip == selected?.id) {
                        result = solved
                        base = grade
                        applied = null
                        failed = solved == null
                    }
                } finally {
                    analyzing = false
                }
            }
        }) { Text(stringResource(if (analyzing) R.string.match_analyzing else R.string.match_analyze)) }
        if (failed) Text(stringResource(R.string.match_failed), color = MaterialTheme.colorScheme.error)
        val solved = result
        val original = base
        if (solved != null && original != null) {
            GradeSlider(stringResource(R.string.look_intensity), strength, 0f..1f, GradeValueFormat.Percent, enabled,
                { strength = it }, {}, neutral = 1f)
            val matched = solved.applied(original, components, strength)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (control in solved.adjustments.keys) {
                    val delta = matched[control] - original[control]
                    if (delta != 0f) Text(
                        stringResource(R.string.match_value, stringResource(control.label), control.valueFormat.format(delta * control.displaySign)),
                        color = TextSecondary, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Row {
                TextButton(onClick = {
                    model.applyMatch(applied ?: original, matched)
                    applied = matched
                }, enabled = enabled && components.isNotEmpty() && matched != (applied ?: original)) {
                    Text(stringResource(R.string.match_apply))
                }
            }
        }
    }
    if (chooseClip) AlertDialog(onDismissRequest = { chooseClip = false },
        title = { Text(stringResource(R.string.match_timeline_clip)) },
        text = {
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                for (item in candidates) TextButton(onClick = {
                    referenceId = item.clip.id
                    imported = null
                    mode = MatchMode.Shot
                    result = null
                    chooseClip = false
                }) { Text(state.assets[item.clip.assetId]?.name.orEmpty()) }
            }
        },
        confirmButton = { TextButton(onClick = { chooseClip = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun MatchThumbnail(bitmap: Bitmap?, title: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(74.dp).clip(RoundedCornerShape(8.dp)).background(Panel)) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Text(title, Modifier.padding(top = 4.dp), color = TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

internal fun Bitmap.matchPixels(): IntArray = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

@Composable
private fun MatchWipe(current: Bitmap, reference: Bitmap, position: Float, change: (Float) -> Unit) {
    val currentImage = remember(current) { current.asImageBitmap() }
    val referenceImage = remember(reference) { reference.asImageBitmap() }
    val label = stringResource(R.string.match_compare_wipe)
    Canvas(Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(8.dp))) {
        val frame = IntSize(size.width.roundToInt(), size.height.roundToInt())
        val x = size.width * position
        drawImage(currentImage, dstSize = frame)
        clipRect(left = x) { drawImage(referenceImage, dstSize = frame) }
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.4.dp.toPx())
    }
    GradeSlider(label, position, 0f..1f, GradeValueFormat.Percent, true, change, {}, neutral = .5f, showReadout = false)
}
