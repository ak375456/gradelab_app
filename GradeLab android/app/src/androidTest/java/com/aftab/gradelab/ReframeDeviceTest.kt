package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportFileType
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.ExportState
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.ProjectCanvas
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.ReframeField
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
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
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ReframeDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext

    @Test
    fun aDraggedAndAnimatedPortraitCropReopensAndExportsWithFocus() {
        val store = ProjectStore(context)
        val video = VideoAsset(UUID.randomUUID().toString(), "Reframe base", 3_000, 40, 192, 108, false)
        val image = VideoAsset(UUID.randomUUID().toString(), "Reframe pattern", 3_000, 40, 576, 324, false, TimelineMedia.Image)
        val clip = image.fullClip(UUID.randomUUID().toString())
        val footage = video.fullClip(UUID.randomUUID().toString())
        val dimensions = ExportDimensions(360, 640)
        val project = SavedProject(video.id, "Reframe device check", assets = listOf(video, image).associateBy(VideoAsset::id),
            timeline = VideoTimeline(listOf(footage), layers = listOf(
                TimelineTrackLayer(UUID.randomUUID().toString(), TimelineMedia.Image, items = listOf(PlacedClip(clip, 0))),
            )), canvas = ProjectCanvas(size = dimensions))
        var activity: MainActivity? = null
        try {
            runner.context.assets.open("track-matte-green.mp4").use { input ->
                store.retimedFile(video.id).outputStream().use { output -> input.copyTo(output) }
            }
            val colors = IntArray(image.width * image.height) { index ->
                val x = index % image.width
                val y = index / image.width
                if (y < image.height / 2) {
                    if (x < image.width / 2) Color.RED else Color.BLUE
                } else if (x / 5 % 2 == 0) Color.WHITE else Color.BLACK
            }
            val bitmap = Bitmap.createBitmap(colors, image.width, image.height, Bitmap.Config.ARGB_8888)
            try { store.storeTimelineImage(image.id, bitmap) } finally { bitmap.recycle() }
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
            compose.waitUntil("editor opens", 20_000) { model.state.ready && model.state.frameVisible }
            val finder = hasContentDescription(context.getString(R.string.reframe_source))
            fun waitForFinder() = compose.waitUntil("source framing preview", 20_000) {
                compose.onAllNodes(finder).fetchSemanticsNodes().size == 1
            }
            compose.runOnIdle { model.selectClip(footage.id) }
            button(R.string.reframe_tool)
            button(R.string.reframe_add)
            waitForFinder()
            compose.waitUntil("video result is ready", 20_000) { model.state.ready && model.state.frameVisible }
            compose.runOnIdle { model.selectClip(clip.id) }
            button(R.string.reframe_add)
            waitForFinder()
            fun camera() = requireNotNull(model.state.timeline?.findClip(clip.id)?.item?.clip)
            compose.onNode(finder).performTouchInput { down(center); moveBy(Offset(-130f, 0f)); up() }
            val left = requireNotNull(compose.runOnIdle { camera().reframe }).x
            assertTrue("The crop should follow the drag to the left, got $left", left < .38f)
            compose.runOnIdle { model.undoGrade() }
            assertEquals(.5f, requireNotNull(compose.runOnIdle { camera().reframe }).x, .0001f)
            compose.runOnIdle { model.redoGrade() }
            button(R.string.reframe_add_keyframe)

            compose.runOnIdle { model.seekClipSource(clip.id, 1_600) }
            waitForFinder()
            compose.runOnIdle {
                model.adjustReframe(clip.id) { it.copy(x = .92f, zoom = 1.45f) }
                model.commitGrade()
            }
            button(R.string.reframe_set_focus)
            waitForFinder()
            val beforeFocus = compose.runOnIdle { model.player }
            // The wide photo is fit by width. The saved crop center is about 83% across.
            compose.onNode(finder).performTouchInput { click(Offset(width * .83f, height * .34f)) }
            val focused = requireNotNull(compose.runOnIdle { camera().reframe })
            assertTrue("Tapping the viewfinder should enable focus blur", focused.blur > 0f)
            assertTrue(camera().animation.frames(ReframeField.PanX).size == 2)
            assertTrue(camera().animation.frames(ReframeField.Zoom).size == 2)
            val saved = store.list().single { it.id == project.id }.timeline?.findClip(clip.id)?.item?.clip
            assertEquals(camera(), saved)
            compose.waitUntil("result refreshes with focus", 20_000) {
                model.player !== beforeFocus && model.state.canExportProject
            }
            compose.runOnIdle {
                model.showExportOptions()
                check(model.state.export is ExportState.Configuring)
                model.startExport(ExportSettings.Video(dimensions, VideoQuality.High,
                    codec = VideoCodec.H264, type = ExportFileType.Mp4, fps = 25.0))
            }
            compose.waitUntil("portrait export finishes", 40_000) {
                model.state.export is ExportState.Saved || model.state.export is ExportState.Problem
            }
            val output = checkNotNull(model.state.export as? ExportState.Saved) { "Export failed: ${model.state.export}" }
            MediaMetadataRetriever().use { reader ->
                reader.setDataSource(output.file.path)
                fun checkColor(time: Long, red: Boolean) {
                    val picture = requireNotNull(reader.getFrameAtTime(time * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        assertEquals(dimensions.width, picture.width)
                        assertEquals(dimensions.height, picture.height)
                        val pixel = picture.getPixel(picture.width / 2, picture.height / 5)
                        val dominance = Color.red(pixel) - Color.blue(pixel)
                        assertTrue("Unexpected crop color at $time ms, got $pixel", if (red) dominance > 70 else dominance < -70)
                        if (!red) {
                            val checker = (25 until picture.width - 25).map { x -> Color.red(picture.getPixel(x, picture.height - 100)) }
                            assertTrue("Focus blur should soften the striped part of the frame",
                                checker.zipWithNext().count { (a, b) -> abs(a - b) > 150 } < 5)
                        }
                    } finally { picture.recycle() }
                }
                checkColor(0, red = true)
                checkColor(1_800, red = false)
            }
            compose.runOnIdle { model.dismissExport(); model.closeClip() }
        } finally {
            activity?.let { main -> compose.runOnIdle { main.finish() } }
            store.remove(store.list().firstOrNull { it.id == project.id } ?: project)
        }
    }

    private fun button(label: Int) {
        compose.onNode(hasText(context.getString(label))).performScrollTo().performClick()
    }
}
