package com.aftab.gradelab.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi

internal class TimelineMediaActions(
    val choose: (TimelineMedia, String?, Boolean) -> Unit,
    val sounds: () -> Unit,
)

@UnstableApi
@Composable
internal fun rememberTimelineMediaActions(model: EditorModel, snap: Boolean): TimelineMediaActions {
    val source = model.state.source?.uri
    var kind by rememberSaveable(source) { mutableStateOf<TimelineMedia?>(null) }
    var track by rememberSaveable(source) { mutableStateOf<String?>(null) }
    var time by rememberSaveable(source) { mutableLongStateOf(0) }
    var soundTime by rememberSaveable(source) { mutableLongStateOf(0) }
    var showSounds by rememberSaveable(source) { mutableStateOf(false) }
    val consume: (Uri?) -> Unit = { uri ->
        val type = kind
        if (uri != null && type != null) model.importTimelineAsset(uri, type, time, track)
        kind = null
        track = null
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), consume)
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), consume)
    fun targetTime(type: TimelineMedia): Long {
        model.holdTimelinePlayback()
        val state = model.state
        val timeline = state.timeline ?: return state.playheadMs
        if (type == TimelineMedia.Footage) {
            return state.selectedClip?.let(timeline::findClip)?.takeIf { it.track.id == MainTrackId }?.item?.endMs
                ?: timeline.footageDurationMs
        }
        return snapTimeline(state.playheadMs, 0, timeline.snapPoints(), if (snap) 180 else 0).timeMs
    }
    if (showSounds) {
        SoundEffectBrowser({ showSounds = false }) {
            showSounds = false
            model.addSoundEffect(it, soundTime)
        }
    }
    return TimelineMediaActions(
        choose = { type, trackId, fromFiles ->
            kind = type
            track = trackId
            time = targetTime(type)
            if (fromFiles || type == TimelineMedia.Audio) {
                documents.launch(arrayOf(when (type) {
                    TimelineMedia.Audio -> "audio/*"
                    TimelineMedia.Image -> "image/*"
                    else -> "video/*"
                }))
            } else {
                val requested = if (type == TimelineMedia.Image) ActivityResultContracts.PickVisualMedia.ImageOnly
                    else ActivityResultContracts.PickVisualMedia.VideoOnly
                photos.launch(PickVisualMediaRequest(requested))
            }
        },
        sounds = {
            soundTime = targetTime(TimelineMedia.Audio)
            showSounds = true
        },
    )
}
