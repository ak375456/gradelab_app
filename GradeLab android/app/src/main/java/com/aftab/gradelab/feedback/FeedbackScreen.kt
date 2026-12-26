package com.aftab.gradelab.feedback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.aftab.gradelab.R
import com.aftab.gradelab.editor.GradeLabMenu
import com.aftab.gradelab.editor.GradeLabMenuItem
import com.aftab.gradelab.editor.RemovalTextButton
import com.aftab.gradelab.ui.theme.Accent
import com.aftab.gradelab.ui.theme.Background
import com.aftab.gradelab.ui.theme.Outline
import com.aftab.gradelab.ui.theme.Panel
import com.aftab.gradelab.ui.theme.TextPrimary
import com.aftab.gradelab.ui.theme.TextSecondary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

private enum class Category(@param:StringRes val label: Int) {
    Issue(R.string.feedback_issue), Suggestion(R.string.feedback_suggestion), Other(R.string.feedback_other),
}

private enum class Area(val key: String, @param:StringRes val label: Int) {
    General("general", R.string.feedback_general), ImportMedia("importMedia", R.string.feedback_import),
    Editing("editing", R.string.feedback_editing), Camera("camera", R.string.camera_title),
    Export("export", R.string.export),
}

@Composable
internal fun SettingsSupport(openFeedback: () -> Unit) {
    val links = LocalUriHandler.current
    val context = LocalContext.current
    val site = "https://ak375456.github.io/gradelab/"

    @Composable
    fun Link(@StringRes label: Int, url: String) {
        TextButton(onClick = {
            try {
                links.openUri(url)
            } catch (_: IllegalArgumentException) {
                Toast.makeText(context, R.string.settings_link_unavailable, Toast.LENGTH_SHORT).show()
            }
        }) { Text(stringResource(label)) }
    }

    Text(stringResource(R.string.settings_support_title), style = MaterialTheme.typography.titleSmall)
    TextButton(onClick = openFeedback) { Text(stringResource(R.string.settings_feedback)) }
    Link(R.string.settings_support, "${site}support.html")
    Link(R.string.settings_website, site)
    Link(R.string.settings_community, "https://www.reddit.com/r/GradeLabApp/")

    HorizontalDivider(color = Outline)
    Text(stringResource(R.string.settings_privacy_legal), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.settings_privacy_summary), color = TextSecondary,
        style = MaterialTheme.typography.bodySmall)
    Link(R.string.settings_privacy, "${site}privacy.html")
    Link(R.string.settings_terms, "${site}terms.html")
}

