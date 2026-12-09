package com.aftab.gradelab.editor

import android.content.res.AssetManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextSecondary
import java.text.Collator
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class SoundEffect(
    val id: String, val title: String, val category: String, val pack: String, val resource: String, val duration: Double,
) {
    val path get() = "sound_effects/$resource"
}

internal fun readSoundEffects(assets: AssetManager): List<SoundEffect> {
    val catalog = assets.open("sound_effects/SoundEffects.json").bufferedReader().use { JSONObject(it.readText()) }
    require(catalog.getInt("version") == 1)
    val effects = catalog.getJSONArray("effects")
    return List(effects.length()) { index ->
        val effect = effects.getJSONObject(index)
        SoundEffect(effect.getString("id"), effect.getString("title"), effect.getString("category"),
            effect.getString("pack"), effect.getString("resource"), effect.getDouble("duration"))
    }
}

private class SoundPreviewPlayer(private val assets: AssetManager) {
    var active by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null

    fun toggle(effect: SoundEffect, failed: () -> Unit) {
        val alreadyPlaying = active == effect.id
        stop()
        if (alreadyPlaying) return
        val preview = MediaPlayer()
        player = preview
        try {
            assets.openFd(effect.path).use { data ->
                preview.setDataSource(data.fileDescriptor, data.startOffset, data.length)
            }
            preview.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            preview.setVolume(.75f, .75f)
            preview.setOnPreparedListener { if (player === it) it.start() }
            preview.setOnCompletionListener { if (player === it) stop() }
            preview.setOnErrorListener { source, _, _ ->
                if (player === source) { stop(); failed() }
                true
            }
            active = effect.id
            preview.prepareAsync()
        } catch (_: Exception) {
            stop()
            failed()
        }
    }

    fun stop() {
        val previous = player
        player = null
        active = null
        previous?.release()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SoundEffectBrowser(dismiss: () -> Unit, add: (SoundEffect) -> Unit) {
    val assets = LocalContext.current.assets
    val locale = LocalLocale.current.platformLocale
    val effects by produceState<List<SoundEffect>?>(null, assets) {
        value = withContext(Dispatchers.IO) { runCatching { readSoundEffects(assets) }.getOrDefault(emptyList()) }
    }
    val player = remember(assets) { SoundPreviewPlayer(assets) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(player, lifecycle) {
        val stop = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.stop() }
        lifecycle.addObserver(stop)
        onDispose { lifecycle.removeObserver(stop); player.stop() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var pack by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(pack, category) { player.stop(); failed = false }
    val catalog = effects.orEmpty()
    val packs = remember(catalog) { catalog.map { it.pack }.distinct().sorted() }
    val packEffects = remember(catalog, pack) { catalog.filter { pack == null || it.pack == pack } }
    val categories = remember(packEffects) { packEffects.map { it.category }.distinct().sorted() }
    val listed = remember(packEffects, category, query, locale) {
        val collator = Collator.getInstance(locale)
        val search = query.trim()
        packEffects.filter {
            (category == null || it.category == category) && (search.isEmpty() ||
                it.title.contains(search, true) || it.category.contains(search, true) ||
                it.pack.contains(search, true) || it.pack == "Sound Design Essentials" && "Cinematic".contains(search, true))
        }.sortedWith { first, second -> collator.compare(first.title, second.title) }
    }
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sound_effects), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) }
        }
        if (catalog.isNotEmpty()) Text(pluralStringResource(R.plurals.offline_sounds, catalog.size, catalog.size),
            Modifier.padding(start = 16.dp, bottom = 8.dp), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            label = { Text(stringResource(R.string.sound_search)) })
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf<String?>(null) + packs) { item ->
                val label = when (item) {
                    null -> stringResource(R.string.sound_all)
                    "Essential Effects" -> stringResource(R.string.sound_essentials)
                    "Sound Design Essentials" -> stringResource(R.string.sound_cinematic)
                    else -> item
                }
                FilterChip(item == pack, { pack = item; category = null }, label = { Text(label) })
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf<String?>(null) + categories) { item ->
                FilterChip(item == category, { category = item },
                    label = { Text(item ?: stringResource(R.string.sound_all)) })
            }
        }
        HorizontalDivider(color = Outline)
        if (failed) Text(stringResource(R.string.sound_preview_failed), Modifier.padding(16.dp), color = TextSecondary)
        if (listed.isEmpty()) Text(stringResource(when {
            effects == null -> R.string.sound_loading
            catalog.isEmpty() -> R.string.sound_unavailable
            else -> R.string.sound_no_results
        }), Modifier.padding(20.dp), color = TextSecondary)
        LazyColumn(
            Modifier.weight(1f, fill = false), contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(listed, key = { it.id }) { effect ->
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 54.dp).background(Panel, shape).border(1.dp, Outline, shape)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val playing = player.active == effect.id
                    val previewLabel = stringResource(if (playing) R.string.sound_stop else R.string.sound_preview, effect.title)
                    IconButton(onClick = { failed = false; player.toggle(effect) { failed = true } },
                        modifier = Modifier.semantics { contentDescription = previewLabel }) {
                        if (playing) WorkspaceGlyph(WorkspaceGlyphKind.Stop, Accent, Modifier.size(17.dp))
                        else Icon(Icons.Default.PlayArrow, null, Modifier.size(20.dp), tint = Accent)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(effect.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge)
                        val seconds = effect.duration.roundToInt()
                        val duration = when {
                            effect.duration < 1 -> stringResource(R.string.sound_short_duration)
                            seconds < 60 -> stringResource(R.string.sound_seconds, seconds)
                            else -> String.format(locale, "%d:%02d", seconds / 60, seconds % 60)
                        }
                        Text("${effect.category} · $duration", color = TextSecondary, style = MaterialTheme.typography.labelSmall)
                    }
                    EditorIconButton(WorkspaceGlyphKind.Plus, stringResource(R.string.sound_add, effect.title), true) {
                        player.stop()
                        add(effect)
                    }
                }
            }
        }
    }
}
