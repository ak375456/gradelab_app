package com.aftab.gradelab

import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.CameraDepth
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportFileType
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.ExportState
import com.aftab.gradelab.editor.ProjectCanvas
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.SceneCameraField
import com.aftab.gradelab.editor.ShapeField
import com.aftab.gradelab.editor.ShapeInk
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoCodec
import com.aftab.gradelab.editor.VideoQuality
import com.aftab.gradelab.editor.VideoTimeline
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SceneCameraDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext

    @Test
    fun cameraMovesTheForegroundAndKeepsScreenArtworkFixedThroughExport() {
        val store = ProjectStore(context)
        val asset = VideoAsset(UUID.randomUUID().toString(), "Camera base", 3_000, 40, 192, 108, false)
        val mainClip = asset.fullClip(UUID.randomUUID().toString())
        val canvas = ExportDimensions(640, 360)
        val project = SavedProject(asset.id, "Scene Camera device check", assets = mapOf(asset.id to asset),
            timeline = VideoTimeline(listOf(mainClip)), canvas = ProjectCanvas(size = canvas))
        var activity: MainActivity? = null
        try {
            runner.context.assets.open("track-matte-green.mp4").use { input ->
                store.retimedFile(asset.id).outputStream().use { output -> input.copyTo(output) }
            }
            store.save(project, durable = true)
            ParcelFileDescriptor.AutoCloseInputStream(
                runner.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
            ).bufferedReader().use { it.readText() }
            val main = compose.runOnIdle {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single()
            }
            activity = main
            val model = compose.runOnIdle { ViewModelProvider(main)[EditorModel::class.java] }
            compose.waitUntil(15_000) { compose.onAllNodes(hasText(project.name)).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasText(project.name)).performClick()
            ready(model)
            compose.runOnIdle { model.addShape() }
            ready(model)
            val foreground = compose.runOnIdle { requireNotNull(model.state.selectedClip) }
            compose.runOnIdle {
                model.setCompositingFields(foreground, listOf(ShapeField.Width to .17f, ShapeField.Height to .14f))
                model.commitGrade()
                model.setCameraDepth(foreground, CameraDepth.Foreground)
                model.addShape()
            }
            ready(model)
            val screen = compose.runOnIdle { requireNotNull(model.state.selectedClip) }
            compose.runOnIdle {
                model.setCompositingFields(screen, listOf(ShapeField.X to .8f, ShapeField.Width to .12f, ShapeField.Height to .13f))
                model.commitGrade()
                model.setShapeInk(screen, ShapeInk.Fill, Color.RED)
            }
            ready(model)
            compose.onNode(hasText(context.getString(R.string.scene_camera))).performScrollTo().performClick()
            compose.onNode(hasText(context.getString(R.string.scene_camera_add))).performScrollTo().performClick()
            ready(model)
            val camera = compose.runOnIdle { requireNotNull(model.state.selectedClip) }
            compose.runOnIdle {
                model.toggleKeyframe(camera, SceneCameraField.X, 0)
                model.seekClipSource(camera, 1_600)
                model.adjustSceneCamera(camera, SceneCameraField.X, .28f)
                model.commitGrade()
            }
            ready(model)
            checkPreview(.22f)
            compose.runOnIdle { model.seekClipSource(camera, 0) }
            checkPreview(.5f)
            compose.runOnIdle {
                val saved = requireNotNull(store.list().single { it.id == project.id }.timeline)
                assertEquals(CameraDepth.Foreground, saved.findClip(foreground)?.item?.clip?.cameraDepth)
                assertEquals(2, saved.findClip(camera)?.item?.clip?.animation?.frames(SceneCameraField.X)?.size)
                model.showExportOptions()
                check(model.state.export is ExportState.Configuring)
                model.startExport(ExportSettings.Video(canvas, VideoQuality.High,
                    codec = VideoCodec.H264, type = ExportFileType.Mp4, fps = 25.0))
            }
            compose.waitUntil("scene camera export finishes", 40_000) {
                model.state.export is ExportState.Saved || model.state.export is ExportState.Problem
            }
            val output = checkNotNull(model.state.export as? ExportState.Saved) { "Export failed: ${model.state.export}" }
            MediaMetadataRetriever().use { reader ->
                reader.setDataSource(output.file.path)
                fun checkFrame(time: Long, blueX: Float) {
                    val frame = requireNotNull(reader.getFrameAtTime(time * 1_000, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        val blue = frame.getPixel((frame.width * blueX).toInt(), frame.height / 2)
                        val red = frame.getPixel((frame.width * .8f).toInt(), frame.height / 2)
                        assertTrue("Foreground at $time ms: $blue", Color.blue(blue) > Color.red(blue) + 65)
                        assertTrue("Screen artwork at $time ms: $red", Color.red(red) > Color.green(red) + 90)
                    } finally {
                        frame.recycle()
                    }
                }
                checkFrame(0, .5f)
                checkFrame(1_600, .22f)
            }
            compose.runOnIdle { model.dismissExport(); model.closeClip() }
            checkSettings()
        } finally {
            activity?.let { main -> compose.runOnIdle { main.finish() } }
            store.remove(store.list().firstOrNull { it.id == project.id } ?: project)
        }
    }

    private fun checkSettings() {
        compose.onNode(hasContentDescription(context.getString(R.string.settings))).performClick()
        val formatLabels = listOf(R.string.duration_milliseconds, R.string.duration_decimal, R.string.duration_frames)
        val active = formatLabels.first { label ->
            compose.onAllNodes(hasText(context.getString(label))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(context.getString(R.string.canvas_outline_preference))).performScrollTo().assertIsDisplayed()
        compose.onNode(hasText(context.getString(R.string.keyframe_help))).performScrollTo().performClick()
        compose.onNode(hasText(context.getString(R.string.keyframe_show_tip))).assertIsDisplayed()
        compose.onNode(hasText(context.getString(R.string.close))).performClick()
        compose.onNode(hasText(context.getString(active))).performScrollTo().performClick()
        for (label in formatLabels) {
            compose.onAllNodes(hasText(context.getString(label))).fetchSemanticsNodes()
                .also { assertTrue("Duration format ${context.getString(label)}", it.isNotEmpty()) }
        }
    }

    private fun checkPreview(blueX: Float) {
        val bounds = compose.onNode(hasContentDescription(context.getString(R.string.preview)))
            .fetchSemanticsNode().boundsInWindow
        val pictureWidth = minOf(bounds.width, bounds.height * 16f / 9f)
        val left = bounds.center.x - pictureWidth / 2
        compose.waitUntil("foreground and fixed artwork at $blueX", 15_000) {
            val screen = runner.uiAutomation.takeScreenshot() ?: return@waitUntil false
            try {
                val blue = screen.getPixel((left + pictureWidth * blueX).toInt(), bounds.center.y.toInt())
                val red = screen.getPixel((left + pictureWidth * .8f).toInt(), bounds.center.y.toInt())
                Color.blue(blue) > Color.red(blue) + 65 && Color.red(red) > Color.green(red) + 90
            } finally {
                screen.recycle()
            }
        }
    }

    private fun ready(model: EditorModel) = compose.waitUntil("preview ready", 25_000) {
        model.state.ready && model.state.frameVisible && model.state.canExportProject
    }
}
