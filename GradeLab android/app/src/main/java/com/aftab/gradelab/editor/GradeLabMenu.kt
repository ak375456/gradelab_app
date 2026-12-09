package com.aftab.gradelab.editor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

private val MenuShape = RoundedCornerShape(16.dp)
private val MenuRowShape = RoundedCornerShape(10.dp)

@Composable
internal fun GradeLabMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.widthIn(min = 168.dp),
        offset = DpOffset(0.dp, 3.dp),
        scrollState = scrollState,
        shape = MenuShape,
        containerColor = Raised,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, Outline),
        content = content,
    )
}

@Composable
internal fun GradeLabMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    checked: Boolean? = null,
    destructive: Boolean = false,
) {
    val tint = if (destructive) Destructive else TextPrimary
    DropdownMenuItem(
        text = text,
        onClick = onClick,
        modifier = modifier.padding(horizontal = 5.dp).heightIn(min = 48.dp)
            .clip(MenuRowShape)
            .background(if (checked == true) Accent.copy(alpha = .14f) else Color.Transparent)
            .then(if (checked == null) Modifier else Modifier.semantics { selected = checked }),
        leadingIcon = leadingIcon,
        trailingIcon = if (checked != null) {
            {
                WorkspaceGlyph(WorkspaceGlyphKind.Check,
                    if (checked) Accent else Color.Transparent, Modifier.size(17.dp))
            }
        } else trailingIcon,
        enabled = enabled,
        colors = MenuDefaults.itemColors(
            textColor = tint,
            leadingIconColor = if (destructive) tint else TextSecondary,
            trailingIconColor = TextSecondary,
            disabledTextColor = TextSecondary.copy(alpha = .55f),
            disabledLeadingIconColor = TextSecondary.copy(alpha = .55f),
            disabledTrailingIconColor = TextSecondary.copy(alpha = .55f),
        ),
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
    )
}

@Composable
internal fun MenuAction(
    label: Int,
    glyph: WorkspaceGlyphKind,
    enabled: Boolean = true,
    destructive: Boolean = false,
    opensSubmenu: Boolean = false,
    value: String? = null,
    action: () -> Unit,
) {
    GradeLabMenuItem(
        text = { Text(stringResource(label), fontWeight = FontWeight.Medium) },
        leadingIcon = { WorkspaceGlyph(glyph, LocalContentColor.current, Modifier.size(18.dp)) },
        trailingIcon = if (opensSubmenu) {
            {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    value?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(17.dp))
                }
            }
        } else null,
        enabled = enabled,
        destructive = destructive,
        onClick = action,
    )
}

@Composable
internal fun GradeLabMenuDivider() {
    HorizontalDivider(Modifier.padding(horizontal = 13.dp, vertical = 4.dp), color = Outline)
}
