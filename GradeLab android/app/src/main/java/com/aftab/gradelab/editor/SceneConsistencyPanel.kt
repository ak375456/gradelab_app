package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import kotlinx.coroutines.*

internal fun GradeSettings.withoutSceneMatch() = copy(adjustmentLayers = adjustmentLayers.filterNot { it.scene })

@UnstableApi
@Composable
internal fun SceneConsistencyPanel(model: EditorModel, enabled: Boolean) {
    val state = model.state
    val timeline = state.timeline ?: return
    val selected = timeline.findClip(state.selectedClip ?: return)?.item ?: return
    val targets = remember(timeline, selected.clip.id) {
        timeline.editableColorClips().filter { it.clip.id != selected.clip.id &&
            it.clip.grade.withoutSceneMatch().adjustmentLayers.size < MaxAdjustmentLayers }
    }
    var review by remember(timeline) { mutableStateOf(emptyMap<String, ShotMatchResult>()) }
    var included by remember(timeline) { mutableStateOf(emptySet<String>()) }
    var strength by remember { mutableFloatStateOf(.75f) }
    var progress by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val sceneName = stringResource(R.string.scene_match_layer)
    fun title(item: PlacedClip) = "%.1fs  ·  %s".format(item.timeMs / 1000f, state.assets[item.clip.assetId]?.name.orEmpty())
    suspend fun measure(clip: VideoClip): ShotProfile? {
        val asset = state.assets[clip.assetId] ?: return null
        val frames = model.matchClipFrames(clip, asset, true, clip.startMs, fullFrame = true)
        return withContext(Dispatchers.Default) { shotProfile(frames.map { it.matchPixels() }) }
    }
    fun analyze() {
        message = null
        progress = 0
        job = scope.launch {
            try {
                val reference = measure(selected.clip)
                if (reference == null) {
                    message = context.getString(R.string.scene_unavailable)
                    return@launch
                }
                val results = mutableMapOf<String, ShotMatchResult>()
                for (shot in targets) {
                    ensureActive()
                    val clip = shot.clip
                    val profile = try { measure(clip.copy(grade = clip.grade.withoutSceneMatch())) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { null }
                    if (profile != null) results[clip.id] = solveShotMatch(profile, reference, MatchMode.Shot)
                    progress++
                }
                ensureActive()
                if (timeline != model.state.timeline || selected.clip.id != model.state.selectedClip) {
                    message = context.getString(R.string.scene_changed)
                    return@launch
                }
                review = results
                included = results.keys
                if (results.size != targets.size) message = context.getString(R.string.scene_skipped, targets.size - results.size)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = context.getString(R.string.scene_unavailable)
            } finally { job = null }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.scene_consistency), style = MaterialTheme.typography.titleSmall)
        Text("★  ${title(selected)}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        LayerNote(stringResource(R.string.scene_intro))
        when {
            job != null -> {
                LinearProgressIndicator(progress = { progress.toFloat() / targets.size.coerceAtLeast(1) }, Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.scene_progress, progress, targets.size), Modifier.weight(1f))
                    TextButton({ job?.cancel() }) { Text(stringResource(R.string.cancel)) }
                }
            }
            targets.isEmpty() -> LayerNote(stringResource(R.string.scene_empty))
            review.isEmpty() -> Button(onClick = { analyze() }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.scene_analyze, targets.size))
            }
            else -> {
                GradeSlider(stringResource(R.string.mask_strength), strength, 0f..1f, GradeValueFormat.Percent, enabled,
                    { strength = it }, {}, neutral = .75f)
                LayerNote(stringResource(R.string.scene_full_strength))
                targets.forEach { item ->
                    val id = item.clip.id
                    val match = review[id] ?: return@forEach
                    val adjustment = AdjustmentLayer.correction(sceneName, match, strength)
                    val checked = id in included
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(checked, enabled, Role.Switch) {
                        included = if (it) included + id else included - id
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title(item), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            LayerNote("%+.2f EV  ·  Temp %+.0f  ·  Sat %+.0f".format(adjustment.exposure, adjustment.temperature, adjustment.saturation))
                        }
                        Switch(checked, null, enabled = enabled)
                    }
                }
                LayerNote(stringResource(R.string.scene_note))
                Button(onClick = {
                    if (timeline != model.state.timeline || model.state.selectedClip != selected.clip.id) {
                        message = context.getString(R.string.scene_changed)
                    } else {
                        val updates = targets.filter { it.clip.id in included }.associate { item ->
                            val clip = item.clip
                            clip.id to clip.grade.withoutSceneMatch().adjustmentLayers +
                                AdjustmentLayer.correction(sceneName, review.getValue(clip.id), strength)
                        }
                        model.editLayers(updates)
                        model.commitGrade()
                        message = context.getString(R.string.scene_applied, updates.size)
                    }
                    review = emptyMap()
                }, enabled = enabled && included.isNotEmpty() && strength > 0f, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.scene_apply, included.size))
                }
                TextButton({ review = emptyMap(); message = null }) { Text(stringResource(R.string.scene_discard)) }
            }
        }
        message?.let { LayerNote(it) }
    }
}
