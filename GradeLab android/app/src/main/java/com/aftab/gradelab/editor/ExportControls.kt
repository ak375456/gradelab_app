package com.aftab.gradelab.editor

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@UnstableApi
@Composable
internal fun ExportDialog(
    state: ExportState,
    export: (ExportSettings) -> Unit,
    dismiss: () -> Unit,
    backToSettings: () -> Unit,
    saveCopy: (Uri?) -> Unit,
    share: (ExportState.Saved) -> Unit,
) {
    val formState = rememberSaveableStateHolder()
    var confirmClose by rememberSaveable { mutableStateOf(false) }
    val rendering = state as? ExportState.Rendering
    val saved = state as? ExportState.Saved
    val working = rendering != null || saved?.writingCopy == true
    val close = {
        if (saved != null && !saved.savedToFiles && !saved.savedToGallery && !saved.shared) confirmClose = true
        else dismiss()
    }
    val title = stringResource(when {
        saved != null -> R.string.export_complete
        (state as? ExportState.Configuring)?.kind == MediaKind.Photo ||
            rendering?.configuration?.kind == MediaKind.Photo -> R.string.export_photo_title
        else -> R.string.export_video_title
    })
    val document = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let { saveCopy(it) }
    }

    Dialog(
        onDismissRequest = { if (!working) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        DisposableEffect(view, working) {
            val original = view.keepScreenOn
            view.keepScreenOn = working
            onDispose { view.keepScreenOn = original }
        }
        Surface(Modifier.fillMaxSize(), color = Background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Box(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 12.dp)) {
                    Text(title, Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
                    TextButton(
                        enabled = saved?.writingCopy != true && rendering?.cancelling != true,
                        onClick = { if (rendering == null) close() else dismiss() },
                        modifier = Modifier.align(Alignment.CenterStart),
                    ) { Text(stringResource(if (rendering != null) R.string.cancel else R.string.export_close)) }
                }
                HorizontalDivider(color = Outline.copy(alpha = .45f))
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                            .padding(horizontal = 18.dp, vertical = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when (state) {
                            is ExportState.Configuring -> formState.SaveableStateProvider(state.id) {
                                if (state.kind == MediaKind.Photo) PhotoExportForm(state, export)
                                else VideoExportForm(state, export)
                            }
                            is ExportState.Rendering -> ExportProgressPage(state, dismiss)
                            is ExportState.Problem -> {
                                Text(stringResource(if (state.message == null) R.string.export_cancel_title else R.string.export_failed_title),
                                    style = MaterialTheme.typography.headlineSmall)
                                ExportNote(state.message ?: R.string.export_cancelled_detail)
                                PrimaryExportButton(if (state.configuration == null) R.string.done else R.string.export_back_settings,
                                    true, if (state.configuration == null) dismiss else backToSettings)
                            }
                            is ExportState.Saved -> ExportCompletePage(state, close, { saveCopy(null) }, {
                                document.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = state.type.mime
                                    putExtra(Intent.EXTRA_TITLE, state.name)
                                })
                            }, { share(state) })
                        }
                    }
                }
            }
        }
    }

    if (confirmClose) AlertDialog(onDismissRequest = { confirmClose = false },
        title = { Text(stringResource(R.string.export_close_unsaved)) },
        text = { ExportNote(R.string.export_close_unsaved_detail) },
        confirmButton = { TextButton(onClick = { confirmClose = false; dismiss() }) {
            Text(stringResource(R.string.export_close))
        } },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@UnstableApi
@Composable
private fun VideoExportForm(config: ExportState.Configuring, export: (ExportSettings) -> Unit) {
    val context = LocalContext.current
    var followsCanvas by rememberSaveable { mutableStateOf(config.exportFollowsCanvas) }
    var resolution by rememberSaveable { mutableStateOf(VideoResolution.Canvas) }
    var custom by rememberSaveable { mutableStateOf(config.original.longEdge.coerceIn(CustomExportEdge).toString()) }
    var rate by rememberSaveable { mutableStateOf(ExportFrameRate.Canvas) }
    var type by rememberSaveable { mutableStateOf(ExportFileType.Mov) }
    val initialColor = if (config.canKeepHdr) config.nativeColor else VideoColor.Sdr
    var color by rememberSaveable { mutableStateOf(initialColor) }
    var codec by rememberSaveable { mutableStateOf(VideoCodec.Hevc) }
    var quality by rememberSaveable { mutableStateOf(VideoQuality.Maximum) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var manually by rememberSaveable { mutableStateOf(false) }
    var bitrate by rememberSaveable { mutableStateOf("30") }
    var fastStart by rememberSaveable { mutableStateOf(false) }
    var check by rememberSaveable { mutableStateOf(0) }

    val softwareProRes = codec.isProRes
    val selectedType = if (softwareProRes) ExportFileType.Mov else type
    val codecs = VideoCodec.entries.filter { !it.isProRes || config.canWriteProRes }
    val size = (if (followsCanvas) VideoResolution.Canvas else resolution).dimensions(config.original, custom.toIntOrNull())
    val fps = if (followsCanvas) config.canvasFps else rate.fps ?: config.canvasFps
    val manual = if (manually && !softwareProRes) bitrate.toIntOrNull()?.takeIf { it in ManualBitrateMbps }?.times(1_000_000) else null
    val settings = size?.takeIf { softwareProRes || !manually || manual != null }?.let {
        ExportSettings.Video(it, quality, color, codec, selectedType, fps, manual, fastStart,
            customFrameRate = !followsCanvas && rate != ExportFrameRate.Canvas)
    }
    val capability by produceState<Int?>(null, settings, check) {
        value = null
        if (settings != null) {
            delay(175)
            value = withContext(Dispatchers.IO) {
                preflightVideoExport(context, settings, config.durationMs, config.hasAudio) ?: 0
            }
        }
    }

    ExportCard(R.string.export_source_section) {
        ExportValue(R.string.export_resolution, dimensionsLabel(config.sourceSize ?: config.original))
        config.editingCopySize?.let { ExportValue(R.string.apple_log_editing_resolution, dimensionsLabel(it)) }
        ExportValue(R.string.export_frame_rate, frameRateLabel(config.sourceFps ?: config.canvasFps))
        ExportValue(R.string.export_codec, config.sourceCodec ?: stringResource(R.string.export_codec_unknown))
        config.sourceLog?.let { ExportValue(R.string.export_source_profile, stringResource(it.label)) }
        config.sourceBitrate?.let { ExportValue(R.string.export_source_bitrate, bitrateLabel(it / 1_000_000.0)) }
    }
    ExportCard(R.string.export_output_section) {
        if (size != null) Text("${dimensionsLabel(size)} · ${frameRateLabel(fps)} · ${codec.title}",
            style = MaterialTheme.typography.bodyMedium)
        ExportSwitch(R.string.export_follow_canvas, followsCanvas, premium = config.original.longEdge > 1920) { followsCanvas = it }
        if (softwareProRes) ExportValue(R.string.export_format, selectedType.title)
        else ExportRow(R.string.export_format) {
            TextSelector(listOf(ExportFileType.Mov, ExportFileType.Mp4), selectedType, { it.title }, true) { type = it }
        }
        ExportRow(R.string.export_codec) {
            TextSelector(codecs, codec, { it.title }, true) {
                codec = it
                if (!it.supportsHdr || (!config.canKeepHdr && !it.isProRes)) color = VideoColor.Sdr
            }
        }
        ExportNote(codec.detail)
        if (softwareProRes) ExportNote(R.string.export_prores_render_note)
        if (config.canKeepHdr || (softwareProRes && config.nativeColor.isHdr)) ExportRow(R.string.export_color_range) {
            Selector(listOf(config.nativeColor, VideoColor.Sdr), color, { it.label }, true) {
                color = it
                if (it.isHdr && !codec.supportsHdr) codec = VideoCodec.Hevc
            }
        } else if (config.containsHdr) {
            ExportNote(if (config.nativeColor.isHdr) R.string.export_hdr_encoder_unavailable else R.string.export_hdr_mixed)
        }
        if (!followsCanvas) {
            ExportRow(R.string.export_resolution) {
                TextSelector(VideoResolution.entries, resolution, { stringResource(it.label) }, true,
                    premium = { (it.dimensions(config.original, custom.toIntOrNull())?.longEdge ?: 0) > 1920 }) { resolution = it }
            }
            if (resolution == VideoResolution.Custom) {
                ExportNumber(R.string.export_long_edge, custom, size == null) { custom = it }
            }
            ExportNote(R.string.export_size_hint)
            ExportRow(R.string.export_frame_rate) {
                TextSelector(ExportFrameRate.entries, rate,
                    { item -> item.fps?.let { frameRateLabel(it) } ?: stringResource(R.string.export_canvas_rate) },
                    true) { rate = it }
            }
            if (rate != ExportFrameRate.Canvas) ExportNote(R.string.export_fps_hint)
        }
        if (!softwareProRes) ExportRow(R.string.export_quality_section) {
            Selector(VideoQuality.entries, quality, { it.label }, !manually) { quality = it }
        }
        TextButton(onClick = { advanced = !advanced }) { Text(stringResource(R.string.export_advanced)) }
        if (advanced) {
            if (!softwareProRes) ExportSwitch(R.string.export_manual_bitrate, manually, premium = true) { manually = it }
            if (manually && !softwareProRes) {
                ExportNumber(R.string.export_bitrate_number, bitrate, manual == null) { bitrate = it }
                val value = bitrate.toIntOrNull()?.coerceIn(ManualBitrateMbps) ?: 30
                ReadoutSlider(R.string.export_bitrate_number, value.toFloat(),
                    ManualBitrateMbps.first.toFloat()..ManualBitrateMbps.last.toFloat(),
                    bitrateLabel(value.toDouble()), true, { bitrate = it.roundToInt().toString() }, {}, resetValue = 30f)
            }
            ExportSwitch(R.string.export_fast_start, fastStart) { fastStart = it }
        }
        val spec = listOfNotNull(stringResource(color.label),
            if (color.isHdr || softwareProRes) stringResource(R.string.export_bit_depth_ten) else null,
            if (softwareProRes) stringResource(R.string.export_chroma_422) else null,
            if (config.hasAudio) stringResource(R.string.export_audio_summary) else null)
        Text(spec.joinToString(" · "), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
    if (settings != null) {
        ExportCard(R.string.export_estimated_size, Formatter.formatShortFileSize(context,
            settings.estimateBytes(config.durationMs, config.hasAudio))) {
            Text(stringResource(R.string.export_estimate_note, durationLabel(config.durationMs)), color = TextSecondary,
                style = MaterialTheme.typography.bodySmall)
        }
        when (val issue = capability) {
            null -> ExportNote(R.string.export_encoder_checking)
            0 -> ExportNote(R.string.export_encoder_ready)
            else -> {
                Text(stringResource(issue), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { check++ }) { Text(stringResource(R.string.export_retry)) }
            }
        }
    }
    ExportAction(config, settings, capability == 0, export)
}

private enum class PhotoBackground(val label: Int) {
    White(R.string.export_photo_white), Black(R.string.export_photo_black), Custom(R.string.export_size_custom),
}

@Composable
private fun PhotoExportForm(config: ExportState.Configuring, export: (ExportSettings) -> Unit) {
    val available = if (config.canWriteHeic) listOf(ExportFileType.Jpeg, ExportFileType.Heic, ExportFileType.Png)
        else listOf(ExportFileType.Jpeg, ExportFileType.Png)
    var type by rememberSaveable { mutableStateOf(photoOutputType(config.photoMime, config.canWriteHeic)) }
    var quality by rememberSaveable { mutableStateOf(ExportSettings.Photo.DefaultQuality) }
    var background by rememberSaveable { mutableStateOf("FFFFFF") }
    var custom by rememberSaveable { mutableStateOf(false) }
    var sizeIndex by rememberSaveable { mutableStateOf(0) }
    val sizes = config.photoSizes
    val size = sizes.getOrNull(sizeIndex) ?: sizes.firstOrNull()
    val backgroundColor = background.takeIf { it.length == 6 }?.toIntOrNull(16)?.or(0xff000000.toInt())
    val valid = size != null && (!config.hasAlpha || type == ExportFileType.Png || backgroundColor != null)

    ExportCard(R.string.export_output_section) {
        if (size != null) ExportValue(R.string.export_resolution, dimensionsLabel(size))
        ExportValue(R.string.export_output_space, stringResource(VideoColor.Sdr.label))
        if (size == null) ExportNote(R.string.photo_too_large)
        else if (config.original !in sizes) ExportNote(R.string.export_photo_limit)
        if (size != null && sizes.size > 1) {
            TextSelector(sizes, size, {
                if (it == config.original) stringResource(R.string.export_photo_original) else dimensionsLabel(it)
            }, true) { sizeIndex = sizes.indexOf(it) }
        }
        ExportRow(R.string.export_format) {
            TextSelector(available, type, { it.title }, true) { type = it }
        }
        ExportNote(when (type) {
            ExportFileType.Jpeg -> R.string.export_photo_jpeg_detail
            ExportFileType.Heic -> R.string.export_photo_heic_detail
            else -> R.string.export_photo_png_detail
        })
        if (type != ExportFileType.Png) {
            val range = ExportSettings.Photo.QualityRange
            ReadoutSlider(R.string.export_image_quality, quality.toFloat(), range.first.toFloat()..range.last.toFloat(),
                stringResource(R.string.intensity_percent, quality), true, { quality = it.roundToInt() }, {},
                resetValue = ExportSettings.Photo.DefaultQuality.toFloat())
        }
        if (config.hasAlpha) {
            if (type == ExportFileType.Png) ExportNote(R.string.export_photo_transparency)
            else {
                Text(stringResource(R.string.export_photo_flatten), style = MaterialTheme.typography.labelLarge)
                val choice = if (custom) PhotoBackground.Custom else if (background == "000000") PhotoBackground.Black
                    else PhotoBackground.White
                GradeChoiceStrip(PhotoBackground.entries, choice, { it.label }, true) { selection ->
                    custom = selection == PhotoBackground.Custom
                    if (!custom) background = if (selection == PhotoBackground.Black) "000000" else "FFFFFF"
                }
                if (custom) OutlinedTextField(background, { background = it.take(6) },
                    label = { Text(stringResource(R.string.export_photo_custom_color)) }, prefix = { Text("#") },
                    isError = !valid, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (!valid) ExportNote(R.string.export_photo_malformed_hex)
            }
        }
    }
    val settings = size?.let { ExportSettings.Photo(it, quality, type, backgroundColor ?: -1) }
    ExportAction(config, settings, valid, export)
}

@Composable
private fun ExportAction(
    config: ExportState.Configuring,
    settings: ExportSettings?,
    valid: Boolean,
    export: (ExportSettings) -> Unit,
) {
    val billing = ProBilling.get(LocalContext.current)
    val features = if (settings == null || billing.hasPro) emptySet() else proExportFeatures(settings, config)
    val enabled = valid && settings != null
    val requirement = features.paywallMessage()?.localized(androidx.compose.ui.platform.LocalContext.current)
    if (requirement != null) {
        ProExportCard(features, enabled, config.usage) { billing.requirePro(requirement) }
    }
    val label = when {
        enabled && requirement != null -> R.string.pro_unlock_export
        config.kind == MediaKind.Photo -> R.string.export_photo_title
        else -> R.string.export_video_title
    }
    PrimaryExportButton(label, enabled) {
        if (requirement == null || billing.requirePro(requirement)) settings?.let(export)
    }
}

@Composable
private fun ExportProgressPage(state: ExportState.Rendering, cancel: () -> Unit) {
    val progress = state.progress
    val fraction = (progress ?: 0) / 100f
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
            if (progress == null || state.cancelling) CircularProgressIndicator(Modifier.fillMaxSize())
            else {
                CircularProgressIndicator({ fraction }, Modifier.fillMaxSize())
                Text(stringResource(R.string.intensity_percent, progress), style = MaterialTheme.typography.titleMedium)
            }
        }
        Text(stringResource(when {
            state.cancelling -> R.string.export_cancelling
            state.depthPaused -> R.string.relight_export_paused
            state.preparingDepth -> R.string.relight_export_preparing
            progress == null -> R.string.export_preparing
            progress >= 99 -> R.string.saving_export
            state.configuration?.kind == MediaKind.Photo -> R.string.exporting_photo
            else -> R.string.exporting
        }), style = MaterialTheme.typography.headlineSmall)
        state.settings?.let {
            val details = when (it) {
                is ExportSettings.Video -> "${dimensionsLabel(it.size)} · ${frameRateLabel(it.fps)} · ${it.codec.title}"
                is ExportSettings.Photo -> "${dimensionsLabel(it.size)} · ${it.type.title}"
            }
            Text(details, color = TextSecondary)
        }
        if (progress != null && progress in 5..95 && !state.cancelling && !state.preparingDepth) {
            val elapsed = SystemClock.elapsedRealtime() - state.startedAt
            if (elapsed >= 2_000) Text(stringResource(R.string.export_remain, editTime(
                (elapsed * (100 - progress) / progress).coerceAtLeast(1000))), color = TextSecondary)
        }
        OutlinedButton(onClick = cancel, enabled = !state.cancelling) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable
private fun ExportCompletePage(state: ExportState.Saved, close: () -> Unit, gallery: () -> Unit, files: () -> Unit, share: () -> Unit) {
    val context = LocalContext.current
    ExportCard(R.string.export_format_information) {
        state.dimensions?.let { ExportValue(R.string.export_resolution, dimensionsLabel(it)) }
        state.measuredFps?.let { ExportValue(R.string.export_frame_rate, frameRateLabel(it)) }
        ExportValue(R.string.export_format, state.type.title)
        state.codec?.let { ExportValue(R.string.export_codec, it) }
        if (state.kind == MediaKind.Video) ExportValue(R.string.export_color_range, stringResource(state.videoColor.label))
        ExportValue(R.string.export_file_size, Formatter.formatShortFileSize(context, state.bytes))
        if (state.dimensions != null && state.requestedSize != null && state.dimensions != state.requestedSize) {
            Text(stringResource(R.string.export_resolution_adjusted, dimensionsLabel(state.requestedSize)),
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (state.writingCopy) ExportNote(R.string.saving_export)
    state.message?.let { ExportNote(it) }
    PrimaryExportButton(if (state.savedToFiles) R.string.export_save_another else R.string.export_save_files, !state.writingCopy, files)
    OutlinedButton(onClick = gallery, enabled = !state.writingCopy && !state.savedToGallery, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (state.savedToGallery) R.string.export_saved_gallery else R.string.export_save_gallery))
    }
    OutlinedButton(onClick = share, enabled = !state.writingCopy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.share_export))
    }
    TextButton(onClick = close, enabled = !state.writingCopy, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.done))
    }
}

@Composable
private fun ExportCard(title: Int, vararg arguments: Any, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(stringResource(title, *arguments), style = MaterialTheme.typography.titleMedium)
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun ExportValue(label: Int, value: String) = ExportRow(label) {
    Text(value, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ExportRow(label: Int, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        Box(Modifier.widthIn(max = 180.dp), contentAlignment = Alignment.CenterEnd) { control() }
    }
}

@Composable
private fun ExportSwitch(label: Int, value: Boolean, premium: Boolean = false, change: (Boolean) -> Unit) = ExportRow(label) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (premium) ProBadge()
        Switch(value, change)
    }
}

@Composable
private fun ExportNumber(label: Int, text: String, invalid: Boolean, change: (String) -> Unit) {
    OutlinedTextField(text, { change(it.filter(Char::isDigit).take(5)) },
        label = { Text(stringResource(label)) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = invalid,
        modifier = Modifier.fillMaxWidth())
}

@Composable
private fun ExportNote(message: Int) {
    Text(stringResource(message), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun PrimaryExportButton(label: Int, enabled: Boolean, action: () -> Unit) {
    Button(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(label))
    }
}

@Composable
private fun dimensionsLabel(size: ExportDimensions): String =
    stringResource(R.string.export_dimensions, size.width, size.height)

@Composable
private fun frameRateLabel(fps: Double): String = stringResource(R.string.export_fps_value, exportNumber(fps))

@Composable
private fun bitrateLabel(mbps: Double): String = stringResource(R.string.export_bitrate_value, exportNumber(mbps))

private fun exportNumber(number: Double): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(number)
