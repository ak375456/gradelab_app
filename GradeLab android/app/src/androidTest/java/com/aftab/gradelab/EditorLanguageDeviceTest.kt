package com.aftab.gradelab

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.*
import com.aftab.gradelab.ui.theme.GradeLabTheme
import java.util.Locale
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class EditorLanguageDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    private enum class Suite { Workspaces, ActiveTools, PhotoAndDialogs }

    @Test fun editorLabelsFit() = checkEditor(Suite.Workspaces)
    @Test fun activeToolsFit() = checkEditor(Suite.ActiveTools)
    @Test fun photoAudioAndDialogsFit() = checkEditor(Suite.PhotoAndDialogs)

    private fun checkEditor(suite: Suite) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val command = "am start -W -n ${app.packageName}/androidx.activity.ComponentActivity"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        // Limit orientation changes to the disposable test activity. The system setting is untouched.
        fun resumedActivity() = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
            .filterIsInstance<ComponentActivity>().singleOrNull()
        val orientation = when (InstrumentationRegistry.getArguments().getString("orientation")) {
            "portrait" -> Configuration.ORIENTATION_PORTRAIT
            "landscape" -> Configuration.ORIENTATION_LANDSCAPE
            else -> null
        }
        if (orientation != null) {
            instrumentation.runOnMainSync {
                requireNotNull(resumedActivity()).requestedOrientation =
                    if (orientation == Configuration.ORIENTATION_PORTRAIT) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            compose.waitUntil(10_000) {
                var ready = false
                instrumentation.runOnMainSync {
                    ready = resumedActivity()?.resources?.configuration?.orientation == orientation
                }
                ready
            }
        }
        lateinit var activity: ComponentActivity
        lateinit var model: EditorModel
        val supported = listOf("en", "de", "es", "fi", "fr", "id-ID", "it", "ja", "ko-KR", "ms-MY", "sv", "zh-CN", "zh-TW")
        val languages = InstrumentationRegistry.getArguments().getString("language")?.split(',') ?: supported
        for (tag in languages) require(tag in supported) { "Unknown test language: $tag" }
        val contexts = languages.associateWith { tag ->
            app.createConfigurationContext(Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            })
        }
        var language by mutableStateOf(languages.first())
        var compact by mutableStateOf(false)
        var overlay by mutableStateOf<(@Composable () -> Unit)?>(null)
        val photo = SavedProject(UUID.randomUUID().toString(), "Photo", kind = MediaKind.Photo)
        val id = UUID.randomUUID().toString()
        val store = ProjectStore(app)
        val video = VideoAsset(id, "Test", 2_500, 40, 192, 108, true)
        val project = SavedProject(id, video.name, assets = mapOf(id to video),
            timeline = VideoTimeline(listOf(video.fullClip(id))))
        val problems = mutableSetOf<String>()
        val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        fun choose(label: Int, footer: Boolean = false) {
            val title = contexts.getValue(language).getString(label)
            val options = compose.onAllNodes(tab and hasText(title))
            val count = options.fetchSemanticsNodes().size
            check(count > 0) { "No tab for $title" }
            val option = options[if (footer) count - 1 else 0]
            option.performSemanticsAction(SemanticsActions.OnClick)
            options[if (footer) options.fetchSemanticsNodes().lastIndex else 0].assertIsSelected()
        }
        fun inspect(screen: String) {
            Log.i("EditorLayout", screen)
            for (tag in languages) {
                compose.runOnIdle { language = tag }
                val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                    useUnmergedTree = true).fetchSemanticsNodes()
                check(nodes.isNotEmpty()) { "$screen $tag" }
                if (screen == "Grade/Help") {
                    compose.onNodeWithText(contexts.getValue(tag).getString(R.string.grade_help_light)).assertExists()
                }
                compose.runOnIdle {
                    for (node in nodes) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                        for (layout in layouts) {
                            val text = layout.layoutInput.text.text
                            if (layout.multiParagraph.didExceedMaxLines || layout.multiParagraph.height > node.size.height + 1 ||
                                (0 until layout.lineCount).any { line ->
                                    layout.isLineEllipsized(line) ||
                                        layout.getLineRight(line) - layout.getLineLeft(line) > node.size.width + 1
                                }) {
                                val issue = "$tag $screen $text ${node.size}"
                                if (problems.add(issue)) Log.w("EditorLayout", issue)
                            }
                        }
                    }
                }
            }
        }
        instrumentation.runOnMainSync {
            activity = requireNotNull(resumedActivity())
            val config = activity.resources.configuration
            Log.i("EditorLayout", "Editor size ${config.screenWidthDp} × ${config.screenHeightDp} dp")
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            model = ViewModelProvider(activity)[EditorModel::class.java]
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    val context = contexts.getValue(language)
                    val wrapper = remember(context) { object : android.content.ContextWrapper(activity) {
                        override fun getResources() = context.resources
                    } }
                    // Modal windows install their own LocalContext. Keep resource lookup localized there too.
                    CompositionLocalProvider(
                        LocalContext provides wrapper,
                        LocalConfiguration provides context.resources.configuration,
                        LocalResources provides context.resources,
                    ) {
                        GradeLabTheme {
                            Scaffold { padding ->
                                model.state.source?.let {
                                    EditorScreen(it, model, {}, compact, {},
                                        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                                        canShowIntroduction = false)
                                }
                            }
                            overlay?.invoke()
                            model.state.export?.let { ExportDialog(it, {}, model::dismissExport, {}, {}, {}) }
                        }
                    }
                }
            }
            compose.waitUntil(15_000) { !model.loadingProjects }
            instrumentation.context.assets.open("split-overlay-audio.mp4").use { input ->
                store.retimedFile(id).outputStream().use { input.copyTo(it) }
            }
            compose.runOnIdle { model.openProject(project) }
            compose.waitUntil(15_000) { model.state.ready && model.state.frameVisible }
            compose.runOnIdle { model.selectClip(id) }
            if (suite == Suite.PhotoAndDialogs) {
                fun dialog(name: String, content: @Composable () -> Unit) {
                    compose.runOnIdle { overlay = content }
                    inspect(name)
                    compose.runOnIdle { overlay = null }
                    compose.waitForIdle()
                }
                choose(R.string.clip_audio, true)
                for (section in listOf(R.string.audio_tone, R.string.audio_compressor, R.string.audio_ducking,
                    R.string.audio_space, R.string.audio_texture)) {
                    compose.onAllNodes(hasText(contexts.getValue(language).getString(section)) and hasClickAction())
                        .onFirst().performSemanticsAction(SemanticsActions.OnClick)
                }
                inspect("Audio/Effects")
                dialog("Sounds") { SoundEffectBrowser({}, {}) }
                dialog("Settings") { EditorSettingsDialog(false, {}, {}, TimelinePreferences(), {}, {}) }
                dialog("Layers") { TimelineLayersSheet(model, MainTrackId, androidx.compose.ui.unit.Dp(360f), {}, {}) }
                dialog("Keyframes") { KeyframeHelpDialog {} }
                dialog("VideoInfo") { VideoSourceInfo(video, false, model::videoMetadata, close = {}) }
                choose(R.string.color, true)
                for (gradeDialog in GradeDialog.entries) {
                    dialog("Grade/$gradeDialog") {
                        GradeActionDialog(model, GradeTool.Light, gradeDialog, remember { ShotMatchSession(id) }) {}
                    }
                }
                compose.runOnIdle { model.openCubeExport() }
                check(model.state.cubeExport != null)
                inspect("Cube")
                compose.runOnIdle { model.closeCubeExport() }
                compose.runOnIdle { model.closeClip() }
                compose.waitForIdle()
                val file = java.io.File.createTempFile("editor-language", ".png", app.cacheDir)
                try {
                    val bitmap = android.graphics.Bitmap.createBitmap(240, 180, android.graphics.Bitmap.Config.ARGB_8888)
                    file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                    kotlinx.coroutines.runBlocking { store.copySource(photo.id, MediaKind.Photo, android.net.Uri.fromFile(file)) }
                } finally {
                    file.delete()
                }
                compose.runOnIdle { model.openProject(photo) }
                compose.waitUntil(15_000) { model.state.ready && model.state.source?.kind == MediaKind.Photo }
                for (tool in GradeTool.entries.filterNot { it.timelineOnly }) {
                    choose(tool.label)
                    inspect("Photo/${tool.name}")
                }
                dialog("PhotoInfo") { PhotoSourceInfo(requireNotNull(model.state.source), model.state.photoSize) {} }
                compose.runOnIdle { model.showExportOptions() }
                check(model.state.export is ExportState.Configuring)
                inspect("Photo/Export")
                compose.runOnIdle { model.dismissExport() }
            } else if (suite == Suite.Workspaces) {
                for (mode in WorkspaceMode.entries) {
                    choose(mode.title, footer = true)
                    inspect(mode.name)
                    if (mode == WorkspaceMode.Color) {
                        for (tool in GradeTool.entries) {
                            choose(tool.label)
                            inspect("Color/${tool.name}")
                            compose.runOnIdle { compact = true }
                            inspect("Compact/${tool.name}")
                            compose.runOnIdle { compact = false }
                        }
                    }
                }
            } else {
                choose(R.string.reframe_tool, true)
                inspect("Reframe/Empty")
                compose.runOnIdle { model.setReframeEnabled(id, true) }
                inspect("Reframe/Active")
                choose(R.string.layer_mask_title, true)
                compose.runOnIdle { model.setLayerMask(id, LayerMask()) }
                inspect("LayerMask/Active")
                choose(R.string.shape_track, true)
                compose.runOnIdle { model.addShape() }
                inspect("Shape/Active")
                choose(R.string.scene_camera, true)
                compose.runOnIdle { model.addSceneCamera() }
                inspect("SceneCamera/Active")
                compose.runOnIdle { model.selectClip(id) }
                choose(R.string.color, true)
                choose(R.string.masks)
                compose.runOnIdle { model.addStackMask() }
                inspect("Masks/Active")
                compose.runOnIdle { model.selectStackMask(null) }
                choose(R.string.looks)
                compose.runOnIdle { model.selectLook(BundledLook("Warm_Cinema.cube")) }
                inspect("Looks/Active")
                compose.runOnIdle { model.showExportOptions() }
                compose.waitUntil(10_000) { model.state.export is ExportState.Configuring }
                inspect("Export")
                compose.runOnIdle { model.dismissExport() }
                choose(R.string.workspace_text, true)
                compose.runOnIdle { model.addText() }
                compose.waitUntil(10_000) { model.state.selectedClip != id }
                for (tabId in listOf(R.string.ui_style, R.string.ui_font, R.string.photo_source_format,
                    R.string.workspace_transform, R.string.keyframe_animation, R.string.shape_appearance)) {
                    choose(tabId)
                    inspect("Text/${app.getString(tabId)}")
                }
            }
        } finally {
            instrumentation.runOnMainSync { model.dismissExport(); model.closeClip(); activity.finish() }
            store.remove(project)
            if (suite == Suite.PhotoAndDialogs) store.remove(photo)
        }
        assertTrue(problems.take(15).joinToString(), problems.isEmpty())
    }
}
