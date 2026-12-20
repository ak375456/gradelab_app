package com.aftab.gradelab.editor

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aftab.gradelab.R
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary

internal enum class HomeTool(val panel: GradeTool, val image: Int, val help: Int, val glyph: WorkspaceGlyphKind) {
    Cinema(GradeTool.CinemaDNA, R.drawable.home_cinema, R.string.home_link_cinema, WorkspaceGlyphKind.Compare),
    Film(GradeTool.FilmLab, R.drawable.home_film, R.string.home_link_film, WorkspaceGlyphKind.Timeline),
    Layers(GradeTool.Layers, R.drawable.home_auto, R.string.home_link_layers, WorkspaceGlyphKind.Copy);

    val title get() = if (this == Layers) R.string.auto_grade else panel.label
}

@Composable
internal fun HomeShowcase(
    tool: HomeTool?, busy: Boolean, showPro: Boolean, camera: (() -> Unit)?,
    sample: () -> Unit, choose: (HomeTool) -> Unit, pick: (MediaKind, Boolean) -> Unit,
) {
    val surface = MaterialTheme.colorScheme.surface
    if (tool != null) {
        Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(18.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WorkspaceGlyph(tool.glyph, MaterialTheme.colorScheme.primary, Modifier.size(24.dp))
                HomeSectionTitle(stringResource(tool.title))
            }
            Text(stringResource(tool.help), color = TextSecondary)
            if (tool == HomeTool.Cinema && showPro) {
                Text(stringResource(R.string.home_dna_access), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            NewProject(Modifier.fillMaxWidth(), busy, pick)
            SampleButton(Modifier.align(Alignment.CenterHorizontally), busy, sample)
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = LocalDensity.current.fontScale >= 1.3f || maxWidth < 315.dp
        if (maxWidth >= 720.dp && !stacked) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Comparison(Modifier.weight(1f), busy, sample)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    ProjectActions(busy, camera, pick, false)
                    CreativeTools(busy, false, choose)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Comparison(Modifier.fillMaxWidth(), busy, sample)
                ProjectActions(busy, camera, pick, stacked)
                CreativeTools(busy, stacked, choose)
            }
        }
    }
}

@Composable
internal fun HomeSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold, color = TextPrimary)
}