@Composable
internal fun FeedbackDialog(client: FeedbackClient, close: () -> Unit) {
    val context = LocalContext.current
    var category by rememberSaveable { mutableStateOf(Category.Issue) }
    var area by rememberSaveable { mutableStateOf(Area.General) }
    var message by rememberSaveable { mutableStateOf("") }
    var includeDetails by rememberSaveable { mutableStateOf(true) }
    var attachment by rememberSaveable { mutableStateOf<String?>(null) }
    var attachmentVersion by remember { mutableIntStateOf(0) }
    var screenshot by remember { mutableStateOf<ByteArray?>(null) }
    var screenshotFailed by remember { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(true) }
    var checkFailed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var sendFailed by remember { mutableStateOf(false) }
    var receipt by remember { mutableStateOf<FeedbackReceipt?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            screenshot = null
            screenshotFailed = false
            attachment = uri.toString()
            attachmentVersion++
        }
    }
    val details = remember(context) { feedbackDetails(context) }
    val trimmed = message.trim()
    val tooLong = trimmed.toByteArray().size > FeedbackMessageLimit
    val preparing = attachment != null && screenshot == null && !screenshotFailed

    LaunchedEffect(client, refresh) {
        checking = true
        checkFailed = false
        try {
            receipt = receipt ?: client.cachedReceipt()
            receipt = client.checkReply()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            checkFailed = true
        } finally {
            checked = true
            checking = false
        }
    }

    LaunchedEffect(attachment, attachmentVersion) {
        val uri = attachment ?: return@LaunchedEffect
        screenshot = withContext(Dispatchers.IO) { prepareScreenshot(context, Uri.parse(uri)) }
        screenshotFailed = screenshot == null
    }

    Dialog(onDismissRequest = { if (!sending) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(color = Background, contentColor = TextPrimary) {
            Column(Modifier.fillMaxSize().imePadding(),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.settings_feedback), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = close, enabled = !sending) { Text(stringResource(R.string.done)) }
                }
                HorizontalDivider(color = Outline)
                Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().weight(1f)
                    .verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val sent = receipt
                    when {
                        sent != null -> {
                            Text(stringResource(R.string.feedback_sent), color = Accent, style = MaterialTheme.typography.titleMedium)
                            FeedbackMessage(R.string.feedback_your_message, sent.message)
                            sent.reply?.let { FeedbackMessage(R.string.feedback_reply, it) }
                            Text(stringResource(R.string.feedback_reply_hint), color = TextSecondary)
                            ReplyStatus(checking, checkFailed) { refresh++ }
                        }
                        !checked || checkFailed -> ReplyStatus(checking, checkFailed) { refresh++ }
                        else -> {
                            FeedbackSelector(R.string.feedback_type, Category.entries, category, { it.label }, !sending) { category = it }
                            FeedbackSelector(R.string.feedback_area, Area.entries, area, { it.label }, !sending) { area = it }
                            Text(stringResource(R.string.feedback_anonymous), color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(message, { message = it.take(FeedbackMessageLimit + 1) },
                                modifier = Modifier.fillMaxWidth(), enabled = !sending, minLines = 4, maxLines = 8,
                                label = { Text(stringResource(R.string.feedback_message)) }, isError = tooLong,
                                supportingText = if (tooLong) {{ Text(stringResource(R.string.feedback_message_limit)) }} else null)
                            if (preparing) LinearProgressIndicator(Modifier.fillMaxWidth())
                            val bytes = screenshot
                            if (bytes != null) {
                                val thumbnail = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }
                                if (thumbnail != null) Image(thumbnail, stringResource(R.string.feedback_screenshot),
                                    Modifier.heightIn(max = 180.dp).clip(RoundedCornerShape(10.dp)))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(enabled = !sending && !preparing, onClick = {
                                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                }) { Text(stringResource(if (bytes == null) R.string.feedback_add_screenshot else R.string.feedback_replace_screenshot)) }
                                if (attachment != null) RemovalTextButton(enabled = !sending, onClick = {
                                    attachment = null
                                    screenshot = null
                                    screenshotFailed = false
                                }) { Text(stringResource(R.string.feedback_remove_screenshot)) }
                            }
                            if (screenshotFailed) FeedbackError(R.string.feedback_screenshot_error)
                            HorizontalDivider(color = Outline)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.feedback_diagnostics), Modifier.weight(1f))
                                Switch(includeDetails, { includeDetails = it }, enabled = !sending)
                            }
                            if (includeDetails) Text(
                                stringResource(R.string.feedback_diagnostics_values, details.getValue("appVersion"),
                                    details.getValue("appBuild"), details.getValue("osVersion"), details.getValue("deviceModel")),
                                color = TextSecondary, style = MaterialTheme.typography.bodySmall,
                            )
                            val focus = LocalFocusManager.current
                            Button(enabled = trimmed.isNotEmpty() && !tooLong && !preparing && !sending,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    focus.clearFocus()
                                    sendFailed = false
                                    sending = true
                                    val submission = FeedbackSubmission(category.name.lowercase(), area.key, trimmed,
                                        details.takeIf { includeDetails }, screenshot)
                                    scope.launch {
                                        try {
                                            receipt = client.send(submission)
                                            message = ""
                                            attachment = null
                                            screenshot = null
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            sendFailed = true
                                        } finally {
                                            sending = false
                                        }
                                    }
                                }) { Text(stringResource(if (sending) R.string.feedback_sending else R.string.feedback_send)) }
                            if (sendFailed) FeedbackError(R.string.feedback_send_error)
                            Text(stringResource(R.string.feedback_one_report), color = TextSecondary,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyStatus(checking: Boolean, failed: Boolean, check: () -> Unit) {
    if (checking) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (failed) FeedbackError(R.string.feedback_reply_error)
    TextButton(onClick = check, enabled = !checking) {
        Text(stringResource(if (checking) R.string.feedback_checking else R.string.feedback_check_reply))
    }
}

@Composable
private fun FeedbackMessage(@StringRes label: Int, message: String) {
    Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(label), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
        SelectionContainer { Text(message) }
    }
}

@Composable
private fun FeedbackError(@StringRes label: Int) {
    Text(stringResource(label), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun <T> FeedbackSelector(
    @StringRes label: Int, items: List<T>, selected: T, itemLabel: (T) -> Int, enabled: Boolean, select: (T) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        Box {
            var open by remember { mutableStateOf(false) }
            TextButton(enabled = enabled, onClick = { open = true }) { Text(stringResource(itemLabel(selected))) }
            GradeLabMenu(open, { open = false }) {
                items.forEach { item ->
                    GradeLabMenuItem(text = { Text(stringResource(itemLabel(item))) }, checked = item == selected,
                        onClick = { open = false; select(item) })
                }
            }
        }
    }
}

private fun feedbackDetails(context: Context): Map<String, String> {
    val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
    return mapOf(
        "appVersion" to packageInfo.versionName.orEmpty().ifBlank { "Unknown" }.take(32),
        "appBuild" to packageInfo.longVersionCode.toString(),
        "os" to "Android",
        "osVersion" to Build.VERSION.RELEASE.ifBlank { "Unknown" }.take(32),
        "deviceModel" to Build.MODEL.ifBlank { "Unknown" }.take(80),
    )
}

private fun prepareScreenshot(context: Context, uri: Uri): ByteArray? = runCatching {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    for (longEdge in listOf(1600, 1280, 1024, 800)) {
        val image = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val scale = minOf(1f, longEdge.toFloat() / maxOf(info.size.width, info.size.height))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1),
                (info.size.height * scale).roundToInt().coerceAtLeast(1))
        }
        try {
            for (quality in listOf(88, 76, 64)) {
                val output = ByteArrayOutputStream()
                if (image.compress(Bitmap.CompressFormat.JPEG, quality, output) && output.size() in 1..FeedbackScreenshotLimit) {
                    return output.toByteArray()
                }
            }
        } finally {
            image.recycle()
        }
    }
    null
}.getOrNull()
