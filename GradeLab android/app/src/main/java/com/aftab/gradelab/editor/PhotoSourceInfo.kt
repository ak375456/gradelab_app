package com.aftab.gradelab.editor

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

@Composable
internal fun PhotoSourceInfo(source: EditorSource, size: ExportDimensions?, close: () -> Unit) {
    val result by produceState<Result<PhotoMetadata>?>(null, source.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { readPhotoMetadata(File(requireNotNull(source.uri.path))) }
        }
    }
    SourceInfoDialog(R.string.photo_source_title, close) {
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (size != null) Text(stringResource(R.string.export_dimensions, size.width, size.height),
                style = MaterialTheme.typography.headlineSmall)
            SelectionContainer {
                Text(source.name, color = TextSecondary, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        val loaded = result
        val details = loaded?.getOrNull()
        when {
            loaded == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            details != null -> PhotoDetails(details, size)
            else -> Text(stringResource(R.string.photo_source_unavailable), color = TextSecondary)
        }
    }
}

@Composable
internal fun SourceInfoDialog(@StringRes title: Int, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(Background).safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = close) { Text(stringResource(R.string.done)) }
            }
            HorizontalDivider(color = Outline)
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().weight(1f)
                .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun PhotoDetails(photo: PhotoMetadata, size: ExportDimensions?) {
    val context = LocalContext.current
    val unknown = stringResource(R.string.photo_source_unknown)
    val orientation = photo.orientation?.let { stringResource(PhotoOrientations[it - 1]) } ?: unknown
    val numbers = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    MetadataSection(R.string.photo_source_image) {
        if (size != null) DetailRow(R.string.photo_source_dimensions,
            stringResource(R.string.export_dimensions, size.width, size.height),
            stringResource(R.string.photo_source_megapixels, numbers.format(size.pixels / 1_000_000.0)))
        DetailRow(R.string.photo_source_format, photoFormat(photo.mime), photo.mime)
        DetailRow(R.string.photo_source_file_size, Formatter.formatFileSize(context, photo.fileBytes))
        DetailRow(R.string.photo_source_orientation, orientation,
            if (photo.containerOrientation) stringResource(R.string.photo_source_container_orientation)
            else photo.orientation?.let { stringResource(R.string.photo_source_exif_orientation, it) })
        val dpi = photo.dpi
        if (dpi != null) {
            val value = if (abs(dpi.first - dpi.second) < .5) stringResource(R.string.photo_source_dpi_one, numbers.format(dpi.first))
                else stringResource(R.string.photo_source_dpi_two, numbers.format(dpi.first), numbers.format(dpi.second))
            DetailRow(R.string.photo_source_dpi, value)
        }
        photo.captured?.let { DetailRow(R.string.photo_source_captured, formatCaptureDate(it)) }
    }
    MetadataSection(R.string.color) {
        val profile = when (photo.profile) {
            PhotoProfile.Icc -> photo.colorName ?: stringResource(R.string.photo_source_embedded)
            PhotoProfile.Tagged -> photo.colorName ?: stringResource(R.string.photo_source_tagged)
            PhotoProfile.Untagged -> stringResource(R.string.photo_source_untagged)
            PhotoProfile.Unknown -> photo.colorName ?: unknown
        }
        DetailRow(R.string.photo_source_profile, profile, when (photo.profile) {
            PhotoProfile.Icc -> stringResource(R.string.photo_source_icc_detail)
            PhotoProfile.Tagged -> stringResource(R.string.photo_source_tagged_detail)
            PhotoProfile.Untagged -> stringResource(R.string.photo_source_untagged_detail)
            PhotoProfile.Unknown -> null
        })
        DetailRow(R.string.photo_source_depth, photo.bitDepth?.let { stringResource(R.string.photo_source_depth_value, it) } ?: unknown)
        DetailRow(R.string.photo_source_model, photo.colorModel ?: unknown)
        DetailRow(R.string.photo_source_alpha, presence(photo.hasAlpha))
        DetailRow(R.string.photo_source_gainmap, presence(photo.gainMap),
            if (photo.gainMap) stringResource(R.string.photo_source_gainmap_detail) else null)
        DetailRow(R.string.photo_source_working_space, stringResource(R.string.photo_source_srgb))
    }
}

private val PhotoOrientations = listOf(
    R.string.photo_orientation_normal, R.string.photo_orientation_flip_x, R.string.photo_orientation_180,
    R.string.photo_orientation_flip_y, R.string.photo_orientation_transpose, R.string.photo_orientation_90,
    R.string.photo_orientation_transverse, R.string.photo_orientation_270,
)

private fun photoFormat(mime: String): String = when (mime) {
    "image/jpeg", "image/jpeg-r" -> "JPEG"
    "image/png" -> "PNG"
    "image/heif" -> "HEIF"
    "image/heic" -> "HEIC"
    "image/avif" -> "AVIF"
    "image/webp" -> "WebP"
    "image/x-adobe-dng" -> "DNG"
    else -> mime.substringAfter('/').uppercase()
}

private fun formatCaptureDate(original: String): String =
    runCatching {
        LocalDateTime.parse(original, DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss"))
            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
    }.getOrDefault(original)

@Composable
private fun presence(value: Boolean) = stringResource(if (value) R.string.photo_source_present else R.string.photo_source_none)

@Composable
internal fun MetadataSection(@StringRes title: Int, rows: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp), content = rows)
    }
}

@Composable
private fun DetailRow(@StringRes title: Int, value: String, detail: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(stringResource(title), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyLarge)
        if (detail != null) Text(detail, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}
