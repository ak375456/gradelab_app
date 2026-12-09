package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.log10
import kotlin.math.roundToInt

@UnstableApi
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioWorkspace(model: EditorModel, media: TimelineMediaActions, showTracks: () -> Unit) {
    val state = model.state
    val timeline = state.timeline ?: return
    val selection = state.selectedClip?.let(timeline::findClip)
    val clip = selection?.item?.clip
    val asset = clip?.assetId?.let(state.assets::get)
    val available = state.ready && !state.importing && state.export == null
    val editable = available && clip != null && timeline.canEditClip(clip.id)
    val audible = clip?.let { asset?.let(it::hasSourceAudio) == true } == true
    DisposableEffect(clip?.id, audible) {
        model.monitorAudio(clip?.id?.takeIf { audible })
        onDispose { model.monitorAudio(null) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AudioAction(R.string.audio_sounds, WorkspaceGlyphKind.Audio, available) { media.sounds() }
            AudioAction(R.string.audio_files, WorkspaceGlyphKind.Folder, available) { media.choose(TimelineMedia.Audio, null, true) }
            val standalone = selection?.takeIf { it.track.kind == TimelineMedia.Audio }?.item?.clip
            if (standalone != null) {
                AudioAction(R.string.audio_beats, WorkspaceGlyphKind.Marker, editable && !model.detectingBeats) {
                    model.detectBeats(standalone.id)
                }
            }
            AudioAction(R.string.audio_tracks, WorkspaceGlyphKind.Timeline, true, showTracks)
        }
        when {
            clip == null -> Text(stringResource(R.string.audio_select_clip), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            !audible -> Text(stringResource(if (clip.audioSeparated) R.string.audio_detached else R.string.workspace_no_audio),
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            else -> {
                Text(requireNotNull(asset).name, color = TextSecondary, style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val voices = remember(timeline, state.assets, clip.id) {
                    timeline.trackRows().flatMap { it.items }.filter {
                        it.clip.id != clip.id && state.assets[it.clip.assetId]?.let(it.clip::hasSourceAudio) == true
                    }.map { it.clip.id to (state.assets[it.clip.assetId]?.name.orEmpty() + " · " + timelineClock(it.timeMs)) }
                }
                val analyzing = model.analyzingVoice
                val envelope = remember(timeline, clip.id, analyzing) { model.voiceEnvelope(clip.id) }
                ClipAudioEditor(clip, editable, voices, analyzing, envelope, selection.item.timeMs,
                    previewBasic = { model.previewClipAudio(clip.id, it) }) {
                    model.setClipAudio(clip.id, it)
                }
                ClipLevel(if (state.playing) model.audioPeak else 0f)
                if (selection.track.kind != TimelineMedia.Audio) {
                    AudioAction(R.string.timeline_separate_audio, WorkspaceGlyphKind.Split, editable) { model.separateAudio(clip.id) }
                }
            }
        }
    }
}

@Composable
private fun AudioAction(label: Int, glyph: WorkspaceGlyphKind, enabled: Boolean, action: () -> Unit) {
    TextButton(onClick = action, enabled = enabled) {
        WorkspaceGlyph(glyph, if (enabled) Accent else TextSecondary, Modifier.size(15.dp))
        Text(stringResource(label), Modifier.padding(start = 5.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipAudioEditor(
    clip: VideoClip, enabled: Boolean, voices: List<Pair<String, String>>, analyzing: Boolean,
    envelope: DuckingEnvelope?, startMs: Long, previewBasic: (ClipAudio) -> Unit, apply: (ClipAudio) -> Unit,
) {
    val audio = clip.audio
    val effects = audio.effects
    val edit: ((ClipAudioEffects) -> ClipAudioEffects) -> Unit = { change -> apply(audio.copy(effects = change(effects))) }
    key(clip.id) {
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp)) {
            AudioSwitch(R.string.audio_basic, R.string.audio_mute, audio.muted, enabled) { apply(audio.copy(muted = it)) }
            AudioSlider(R.string.clip_volume, audio.volume.toFloat(), 0f..100f, 100f, enabled, ::percent,
                preview = { previewBasic(audio.copy(volume = it.roundToInt())) }) {
                apply(audio.copy(volume = it.roundToInt()))
            }
            val locale = LocalLocale.current.platformLocale
            val center = stringResource(R.string.audio_balance_center)
            val left = stringResource(R.string.audio_balance_left_format)
            val right = stringResource(R.string.audio_balance_right_format)
            val panLabel: (Float) -> String = { value ->
                when {
                    value < -.5f -> String.format(locale, left, -value.roundToInt())
                    value > .5f -> String.format(locale, right, value.roundToInt())
                    else -> center
                }
            }
            AudioSlider(R.string.audio_pan, audio.balance.toFloat(), -100f..100f, 0f, enabled, panLabel,
                preview = { previewBasic(audio.copy(balance = it.roundToInt())) }) {
                apply(audio.copy(balance = it.roundToInt()))
            }
            val durationFormat = LocalDurationFormat.current
            val durationFps = LocalDurationFrameRate.current
            val fadeLabel: (Float) -> String = { durationFormat.format((it * 1000).roundToInt().toLong(), durationFps) }
            val fade = ClipAudio.maxFadeAt(clip.durationMs).toFloat() / 1000
            if (fade > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AudioSlider(R.string.audio_fade_in, audio.fadeInMs / 1000f, 0f..fade, 0f,
                        enabled, fadeLabel, Modifier.weight(1f),
                        preview = { previewBasic(audio.copy(fadeInMs = (it * 1000).roundToInt())) },
                    ) { apply(audio.copy(fadeInMs = (it * 1000).roundToInt())) }
                    AudioSlider(R.string.audio_fade_out, audio.fadeOutMs / 1000f, 0f..fade, 0f,
                        enabled, fadeLabel, Modifier.weight(1f),
                        preview = { previewBasic(audio.copy(fadeOutMs = (it * 1000).roundToInt())) },
                    ) { apply(audio.copy(fadeOutMs = (it * 1000).roundToInt())) }
                }
            }
        }

        val tone = effects.tone
        val tonePreset = AudioVoicePreset.entries.firstOrNull { it.tone == tone.copy(enabled = true) }
        val toneSummary = when {
            !tone.enabled -> stringResource(R.string.audio_off)
            tonePreset != null -> stringResource(tonePreset.label)
            else -> stringResource(R.string.audio_custom)
        }
        AudioSection(R.string.audio_tone, toneSummary, clip.id) {
            AudioSwitch(R.string.audio_tone, R.string.audio_enabled, tone.enabled, enabled) { value ->
                edit { it.copy(tone = tone.copy(enabled = value)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (preset in AudioVoicePreset.entries) {
                    TextButton(enabled = enabled, onClick = { edit { it.copy(tone = preset.tone) } }) {
                        Text(stringResource(preset.label), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            val toneEnabled = enabled && tone.enabled
            AudioSlider(R.string.audio_bass, tone.bass, -12f..12f, 0f, toneEnabled, ::db) { value ->
                edit { it.copy(tone = tone.copy(bass = value)) }
            }
            AudioSlider(R.string.audio_mid, tone.mid, -12f..12f, 0f, toneEnabled, ::db) { value ->
                edit { it.copy(tone = tone.copy(mid = value)) }
            }
            AudioSlider(R.string.audio_treble, tone.treble, -12f..12f, 0f, toneEnabled, ::db) { value ->
                edit { it.copy(tone = tone.copy(treble = value)) }
            }
            if (toneEnabled) AudioSection(R.string.audio_advanced, "", clip.id) {
                AudioSlider(R.string.audio_low_cut, tone.lowCut, 0f..500f, 0f, true, ::hertz) { value ->
                    edit { it.copy(tone = tone.copy(lowCut = value)) }
                }
                AudioSlider(R.string.audio_high_cut, tone.highCut, 1_000f..20_000f, 20_000f, true, ::hertz) { value ->
                    edit { it.copy(tone = tone.copy(highCut = value)) }
                }
            }
        }

        val comp = effects.compressor
        AudioSection(R.string.audio_compressor, onOff(comp.enabled), clip.id) {
            AudioSwitch(R.string.audio_compressor, R.string.audio_enabled, comp.enabled, enabled) { value ->
                edit { it.copy(compressor = comp.copy(enabled = value)) }
            }
            if (comp.enabled) {
                AudioSlider(R.string.audio_amount, comp.amount * 100, 0f..100f, 50f, enabled, ::percent) { value ->
                    edit { it.copy(compressor = comp.withAmount(value / 100)) }
                }
                AudioSection(R.string.audio_advanced, "", clip.id) {
                    AudioSlider(R.string.audio_threshold, comp.threshold, -60f..0f, -21f, enabled, ::db) { value -> edit { it.copy(compressor = comp.copy(threshold = value)) } }
                    AudioSlider(R.string.audio_ratio, comp.ratio, 1f..12f, 4.5f, enabled, { number(it) + ":1" }) { value -> edit { it.copy(compressor = comp.copy(ratio = value)) } }
                    AudioSlider(R.string.audio_attack, comp.attack, 1f..100f, 15f, enabled, ::milliseconds) { value -> edit { it.copy(compressor = comp.copy(attack = value)) } }
                    AudioSlider(R.string.audio_release, comp.release, 20f..1000f, 180f, enabled, ::milliseconds) { value -> edit { it.copy(compressor = comp.copy(release = value)) } }
                    AudioSlider(R.string.audio_makeup, comp.makeup, 0f..12f, 0f, enabled, ::db) { value -> edit { it.copy(compressor = comp.copy(makeup = value)) } }
                }
            }
        }

        val duck = effects.ducking
        AudioSection(R.string.audio_ducking, onOff(duck.enabled), clip.id) {
            AudioSwitch(R.string.audio_ducking, R.string.audio_enabled, duck.enabled, enabled) { value ->
                edit { it.copy(ducking = duck.copy(enabled = value)) }
            }
            if (duck.enabled) {
                val options = listOf(null to stringResource(R.string.audio_choose_voice)) + voices
                val selected = options.firstOrNull { it.first == duck.sourceId } ?: options.first()
                TextSelector(options, selected, { it.second }, enabled && voices.isNotEmpty()) { voice ->
                    edit { it.copy(ducking = duck.copy(sourceId = voice.first)) }
                }
                if (analyzing && duck.sourceId != null) Text(stringResource(R.string.audio_analyzing_voice),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                AudioSlider(R.string.audio_reduction, duck.reduction, 0f..30f, 12f, enabled, ::db) { value -> edit { it.copy(ducking = duck.copy(reduction = value)) } }
                AudioSlider(R.string.audio_lower_before, duck.attack, 20f..1000f, 150f, enabled, ::milliseconds) { value -> edit { it.copy(ducking = duck.copy(attack = value)) } }
                AudioSlider(R.string.audio_recover_after, duck.release, 100f..3000f, 600f, enabled, ::milliseconds) { value -> edit { it.copy(ducking = duck.copy(release = value)) } }
                AudioSlider(R.string.audio_voice_threshold, duck.threshold, -55f..-10f, -35f, enabled, ::db) { value -> edit { it.copy(ducking = duck.copy(threshold = value)) } }
                if (envelope != null) DuckingTrace(envelope, startMs, clip.durationMs)
            }
        }

        val echo = effects.echo
        val reverb = effects.reverb
        AudioSection(R.string.audio_space, onOff(echo.enabled || reverb.enabled), clip.id) {
            FlowRow {
                TextButton(enabled = enabled, onClick = { edit { it.copy(echo = AudioEcho(true, .3f, 100f, .15f), reverb = AudioReverb()) } }) { Text(stringResource(R.string.audio_slapback)) }
                TextButton(enabled = enabled, onClick = { edit { it.copy(echo = AudioEcho(), reverb = AudioReverb(true, .18f, .2f, .6f)) } }) { Text(stringResource(R.string.audio_room)) }
                TextButton(enabled = enabled, onClick = { edit { it.copy(echo = AudioEcho(), reverb = AudioReverb(true, .35f, .85f, .35f)) } }) { Text(stringResource(R.string.audio_hall)) }
                TextButton(enabled = enabled, onClick = { edit { it.copy(echo = AudioEcho(), reverb = AudioReverb()) } }) { Text(stringResource(R.string.reset)) }
            }
            AudioSwitch(R.string.audio_echo, R.string.audio_enabled, echo.enabled, enabled) { value -> edit { it.copy(echo = echo.copy(enabled = value)) } }
            if (echo.enabled) {
                AudioSlider(R.string.audio_mix, echo.mix * 100, 0f..80f, 25f, enabled, ::percent) { value -> edit { it.copy(echo = echo.copy(mix = value / 100)) } }
                AudioSlider(R.string.audio_delay, echo.time, 40f..1500f, 300f, enabled, ::milliseconds) { value -> edit { it.copy(echo = echo.copy(time = value)) } }
                AudioSlider(R.string.audio_feedback, echo.feedback * 100, 0f..80f, 35f, enabled, ::percent) { value -> edit { it.copy(echo = echo.copy(feedback = value / 100)) } }
            }
            AudioSwitch(R.string.audio_reverb, R.string.audio_enabled, reverb.enabled, enabled) { value -> edit { it.copy(reverb = reverb.copy(enabled = value)) } }
            if (reverb.enabled) {
                AudioSlider(R.string.audio_mix, reverb.mix * 100, 0f..80f, 20f, enabled, ::percent) { value -> edit { it.copy(reverb = reverb.copy(mix = value / 100)) } }
                AudioSlider(R.string.audio_room_size, reverb.size * 100, 0f..100f, 50f, enabled, ::percent) { value -> edit { it.copy(reverb = reverb.copy(size = value / 100)) } }
                AudioSlider(R.string.audio_damping, reverb.damping * 100, 0f..100f, 50f, enabled, ::percent) { value -> edit { it.copy(reverb = reverb.copy(damping = value / 100)) } }
            }
        }

        val texture = effects.texture
        AudioSection(R.string.audio_texture, onOff(texture.enabled), clip.id) {
            AudioSwitch(R.string.audio_texture, R.string.audio_enabled, texture.enabled, enabled) { value -> edit { it.copy(texture = texture.copy(enabled = value)) } }
            if (texture.enabled) {
                AudioSlider(R.string.audio_distortion, texture.distortion * 100, 0f..100f, 0f, enabled, ::percent) { value -> edit { it.copy(texture = texture.copy(distortion = value / 100)) } }
                AudioSlider(R.string.audio_bitcrush, texture.crush * 100, 0f..100f, 0f, enabled, ::percent) { value -> edit { it.copy(texture = texture.copy(crush = value / 100)) } }
            }
        }
    }
}

private val AudioVoicePreset.label: Int get() = when (this) {
    AudioVoicePreset.Flat -> R.string.audio_flat
    AudioVoicePreset.Warm -> R.string.audio_warm
    AudioVoicePreset.Telephone -> R.string.audio_telephone
    AudioVoicePreset.Muffled -> R.string.audio_muffled
    AudioVoicePreset.Bright -> R.string.audio_bright
}

@Composable
private fun AudioSection(title: Int, summary: String, clip: String, body: @Composable () -> Unit) {
    var open by rememberSaveable(clip) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp))) {
        Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).clickable(role = Role.Button) { open = !open }
            .semantics { stateDescription = summary }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            if (summary.isNotEmpty()) Text(summary, Modifier.padding(end = 7.dp), color = TextSecondary,
                style = MaterialTheme.typography.labelSmall)
            WorkspaceGlyph(if (open) WorkspaceGlyphKind.Minus else WorkspaceGlyphKind.ChevronDown, TextSecondary,
                Modifier.size(14.dp))
        }
        if (open) Column(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) { body() }
    }
}

@Composable
private fun AudioSwitch(title: Int, label: Int, checked: Boolean, enabled: Boolean, update: (Boolean) -> Unit) {
    val labelText = stringResource(label)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = update)
            .padding(start = 6.dp).semantics { contentDescription = labelText },
            verticalAlignment = Alignment.CenterVertically) {
            Text(labelText, Modifier.padding(end = 6.dp), color = TextSecondary, style = MaterialTheme.typography.labelSmall)
            Switch(checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

@Composable
private fun AudioSlider(
    label: Int, value: Float, range: ClosedFloatingPointRange<Float>, reset: Float, enabled: Boolean,
    format: (Float) -> String, modifier: Modifier = Modifier, preview: ((Float) -> Unit)? = null,
    apply: (Float) -> Unit,
) {
    var draft by remember(value) { mutableFloatStateOf(value.coerceIn(range)) }
    var editing by remember { mutableStateOf(false) }
    val title = stringResource(label)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = { editing = true }, enabled = enabled) {
                Text(format(draft), style = MaterialTheme.typography.labelSmall)
            }
        }
        EditorSlider(draft, { draft = it; preview?.invoke(it) }, range, Modifier.fillMaxWidth().semantics {
            contentDescription = title
            stateDescription = format(draft)
        }, enabled, onValueChangeFinished = { apply(draft) }, resetValue = reset)
    }
    if (editing) {
        var entry by remember { mutableStateOf(value.toString()) }
        val amount = entry.trim().replace(',', '.').toFloatOrNull()?.takeIf(Float::isFinite)
        AlertDialog(
            onDismissRequest = { editing = false }, title = { Text(title) },
            text = { OutlinedTextField(entry, { entry = it }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { TextButton(enabled = amount != null, onClick = {
                amount?.coerceIn(range)?.let(apply)
                editing = false
            }) { Text(stringResource(R.string.apply)) } },
            dismissButton = {
                TextButton(onClick = { apply(reset); editing = false }) { Text(stringResource(R.string.reset)) }
                TextButton(onClick = { editing = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun ClipLevel(peak: Float) {
    val db = if (peak > 0) 20 * log10(peak) else -60f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.audio_clip_level), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        Text(if (peak <= .001f) stringResource(R.string.audio_silent) else stringResource(R.string.audio_dbfs, db),
            color = if (peak > 1) Color(0xFFFF9289) else TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
    LinearProgressIndicator(progress = { ((db + 60) / 60).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(4.dp), color = if (peak > 1) Color(0xFFFF9289) else Accent)
}

@Composable
private fun DuckingTrace(envelope: DuckingEnvelope, start: Long, duration: Long) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(35.dp)) {
        val path = androidx.compose.ui.graphics.Path()
        for (step in 0..100) {
            val fraction = step / 100f
            val gain = envelope.gainAt(start + duration * fraction.toDouble()).toFloat()
            val x = size.width * fraction
            val y = size.height * (1f - gain * .9f)
            if (step == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Accent, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
    }
}

@Composable
private fun onOff(enabled: Boolean) = stringResource(if (enabled) R.string.audio_on else R.string.audio_off)

private fun number(value: Float) = String.format(Locale.getDefault(), "%.1f", value)
private fun percent(value: Float) = "${value.roundToInt()}%"
private fun db(value: Float) = "${number(value)} dB"
private fun milliseconds(value: Float) = "${value.roundToInt()} ms"
private fun hertz(value: Float) = "${value.roundToInt()} Hz"
