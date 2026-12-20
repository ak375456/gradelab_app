package com.aftab.gradelab.editor

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException

@Composable
internal fun VideoSourceInfo(
    asset: VideoAsset, toneMapped: Boolean, load: suspend (VideoAsset) -> VideoMetadata,
    decodeLog: Boolean = true, setDecodeLog: (Boolean) -> Unit = {}, close: () -> Unit,
) = key(asset.id) {
    val metadata by produceState<VideoMetadata?>(null, asset) {
        value = try {
            load(asset)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            VideoMetadata()
        }
    }
    SourceInfoDialog(R.string.workspace_source_info, close) {
        val info = metadata
        val size = asset.originalLogSize ?: ExportDimensions(asset.width, asset.height)
        val numbers = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 3 }
        val depth = info?.bitDepth?.let { stringResource(R.string.video_source_depth, it) }
        val codec = info?.codec ?: exportCodecLabel(asset.videoMime)
        val fps = asset.nominalFrameRate?.let { stringResource(R.string.export_fps_value, numbers.format(it)) }
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.export_dimensions, size.width, size.height),
                style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (label in listOfNotNull(fps, codec, depth)) {
                    Text(label, Modifier.background(Raised, RoundedCornerShape(6.dp)).padding(horizontal = 9.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelMedium)
                }
            }
            SelectionContainer {
                Text(asset.name, color = TextSecondary, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            }
            if (asset.originalLogSize != null) {
                Text(stringResource(R.string.apple_log_source_editing_size, asset.width, asset.height),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (info == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return@SourceInfoDialog
        }
        if (info.fileSize == null) Text(stringResource(R.string.video_source_missing), color = TextSecondary)
        val unknown = stringResource(R.string.photo_source_unknown)
        val log = asset.appleLog?.let { stringResource(it.label) }
        val bitrate = info.bitrate ?: asset.sourceBitrate?.toLong()
        val audio = info.audioTracks
        MetadataSection(R.string.video_source_media) {
            VideoDetail(WorkspaceGlyphKind.Timeline, R.string.clip_speed_duration, durationLabel(asset.durationMs))
            VideoDetail(WorkspaceGlyphKind.Speed, R.string.video_source_bitrate, bitrate?.let {
                stringResource(R.string.export_bitrate_value, numbers.format(it / 1_000_000.0))
            } ?: unknown)
            VideoDetail(WorkspaceGlyphKind.Folder, R.string.photo_source_file_size, info.fileSize?.let { Formatter.formatFileSize(LocalContext.current, it) } ?: unknown)
            VideoDetail(WorkspaceGlyphKind.Audio, R.string.clip_audio, when {
                audio != null && audio > 0 -> pluralStringResource(R.plurals.video_source_tracks, audio, audio)
                audio == null && asset.hasAudio -> stringResource(R.string.video_source_audio)
                else -> stringResource(R.string.photo_source_none)
            })
            VideoDetail(WorkspaceGlyphKind.Marker, R.string.video_source_created, info.created?.let {
                DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                    .withZone(ZoneId.systemDefault()).format(it)
            } ?: unknown, last = true)
        }
        asset.appleLog?.let { profile ->
            MetadataSection(profile.label) {
                TextSelector(listOf(true, false), decodeLog, {
                    stringResource(if (it) R.string.log_decode else R.string.log_original)
                }, enabled = true, choose = setDecodeLog)
                Text(stringResource(if (decodeLog) R.string.log_decode_detail else R.string.log_original_detail),
                    Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
                    color = if (decodeLog) TextSecondary else Accent)
            }
        }
        MetadataSection(R.string.color) {
            val profile = log ?: if (asset.videoColor.isHdr) stringResource(asset.videoColor.label)
                else listOfNotNull(info.dynamicRange, info.primaries).joinToString(" · ").ifBlank { unknown }
            VideoDetail(WorkspaceGlyphKind.Color, R.string.photo_source_profile, profile)
            VideoDetail(WorkspaceGlyphKind.Wheel, R.string.video_source_primaries, info.primaries ?: unknown)
            VideoDetail(WorkspaceGlyphKind.Curves, R.string.video_source_transfer, log ?: info.transfer ?: unknown)
            VideoDetail(WorkspaceGlyphKind.Warper, R.string.video_source_matrix, info.matrix ?: unknown)
            VideoDetail(WorkspaceGlyphKind.Copy, R.string.photo_source_depth, depth ?: unknown)
            VideoDetail(WorkspaceGlyphKind.Light, R.string.video_source_dynamic_range, info.dynamicRange ?: unknown, last = true)
            if (asset.videoColor.isHdr && toneMapped) Text(stringResource(R.string.video_preview_sdr),
                Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = Accent)
        }
    }
}

@Composable
private fun VideoDetail(icon: WorkspaceGlyphKind, label: Int, value: String, last: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
        val stacked = maxWidth < (270 * LocalDensity.current.fontScale).dp
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            WorkspaceGlyph(icon, TextSecondary, Modifier.size(17.dp))
            if (stacked) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(label), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
                    Text(value, style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                Text(stringResource(label), Modifier.weight(1f), color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
                Text(value, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
    if (!last) HorizontalDivider(Modifier.padding(start = 27.dp), color = Outline.copy(alpha = .5f))
}
