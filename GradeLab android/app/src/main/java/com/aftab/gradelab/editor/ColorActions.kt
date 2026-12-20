package com.aftab.gradelab.editor

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.aftab.gradelab.R
import com.aftab.gradelab.purchases.ProBilling
import com.aftab.gradelab.ui.theme.*

internal enum class GradeDialog { Help, Paste, LayerLimit, Reset, Preset }

@UnstableApi
@Composable
internal fun ColorActions(
    model: EditorModel, tool: GradeTool, maskId: String?, match: ShotMatchSession, show: (GradeDialog) -> Unit,
) {
    val context = LocalContext.current
    val name = stringResource(tool.label)
    val helpLabel = stringResource(R.string.grade_action_help, name)
    val optionsLabel = stringResource(R.string.grade_action_options)
    val resetLabel = stringResource(R.string.grade_action_reset, name)
    var menu by remember { mutableStateOf(false) }
    val enabled = model.canChangeGrade && when (tool) {
        GradeTool.Match -> match.base.value != null || model.state.selectedClip?.let { model.state.timeline?.findClip(it)?.item?.clip?.savedMatch } != null
        GradeTool.Masks -> maskId != null
        else -> true
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { model.holdTimelinePlayback(); show(GradeDialog.Help) }) {
            WorkspaceGlyph(WorkspaceGlyphKind.Help, TextSecondary,
                Modifier.size(21.dp).semantics { contentDescription = helpLabel })
        }
        Box {
            IconButton(onClick = { model.holdTimelinePlayback(); menu = true }) {
                WorkspaceGlyph(WorkspaceGlyphKind.More, TextSecondary,
                    Modifier.size(22.dp).semantics { contentDescription = optionsLabel })
            }
            GradeLabMenu(menu, { menu = false }) {
                GradeActionItems(model, { menu = false }, show)
            }
        }
        TextButton(
            enabled = enabled,
            modifier = Modifier.widthIn(min = 52.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = resetLabel },
            contentPadding = PaddingValues(horizontal = 6.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = TextSecondary),
            onClick = {
                if (tool == GradeTool.Match) {
                    match.reset(model)
                } else {
                    val state = model.state
                    val clip = state.selectedClip?.let { state.timeline?.findClip(it)?.item?.clip }
                    val animated = clip?.animation?.tracks?.keys.orEmpty().any { key ->
                        key.maskLayerId == maskId && when {
                            tool == GradeTool.Masks -> key !is MaskGeometryControl
                            key is MaskLayerControl -> key.property.gradeTool == tool
                            key is CurveProperty -> tool == GradeTool.Curves
                            else -> key.gradeTool == tool
                        }
                    }
                    model.resetGradeTool(tool, maskId)
                    if (animated && tool != GradeTool.Relight && tool != GradeTool.Local) {
                        Toast.makeText(context, R.string.grade_base_reset, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        ) { Text(stringResource(R.string.reset), style = MaterialTheme.typography.labelMedium) }
    }
}

// Both access points use the same clipboard, overwrite checks and Pro access policy.
@UnstableApi
@Composable
internal fun GradeActionItems(model: EditorModel, close: () -> Unit, show: (GradeDialog) -> Unit) {
    val context = LocalContext.current
    val enabled = model.canChangeGrade
    val pro = ProBilling.get(context).hasPro
    @Composable
    fun action(title: String, icon: WorkspaceGlyphKind, available: Boolean, perform: () -> Unit) {
        GradeLabMenuItem(text = { Text(title) }, leadingIcon = {
            WorkspaceGlyph(icon, LocalContentColor.current, Modifier.size(20.dp))
        }, enabled = available, onClick = {
            close()
            model.holdTimelinePlayback()
            perform()
        })
    }
    action(stringResource(R.string.grade_copy), WorkspaceGlyphKind.Copy, enabled) {
        model.copyGrade()
        Toast.makeText(context, R.string.grade_copied, Toast.LENGTH_SHORT).show()
    }
    action(stringResource(R.string.grade_paste), WorkspaceGlyphKind.Paste, enabled && model.copiedGrade != null) {
        if (model.canResetGrade) show(GradeDialog.Paste)
        else if (model.pasteGrade(GradePasteMode.Replace)) {
            Toast.makeText(context, R.string.grade_pasted, Toast.LENGTH_SHORT).show()
        }
    }
    action(stringResource(R.string.cube_export), WorkspaceGlyphKind.Look, enabled && model.stackMaskId == null) {
        model.openCubeExport()
    }
    action(stringResource(R.string.workspace_reset_grade), WorkspaceGlyphKind.Undo, model.canResetGrade) { show(GradeDialog.Reset) }
    GradeLabMenuDivider()
    action(if (pro) stringResource(R.string.grade_save_as_preset) else stringResource(R.string.grade_save_as_preset_pro),
        if (pro) WorkspaceGlyphKind.Share else WorkspaceGlyphKind.Lock, enabled) {
        if (model.canSaveGradePreset()) show(GradeDialog.Preset)
    }
}

private val GradeTool.instructions: Int get() = when (this) {
    GradeTool.Light -> R.string.grade_help_light
    GradeTool.Color -> R.string.grade_help_color
    GradeTool.Balance -> R.string.grade_help_balance
    GradeTool.Skin -> R.string.grade_help_skin
    GradeTool.Palette -> R.string.grade_help_palette
    GradeTool.Layers -> R.string.grade_help_layers
    GradeTool.Scene -> R.string.grade_help_scene
    GradeTool.FilmLab -> R.string.grade_help_filmlab
    GradeTool.CinemaDNA -> R.string.grade_help_cinemadna
    GradeTool.Curves -> R.string.grade_help_curves
    GradeTool.Hsl -> R.string.grade_help_hsl
    GradeTool.Warper -> R.string.grade_help_warper
    GradeTool.Noise -> R.string.grade_help_noise
    GradeTool.Relight -> R.string.grade_help_relight
    GradeTool.Wheels -> R.string.grade_help_wheels
    GradeTool.Match -> R.string.grade_help_match
    GradeTool.Masks -> R.string.grade_help_masks
    GradeTool.Local -> R.string.grade_help_local
    GradeTool.Vignette -> R.string.grade_help_vignette
    GradeTool.Effects -> R.string.grade_help_effects
    GradeTool.Looks -> R.string.grade_help_looks
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GradeToolHelp(tool: GradeTool, dismiss: () -> Unit) {
    val config = LocalConfiguration.current
    val tablet = minOf(config.screenWidthDp, config.screenHeightDp) >= 600
    val compact = config.screenHeightDp < 500
    val content: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspaceGlyph(tool.icon, TextPrimary, Modifier.size(25.dp))
                Text(stringResource(tool.label), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Text(stringResource(tool.instructions), Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                color = TextSecondary, style = MaterialTheme.typography.bodyLarge)
            Button(onClick = dismiss, shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Background)) {
                Text(stringResource(R.string.grade_help_dismiss))
            }
        }
    }
    if (tablet) {
        Dialog(onDismissRequest = dismiss) {
            Surface(shape = RoundedCornerShape(24.dp), color = Panel, contentColor = TextPrimary) {
                Column(Modifier.padding(top = 24.dp)) { content() }
            }
        }
    } else {
        // A half-height stop clips the action on short landscape windows.
        val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
        ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet, containerColor = Panel, contentColor = TextPrimary,
            dragHandle = { BottomSheetDefaults.DragHandle(color = TextSecondary) }) {
            Box(Modifier.fillMaxWidth().heightIn(min = if (compact) 0.dp else (config.screenHeightDp * .42f).dp),
                contentAlignment = Alignment.CenterStart) { content() }
        }
    }
}

@UnstableApi
@Composable
internal fun GradeActionDialog(
    model: EditorModel, tool: GradeTool, dialog: GradeDialog, match: ShotMatchSession, show: (GradeDialog?) -> Unit,
) {
    val context = LocalContext.current
    val dismiss = { show(null) }
    val enabled = model.canChangeGrade
    fun paste(mode: GradePasteMode) {
        if (!enabled || model.copiedGrade == null) return
        if (!model.pasteGrade(mode)) {
            show(GradeDialog.LayerLimit)
            return
        }
        match.clear()
        dismiss()
        val message = if (mode == GradePasteMode.AddOnTop) R.string.grade_added else R.string.grade_pasted
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    when (dialog) {
        GradeDialog.Preset -> PresetNameDialog(null, dismiss) { name, favorite ->
            model.savePreset(name, favorite)
            dismiss()
        }
        GradeDialog.Help -> GradeToolHelp(tool, dismiss)
        GradeDialog.Reset -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.workspace_reset_grade)) },
            text = { Text(stringResource(R.string.workspace_reset_detail)) },
            confirmButton = { TextButton(enabled = model.canResetGrade, onClick = {
                model.resetColorGrade()
                match.clear()
                dismiss()
            }) { Text(stringResource(R.string.reset), color = Destructive) } },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
        )
        GradeDialog.Paste, GradeDialog.LayerLimit -> {
            val overflow = dialog == GradeDialog.LayerLimit
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(if (overflow) stringResource(R.string.grade_layer_limit) else stringResource(R.string.grade_already_graded)) },
                text = { Text(if (overflow) stringResource(R.string.grade_layer_limit_detail)
                    else stringResource(R.string.grade_already_graded_detail)) },
                confirmButton = {
                    if (!overflow) TextButton(enabled = enabled, onClick = { paste(GradePasteMode.AddOnTop) }) {
                        Text(stringResource(R.string.grade_add_on_top))
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
                        TextButton(enabled = enabled, onClick = { paste(GradePasteMode.Replace) }) {
                            Text(stringResource(R.string.grade_replace), color = Destructive)
                        }
                    }
                },
            )
        }
    }
}
