package com.aftab.gradelab.editor

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.purchases.ProBilling
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keep the captured grade and prepared file in the editor across picker/configuration changes. */
@UnstableApi
internal class CubeExportSession(val snapshot: GradeSettings, private val scope: CoroutineScope) {
    var size by mutableIntStateOf(33)
    var includeLook by mutableStateOf(true)
    var pending by mutableStateOf<ByteArray?>(null)
    var picking by mutableStateOf(false)
    var busy by mutableIntStateOf(0)
    var error by mutableIntStateOf(0)

    fun perform(status: Int, action: suspend () -> Unit) {
        busy = status
        error = 0
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: CubeExporter.MissingLook) {
                error = R.string.cube_missing
            } catch (_: Exception) {
                error = R.string.cube_failed
            } finally {
                busy = 0
            }
        }
    }
}

@UnstableApi
@Composable
internal fun CubeExportDialog(session: CubeExportSession, looks: LookLibrary, video: Boolean, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val billing = ProBilling.get(context)
    val snapshot = session.snapshot
    val grade = snapshot.cubeGrade(session.includeLook)
    val features = if (billing.hasPro) emptySet() else proGradeFeatures(grade)
    val requirement = features.paywallMessage()?.localized(androidx.compose.ui.platform.LocalContext.current)
    val enabled = session.busy == 0 && session.pending == null
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        session.picking = false
        val file = session.pending
        session.pending = null
        val currentRequirement = proGradeRequirement(grade)?.localized(context)
        if (uri != null && file != null && (currentRequirement == null || billing.requirePro(currentRequirement))) {
            session.perform(R.string.cube_saving) {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(file) }
                }
                Toast.makeText(context, R.string.cube_saved, Toast.LENGTH_SHORT).show()
                close()
            }
        }
    }
    LaunchedEffect(session.pending) {
        if (session.pending != null && !session.picking) {
            session.picking = true
            try {
                picker.launch("GradeLab-${session.size}.cube")
            } catch (_: android.content.ActivityNotFoundException) {
                session.picking = false
                session.pending = null
                session.error = R.string.cube_failed
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (enabled) close() },
        title = { Text(stringResource(R.string.cube_export)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.cube_format), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(if (video) R.string.cube_video else R.string.cube_photo))
                Text(stringResource(R.string.cube_grid), style = MaterialTheme.typography.labelLarge)
                GradeSegmentedSelector(CubeExporter.sizes, session.size, {
                    when (it) { 17 -> R.string.cube_small; 33 -> R.string.cube_medium; else -> R.string.cube_large }
                }, enabled) { session.size = it }
                Text(stringResource(when (session.size) {
                    17 -> R.string.cube_compact
                    33 -> R.string.cube_recommended
                    else -> R.string.cube_detail
                }), style = MaterialTheme.typography.bodySmall)
                if (snapshot.look != Look.None && snapshot.intensity > 0) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(session.includeLook, enabled, Role.Switch) { session.includeLook = it },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.cube_look), Modifier.weight(1f))
                        Switch(session.includeLook, null, enabled = enabled)
                    }
                }
                Text(stringResource(R.string.cube_details), style = MaterialTheme.typography.bodySmall)
                if (requirement != null) {
                    ProExportCard(features, enabled) { billing.requirePro(requirement) }
                }
                if (session.error != 0) Text(stringResource(session.error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = enabled, onClick = {
                if (requirement == null || billing.requirePro(requirement)) {
                    session.perform(R.string.cube_busy) {
                        session.pending = withContext(Dispatchers.IO) { CubeExporter.render(grade, session.size, looks) }
                    }
                }
            }) {
                Text(stringResource(when {
                    session.busy != 0 -> session.busy
                    requirement != null -> R.string.pro_unlock_export
                    else -> R.string.cube_save
                }))
            }
        },
        dismissButton = { TextButton(onClick = close, enabled = enabled) { Text(stringResource(R.string.cancel)) } },
    )
}
