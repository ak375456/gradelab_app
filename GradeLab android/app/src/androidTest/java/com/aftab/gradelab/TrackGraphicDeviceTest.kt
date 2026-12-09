package com.aftab.gradelab

import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportFileType
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.ExportState
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.GraphicPositionFields
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.LocalMask
import com.aftab.gradelab.editor.MaskShape
import com.aftab.gradelab.editor.MaskUv
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.ShapeField
import com.aftab.gradelab.editor.ShapeInk
import com.aftab.gradelab.editor.ShapeKind
import com.aftab.gradelab.editor.ShapeLayer
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
import com.aftab.gradelab.editor.TrackWindow
import com.aftab.gradelab.editor.TrackingEnd
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoClip
import com.aftab.gradelab.editor.VideoCodec
import com.aftab.gradelab.editor.VideoQuality
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.shapeAt
import com.aftab.gradelab.editor.analyzeMaskMotion
import com.aftab.gradelab.editor.graphicTrackSamples
import com.aftab.gradelab.editor.timelineComposition
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@UnstableApi
class TrackGraphicDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val runner get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = runner.targetContext

    @Test
    fun phoneDecoderTracksMotionBeforeAndAfterTheTap() {
        val file = File.createTempFile("track-test-", ".mp4", context.cacheDir)
        try {
            runner.context.assets.open("graphic-track-motion.mp4").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            val mask = LocalMask(shape = MaskShape.Rectangle, center = MaskUv(.5f, .5f), width = .07875f, height = .14f)
            runBlocking {
                val backward = analyzeMaskMotion(context, Uri.fromFile(file), mask, TrackWindow(1_200, 0, 90)) { _, _ -> }
                val forward = analyzeMaskMotion(context, Uri.fromFile(file), mask, TrackWindow(1_200, 2_399, 90)) { _, _ -> }
                assertEquals(TrackingEnd.Complete, backward.end)
                assertEquals(TrackingEnd.Complete, forward.end)
                assertTrue(backward.samples.last().offset.x < -.15f)
                assertTrue(forward.samples.last().offset.x > .15f)
                val video = VideoAsset("source", "Moving test subject", 2_400, 40, 320, 180, false)
                val graphic = video.copy(id = "graphic", type = TimelineMedia.Shape)
                val source = PlacedClip(video.fullClip("source-clip"), 0)
                val target = PlacedClip(graphic.fullClip("graphic-clip").copy(shapeLayer = redShape()), 0)
                val position = GraphicPositionFields(ShapeField.X, ShapeField.Y)
                val samples = graphicTrackSamples(source, target, 1_200, mask.center,
                    16f / 9f, 16f / 9f, backward.samples + forward.samples)
                val shifted = position.offset(position.track(target, source.clip.id, 1_200, samples), MaskUv(.08f, 0f))
                val timeline = VideoTimeline(listOf(source.clip), layers = listOf(
                    TimelineTrackLayer("shape", TimelineMedia.Shape, items = listOf(target.copy(clip = shifted))),
                ))
                val project = SavedProject(video.id, video.name, assets = listOf(video, graphic).associateBy(VideoAsset::id),
                    timeline = timeline)
                verifyExport(project, timeline, file, shifted)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun trackingAMovingSubjectSavesPositionAndAnOffsetThatRenderInTheExport() {
        val store = ProjectStore(context)
        val video = VideoAsset(UUID.randomUUID().toString(), "Moving test subject", 2_400, 40, 320, 180, false)
        val graphic = video.copy(id = UUID.randomUUID().toString(), name = "Rectangle", type = TimelineMedia.Shape)
        val footage = video.fullClip(UUID.randomUUID().toString())
        val shape = graphic.fullClip(UUID.randomUUID().toString()).copy(shapeLayer = redShape())
        val project = SavedProject(video.id, "Track Graphic device check", assets = listOf(video, graphic).associateBy(VideoAsset::id),
            timeline = VideoTimeline(listOf(footage), layers = listOf(
                TimelineTrackLayer(UUID.randomUUID().toString(), TimelineMedia.Shape, items = listOf(PlacedClip(shape, 0))),
            )))
        var activity: MainActivity? = null
        try {
            runner.context.assets.open("graphic-track-motion.mp4").use { input ->
                store.retimedFile(video.id).outputStream().use { output -> input.copyTo(output) }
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
            compose.waitUntil("video preview opens", 20_000) { model.state.ready && model.state.frameVisible }
            compose.runOnIdle { model.selectClip(footage.id); model.seekClipSource(footage.id, 1_200L) }
            button(R.string.reframe_tool, scroll = true)
            button(R.string.reframe_add, scroll = true)
            val viewfinder = hasContentDescription(context.getString(R.string.reframe_source))
            compose.waitUntil("source frame loaded", 20_000) { compose.onAllNodes(viewfinder).fetchSemanticsNodes().size == 1 }
            compose.waitUntil("reframe is ready", 20_000) { model.state.ready && model.state.frameVisible }
            compose.onNode(hasContentDescription(context.getString(R.string.graphic_tracking_options))).performClick()
            button(R.string.graphic_tracking_title)
            compose.onNode(hasText(graphic.name)).performClick()
            compose.onNode(viewfinder).performTouchInput { click(center) }
            fun tracked() = requireNotNull(model.state.timeline?.findClip(shape.id)?.item?.clip)
            compose.waitUntil("tracking adds keyframes", 50_000) {
                tracked().graphicTrackingSourceId == footage.id && model.state.maskTracking == null
            }
            val path = compose.runOnIdle { tracked() }
            fun x(time: Long) = requireNotNull(path.shapeAt(time))[ShapeField.X]
            assertTrue("Tracked path should move right in both directions from the anchor", x(150) < .42f && x(2_200) > .58f)
            assertEquals(.5f, x(1_200), .02f)
            val handle = hasContentDescription(context.getString(R.string.graphic_tracking_offset_handle))
            compose.waitUntil("offset handle is shown", 20_000) { compose.onAllNodes(handle).fetchSemanticsNodes().size == 1 }
            compose.onNode(handle).performTouchInput { down(center); moveBy(Offset(65f, 0f)); up() }
            val shifted = compose.runOnIdle { tracked() }
            fun offset(time: Long) = requireNotNull(shifted.shapeAt(time))[ShapeField.X] - x(time)
            assertTrue("Drag shifts the path", offset(1_200) > .035f)
            assertEquals(offset(150), offset(2_200), .006f)
            compose.runOnIdle { model.undoGrade() }
            assertEquals(path, compose.runOnIdle { tracked() })
            compose.runOnIdle { model.redoGrade() }
            assertEquals(shifted, store.list().single { it.id == project.id }.timeline?.findClip(shape.id)?.item?.clip)

            compose.waitUntil("tracking preview can export", 20_000) { model.state.frameVisible && model.state.canExportProject }
            compose.runOnIdle {
                model.showExportOptions()
                check(model.state.export is ExportState.Configuring)
                model.startExport(ExportSettings.Video(ExportDimensions(640, 360), VideoQuality.High,
                    codec = VideoCodec.H264, type = ExportFileType.Mp4, fps = 25.0))
            }
            compose.waitUntil("tracking export finishes", 30_000) {
                model.state.export is ExportState.Saved || model.state.export is ExportState.Problem
            }
            val output = checkNotNull(model.state.export as? ExportState.Saved) { "Export failed: ${model.state.export}" }
            assertTrackedExport(output.file, shifted)
            compose.runOnIdle { model.dismissExport(); model.closeClip() }
        } finally {
            activity?.let { main -> compose.runOnIdle { main.finish() } }
            store.remove(store.list().firstOrNull { it.id == project.id } ?: project)
        }
    }

    private fun redShape() = ShapeLayer.create(ShapeKind.Rectangle)
        .with(ShapeField.Width, .12f).with(ShapeField.Height, .13f).with(ShapeInk.Fill, Color.RED)

    private fun verifyExport(project: SavedProject, timeline: VideoTimeline, source: File, tracked: VideoClip) {
        val output = File.createTempFile("track-render-", ".mp4", context.cacheDir)
        val done = CountDownLatch(1)
        val error = AtomicReference<ExportException>()
        var transformer: Transformer? = null
        try {
            val looks = LookLibrary(context)
            val store = ProjectStore(context)
            val composition = timelineComposition(project, timeline, { Uri.fromFile(source) }, ExportDimensions(640, 360),
                clockUri = store::timelineClockUri, exportFps = 25.0) { clip, start -> GradeEffect(looks, clip, start) }
            runner.runOnMainSync {
                transformer = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.countDown()
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            error.set(exportException)
                            done.countDown()
                        }
                    }).build().also { it.start(composition, output.absolutePath) }
            }
            assertTrue("Timed out exporting tracked graphics", done.await(30, TimeUnit.SECONDS))
            error.get()?.let { throw AssertionError("Tracking export failed", it) }
            assertTrackedExport(output, tracked)
        } finally {
            runner.runOnMainSync { transformer?.cancel() }
            output.delete()
        }
    }

    private fun assertTrackedExport(output: File, tracked: VideoClip) {
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(output.path)
            for (timeMs in listOf(200L, 2_100L)) {
                val frame = requireNotNull(reader.getFrameAtTime(timeMs * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    val xs = (0 until frame.width).filter { x ->
                        val pixel = frame.getPixel(x, frame.height / 2)
                        Color.red(pixel) - Color.green(pixel) > 100
                    }
                    assertTrue("Graphic should be visible at $timeMs", xs.isNotEmpty())
                    val center = (xs.first() + xs.last()) * .5f / frame.width
                    assertEquals(requireNotNull(tracked.shapeAt(timeMs))[ShapeField.X], center, .04f)
                } finally { frame.recycle() }
            }
        }
    }

    private fun button(label: Int, scroll: Boolean = false) {
        val node = compose.onNode(hasText(context.getString(label)))
        if (scroll) node.performScrollTo()
        node.performClick()
    }
}
