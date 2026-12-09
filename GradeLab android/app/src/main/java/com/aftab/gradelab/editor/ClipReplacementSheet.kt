package com.aftab.gradelab.editor

import android.view.LayoutInflater
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

internal fun ReplacementEdit.errorLabel(): Int? = when (this) {
    is ReplacementEdit.Ready -> null
    ReplacementEdit.Locked -> R.string.replacement_locked
    ReplacementEdit.Overlap -> R.string.replacement_overlap
    ReplacementEdit.Invalid -> R.string.replacement_invalid
}

@UnstableApi
@Composable
internal fun ClipReplacementSheet(
    model: EditorModel, draft: ClipReplacementDraft, timeline: VideoTimeline, assets: List<VideoAsset>,
    logImport: AppleLogImportProgress?,
) {
    val source = draft.source
    val asset = source?.asset
    var timing by rememberSaveable(draft.clipId) { mutableStateOf(ReplacementTiming.KeepDuration) }
    var offset by rememberSaveable(draft.clipId, asset?.id) { mutableLongStateOf(0L) }
    var useAudio by rememberSaveable(draft.clipId) {
        mutableStateOf(!draft.original.audioSeparated && draft.original.retimedAudio != RetimedAudio.Mute)
    }
    val edit = remember(timeline, draft.clipId, asset, timing, offset, useAudio) {
        asset?.let { timeline.prepareReplacement(draft.clipId, it, timing, offset, useAudio) }
    }
    val plan = (edit as? ReplacementEdit.Ready)?.plan
    val proxyIds = remember(timeline) {
        timeline.trackRows().flatMap { row -> row.items.mapNotNull { it.clip.retimedPicture?.assetId } }.toSet()
    }
    val library = assets.filter { draft.kind.acceptsReplacement(it) && it.id !in proxyIds }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(model::stageReplacementSource)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::stageReplacementSource)
    }
    val picker = if (draft.kind == TimelineMedia.Image) ActivityResultContracts.PickVisualMedia.ImageOnly
        else ActivityResultContracts.PickVisualMedia.VideoOnly
    val mime = when (draft.kind) {
        TimelineMedia.Image -> "image/*"
        TimelineMedia.Audio -> "audio/*"
        else -> "video/*"
    }

    Dialog(onDismissRequest = { if (!draft.busy) model.closeClipReplacement() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = !draft.busy)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val sheetHeight = maxHeight * .93f
            Surface(Modifier.widthIn(max = 600.dp).fillMaxWidth(.94f).heightIn(max = sheetHeight),
                shape = RoundedCornerShape(22.dp), color = Background) {
                Column {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp)) {
                        Text(stringResource(R.string.timeline_replace), style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(draft.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
                            Text(durationLabel(draft.original.durationMs), fontFamily = FontFamily.Monospace, color = TextSecondary)
                        }
                    }
                    HorizontalDivider(color = Outline)
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        if (draft.busy) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(Modifier.padding(3.dp).widthIn(max = 24.dp), strokeWidth = 2.dp)
                                Text(stringResource(when {
                                    logImport != null -> R.string.replacement_preparing_log
                                    draft.applying -> R.string.replacement_applying
                                    else -> R.string.opening_media
                                }), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        val error = draft.error ?: edit?.errorLabel()
                        if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium)
                        if (source != null && !draft.busy) {
                            Text(stringResource(R.string.replacement_preview), style = MaterialTheme.typography.titleSmall)
                            Text(source.asset.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextSecondary)
                            val still = source.asset.type == TimelineMedia.Image
                            val playbackStart = plan?.clip?.startMs ?: if (timing == ReplacementTiming.UseFullClip) 0 else offset
                            val playbackEnd = plan?.clip?.endMs ?: source.asset.durationMs
                            ReplacementPreview(model, source, playbackStart, playbackEnd, useAudio,
                                Modifier.fillMaxWidth().heightIn(max = minOf(sheetHeight * .36f, 236.dp)))
                            if (!still) {
                                val maximum = (source.asset.durationMs - source.asset.frameMs.coerceAtLeast(1)).coerceAtLeast(0)
                                val frame = source.asset.frameMs.coerceAtLeast(1)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.replacement_start_frame), Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleSmall)
                                    Text(editTime(playbackStart), fontFamily = FontFamily.Monospace, color = Accent)
                                }
                                val label = stringResource(R.string.replacement_start_frame)
                                if (maximum > 0 && timing == ReplacementTiming.KeepDuration) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        EditorIconButton(WorkspaceGlyphKind.PreviousFrame, stringResource(R.string.replacement_previous_frame), offset > 0) {
                                            offset = (offset - frame).coerceAtLeast(0)
                                        }
                                        Slider(offset.toFloat(), { offset = ((it / frame).toDouble().roundToLong() * frame).coerceIn(0L, maximum) },
                                            Modifier.weight(1f).semantics { contentDescription = label }, valueRange = 0f..maximum.toFloat())
                                        EditorIconButton(WorkspaceGlyphKind.NextFrame, stringResource(R.string.replacement_next_frame), offset < maximum) {
                                            offset = (offset + frame).coerceAtMost(maximum)
                                        }
                                    }
                                }
                                Text(stringResource(R.string.replacement_source_range, editTime(playbackStart), editTime(playbackEnd)),
                                    color = TextSecondary, style = MaterialTheme.typography.labelMedium)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ReplacementChoice(stringResource(R.string.replacement_keep_duration), durationLabel(draft.original.durationMs),
                                    still || timing == ReplacementTiming.KeepDuration, Modifier.weight(1f)) {
                                    timing = ReplacementTiming.KeepDuration
                                }
                                if (!still) ReplacementChoice(stringResource(R.string.replacement_full_clip),
                                    stringResource(R.string.replacement_from_start),
                                    timing == ReplacementTiming.UseFullClip, Modifier.weight(1f)) {
                                    timing = ReplacementTiming.UseFullClip
                                }
                            }
                            if (source.asset.hasAudio) {
                                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .toggleable(value = useAudio, role = Role.Switch, onValueChange = { useAudio = it })
                                    .padding(horizontal = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.replacement_audio), Modifier.weight(1f))
                                    Switch(useAudio, onCheckedChange = null)
                                }
                            }
                            if (plan != null) {
                                Text(stringResource(R.string.replacement_timing_summary, durationLabel(draft.original.durationMs),
                                    durationLabel(plan.clip.durationMs)), fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodyMedium)
                                if (plan.holdsLastFrame) Text(stringResource(
                                    if (draft.kind == TimelineMedia.Audio) R.string.replacement_silence else R.string.replacement_hold),
                                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                                if (plan.durationChange != 0L) {
                                    Text(stringResource(if (timeline.findClip(draft.clipId)?.track?.id == MainTrackId)
                                        R.string.replacement_ripple_main else R.string.replacement_ripple_track),
                                        color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                                }
                                if (plan.removedTransitions > 0) Text(pluralStringResource(R.plurals.replacement_removed_transitions,
                                    plan.removedTransitions, plan.removedTransitions), color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall)
                                if (draft.original.grade.cutout?.let { it.mode != CutoutMode.Chroma } == true ||
                                    draft.original.stabilization != null || draft.original.grade.relight.analysis != null) {
                                    Text(stringResource(R.string.replacement_redo_analysis), color = TextSecondary,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        if (!draft.busy) {
                            Text(stringResource(R.string.replacement_media), style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (draft.kind != TimelineMedia.Audio) TextButton(onClick = {
                                    photos.launch(PickVisualMediaRequest(picker))
                                }) { Text(stringResource(R.string.replacement_photos)) }
                                TextButton(onClick = { files.launch(arrayOf(mime)) }) { Text(stringResource(R.string.replacement_files)) }
                            }
                            library.forEach { item ->
                                ReplacementChoice(item.name, if (item.type == TimelineMedia.Image) null else durationLabel(item.durationMs),
                                    item.id == asset?.id, Modifier.fillMaxWidth()) { model.selectReplacementSource(item.id) }
                            }
                        }
                    }
                    HorizontalDivider(color = Outline)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            if (draft.busy) model.cancelReplacementPreparation() else model.closeClipReplacement()
                        }) { Text(stringResource(R.string.cancel)) }
                        Button(onClick = { model.applyClipReplacement(timing, offset, useAudio) },
                            enabled = plan != null && !draft.busy) { Text(stringResource(R.string.timeline_replace)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplacementChoice(title: String, detail: String?, active: Boolean, modifier: Modifier, select: () -> Unit) {
    val shape = RoundedCornerShape(11.dp)
    Column(modifier.heightIn(min = 52.dp).clip(shape).background(if (active) Accent.copy(alpha = .12f) else Panel)
        .border(1.dp, if (active) Accent.copy(alpha = .7f) else Outline, shape)
        .clickable(role = Role.RadioButton, onClick = select).semantics { selected = active }.padding(10.dp)) {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
            color = if (active) Accent else MaterialTheme.colorScheme.onSurface)
        if (detail != null) Text(detail, color = TextSecondary, style = MaterialTheme.typography.labelMedium)
    }
}

@UnstableApi
@Composable
private fun ReplacementPreview(
    model: EditorModel, source: ReplacementSource, from: Long, end: Long, audio: Boolean, modifier: Modifier,
) {
    val asset = source.asset
    val isPhoto = asset.type == TimelineMedia.Image
    val isAudio = asset.type == TimelineMedia.Audio
    val context = LocalContext.current
    var player by remember(source) { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember(source) { mutableStateOf(false) }
    var ready by remember(source) { mutableStateOf(false) }
    var failed by remember(source) { mutableStateOf(false) }
    DisposableEffect(context, source) {
        val preview = if (isPhoto) null else ExoPlayer.Builder(context).build()
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(value: Boolean) { playing = value }
            override fun onPlaybackStateChanged(value: Int) { ready = value == Player.STATE_READY || value == Player.STATE_ENDED }
            override fun onPlayerError(error: PlaybackException) { failed = true }
        }
        preview?.addListener(listener)
        preview?.setMediaItem(MediaItem.fromUri(source.uri), from)
        preview?.prepare()
        player = preview
        onDispose {
            preview?.removeListener(listener)
            preview?.release()
            player = null
        }
    }
    LaunchedEffect(player, audio) { player?.volume = if (audio) 1f else 0f }
    LaunchedEffect(player, from, end) {
        player?.pause()
        delay(40)
        player?.seekTo(from)
    }
    LaunchedEffect(player, playing, from, end) {
        val preview = player ?: return@LaunchedEffect
        if (!playing) return@LaunchedEffect
        while (preview.isPlaying) {
            if (preview.currentPosition >= end) {
                preview.pause()
                preview.seekTo(from)
                break
            }
            delay(35)
        }
    }
    if (!isAudio) Box(modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        if (isPhoto) {
            val bitmap by produceState<android.graphics.Bitmap?>(null, asset.id) { value = model.clipThumbnail(asset, 0) }
            bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
        } else {
            AndroidView(factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(R.layout.video_preview, null) as PlayerView).apply {
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 132.dp), update = { view -> view.player = player },
                onRelease = { it.player = null })
        }
    }
    if (failed) Text(stringResource(R.string.replacement_preview_failed), color = TextSecondary,
        style = MaterialTheme.typography.bodySmall)
    else if (!isPhoto) TextButton(enabled = ready, onClick = {
        player?.let {
            if (playing) it.pause()
            else {
                if (it.playbackState == Player.STATE_ENDED || it.currentPosition !in from until end) it.seekTo(from)
                it.play()
            }
        }
    }) { Text(stringResource(if (playing) R.string.replacement_pause_preview else R.string.replacement_play_preview)) }
}
