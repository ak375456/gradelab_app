package com.aftab.gradelab.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aftab.gradelab.R
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.purchases.ProGold
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

@Composable
internal fun ProBadge(modifier: Modifier = Modifier, onImage: Boolean = false) {
    if (ProBilling.get(LocalContext.current).hasPro) return
    val shape = RoundedCornerShape(50)
    Text("PRO", modifier.background(if (onImage) Background.copy(alpha = .92f) else ProGold.copy(alpha = .13f), shape)
        .border(1.dp, ProGold.copy(alpha = .45f), shape).padding(horizontal = 5.dp, vertical = 2.dp),
        color = ProGold, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold,
        letterSpacing = .5.sp, maxLines = 1)
}

@Composable
internal fun ProPreviewNote(feature: String) {
    if (ProBilling.get(LocalContext.current).hasPro) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProBadge()
        Text("Preview $feature freely · Pro to export", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ProCard(enabled: Boolean, onClick: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(ProGold.copy(alpha = .06f))
            .border(1.dp, ProGold.copy(alpha = .30f), shape)
            .clickable(enabled, onClickLabel = stringResource(R.string.pro_open), role = Role.Button, onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
internal fun HomeProBanner(enabled: Boolean, onClick: () -> Unit) {
    ProCard(enabled, onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            WorkspaceGlyph(WorkspaceGlyphKind.Effects, ProGold, Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.pro_home_title), color = TextPrimary,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.pro_home_detail), color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
            }
            WorkspaceGlyph(WorkspaceGlyphKind.Back, ProGold, Modifier.size(18.dp).rotate(180f))
        }
    }
}

@Composable
internal fun ProExportCard(
    features: Set<ProExportFeature>, enabled: Boolean, usage: ProEditUsage = ProEditUsage(), onClick: () -> Unit,
) {
    ProCard(enabled, onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(pluralStringResource(R.plurals.pro_export_count, features.size, features.size),
                Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold)
            Text("PRO", Modifier.background(ProGold, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp),
                color = Background, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
        if (usage.film.isEmpty()) {
            Text(pluralStringResource(R.plurals.pro_export_hint, features.size), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        for ((stock, textures) in usage.film) {
            RequirementRow("Film Lab · ${stock.title}", "Adds " + textures.joinToString { it.title })
        }
        if (usage.film.isNotEmpty()) {
            Text("The stock adds these even when Effects sliders are at zero. In Film Lab, tap “Remove Pro texture” to keep the color and fade for free.",
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        for (feature in features) {
            if (feature in usage.features && feature !in usage.direct) continue
            RequirementRow(feature.title, feature.freeAlternative)
        }
    }
}

@Composable
private fun RequirementRow(title: String, detail: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkspaceGlyph(WorkspaceGlyphKind.Lock, ProGold, Modifier.padding(top = 2.dp).size(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextPrimary, style = MaterialTheme.typography.titleSmall)
            Text(detail, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}
