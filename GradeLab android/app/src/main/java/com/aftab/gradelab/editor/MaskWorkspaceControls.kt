package com.aftab.gradelab.editor

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.AccentContainer
import com.aftab.gradelab.ui.theme.Destructive
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

@Composable
internal fun MaskSectionTitle(@StringRes label: Int, vararg args: Any) {
    Text(stringResource(label, *args), color = TextSecondary,
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
}

@Composable
internal fun MaskHint(@StringRes label: Int) {
    Text(stringResource(label), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun MaskAction(
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    glyph: WorkspaceGlyphKind? = null,
    enabled: Boolean = true,
    active: Boolean? = null,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> TextSecondary.copy(alpha = .6f)
        destructive -> Destructive
        active == true -> Accent
        else -> TextPrimary
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 44.dp).then(
            if (active == null) Modifier else Modifier.semantics { selected = active },
        ),
        shape = RoundedCornerShape(12.dp),
        color = if (active == true) AccentContainer else Raised,
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (glyph != null) WorkspaceGlyph(glyph, tint, Modifier.size(17.dp))
            Text(stringResource(label), color = tint, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun MaskSidePicker(inverted: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Color(0xFF2B2C30))
            .padding(2.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (outside in listOf(false, true)) {
            val selected = inverted == outside
            Text(
                stringResource(if (outside) R.string.mask_outside else R.string.mask_inside),
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
                    .background(if (selected) Color(0xFF717378) else Color.Transparent)
                    .selectable(selected, enabled, role = Role.RadioButton, onClick = { onChange(outside) })
                    .padding(vertical = 10.dp),
                color = if (enabled) TextPrimary else TextSecondary,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
internal fun MaskValueSlider(
    @StringRes label: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    neutral: Float,
    enabled: Boolean,
    degrees: Boolean,
    onValue: (Float) -> Unit,
    onFinished: () -> Unit,
    keyframe: (@Composable () -> Unit)? = null,
) {
    val scale = if (degrees) 1f else 100f
    Column(Modifier.fillMaxWidth()) {
        GradeSlider(stringResource(label), value / scale, range.start / scale..range.endInclusive / scale,
            if (degrees) GradeValueFormat.Degrees else GradeValueFormat.Percent,
            enabled, { onValue(it * scale) }, onFinished, neutral = neutral / scale)
        keyframe?.invoke()
    }
}

