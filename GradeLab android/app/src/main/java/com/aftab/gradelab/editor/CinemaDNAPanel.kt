package com.aftab.gradelab.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class CinemaCandidate(
    val base: GradeSettings, val reference: Bitmap, val preview: Bitmap, val look: CinemaDNA,
)

@UnstableApi
@Composable
internal fun CinemaDNAPanel(model: EditorModel, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var candidate by remember { mutableStateOf<CinemaCandidate?>(null) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            failed = false
            job = scope.launch {
                val result = model.analyzeCinemaDNA(uri)
                candidate = result?.takeIf { model.state.grade == it.base }
                failed = candidate == null
                job = null
            }
        }
    }
    val grade = model.state.grade
    val applied = grade.cinemaDNA
    val pending = candidate?.takeIf { it.base == grade }
    LaunchedEffect(grade) { if (candidate?.base != grade) candidate = null }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ProPreviewNote(stringResource(R.string.cinema_dna))
        if (job != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.dna_loading), Modifier.weight(1f).padding(start = 8.dp))
                TextButton(onClick = { job?.cancel(); job = null }) { Text(stringResource(R.string.cancel)) }
            }
        } else if (pending != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CinemaTile(pending.preview, R.string.dna_preview, Modifier.weight(1f))
                CinemaTile(pending.reference, R.string.match_reference, Modifier.weight(1f))
            }
            CinemaPalette(pending.look)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { candidate = null }) { Text(stringResource(R.string.cancel)) }
                Button(onClick = {
                    if (model.state.grade == pending.base) model.setCinemaDNA(pending.look, commit = true)
                    candidate = null
                }, enabled = enabled) { Text(stringResource(R.string.dna_apply)) }
            }
        } else {
            if (applied != null) {
                CinemaPalette(applied)
                @Composable
                fun control(label: Int, value: Float, update: (Float) -> CinemaDNA) {
                    GradeSlider(stringResource(label), value, 0f..1f, GradeValueFormat.Percent, enabled,
                        { model.setCinemaDNA(update(it)) }, model::commitGrade)
                }
                control(R.string.dna_color, applied.color) { applied.copy(color = it) }
                control(R.string.contrast, applied.contrast) { applied.copy(contrast = it) }
                control(R.string.dna_atmosphere, applied.atmosphere) { applied.copy(atmosphere = it) }
                control(R.string.dna_skin, applied.protectSkin) { applied.copy(protectSkin = it) }
                Text(stringResource(R.string.dna_detail), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = enabled, onClick = { if (model.canSaveGradePreset()) saving = true }) {
                        Text(stringResource(R.string.dna_save))
                        ProBadge(Modifier.padding(start = 6.dp))
                    }
                    TextButton(enabled = enabled, onClick = { model.setCinemaDNA(null, commit = true) }) {
                        Text(stringResource(R.string.dna_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Text(stringResource(R.string.dna_intro), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
            Button(onClick = { picker.launch("image/*") }, enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black)) {
                Text(stringResource(R.string.dna_choose))
            }
            if (failed) Text(stringResource(R.string.dna_failed), color = MaterialTheme.colorScheme.error)
        }
    }
    if (saving) PresetNameDialog(null, { saving = false }) { name, favorite ->
        model.savePreset(name, favorite)
        saving = false
    }
}

@Composable
private fun CinemaTile(image: Bitmap, label: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(image.asImageBitmap(), null, Modifier.fillMaxWidth().height(100.dp)
            .clip(RoundedCornerShape(10.dp)).background(Color.Black))
        Text(stringResource(label), color = TextSecondary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun CinemaPalette(look: CinemaDNA) {
    Text(stringResource(R.string.dna_palette), color = TextSecondary, style = MaterialTheme.typography.labelMedium)
    Row(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(8.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        look.palette.forEach { rgb ->
            Box(Modifier.weight(1f).fillMaxHeight().background(Color(rgb or 0xff000000.toInt())))
        }
    }
}
