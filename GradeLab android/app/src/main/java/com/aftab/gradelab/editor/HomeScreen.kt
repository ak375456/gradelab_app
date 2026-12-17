package com.aftab.gradelab.editor

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalDensity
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
import com.aftab.gradelab.feedback.FeedbackClient
import com.aftab.gradelab.purchases.ProGold
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.Raised
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    onChooseTool: (GradeTool?) -> Unit,
    onSample: () -> Unit,
    onFeedback: () -> Unit,
    feedbackOpen: Boolean,
    shareTake: suspend (CameraTake) -> Uri,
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
    var tool by rememberSaveable { mutableStateOf<HomeTool?>(null) }
    var library by rememberSaveable { mutableStateOf(false) }
    val homeScroll = rememberLazyListState()
    val toolScroll = rememberLazyListState()
    val libraryScroll = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var sharing by remember { mutableStateOf<String?>(null) }
    var dismissed by remember { mutableStateOf(preferences.getBoolean("feedback_dismissed", false)) }
    val invite by produceState(false, dismissed, feedbackOpen) {
        value = !dismissed && !feedbackOpen && try {
            FeedbackClient(context).cachedReceipt() == null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) { false }
    }
    fun back() {
        if (library) library = false else tool = null
    }
    BackHandler(library || tool != null) { back() }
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
        BoxWithConstraints(modifier.background(background).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val columns = when {
                LocalDensity.current.fontScale >= 1.5f || maxWidth < 330.dp -> 1
                maxWidth >= 752.dp -> 4
                else -> 2
            }
            LazyColumn(
                Modifier.widthIn(max = 980.dp).fillMaxSize().padding(horizontal = 16.dp),
                state = if (library) libraryScroll else if (tool != null) toolScroll else homeScroll,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                if (library || tool != null) item {
                    TextButton(onClick = ::back) {
                        WorkspaceGlyph(WorkspaceGlyphKind.Back, accent, Modifier.size(18.dp))
                        Text(stringResource(if (library) tool?.panel?.label ?: R.string.home_back else R.string.home_back))
                    }
                } else item {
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
                                maxLines = 1, softWrap = false,
                                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = 32.sp, stepSize = 1.sp),
                                modifier = Modifier.semantics { heading() })
                        }
                        if (onExplorePro != null) {
                            val unlock = stringResource(R.string.pro_home_title)
                            TextButton(onClick = onExplorePro, enabled = !busy, modifier = Modifier.semantics {
                                contentDescription = unlock
                            }) {
                                Text(stringResource(R.string.home_pro_badge), Modifier.border(1.dp, ProGold, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp), color = ProGold,
                                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                        IconButton(onClick = onSettings) {
                            Icon(Icons.Default.Settings, stringResource(R.string.settings))
                        }
                    }
                }
                if (!library && tool == null && screenGradeOpen) item {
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
                if (!library) item {
                    HomeShowcase(tool, busy, onExplorePro != null, onCamera, sample = {
                        onChooseTool(tool?.panel ?: GradeTool.Looks)
                        onSample()
                    }, choose = { selected ->
                        tool = selected
                        scope.launch { toolScroll.scrollToItem(0) }
                    }, pick = { kind, files ->
                        onChooseTool(tool?.panel)
                        onImport(kind, files)
                    })
                }
                if (!library && cameraTakes.isNotEmpty()) item {
                    Column(Modifier.fillMaxWidth().background(panel, HomeCard).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.camera_pending), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.home_take_hint), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                        for (take in cameraTakes) {
                            val available = !busy && sharing == null
                            Row(Modifier.fillMaxWidth().background(raised, RoundedCornerShape(12.dp)),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f).clickable(enabled = available) {
                                    onChooseTool(tool?.panel)
                                    onOpenTake(take)
                                }.heightIn(min = 52.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                                    Text(take.name, style = MaterialTheme.typography.bodyMedium)
                                }
                                val title = stringResource(R.string.share_export)
                                IconButton(enabled = available, modifier = Modifier.semantics { contentDescription = title },
                                    onClick = {
                                        sharing = take.id
                                        scope.launch {
                                            try {
                                                val uri = shareTake(take)
                                                val send = Intent(Intent.ACTION_SEND).apply {
                                                    type = take.type.mime
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    clipData = ClipData.newRawUri(title, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(send, title))
                                            } catch (cancel: CancellationException) {
                                                throw cancel
                                            } catch (_: Exception) {
                                                Toast.makeText(context, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
                                            } finally {
                                                sharing = null
                                            }
                                        }
                                    }) {
                                    if (sharing == take.id) CircularProgressIndicator(Modifier.size(19.dp))
                                    else WorkspaceGlyph(WorkspaceGlyphKind.Share, accent, Modifier.size(20.dp))
                                }
                                IconButton(enabled = available, onClick = { pendingTakeDelete = take }) {
                                    Icon(Icons.Default.Delete, stringResource(R.string.camera_delete_action), tint = TextSecondary)
                                }
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        HomeSectionTitle(stringResource(if (library) R.string.home_library else R.string.home_recents), Modifier.weight(1f))
                        if (!library && projects.isNotEmpty()) TextButton(onClick = {
                            library = true
                            scope.launch { libraryScroll.scrollToItem(0) }
                        }) {
                            Text(stringResource(R.string.home_view_all))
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
                if (library) items(projects, key = { it.id }) { project ->
                    ProjectCard(project, panel, busy, thumbnail, {
                        onChooseTool(tool?.panel)
                        onOpen(project)
                    }, { pendingDelete = project })
                } else items(projects.take(4).chunked(columns)) { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (project in row) androidx.compose.runtime.key(project.id) {
                            ProjectTile(project, raised, busy, thumbnail, {
                                onChooseTool(tool?.panel)
                                onOpen(project)
                            }, { pendingDelete = project }, Modifier.weight(1f))
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (invite && !library && tool == null) item {
                    Row(Modifier.fillMaxWidth().clip(HomeCard).background(panel), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable(onClick = onFeedback).padding(16.dp)) {
                            Text(stringResource(R.string.home_feedback), fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.home_feedback_hint), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        IconButton(onClick = {
                            dismissed = true
                            preferences.edit { putBoolean("feedback_dismissed", true) }
                        }) { Icon(Icons.Default.Close, stringResource(R.string.home_feedback_dismiss), tint = TextSecondary) }
                    }
                }
            }
            if (importing) Row(Modifier.align(Alignment.BottomCenter).padding(20.dp)
                .background(raised, HomeCard).padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.opening_media))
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

@Composable
private fun ProjectTile(
    project: SavedProject, surface: Color, busy: Boolean, thumbnail: suspend (SavedProject) -> Bitmap?,
    open: () -> Unit, delete: () -> Unit, modifier: Modifier,
) {
    val preview by produceState<Bitmap?>(null, project.id) { value = thumbnail(project) }
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = !busy, onClick = open)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.65f).clip(RoundedCornerShape(12.dp)).background(surface),
            contentAlignment = Alignment.Center) {
            val image = preview
            if (image != null) Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else WorkspaceGlyph(if (project.kind == MediaKind.Video) WorkspaceGlyphKind.Timeline else WorkspaceGlyphKind.Photo,
                TextSecondary, Modifier.size(24.dp))
            Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(.65f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 3.dp)) {
                val timeline = project.timeline
                if (timeline != null) Text(LocalDurationFormat.current.format(timeline.durationMs, project.canvasFor(timeline).exportFps),
                    style = MaterialTheme.typography.labelSmall, color = Color.White)
                else WorkspaceGlyph(WorkspaceGlyphKind.Photo, Color.White, Modifier.size(14.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(project.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            ProjectOptions(busy, open, delete)
        }
    }
}

@Composable
private fun ProjectOptions(busy: Boolean, open: () -> Unit, delete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, enabled = !busy) {
            Icon(Icons.Default.MoreVert, stringResource(R.string.project_options), tint = TextSecondary)
        }
        GradeLabMenu(menu, { menu = false }) {
            MenuAction(R.string.home_open, WorkspaceGlyphKind.Folder) { menu = false; open() }
            MenuAction(R.string.delete_project, WorkspaceGlyphKind.Delete, destructive = true) { menu = false; delete() }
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
            ProjectOptions(busy, open, delete)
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
