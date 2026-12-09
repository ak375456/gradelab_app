package com.aftab.gradelab

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.Adjustment
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.EditorScreen
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.ui.theme.GradeLabTheme
import java.io.File
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class MaskWorkspaceDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun maskToolsStayInScopeWhileTheInspectorScrolls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        // Launch explicitly in the foreground for devices that disallow test activities from the background.
        instrumentation.uiAutomation.executeShellCommand("am start -W -n $packageName/androidx.activity.ComponentActivity")
            .let { file -> ParcelFileDescriptor.AutoCloseInputStream(file).use { it.readBytes() } }
        lateinit var activity: ComponentActivity
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED).filterIsInstance<ComponentActivity>().single()
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val application = activity.application
        val store = ProjectStore(application)
        val id = UUID.randomUUID().toString()
        val video = VideoAsset(id, "Mask workspace", 3_000, 40, 192, 108, false)
        val project = SavedProject(id, video.name, assets = mapOf(id to video), timeline = VideoTimeline(listOf(video.fullClip(id))))
        lateinit var model: EditorModel
        instrumentation.runOnMainSync { model = ViewModelProvider(activity)[EditorModel::class.java] }
        fun label(resource: Int) = application.getString(resource)
        fun tap(resource: Int) = compose.onNodeWithText(label(resource)).performScrollTo().performClick()

        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    GradeLabTheme {
                        Scaffold { padding ->
                            model.state.source?.let {
                                EditorScreen(it, model, {}, false, {},
                                    Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding))
                            }
                        }
                    }
                }
            }
            compose.waitUntil(10_000) { !model.loadingProjects }
            instrumentation.context.assets.open("track-matte-green.mp4").use { input ->
                store.retimedFile(id).outputStream().use { input.copyTo(it) }
            }
            compose.runOnIdle { model.openProject(project) }
            compose.waitUntil(10_000) { model.state.ready && model.state.frameVisible }
            compose.runOnIdle {
                model.selectClip(id)
                model.seekClipSource(id, 840)
            }
            tap(R.string.color)
            tap(R.string.masks)
            tap(R.string.mask_freehand)
            val outline = compose.onNodeWithContentDescription(label(R.string.mask_draw))
            outline.performTouchInput {
                val left = width * .27f
                val right = width * .72f
                val top = height * .35f
                val bottom = height * .65f
                down(Offset(left, top))
                moveTo(Offset(right, top))
                moveTo(Offset(right, bottom))
                moveTo(Offset(left, bottom))
                up()
            }
            compose.runOnIdle {
                val mask = model.state.grade.masks.single().mask
                assertTrue(mask.vertices.size >= 3)
            }
            val editing = application.getString(R.string.mask_editing, application.getString(R.string.mask_layers_name, 1))
            compose.onNodeWithText(editing).assertIsDisplayed()
            if (InstrumentationRegistry.getArguments().getString("captureMaskWorkspace") == "true") {
                val screenshot = instrumentation.uiAutomation.takeScreenshot()
                File(application.cacheDir, "mask-workspace-check.png").outputStream().use {
                    screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                screenshot.recycle()
            }
            compose.onNodeWithText(label(R.string.mask_track_both)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(label(R.string.mask_position_x)).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(editing).assertIsDisplayed()
            compose.onNodeWithContentDescription(label(R.string.mask_color_selection)).performScrollTo().performClick()
            compose.runOnIdle { assertNotNull(model.state.grade.masks.single().qualifier) }

            compose.onNode(hasText(label(R.string.light)) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .performClick()
            compose.onNodeWithContentDescription(label(R.string.exposure)).performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { set -> set(1f) }
            compose.runOnIdle {
                assertEquals(0f, model.state.grade[Adjustment.Exposure], .0001f)
                assertEquals(1f, requireNotNull(model.state.grade.masks.single().mask.adjustments[Adjustment.Exposure]), .0001f)
            }
            compose.onNodeWithText(label(R.string.mask_global)).performClick()
            compose.onNodeWithText(editing).assertDoesNotExist()
            compose.runOnIdle { assertNull(model.stackMaskId) }
        } finally {
            instrumentation.runOnMainSync {
                model.closeClip()
                activity.finish()
            }
            store.remove(project)
        }
    }
}
