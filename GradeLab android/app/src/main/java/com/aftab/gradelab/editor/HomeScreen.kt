package com.aftab.gradelab.editor

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt

private val HomeCard = RoundedCornerShape(18.dp)

@Composable
internal fun HomeScreen(
    projects: List<SavedProject>,
    cameraTakes: List<CameraTake>,
    busy: Boolean,
    importing: Boolean,
    thumbnail: suspend (SavedProject) -> Bitmap?,
    onImport: (MediaKind, Boolean) -> Unit,
    onOpen: (SavedProject) -> Unit,
    onDelete: (SavedProject) -> Unit,
    onCamera: (() -> Unit)?,
    onOpenTake: (CameraTake) -> Unit,
    onDeleteTake: (CameraTake) -> Unit,
    onSettings: () -> Unit,
    onExplorePro: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("home_appearance", 0) }
    var hue by rememberSaveable { mutableIntStateOf(preferences.getInt("hue", 0).coerceIn(-180, 180)) }
    var vibrance by rememberSaveable { mutableIntStateOf(preferences.getInt("vibrance", 0).coerceIn(-100, 100)) }
    var lift by rememberSaveable { mutableIntStateOf(preferences.getInt("lift", 0).coerceIn(-100, 100)) }
    var screenGradeOpen by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SavedProject?>(null) }
    var pendingTakeDelete by remember { mutableStateOf<CameraTake?>(null) }
    val grade = HomeGrade(hue, vibrance, lift)
    val accent = grade.accent()
    val background = grade.surface(Background)
    val panel = grade.surface(Panel)
    val raised = grade.surface(Raised)
    val screenGradeLabel = stringResource(R.string.home_screen_grade)
    fun saveAppearance() {
        preferences.edit { putInt("hue", hue); putInt("vibrance", vibrance); putInt("lift", lift) }
    }

    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
        primary = accent, onPrimary = Background, background = background, surface = panel,
        surfaceContainerLow = panel, surfaceContainer = raised,
    )) {
        Box(modifier.background(background).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 800.dp).fillMaxSize().padding(horizontal = 16.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            if (screenGradeOpen) saveAppearance()
                            screenGradeOpen = !screenGradeOpen
                        }, modifier = Modifier.size(48.dp).semantics {
                            contentDescription = screenGradeLabel
                        }) {
                            HomeMark(grade, accent)
                        }
                        Column(Modifier.weight(1f).padding(start = 6.dp)) {
                            Text(stringResource(R.string.app_name), color = TextPrimary,
                                style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                                modifier = Modifier.semantics { heading() })
                            Text(stringResource(R.string.home_tagline), color = TextSecondary,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                        IconButton(onClick = onSettings) {
                            Icon(Icons.Default.Settings, stringResource(R.string.settings))
                        }
                    }
                }
                if (screenGradeOpen) item {
                    Column(
                        Modifier.fillMaxWidth().clip(HomeCard).background(panel).border(1.dp, accent.copy(alpha = .30f), HomeCard)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.home_screen_grade), Modifier.weight(1f), color = accent,
                                style = MaterialTheme.typography.titleSmall)
                            TextButton(enabled = grade != HomeGrade(), onClick = {
                                hue = 0
                                vibrance = 0
                                lift = 0
                                saveAppearance()
                            }) { Text(stringResource(R.string.reset)) }
                            IconButton(onClick = { saveAppearance(); screenGradeOpen = false }) {
                                Icon(Icons.Default.Close, stringResource(R.string.close))
                            }
                        }
                        Text(stringResource(R.string.home_screen_grade_detail), color = TextSecondary,
                            style = MaterialTheme.typography.bodySmall)
                        ReadoutSlider(R.string.hue, hue.toFloat(), -180f..180f, stringResource(R.string.degrees, hue), true,
                            { hue = it.roundToInt() }, ::saveAppearance, resetValue = 0f)
                        ReadoutSlider(R.string.vibrance, vibrance.toFloat(), -100f..100f,
                            stringResource(R.string.intensity_percent, vibrance), true, { vibrance = it.roundToInt() },
                            ::saveAppearance, resetValue = 0f)
                        ReadoutSlider(R.string.home_lift, lift.toFloat(), -100f..100f,
                            stringResource(R.string.intensity_percent, lift), true, { lift = it.roundToInt() },
                            ::saveAppearance, resetValue = 0f)
                    }
                }
                if (onExplorePro != null) item {
                    HomeProBanner(enabled = !importing, onClick = onExplorePro)
                }
                item { ImportHero(panel, raised, busy, importing, onImport, onCamera) }
                if (cameraTakes.isNotEmpty()) item {
                    Text(stringResource(R.string.camera_pending), Modifier.semantics { heading() },
                        color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                }
                items(cameraTakes, key = { "camera-${it.id}" }) { take ->
                    Row(
                        Modifier.fillMaxWidth().clip(HomeCard).background(panel).border(1.dp, Outline, HomeCard)
                            .clickable(enabled = !busy) { onOpenTake(take) }.padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(take.name, Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
                        IconButton(enabled = !busy, onClick = { pendingTakeDelete = take }) {
                            Icon(Icons.Default.Delete, stringResource(R.string.camera_delete_action), tint = TextSecondary)
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.home_recents), Modifier.weight(1f).semantics { heading() },
                            color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                        if (projects.isNotEmpty()) {
                            Text(stringResource(R.string.project_count, projects.size), color = TextSecondary,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (projects.isEmpty() && !busy) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().clip(HomeCard).background(panel).border(1.dp, Outline, HomeCard).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(stringResource(R.string.home_empty), color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.home_empty_detail), color = TextSecondary,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(projects, key = { it.id }) { project ->
                    ProjectCard(project, panel, busy, thumbnail, { onOpen(project) }, { pendingDelete = project })
                }
            }
        }
        pendingDelete?.let { project ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text(stringResource(R.string.delete_project_title, project.name)) },
                text = { Text(stringResource(R.string.delete_project_detail)) },
                confirmButton = {
                    TextButton(onClick = { pendingDelete = null; onDelete(project) }) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        pendingTakeDelete?.let { take ->
            AlertDialog(
                onDismissRequest = { pendingTakeDelete = null },
                title = { Text(stringResource(R.string.camera_delete_title)) },
                text = { Text(stringResource(R.string.camera_delete_detail)) },
                confirmButton = {
                    TextButton(onClick = { pendingTakeDelete = null; onDeleteTake(take) }) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                },
                dismissButton = { TextButton(onClick = { pendingTakeDelete = null }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ImportHero(
    panel: Color,
    raised: Color,
    busy: Boolean,
    importing: Boolean,
    onImport: (MediaKind, Boolean) -> Unit,
    onCamera: (() -> Unit)?,
) {
    var files by remember { mutableStateOf(false) }
    val controlShape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxWidth().clip(HomeCard).background(panel).border(1.dp, Outline, HomeCard)) {
        Canvas(Modifier.matchParentSize()) {
            val step = 23.dp.toPx()
            val rule = Color.White.copy(alpha = .035f)
            var x = step
            while (x < size.width) {
                drawLine(rule, Offset(x, 0f), Offset(x, size.height))
                x += step
            }
            var y = step
            while (y < size.height) {
                drawLine(rule, Offset(0f, y), Offset(size.width, y))
                y += step
            }
        }
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.home_hero_label), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.1.sp))
            Text(stringResource(R.string.home_hero_title), color = TextPrimary,
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.home_hero_detail), color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
            if (onCamera != null) OutlinedButton(
                onClick = onCamera, enabled = !busy, shape = controlShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = raised, contentColor = TextPrimary),
            ) { Text(stringResource(R.string.camera_open)) }
            Button(
                onClick = { onImport(MediaKind.Video, false) }, enabled = !busy,
                shape = controlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 6.dp),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.home_import_videos), Modifier.padding(start = 8.dp))
            }
            OutlinedButton(
                onClick = { onImport(MediaKind.Photo, false) }, enabled = !busy,
                shape = controlShape, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = raised, contentColor = TextPrimary),
            ) {
                WorkspaceGlyph(WorkspaceGlyphKind.Photo, TextPrimary, Modifier.size(17.dp))
                Text(stringResource(R.string.import_photo), Modifier.padding(start = 8.dp))
            }
            Box(Modifier.align(Alignment.CenterHorizontally)) {
                TextButton(onClick = { files = true }, enabled = !busy) {
                    WorkspaceGlyph(WorkspaceGlyphKind.Folder, TextSecondary, Modifier.size(16.dp))
                    Text(stringResource(R.string.home_import_files), Modifier.padding(start = 8.dp), color = TextSecondary)
                }
                GradeLabMenu(expanded = files, onDismissRequest = { files = false }) {
                    GradeLabMenuItem(
                        text = { Text(stringResource(R.string.home_import_videos)) },
                        onClick = { files = false; onImport(MediaKind.Video, true) },
                    )
                    GradeLabMenuItem(
                        text = { Text(stringResource(R.string.import_photo)) },
                        onClick = { files = false; onImport(MediaKind.Photo, true) },
                    )
                }
            }
            if (importing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoadingIndicator(Modifier.size(28.dp))
                    Text(stringResource(R.string.opening_media), color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun ProjectCard(
    project: SavedProject,
    panel: Color,
    busy: Boolean,
    thumbnail: suspend (SavedProject) -> Bitmap?,
    open: () -> Unit,
    delete: () -> Unit,
) {
    val preview by produceState<Bitmap?>(null, project.id) { value = thumbnail(project) }
    var menu by remember { mutableStateOf(false) }
    val video = project.kind == MediaKind.Video
    val timeline = project.timeline
    val canvas = timeline?.let(project::canvasFor)
    Card(
        onClick = open, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp), colors = CardDefaults.cardColors(containerColor = panel),
        border = androidx.compose.foundation.BorderStroke(1.dp, Outline),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(92.dp, 58.dp).clip(RoundedCornerShape(8.dp)).background(Background),
                contentAlignment = Alignment.Center) {
                val bitmap = preview
                if (bitmap != null) {
                    Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else WorkspaceGlyph(if (video) WorkspaceGlyphKind.Timeline else WorkspaceGlyphKind.Photo,
                    TextSecondary, Modifier.size(23.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(project.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                val details = if (canvas == null) stringResource(if (video) R.string.video else R.string.photo)
                else stringResource(R.string.home_video_detail, canvas.width, canvas.height, LocalDurationFormat.current.format(timeline.durationMs, canvas.exportFps))
                Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis, color = TextSecondary,
                    style = MaterialTheme.typography.bodySmall)
                Text(DateUtils.getRelativeTimeSpanString(project.updatedAt).toString(), maxLines = 1, color = TextSecondary,
                    style = MaterialTheme.typography.labelSmall)
            }
            Box {
                IconButton(onClick = { menu = true }, enabled = !busy) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.project_options), tint = TextSecondary)
                }
                GradeLabMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    MenuAction(R.string.delete_project, WorkspaceGlyphKind.Delete, destructive = true) {
                        menu = false
                        delete()
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeMark(grade: HomeGrade, color: Color) {
    Canvas(Modifier.size(32.dp, 35.dp)) {
        val rail = 1.2.dp.toPx()
        val handle = 3.5.dp.toPx()
        val positions = floatArrayOf(.25f + grade.hue / 180f * .25f,
            .78f + grade.vibrance / 100f * .22f, .44f + grade.lift / 100f * .44f)
        positions.forEachIndexed { index, position ->
            val y = size.height * (.16f + index * .34f)
            drawLine(TextSecondary, Offset(0f, y), Offset(size.width, y), rail, StrokeCap.Round)
            drawCircle(color, handle, Offset(handle + (size.width - handle * 2) * position, y))
        }
    }
}

private data class HomeGrade(val hue: Int = 0, val vibrance: Int = 0, val lift: Int = 0) {
    private fun hsv(color: Color) = FloatArray(3).also { android.graphics.Color.colorToHSV(color.toArgb(), it) }
    private fun rotated(baseHue: Float) = ((baseHue + hue) % 360 + 360) % 360

    fun accent(): Color {
        if (hue == 0 && vibrance == 0) return Accent
        val (h, s, v) = hsv(Accent)
        val amount = vibrance / 100f
        return Color.hsv(rotated(h), if (amount >= 0) s + (1 - s) * amount else s * (1 + amount), v)
    }

    fun surface(base: Color): Color {
        if (lift == 0) return base
        val (h, s, v) = hsv(base)
        val amount = lift / 100f
        return Color.hsv(
            if (lift > 0) rotated(hsv(Accent)[0]) else h,
            (s + amount.coerceAtLeast(0f) * .45f).coerceAtMost(1f),
            (v + amount * .03f).coerceIn(0f, 1f),
        )
    }
}
