package com.aftab.gradelab.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TitleDialog(
    clip: VideoClip,
    frameMs: Long,
    playheadMs: Long?,
    dismiss: () -> Unit,
    apply: (ClipTitle?) -> Unit,
) {
    val title = clip.title
    val duration = clip.durationMs
    val minimum = (frameMs / clip.playbackRate).roundToLong().coerceIn(1, duration)
    val savedStart = title?.let {
        clip.timelineOffsetAt((if (clip.reversed) it.endMs else it.startMs) - clip.startMs).coerceIn(0, duration)
    } ?: 0
    val savedEnd = title?.let {
        clip.timelineOffsetAt((if (clip.reversed) it.startMs else it.endMs) - clip.startMs).coerceIn(0, duration)
    } ?: 0
    val savedVisible = savedEnd - savedStart >= minimum
    val initialStart = if (savedVisible) savedStart else (playheadMs ?: 0).coerceIn(0, duration - minimum)
    val initialEnd = if (savedVisible) savedEnd else (initialStart + maxOf(3_000L, minimum)).coerceAtMost(duration)
    var text by rememberSaveable(clip.id) { mutableStateOf(title?.text.orEmpty()) }
    var placement by rememberSaveable(clip.id) { mutableStateOf(title?.placement ?: TitlePlacement.Bottom) }
    var size by rememberSaveable(clip.id) { mutableFloatStateOf((title?.size ?: ClipTitle.DefaultSize).toFloat()) }
    var start by rememberSaveable(clip.id) { mutableFloatStateOf(initialStart.toFloat()) }
    var end by rememberSaveable(clip.id) { mutableFloatStateOf(initialEnd.toFloat()) }
    var timingEdited by rememberSaveable(clip.id) { mutableStateOf(false) }
    val first = clip.sourceBoundaryAt(start.roundToLong())
    val last = clip.sourceBoundaryAt(end.roundToLong())
    val replacement = ClipTitle(
        text.trim(),
        if (!timingEdited && title != null) title.startMs else minOf(first, last),
        if (!timingEdited && title != null) title.endMs else maxOf(first, last),
        placement, size.roundToInt(),
    )
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(ClipTitle.MaxLength) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.title_text)) },
                    maxLines = 3,
                )
                Selector(TitlePlacement.entries, placement, { it.label }, true) { placement = it }
                val sizeLabel = stringResource(R.string.title_size)
                AuthoringReadout(sizeLabel, stringResource(R.string.intensity_percent, size.roundToInt()))
                EditorSlider(
                    value = size,
                    onValueChange = { size = it },
                    valueRange = ClipTitle.MinSize.toFloat()..ClipTitle.MaxSize.toFloat(),
                    modifier = Modifier.semantics { contentDescription = sizeLabel },
                    resetValue = ClipTitle.DefaultSize.toFloat(),
                )
                AuthoringReadout(stringResource(R.string.trim_in), editTime(start.roundToLong()))
                AuthoringReadout(stringResource(R.string.trim_out), editTime(end.roundToLong()))
                EditorRangeSlider(
                    value = start..end,
                    valueRange = 0f..duration.toFloat(),
                    enabled = duration > minimum,
                    onValueChange = { range ->
                        if (range.endInclusive - range.start >= minimum) {
                            start = range.start
                            end = range.endInclusive
                            timingEdited = true
                        }
                    },
                )
                if (title != null && !savedVisible && !timingEdited) {
                    Text(stringResource(R.string.title_outside_trim), color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall)
                }
                if (title != null) {
                    TextButton(onClick = {
                        val at = (playheadMs ?: 0).coerceIn(0, duration - minimum)
                        start = at.toFloat()
                        end = (at + (title.endMs - title.startMs).coerceAtLeast(minimum)).coerceAtMost(duration).toFloat()
                        timingEdited = true
                    }) { Text(stringResource(R.string.place_title_at_playhead)) }
                    RemovalTextButton(onClick = { apply(null) }) { Text(stringResource(R.string.remove_title)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = replacement.text.isNotBlank() && replacement.endMs > replacement.startMs &&
                    (!timingEdited || replacement.endMs - replacement.startMs >= minimum) && replacement != title,
                onClick = { apply(replacement) },
            ) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun AuthoringReadout(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f))
        Text(value, color = Accent, fontFamily = FontFamily.Monospace)
    }
}