@Composable
private fun SampleButton(modifier: Modifier, busy: Boolean, sample: () -> Unit) {
    TextButton(sample, modifier, enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
        Row(Modifier.background(Color.Black.copy(.68f), CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp))
            Text(stringResource(R.string.home_sample), Modifier.padding(start = 5.dp), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Comparison(modifier: Modifier, busy: Boolean, sample: () -> Unit) {
    var split by rememberSaveable { mutableFloatStateOf(.425f) }
    val label = stringResource(R.string.home_compare_label)
    val coast = painterResource(R.drawable.home_coast)
    val before = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.4f) }) }
    val separate = LocalDensity.current.fontScale >= 1.3f
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(18.dp))) {
            Image(coast, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Image(coast, null, Modifier.fillMaxSize().drawWithContent {
                clipRect(right = size.width * split) {
                    this@drawWithContent.drawContent()
                    drawRect(Color.Gray.copy(.38f))
                }
            }, contentScale = ContentScale.Crop, colorFilter = before)
            Row(Modifier.fillMaxWidth().padding(12.dp).clearAndSetSemantics {},
                horizontalArrangement = Arrangement.SpaceBetween) {
                for ((id, visible) in listOf(R.string.home_before to (split >= .23f), R.string.home_after to (split <= .77f))) {
                    Text(stringResource(id), Modifier.graphicsLayer { alpha = if (visible) 1f else 0f }
                        .background(Color.Black.copy(.6f), CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                        color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { point ->
                    split = (point.x / size.width).coerceIn(.1f, .9f)
                }) { change, _ ->
                    change.consume()
                    split = (change.position.x / size.width).coerceIn(.1f, .9f)
                }
            }.semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(split, .1f.. .9f)
                setProgress { split = it.coerceIn(.1f, .9f); true }
            }) {
                val center = Offset(size.width * split, size.height / 2)
                drawLine(Color.White, center.copy(y = 0f), center.copy(y = size.height), 1.5.dp.toPx())
                drawCircle(Color.White, 14.dp.toPx(), center)
                for (sign in listOf(-1, 1)) {
                    val tip = center + Offset(sign * 7.dp.toPx(), 0f)
                    for (y in listOf(-1, 1)) drawLine(Color.Black, tip,
                        center + Offset(sign * 3.dp.toPx(), y * 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                }
            }
            if (!separate) SampleButton(Modifier.align(Alignment.BottomCenter), busy, sample)
        }
        if (separate) SampleButton(Modifier, busy, sample)
    }
}

@Composable
private fun ProjectActions(busy: Boolean, camera: (() -> Unit)?, pick: (MediaKind, Boolean) -> Unit, stacked: Boolean) {
    @Composable fun CameraButton(modifier: Modifier) {
        if (camera != null) Button(camera, modifier.heightIn(min = 52.dp), enabled = !busy,
            shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = TextPrimary)) {
            Canvas(Modifier.size(21.dp, 16.dp)) {
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx())
                drawRoundRect(TextPrimary, size = size.copy(width = size.width * .68f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()), style = stroke)
                val lens = Path().apply {
                    moveTo(size.width * .68f, size.height * .35f)
                    lineTo(size.width, size.height * .1f)
                    lineTo(size.width, size.height * .9f)
                    lineTo(size.width * .68f, size.height * .65f)
                }
                drawPath(lens, TextPrimary, style = stroke)
            }
            Text(stringResource(R.string.home_camera), Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold)
        }
    }
    if (stacked) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NewProject(Modifier.fillMaxWidth(), busy, pick)
        CameraButton(Modifier.fillMaxWidth())
    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NewProject(Modifier.weight(1f), busy, pick)
        CameraButton(Modifier.widthIn(min = 116.dp))
    }
}

@Composable
private fun NewProject(modifier: Modifier, busy: Boolean, pick: (MediaKind, Boolean) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Button({ menu = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !busy,
            shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(8.dp)) {
            Icon(Icons.Default.Add, null, Modifier.size(22.dp))
            Text(stringResource(R.string.home_new), Modifier.padding(start = 6.dp),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        GradeLabMenu(menu, { menu = false }) {
            for (files in listOf(false, true)) {
                if (files) GradeLabMenuDivider()
                MenuAction(if (files) R.string.home_file_video else R.string.home_import_videos,
                    if (files) WorkspaceGlyphKind.Folder else WorkspaceGlyphKind.Timeline) {
                    menu = false
                    pick(MediaKind.Video, files)
                }
                MenuAction(if (files) R.string.home_file_photo else R.string.import_photo,
                    if (files) WorkspaceGlyphKind.Folder else WorkspaceGlyphKind.Photo) {
                    menu = false
                    pick(MediaKind.Photo, files)
                }
            }
        }
    }
}

@Composable
private fun CreativeTools(busy: Boolean, stacked: Boolean, choose: (HomeTool) -> Unit) {
    @Composable fun Tile(item: HomeTool, modifier: Modifier) {
        Box(modifier.clip(RoundedCornerShape(16.dp))
            .clickable(enabled = !busy, role = Role.Button) { choose(item) }) {
            Image(painterResource(item.image), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(.28f), Color.Transparent, Color.Black.copy(.84f)))))
            Column(Modifier.fillMaxWidth().heightIn(min = if (stacked) 94.dp else 136.dp).padding(10.dp),
                verticalArrangement = Arrangement.SpaceBetween) {
                WorkspaceGlyph(item.glyph, Color.White, Modifier.size(21.dp))
                Text(stringResource(item.title), Modifier.padding(top = 12.dp), fontSize = 14.sp,
                    lineHeight = 17.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HomeSectionTitle(stringResource(R.string.home_tools))
        if (stacked) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTool.entries.forEach { Tile(it, Modifier.fillMaxWidth()) }
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HomeTool.entries.forEach { Tile(it, Modifier.weight(1f)) }
        }
    }
}
