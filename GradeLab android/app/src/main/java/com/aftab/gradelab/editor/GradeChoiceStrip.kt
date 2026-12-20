package com.aftab.gradelab.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.aftab.gradelab.ui.theme.Raised
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import com.aftab.gradelab.ui.theme.Accent

@Composable
internal fun <T : Enum<T>> GradeChoiceStrip(
    options: List<T>,
    selected: T?,
    label: (T) -> Int,
    enabled: Boolean = true,
    icon: ((T) -> WorkspaceGlyphKind)? = null,
    animated: (T) -> Boolean = { false },
    choose: (T) -> Unit,
) {
    val measurer = rememberTextMeasurer(cacheSize = options.size)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (icon == null) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (option in options) key(option) {
            val active = selected == option
            val tint = when {
                !enabled -> TextSecondary.copy(alpha = .45f)
                active -> TextPrimary
                else -> TextSecondary
            }
            val shape = if (icon == null) CircleShape else RoundedCornerShape(12.dp)
            Column(
                Modifier.widthIn(min = if (icon == null) 48.dp else 58.dp).heightIn(min = 48.dp)
                    .clip(shape)
                    .then(if (active) Modifier.background(Raised) else Modifier)
                    .revealGradeChoice(active)
                    .selectable(selected = active, enabled = enabled, role = Role.Tab, onClick = { choose(option) })
                    .padding(horizontal = if (icon == null) 10.dp else 7.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                if (icon != null) {
                    Box {
                        WorkspaceGlyph(icon(option), tint, Modifier.size(19.dp))
                        if (animated(option)) Box(Modifier.align(Alignment.TopEnd).size(5.dp).background(Accent, CircleShape))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val title = stringResource(label(option))
                    val typography = if (icon == null) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium
                    val style = typography.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                    // Fractional letter spacing can round the last glyph beyond the
                    // intrinsic width at large font scales. Reserve a pixel on each side.
                    val measured = measurer.measure(title, style, maxLines = 1, softWrap = false)
                    val width = with(LocalDensity.current) { (measured.size.width + 2).toDp() }
                    Text(title, Modifier.width(width), color = tint, style = style, maxLines = 1)
                    if (isProChoice(option)) ProBadge()
                    if (icon == null && animated(option)) Box(Modifier.size(5.dp).background(Accent, CircleShape))
                }
            }
        }
    }
}

@Composable
internal fun Modifier.revealGradeChoice(selected: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    // A new translation can change the widths of all tabs before the selected one.
    val config = LocalConfiguration.current
    val layout = "${config.locales}:${config.screenWidthDp}:${config.fontScale}"
    var revealedLayout by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(selected, layout) {
        if (!selected) {
            revealedLayout = null
        } else if (revealedLayout != layout) {
            requester.bringIntoView()
            revealedLayout = layout
        }
    }
    return bringIntoViewRequester(requester)
}

internal val GradeTool.icon: WorkspaceGlyphKind
    get() = when (this) {
        GradeTool.Light -> WorkspaceGlyphKind.Light
        GradeTool.Balance -> WorkspaceGlyphKind.Color
        GradeTool.Color -> WorkspaceGlyphKind.Temperature
        GradeTool.Layers -> WorkspaceGlyphKind.Copy
        GradeTool.Scene -> WorkspaceGlyphKind.Compare
        GradeTool.FilmLab -> WorkspaceGlyphKind.Effects
        GradeTool.Skin -> WorkspaceGlyphKind.Eye
        GradeTool.Palette -> WorkspaceGlyphKind.Eyedropper
        GradeTool.CinemaDNA -> WorkspaceGlyphKind.Photo
        GradeTool.Curves -> WorkspaceGlyphKind.Curves
        GradeTool.Hsl -> WorkspaceGlyphKind.Hsl
        GradeTool.Warper -> WorkspaceGlyphKind.Warper
        GradeTool.Noise -> WorkspaceGlyphKind.Noise
        GradeTool.Relight -> WorkspaceGlyphKind.Light
        GradeTool.Wheels -> WorkspaceGlyphKind.Wheel
        GradeTool.Match -> WorkspaceGlyphKind.Compare
        GradeTool.Looks -> WorkspaceGlyphKind.Look
        GradeTool.Masks, GradeTool.Local -> WorkspaceGlyphKind.Mask
        GradeTool.Vignette -> WorkspaceGlyphKind.Vignette
        GradeTool.Effects -> WorkspaceGlyphKind.Effects
    }
