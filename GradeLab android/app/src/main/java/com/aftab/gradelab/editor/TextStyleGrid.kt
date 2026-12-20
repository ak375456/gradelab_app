package com.aftab.gradelab.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val StyleSurface = Color(0xFF1F2022)
private val StyleSelection = Color(0xFF6FDAFF)
private val StyleShape = RoundedCornerShape(12.dp)
private val StyleGap = 10.dp

@Composable
internal fun rememberTextStylePreviews(fonts: TextFontLibrary): List<ImageBitmap> {
    val previews by produceState(emptyList<ImageBitmap>(), fonts) {
        value = withContext(Dispatchers.Default) {
            textPresets.map { preset ->
                ensureActive()
                renderTextStylePreview(preset, fonts).asImageBitmap()
            }
        }
    }
    return previews
}

@Composable
internal fun TextStyleGrid(
    previews: List<ImageBitmap>, layer: TextLayer, enabled: Boolean, onPreset: (TextPreset) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        val columns = ((maxWidth + StyleGap) / (64.dp + StyleGap)).toInt()
            .coerceIn(1, textPresets.size)
        val gridWidth = minOf(maxWidth, (84.dp + StyleGap) * columns - StyleGap)
        Column(Modifier.align(Alignment.TopCenter).width(gridWidth).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(StyleGap)) {
            for (first in textPresets.indices step columns) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(StyleGap)) {
                    for (index in first until minOf(first + columns, textPresets.size)) {
                        val preset = textPresets[index]
                        key(preset.title) {
                            val description = stringResource(preset.title)
                            val selected = layer.applying(preset.style) == layer
                            Box(Modifier.weight(1f).height(64.dp).clip(StyleShape).background(StyleSurface)
                                .border(2.dp, if (selected) StyleSelection else Color.Transparent, StyleShape)
                                .selectable(selected, enabled = enabled, role = Role.RadioButton) { onPreset(preset) }
                                .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
                                previews.getOrNull(index)?.let { preview ->
                                    Image(preview, contentDescription = null,
                                        Modifier.fillMaxSize().padding(4.dp).alpha(if (enabled) 1f else .48f),
                                        contentScale = ContentScale.Fit)
                                }
                            }
                        }
                    }
                    repeat((first + columns - textPresets.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

internal fun renderTextStylePreview(preset: TextPreset, fonts: TextFontLibrary): Bitmap {
    // Render the sample on the same fixed-ratio artboard as the iOS style tiles.
    val width = 228
    val height = 180
    val style = preset.style.copy(text = "Aa").with(TextField.Size, 66f)
        .with(TextField.Padding, 6f).with(TextField.Corner, 14f)
    val artwork = makeTextArtwork(TextArtworkStyle.from(style, TextPose()), fonts, width, height, width, unit = 1.5f)
    try {
        val scaleX = artwork.bitmap.width / artwork.width
        val scaleY = artwork.bitmap.height / artwork.height
        return createBitmap(width, height).also { bitmap ->
            Canvas(bitmap).drawBitmap(artwork.bitmap,
                width / 2f - artwork.pivotFrame.centerX() * scaleX,
                height / 2f - artwork.pivotFrame.centerY() * scaleY, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    } finally {
        artwork.bitmap.recycle()
    }
}
