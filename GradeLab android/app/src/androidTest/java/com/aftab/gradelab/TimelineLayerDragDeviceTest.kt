package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.descendants
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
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
import com.aftab.gradelab.editor.MainTrackId
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.ShapeField
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TrackHeight
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoCodec
import com.aftab.gradelab.editor.VideoQuality
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.editTime
import com.aftab.gradelab.editor.readWaveform
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimelineLayerDragDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun tappingCompactLayersKeepsTheScrubbedFrameAndKeyframesTheShapeEnd() =
        withProject(twoClips = true) { model, _, _, _ ->
            // Two shots run for 3.2 s, leaving footage beyond the 3 s graphics.
            compose.onNode(hasContentDescription(context.getString(R.string.timeline_snap))).performClick()
            fun compactSelection(): String = compose.runOnIdle {
                val id = requireNotNull(model.state.selectedClip)
                val row = requireNotNull(model.state.timeline?.findClip(id)).track
                model.setTrack(row.id) { it.copy(height = TrackHeight.Compact) }
                id
            }
            compose.runOnIdle { model.addShape() }
            val shape = compactSelection()
            compose.runOnIdle { model.addText() }
            val text = compactSelection()
            fun scrub(time: Long) = compose.runOnIdle {
                model.beginScrub()
                model.scrubTo(time)
                model.finishActiveScrub()
            }
            fun tapGraphic(id: String, expectedTime: Long) {
                val asset = model.state.assets.getValue(id)
                val range = context.getString(R.string.clip_range, editTime(0), editTime(3_000))
                compose.onNode(hasContentDescription("${asset.name}, $range"))
                    .assertHeightIsEqualTo(48.dp).performTouchInput { click() }
                compose.runOnIdle {
                    assertEquals(id, model.state.selectedClip)
                    assertEquals(expectedTime, model.state.playheadMs)
                }
            }
            scrub(1_240)
            tapGraphic(shape, 1_240)
            tapGraphic(text, 1_240)
            tapGraphic(text, 1_240)
            compose.onNode(firstClip).performTouchInput { click() }
            assertEquals(1_240L, model.state.playheadMs)
            scrub(2_960)
            tapGraphic(shape, 2_960)
            scrub(3_000)
            tapGraphic(shape, 2_960)
            val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            compose.onNode(tab and hasText(context.getString(R.string.shape_track))).performClick()
            val action = context.getString(R.string.keyframe_action_label, context.getString(R.string.add_keyframe),
                context.getString(ShapeField.Scale.label))
            compose.onNode(hasContentDescription(action)).performScrollTo().assertIsEnabled().performClick()
            val clip = requireNotNull(model.state.timeline?.findClip(shape)).item.clip
            assertEquals(2_960L, clip.animation.frames(ShapeField.Scale).single().sourceMs)
        }

    @Test
    fun pinchingTheRulerZoomsBothWaysWithoutChangingTheEdit() =
        withProject(twoClips = true) { model, _, _, _ ->
            val ruler = compose.onNode(hasContentDescription(context.getString(R.string.scrub)))
            val zoomIn = compose.onNode(hasContentDescription(context.getString(R.string.timeline_clip_zoom_in)))
            val before = compose.runOnIdle { Triple(model.state.playheadMs, model.state.selectedClip, model.state.timeline) }
            zoomIn.assertIsEnabled()
            ruler.performTouchInput {
                pinch(percentOffset(.42f, .5f), percentOffset(.06f, .5f),
                    percentOffset(.58f, .5f), percentOffset(.94f, .5f))
            }
            zoomIn.assertIsNotEnabled()
            ruler.performTouchInput {
                pinch(percentOffset(.06f, .5f), percentOffset(.42f, .5f),
                    percentOffset(.94f, .5f), percentOffset(.58f, .5f))
            }
            zoomIn.assertIsEnabled()
            assertEquals(before, compose.runOnIdle { Triple(model.state.playheadMs, model.state.selectedClip, model.state.timeline) })
        }

    @Test
    fun holdingAndDraggingTheOnlyMainClipAboveItsTrackCreatesAnOverlay() = withProject(twoClips = false) { model, store, project, _ ->
        val initial = requireNotNull(project.timeline)
        val id = initial.clips.single().id
        lift(firstClip)
        compose.waitUntil(20_000) {
            model.state.timeline?.findClip(id)?.track?.kind == TimelineMedia.Overlay && model.state.frameVisible
        }
        val moved = requireNotNull(model.state.timeline)
        assertEquals(0L, moved.findClip(id)?.item?.timeMs)
        assertTrue(moved.clips.isEmpty())
        assertEquals(moved, store.list().single { it.id == project.id }.timeline)
        compose.runOnIdle { model.undoGrade() }
        compose.waitUntil(20_000) { model.state.timeline == initial && model.state.frameVisible }
        assertEquals(MainTrackId, model.state.timeline?.findClip(id)?.track?.id)
    }

    @Test
    fun liftingEitherOfTwoClipsKeepsTheirTimesAndTheOverlayCanMoveBothWays() = withProject(twoClips = true) { model, store, project, _ ->
        val initial = requireNotNull(project.timeline)
        val (first, second) = initial.clips
        lift(firstClip)
        compose.waitUntil(20_000) {
            model.state.timeline?.findClip(first.id)?.track?.kind == TimelineMedia.Overlay && model.state.frameVisible
        }
        val firstLifted = requireNotNull(model.state.timeline)
        assertEquals(1_600L, firstLifted.startOf(second.id))
        assertEquals(0L, firstLifted.findClip(first.id)?.item?.timeMs)
        assertEquals(firstLifted, store.list().single { it.id == project.id }.timeline)

        compose.runOnIdle { model.undoGrade() }
        compose.waitUntil(20_000) { model.state.timeline == initial && model.state.frameVisible }

        lift(secondClip, driftDp = 4f)
        compose.waitUntil(20_000) {
            model.state.timeline?.findClip(second.id)?.track?.kind == TimelineMedia.Overlay && model.state.frameVisible
        }
        val lifted = requireNotNull(model.state.timeline)
        assertEquals(0L, lifted.startOf(first.id))
        val cut = requireNotNull(lifted.findClip(second.id)).item.timeMs
        assertEquals(1_600L, cut)
        move(secondClip, 44f)

        val timeline = compose.runOnIdle { requireNotNull(model.state.timeline) }
        val later = requireNotNull(timeline.findClip(second.id)).item.timeMs
        assertTrue("Expected the overlay to move later than $cut ms, got $later ms", later > cut + 700L)
        compose.waitUntil("preview frame after moving the overlay later", 20_000) { model.state.frameVisible }
        assertEquals(0L, timeline.startOf(first.id))
        assertEquals(timeline, store.list().single { it.id == project.id }.timeline)

        // The exported timeline has picture on both tracks and black where the edit leaves a gap.
        compose.runOnIdle {
            model.showExportOptions()
            model.startExport(ExportSettings.Video(ExportDimensions(640, 360), VideoQuality.High,
                codec = VideoCodec.H264, type = ExportFileType.Mp4, fps = 25.0))
        }
        compose.waitUntil(30_000) { model.state.export is ExportState.Saved || model.state.export is ExportState.Problem }
        val output = checkNotNull(model.state.export as? ExportState.Saved) { "Export failed: ${model.state.export}" }
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(output.file.path)
            fun sample(time: Long): Int {
                val picture = requireNotNull(reader.getFrameAtTime(time * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST))
                return try { picture.getPixel(picture.width / 2, picture.height / 2) } finally { picture.recycle() }
            }
            assertTrue(Color.green(sample(400)) > 100)
            assertTrue(Color.green(sample((cut + later) / 2)) < 20)
            assertTrue(Color.green(sample(later + 400)) > 100)
        }
        compose.runOnIdle { model.dismissExport() }

        move(secondClip, -44f)
        compose.waitUntil(20_000) {
            (model.state.timeline?.findClip(second.id)?.item?.timeMs ?: Long.MAX_VALUE) < later - 700L && model.state.frameVisible
        }
        assertEquals(0L, model.state.timeline?.startOf(first.id))
    }

    @Test
    fun splitClipPlaysAcrossTheLiftedCutAndShowsNewTextWithSound() =
        withProject(twoClips = false, audioSplit = true) { model, _, project, activity ->
            val original = requireNotNull(project.timeline).clips.single()
            val asset = project.assets.getValue(original.assetId)
            awaitFrame(model, activity) { Color.red(it[6, 6]) > 180 }
            compose.runOnIdle {
                model.selectClip(original.id)
                model.seekClipSource(original.id, 1_266)
                model.splitAtPlayhead()
            }
            compose.waitUntil("split timeline is ready", 15_000) {
                model.state.ready && model.state.timeline?.clips?.size == 2
            }
            val second = requireNotNull(model.state.timeline).clips.last()
            compose.onNode(hasContentDescription(context.getString(R.string.timeline_clip_zoom_in))).performClick()
            val range = context.getString(R.string.clip_range, editTime(second.startMs), editTime(second.endMs))
            lift(hasContentDescription("${asset.name}, $range", substring = true))
            compose.waitUntil("the lifted shot has a visible preview", 20_000) {
                model.state.timeline?.findClip(second.id)?.track?.kind == TimelineMedia.Overlay &&
                    model.state.ready && model.state.frameVisible
            }
            assertEquals(1_266L, model.state.timeline?.findClip(second.id)?.item?.timeMs)
            assertEquals(false, model.state.timelineVideoColor?.composite)
            for (time in listOf(200L, 1_600L, 0L, 1_550L)) {
                compose.runOnIdle {
                    model.beginScrub()
                    model.scrubTo(time)
                    model.finishActiveScrub()
                }
                awaitFrame(model, activity) {
                    if (time < 1_266L) Color.red(it[6, 6]) > 180 else Color.green(it[6, 6]) > 180
                }
            }
            compose.runOnIdle {
                model.undoGrade()
            }
            compose.waitUntil("undo puts the clip back on Main Video", 15_000) {
                model.state.timeline?.findClip(second.id)?.track?.id == MainTrackId && model.state.frameVisible
            }
            compose.runOnIdle { model.redoGrade() }
            compose.waitUntil("redo resumes the overlay preview", 15_000) {
                model.state.timeline?.findClip(second.id)?.track?.kind == TimelineMedia.Overlay && model.state.frameVisible
            }
            compose.runOnIdle {
                model.seekClipSource(original.id, 0)
                model.togglePlayback()
            }
            compose.waitUntil("playback crosses the cut", 18_000) {
                model.state.playbackFailed || model.state.playheadMs > 1_820
            }
            assertFalse("Audio and video should play through the cut", model.state.playbackFailed)
            awaitFrame(model, activity) { Color.green(it[6, 6]) > 180 }
            var text: String? = null
            compose.runOnIdle {
                if (model.state.playing) model.togglePlayback()
                model.seekClipSource(second.id, second.startMs)
                model.addText { text = it }
            }
            assertEquals(1_266L, model.state.timeline?.findClip(requireNotNull(text))?.item?.timeMs)
            awaitFrame(model, activity, ::hasWhiteTitle)
            compose.runOnIdle { model.seekClipSource(second.id, second.startMs + 100) }
            awaitFrame(model, activity) { Color.green(it[6, 6]) > 160 && hasWhiteTitle(it) }
            compose.runOnIdle {
                model.showExportOptions()
                check(model.state.export is ExportState.Configuring)
                model.startExport(ExportSettings.Video(ExportDimensions(640, 360), VideoQuality.High,
                    codec = VideoCodec.H264, type = ExportFileType.Mp4, fps = 30.0))
            }
            compose.waitUntil("the edited timeline exports", 40_000) {
                model.state.export is ExportState.Saved || model.state.export is ExportState.Problem
            }
            val output = checkNotNull(model.state.export as? ExportState.Saved) { "Export failed: ${model.state.export}" }
            val peaks = runBlocking { readWaveform(context, Uri.fromFile(output.file), 0, 2_500, bucketMs = 20) }
            val audio = requireNotNull(peaks) { "Export has no audio track" }
            assertTrue("Sound should be present on both sides of the cut",
                (59..67).all { audio[it] > .02f })
            compose.runOnIdle { model.dismissExport() }
        }

    @Test
    fun textKeyboardKeepsPortraitPreviewStillAndDoneShowsTheEditedTitle() =
        withProject(twoClips = false) { model, _, _, activity ->
            fun hasVideo(image: Bitmap): Boolean =
                Color.green(image[12, 32]) > 150 && Color.green(image[52, 32]) > 150
            fun imeVisible(): Boolean = compose.runOnIdle {
                ViewCompat.getRootWindowInsets(activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) == true
            }
            fun surfaceBounds(surface: SurfaceView): Rect = compose.runOnIdle {
                val location = IntArray(2)
                surface.getLocationOnScreen(location)
                Rect(location[0], location[1], location[0] + surface.width, location[1] + surface.height)
            }
            compose.runOnIdle { model.setCanvasSize(ExportDimensions(360, 640)) }
            awaitFrame(model, activity, ::hasVideo)
            compose.onNode(hasText(context.getString(R.string.workspace_text))).performClick()
            val surface = previewSurface(activity)
            val bounds = surfaceBounds(surface)
            assertTrue("The fixture must use a portrait canvas", bounds.height() > bounds.width())
            val playhead = model.state.playheadMs

            compose.onNode(hasText(context.getString(R.string.text_add))).performClick()
            compose.waitUntil("the software keyboard is visible", 12_000, ::imeVisible)
            assertSame(surface, previewSurface(activity))
            assertEquals("The keyboard must not resize or move the preview", bounds, surfaceBounds(surface))
            val field = compose.onNode(hasSetTextAction())
            field.performTextReplacement("")
            awaitFrame(model, activity) { hasVideo(it) && !hasWhiteTitle(it) }
            field.performTextReplacement("TITLE")
            compose.onNode(hasText("Done")).performTouchInput { click() }

            compose.waitUntil("the software keyboard is hidden", 12_000) { !imeVisible() }
            assertSame(surface, previewSurface(activity))
            assertEquals(bounds, surfaceBounds(surface))
            assertEquals(playhead, model.state.playheadMs)
            val title = model.state.timeline?.findClip(requireNotNull(model.state.selectedClip))
            assertEquals("TITLE", title?.item?.clip?.textLayer?.text)
            awaitFrame(model, activity) { hasVideo(it) && hasWhiteTitle(it) }
        }

    private fun hasWhiteTitle(image: Bitmap): Boolean = (20..43).any { y ->
        (18..45).any { x ->
            val pixel = image[x, y]
            Color.red(pixel) > 190 && Color.green(pixel) > 190 && Color.blue(pixel) > 190
        }
    }

    private fun awaitFrame(model: EditorModel, activity: MainActivity, matches: (Bitmap) -> Boolean) {
        compose.waitUntil("video preview is ready", 12_000) { model.state.ready && model.state.frameVisible }
        val surface = previewSurface(activity)
        val bitmap = createBitmap(64, 64)
        try {
            compose.waitUntil("displayed video frame matches", 12_000) {
                val copied = CountDownLatch(1)
                var result = PixelCopy.ERROR_SOURCE_NO_DATA
                PixelCopy.request(surface, bitmap, { status ->
                    result = status
                    copied.countDown()
                }, Handler(Looper.getMainLooper()))
                copied.await(1, TimeUnit.SECONDS) && result == PixelCopy.SUCCESS && matches(bitmap)
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun previewSurface(activity: MainActivity): SurfaceView = compose.runOnIdle {
        (activity.window.decorView as ViewGroup).descendants.filterIsInstance<SurfaceView>().single()
    }

    private fun lift(clip: SemanticsMatcher, driftDp: Float = 0f) {
        val node = compose.onNode(clip)
        val drift = driftDp * context.resources.displayMetrics.density
        node.performTouchInput {
            down(center)
            advanceEventTime(850L)
            moveTo(Offset(center.x + drift, -12f))
        }
        compose.onNode(hasText(context.getString(R.string.timeline_new_layer_drop))).assertExists()
        node.performTouchInput { up() }
    }

    private fun move(clip: SemanticsMatcher, deltaDp: Float) {
        val dx = deltaDp * context.resources.displayMetrics.density
        val node = compose.onNode(clip)
        node.performTouchInput {
            down(center)
            advanceEventTime(850L)
            moveBy(Offset(dx, 0f))
        }
        node.performTouchInput { up() }
    }

    private fun withProject(twoClips: Boolean, audioSplit: Boolean = false,
        test: (EditorModel, ProjectStore, SavedProject, MainActivity) -> Unit) {
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val asset = if (audioSplit) VideoAsset(id, "Split preview fixture", 2_500, 33, 320, 180, true, nominalFrameRate = 30.0)
            else VideoAsset(id, "First shot", 3_000, 40, 192, 108, false)
        val other = asset.copy(id = UUID.randomUUID().toString(), name = "Second shot")
        val assets = if (twoClips) listOf(asset, other) else listOf(asset)
        val length = if (twoClips) 1_600L else asset.durationMs
        val timeline = VideoTimeline(assets.map { it.fullClip(UUID.randomUUID().toString()).copy(endMs = length) })
        val name = if (audioSplit) "Split overlay preview check" else "Layer drag device check"
        val project = SavedProject(id, name, assets = assets.associateBy(VideoAsset::id), timeline = timeline)
        var activity: MainActivity? = null
        try {
            val fixture = if (audioSplit) "split-overlay-audio.mp4" else "track-matte-green.mp4"
            for (video in assets) instrumentation.context.assets.open(fixture).use { raw ->
                store.retimedFile(video.id).outputStream().use { destination -> raw.copyTo(destination) }
            }
            store.save(project, durable = true)
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
            ).bufferedReader().use { it.readText() }
            val main = compose.runOnIdle {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single()
            }
            activity = main
            val model = compose.runOnIdle { ViewModelProvider(main)[EditorModel::class.java] }
            val card = hasText(project.name)
            val skip = hasText(context.getString(R.string.onboarding_skip))
            compose.waitUntil(15_000) { compose.onAllNodes(card or skip).fetchSemanticsNodes().isNotEmpty() }
            if (compose.onAllNodes(skip).fetchSemanticsNodes().isNotEmpty()) compose.onNode(skip).performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(card).fetchSemanticsNodes().size == 1 }
            compose.onNode(card).performClick()
            compose.waitUntil(20_000) { model.state.ready && model.state.frameVisible }
            test(model, store, project, main)
            compose.runOnIdle { model.closeClip() }
        } finally {
            activity?.let { main -> compose.runOnIdle { main.finish() } }
            store.remove(store.list().firstOrNull { it.id == id } ?: project)
        }
    }

    private val firstClip = hasContentDescription("First shot", substring = true)
    private val secondClip = hasContentDescription("Second shot", substring = true)
}
