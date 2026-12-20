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
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@UnstableApi
// Keep the picker and preview together across inspector moves and Activity recreation.
internal class ShotMatchSession(val clipId: String?) {
    val draftId = mutableStateOf<String?>(null)
    val draftOffset = mutableStateOf(0L)
    var imageJob: Job? = null
    val chooseClip = mutableStateOf(false)
    val referenceId = mutableStateOf<String?>(null)
    val referenceOffset = mutableStateOf(0L)
    val imported = mutableStateOf<Bitmap?>(null)
    val whole = mutableStateOf(false)
    val failed = mutableStateOf(false)
    val analyzing = mutableStateOf(false)
    val mode = mutableStateOf(MatchMode.Shot)
    val components = mutableStateOf(MatchComponent.entries.filter { it != MatchComponent.Curve }.toSet())
    val analysis = mutableStateOf<Job?>(null)
    val application = mutableStateOf(MatchApplication.Replace)
    val strength = mutableFloatStateOf(1f)
    val split = mutableStateOf(false)
    val splitPosition = mutableFloatStateOf(.5f)
    val result = mutableStateOf<ShotMatchResult?>(null)
    val base = mutableStateOf<GradeSettings?>(null)
    fun reset(model: EditorModel) {
        val state = model.state
        val saved = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip?.savedMatch }
        if (saved != null) model.applyMatch(state.grade, saved.restored(state.grade))
        clear()
    }

    fun clear() {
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
    val scope = model.viewModelScope
    var chooseClip by session.chooseClip
    var referenceId by session.referenceId
    var referenceOffset by session.referenceOffset
    var imported by session.imported
    var whole by session.whole
    var failed by session.failed
    var analyzing by session.analyzing
    var mode by session.mode
    var components by session.components
    var result by session.result
    var base by session.base
    var analysis by session.analysis
    var application by session.application
    val saved = selected?.savedMatch
    var strength by session.strength
    var split by session.split
    var splitPosition by session.splitPosition
    val chosenReference = candidates.find { it.clip.id == referenceId }
    val referenceAsset = chosenReference?.clip?.assetId?.let(state.assets::get)
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) session.imageJob = scope.launch {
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
    val currentSource = if (state.playing) null else model.lookFrameSource(exact = true)
    val current by produceState<Bitmap?>(null, currentSource, state.playing) {
        if (!state.playing && currentSource != null) {
            value = null
            value = model.matchInput(currentSource)
        }
    }
    val reference by produceState<List<Bitmap>>(emptyList(), imported, chosenReference?.clip, whole, referenceOffset) {
        value = emptyList()
        val clip = chosenReference?.clip
        value = when {
            imported != null -> listOfNotNull(imported)
            clip != null && referenceAsset != null -> model.matchClipFrames(clip, referenceAsset, whole, clip.sourceTimeAt(referenceOffset))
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
            TextButton(enabled = enabled && !analyzing && candidates.isNotEmpty(), onClick = {
                val initial = chosenReference?.clip ?: candidates.singleOrNull()?.clip
                session.draftId.value = initial?.id
                session.draftOffset.value = when {
                    initial == null -> 0L
                    initial.id == referenceId -> referenceOffset.coerceIn(0L, (initial.durationMs - 1).coerceAtLeast(0L))
                    else -> initial.durationMs / 2
                }
                chooseClip = true
            }) {
                Text(stringResource(R.string.match_timeline_clip))
            }
            TextButton(enabled = enabled && !analyzing, onClick = { pickImage.launch("image/*") }) {
                Text(stringResource(R.string.match_import_image))
            }
        }
        if (referenceAsset != null && referenceAsset.type != TimelineMedia.Image) Row(verticalAlignment = Alignment.CenterVertically) {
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
        if (saved != null) {
            GradeChoiceStrip(MatchApplication.entries, application, { it.label }, enabled && !analyzing) {
                application = it
                result = null
            }
            LayerNote(stringResource(if (application == MatchApplication.Replace) R.string.match_replace_hint else R.string.match_add_hint))
            TextButton(enabled = enabled && !analyzing, onClick = { session.reset(model) }) {
                Text(stringResource(R.string.match_remove), color = MaterialTheme.colorScheme.error)
            }
        }
        TextButton(enabled = enabled && current != null && reference.isNotEmpty() && !analyzing, onClick = {
            val input = current ?: return@TextButton
            val targets = reference
            val initial = model.state.grade
            val grade = if (application == MatchApplication.Replace && saved != null) saved.restored(initial) else initial
            val source = model.lookFrameSource(exact = true)
            val matchMode = mode
            analyzing = true
            failed = false
            result = null
            analysis = scope.launch {
                try {
                    val rendered = model.renderMatchFrame(input, grade, source?.source?.kind == MediaKind.Photo, source?.sourceMs ?: 0L)
                    val solved = withContext(Dispatchers.Default) {
                        val inputProfile = shotProfile(listOf(rendered.matchPixels()))
                        val targetProfile = shotProfile(targets.map(Bitmap::matchPixels))
                        if (inputProfile != null && targetProfile != null) solveShotMatch(inputProfile, targetProfile, matchMode) else null
                    }
                    if (model.state.selectedClip == selected?.id && model.state.grade == initial && model.lookFrameSource(exact = true) == source) {
                        result = solved
                        base = grade
                        failed = solved == null
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failed = true
                } finally {
                    analyzing = false
                }
            }
        }) { Text(stringResource(if (analyzing) R.string.match_analyzing else R.string.match_analyze)) }
        if (analyzing) TextButton(onClick = { analysis?.cancel() }) { Text(stringResource(R.string.cancel)) }
        if (failed) Text(stringResource(R.string.match_failed), color = MaterialTheme.colorScheme.error)
        val solved = result
        val original = base
        if (solved != null && original != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.match_confidence), Modifier.weight(1f))
                Text(stringResource(solved.confidence.label), color = when (solved.confidence) {
                    MatchConfidence.High -> MaterialTheme.colorScheme.primary
                    MatchConfidence.Medium -> MaterialTheme.colorScheme.tertiary
                    MatchConfidence.Low -> MaterialTheme.colorScheme.error
                })
            }
            solved.confidence.advice?.let { LayerNote(stringResource(it)) }
            GradeSlider(stringResource(R.string.look_intensity), strength, 0f..1f, GradeValueFormat.Percent, enabled,
                { strength = it }, {}, neutral = 1f)
            val matched = solved.applied(original, components, strength)
            val update = SavedMatch.capture(original, matched)
            val floor = if (saved != null && application == MatchApplication.Replace) saved.restored(state.grade) else state.grade
            val targetGrade = update.applied(floor)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (control in solved.adjustments.keys) {
                    val delta = matched[control] - original[control]
                    if (delta != 0f) Text(
                        stringResource(R.string.match_value, balanceRanges.entries.find { control in it.value }?.let {
                            stringResource(it.key.label) + " · " + stringResource(control.label)
                        } ?: stringResource(control.label), control.valueFormat.format(delta * control.displaySign)),
                        color = TextSecondary, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Row {
                TextButton(onClick = {
                    model.applyMatch(state.grade, targetGrade, SavedMatch.capture(floor, targetGrade))
                    application = MatchApplication.Replace
                }, enabled = enabled && components.isNotEmpty() && targetGrade != state.grade && matched != original) {
                    Text(stringResource(R.string.match_apply))
                }
            }
        }
    }
    if (chooseClip) {
        var draftId by session.draftId
        val clip = candidates.find { it.clip.id == draftId }?.clip
        val asset = clip?.assetId?.let(state.assets::get)
        var offset by session.draftOffset
        val scrub = !whole && asset != null && asset.type != TimelineMedia.Image
        val compact = LocalPhoneLandscape.current
        val preview by androidx.compose.runtime.key(clip?.id) {
            produceState<Pair<Long, Bitmap?>?>(null, clip, offset) {
                if (clip != null && asset != null) {
                    kotlinx.coroutines.delay(48)
                    val requested = offset
                    value = requested to model.matchClipFrames(clip, asset, false, clip.sourceTimeAt(requested)).firstOrNull()
                }
            }
        }
        val sample = preview?.second
        AlertDialog(onDismissRequest = { chooseClip = false },
            title = { Text(stringResource(R.string.match_choose)) },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    for (item in candidates) {
                        val candidate = item.clip
                        val media = state.assets[candidate.assetId] ?: continue
                        TextButton(modifier = Modifier.fillMaxWidth(), onClick = {
                            if (draftId != candidate.id) {
                                draftId = candidate.id
                                offset = candidate.durationMs / 2
                            }
                        }) {
                            Column(Modifier.weight(1f)) {
                                Text(media.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(editorTimecode(candidate.startMs, media.nominalFrameRate) + " – " +
                                    editorTimecode(candidate.endMs, media.nominalFrameRate),
                                    style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            }
                            if (candidate.id == draftId) Text("✓")
                        }
                    }
                    if (clip != null && asset != null) {
                        if (preview != null && sample == null) {
                            Text(stringResource(R.string.match_failed), color = MaterialTheme.colorScheme.error)
                        }
                        @Composable
                        fun FrameControls() {
                            if (!scrub || clip.durationMs <= 1) return
                            ReadoutSlider(R.string.match_frame, offset.toFloat(), 0f..(clip.durationMs - 1).toFloat(),
                                editorTimecode(clip.sourceTimeAt(offset), asset.exportFps), true,
                                { offset = it.toLong() }, {}, resetValue = (clip.durationMs / 2).toFloat())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                for (step in listOf(-1, 1)) {
                                    val next = steppedTimelineTime(offset, step, asset.exportFps, clip.durationMs)
                                    val label = stringResource(if (step < 0) R.string.workspace_previous_frame else R.string.workspace_next_frame)
                                    if (compact) {
                                        val icon = if (step < 0) WorkspaceGlyphKind.PreviousFrame else WorkspaceGlyphKind.NextFrame
                                        EditorIconButton(icon, label, next != offset) { offset = next }
                                    } else TextButton(enabled = next != offset, onClick = { offset = next }) { Text(label) }
                                }
                            }
                        }
                        if (compact && scrub) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                MatchThumbnail(sample, stringResource(R.string.match_reference), Modifier.weight(.8f))
                                Column(Modifier.weight(1.6f)) { FrameControls() }
                            }
                        } else {
                            MatchThumbnail(sample, stringResource(R.string.match_reference), Modifier.fillMaxWidth())
                            FrameControls()
                        }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { chooseClip = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(enabled = clip != null && sample != null && preview?.first == offset, onClick = {
                    referenceId = draftId
                    referenceOffset = offset
                    imported = null
                    mode = MatchMode.Shot
                    result = null
                    chooseClip = false
                }) { Text(stringResource(R.string.match_use)) }
            },
        )
    }
}

@Composable
private fun MatchThumbnail(bitmap: Bitmap?, title: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(106.dp).clip(RoundedCornerShape(8.dp)).background(Panel)) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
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
        fun drawFitted(image: androidx.compose.ui.graphics.ImageBitmap) {
            val scale = minOf(size.width / image.width, size.height / image.height)
            val frame = IntSize((scale * image.width).roundToInt(), (scale * image.height).roundToInt())
            val origin = androidx.compose.ui.unit.IntOffset(((size.width - frame.width) / 2).roundToInt(),
                ((size.height - frame.height) / 2).roundToInt())
            drawImage(image, dstOffset = origin, dstSize = frame)
        }
        val x = size.width * position
        clipRect(right = x) { drawFitted(currentImage) }
        clipRect(left = x) { drawFitted(referenceImage) }
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.4.dp.toPx())
    }
    GradeSlider(label, position, 0f..1f, GradeValueFormat.Percent, true, change, {}, neutral = .5f, showReadout = false)
}
