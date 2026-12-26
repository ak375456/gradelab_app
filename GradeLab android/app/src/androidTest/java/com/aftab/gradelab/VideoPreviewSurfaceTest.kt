package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.ui.PlayerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.EditorScreen
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.LayerMask
import com.aftab.gradelab.editor.LayerMaskField
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.ShapeField
import com.aftab.gradelab.editor.ShapeInk
import com.aftab.gradelab.editor.ShapeLayer
import com.aftab.gradelab.editor.TextField
import com.aftab.gradelab.editor.TextLayer
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
import com.aftab.gradelab.editor.TrackMatte
import com.aftab.gradelab.editor.TransitionStyle
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.ui.theme.GradeLabTheme
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class VideoPreviewSurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun editorPreviewAttachesAndDetachesCompositionPlayer() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val view = LayoutInflater.from(context).inflate(R.layout.video_preview, null) as PlayerView
            assertTrue(view.videoSurfaceView is SurfaceView)
            val player = CompositionPlayer.Builder(context).build()
            try {
                view.player = player
                view.player = null
            } finally {
                player.release()
            }
        }
    }

    @Test
    fun canvasResizeRendersThePausedFrameOnTheNewSurface() {
        val store = ProjectStore(compose.activity.application)
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "Portrait", 2_000, 40, 144, 256, false, TimelineMedia.Image, nominalFrameRate = 25.0)
        val timeline = VideoTimeline(listOf(asset.fullClip(id)))
        val project = SavedProject(id, asset.name, assets = mapOf(id to asset), timeline = timeline)
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[EditorModel::class.java] }
        try {
            compose.waitUntil(10_000) { !model.loadingProjects }
            storeGreenImage(store, asset)
            compose.setContent {
                GradeLabTheme {
                    model.state.source?.let { EditorScreen(it, model, {}, false, {}) }
                }
            }
            compose.runOnIdle { model.openProject(project) }
            val original = awaitFrame(model)
            compose.runOnIdle {
                val player = model.player
                model.beginScrub()
                for (position in 40L..520L step 40) model.scrubTo(position)
                assertEquals(520L, model.scrubPosition)
                assertEquals(0L, model.state.playheadMs)
                assertSame(player, model.player)
                model.finishActiveScrub()
                assertNull(model.scrubPosition)
                assertEquals(520L, model.state.playheadMs)
                assertFalse(model.state.playing)
            }
            val landscape = ExportDimensions(256, 144)
            compose.runOnIdle { model.setCanvasSize(landscape) }
            val resized = awaitFrame(model)
            assertNotSame(original, resized)
            assertTrue(resized.width > resized.height)
            compose.runOnIdle {
                assertEquals(landscape, model.state.canvas.size)
                assertEquals(520L, model.state.playheadMs)
                assertFalse(model.state.playing)
                model.undoGrade()
            }
            val restored = awaitFrame(model)
            assertNotSame(resized, restored)
            assertTrue(restored.width < restored.height)
            compose.runOnIdle { assertEquals(520L, model.state.playheadMs) }
        } finally {
            compose.runOnIdle { model.closeClip() }
            store.remove(project)
        }
    }

    @Test
    fun scrubbingShowsMotionInBothDirectionsBeforeReleasingAtAnExactTime() {
        val store = ProjectStore(compose.activity.application)
        val id = UUID.randomUUID().toString()
        val video = VideoAsset(id, "Motion", 2_400, 40, 320, 180, false)
        val timeline = VideoTimeline(listOf(video.fullClip(id)))
        val project = SavedProject(id, video.name, assets = mapOf(id to video), timeline = timeline)
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[EditorModel::class.java] }
        // The fixture's bright patch moves horizontally across a dark background.
        fun Bitmap.brightAt(x: Int) = (0 until height).any { Color.green(this[x, it]) > 145 }
        try {
            compose.waitUntil(10_000) { !model.loadingProjects }
            InstrumentationRegistry.getInstrumentation().context.assets.open("graphic-track-motion.mp4").use { input ->
                store.retimedFile(id).outputStream().use { input.copyTo(it) }
            }
            compose.setContent {
                GradeLabTheme { model.state.source?.let { EditorScreen(it, model, {}, false, {}) } }
            }
            compose.runOnIdle { model.openProject(project) }
            val surface = awaitFrame(model) { it.brightAt(15) && !it.brightAt(31) }
            compose.runOnIdle {
                model.beginScrub(liveInspector = false)
                for (time in 40L..2_160L step 40) model.scrubTo(time)
            }
            assertSame(surface, awaitFrame(model) { it.brightAt(31) && !it.brightAt(15) })
            compose.runOnIdle {
                assertEquals(0L, model.state.playheadMs)
                model.scrubTo(200L)
            }
            assertSame(surface, awaitFrame(model) { it.brightAt(15) && !it.brightAt(31) })
            compose.runOnIdle {
                model.scrubTo(2_133L)
                model.finishActiveScrub()
                assertNull(model.scrubPosition)
                assertEquals(2_133L, model.state.playheadMs)
                assertFalse(model.state.playing)
            }
            assertSame(surface, awaitFrame(model) { it.brightAt(31) && !it.brightAt(15) })
            compose.waitUntil(2_000) { model.scrubImage == null }
            compose.runOnIdle {
                model.beginScrub(liveInspector = false)
                for (time in listOf(1_880L, 320L, 1_760L, 200L)) model.scrubTo(time)
                model.finishActiveScrub()
                assertEquals(200L, model.state.playheadMs)
                model.togglePlayback()
            }
            compose.waitUntil(10_000) { model.state.playheadMs > 800L }
            compose.runOnIdle {
                assertFalse(model.state.playbackFailed)
                assertNull(model.scrubPosition)
                if (model.state.playing) model.togglePlayback()
            }
        } finally {
            compose.runOnIdle { model.closeClip() }
            store.remove(project)
        }
    }

    @Test
    fun shapeEditsRepaintTheActualPausedFrameWithoutMovingThePlayhead() {
        val store = ProjectStore(compose.activity.application)
        val id = UUID.randomUUID().toString()
        val shapeId = UUID.randomUUID().toString()
        val background = VideoAsset(id, "Portrait", 2_000, 40, 144, 256, false, TimelineMedia.Image, nominalFrameRate = 25.0)
        val artwork = background.copy(id = shapeId, name = "Rectangle", type = TimelineMedia.Shape)
        val rectangle = artwork.fullClip(shapeId).copy(shapeLayer = ShapeLayer())
        val timeline = VideoTimeline(listOf(background.fullClip(id)), layers = listOf(
            TimelineTrackLayer(shapeId, TimelineMedia.Shape, items = listOf(PlacedClip(rectangle, 0))),
        ))
        val project = SavedProject(id, background.name, assets = mapOf(id to background, shapeId to artwork), timeline = timeline)
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[EditorModel::class.java] }
        try {
            storeGreenImage(store, background)
            compose.setContent {
                GradeLabTheme {
                    model.state.source?.let { EditorScreen(it, model, {}, false, {}) }
                }
            }
            compose.waitUntil(10_000) { !model.loadingProjects }
            compose.runOnIdle { model.openProject(project) }
            val surface = awaitFrame(model) { Color.blue(it.getPixel(24, 24)) > 180 }
            val player = compose.runOnIdle { model.player }

            compose.runOnIdle {
                model.setCompositingFields(shapeId, listOf(
                    ShapeField.X to .76f,
                    ShapeField.Y to .52f,
                    ShapeField.Width to .25f,
                    ShapeField.Height to .65f,
                ))
            }
            val resized = awaitFrame(model) {
                Color.green(it.getPixel(24, 24)) > 150 && Color.blue(it.getPixel(36, 31)) > 180
            }
            assertSame(surface, resized)
            compose.runOnIdle {
                assertEquals(0L, model.state.playheadMs)
                assertSame(player, model.player)
                model.setShapeInk(shapeId, ShapeInk.Fill, Color.RED)
            }
            awaitFrame(model) {
                val color = it.getPixel(36, 31)
                Color.red(color) > 180 && Color.blue(color) < 70
            }
            compose.runOnIdle {
                assertEquals(0L, model.state.playheadMs)
                assertFalse(model.state.playing)
                model.removeClip(shapeId)
                assertTrue(model.state.timeline?.layers.orEmpty().none { it.kind == TimelineMedia.Shape })
            }
            awaitFrame(model)
            compose.runOnIdle { model.undoGrade() }
            awaitFrame(model) { Color.red(it.getPixel(36, 31)) > 180 }
            compose.runOnIdle { model.redoGrade() }
            awaitFrame(model)
        } finally {
            compose.runOnIdle { model.closeClip() }
            store.remove(project)
        }
    }

    @Test
    fun maskMoveRepaintsTheActualPausedFootageWithoutMovingThePlayhead() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val store = ProjectStore(compose.activity.application)
        val id = UUID.randomUUID().toString()
        val video = VideoAsset(id, "Mask video", 3_000, 40, 192, 108, false)
        val timeline = VideoTimeline(listOf(video.fullClip(id)))
        val project = SavedProject(id, video.name, assets = mapOf(id to video), timeline = timeline)
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[EditorModel::class.java] }
        val time = 920L
        val upperLeft = 14 to 16
        val lowerRight = 34 to 31
        fun Bitmap.greenAt(point: Pair<Int, Int>) = Color.green(this[point.first, point.second])
        fun unmasked(frame: Bitmap) = frame.greenAt(upperLeft) > 150 && frame.greenAt(lowerRight) > 150
        fun topMask(frame: Bitmap) = frame.greenAt(upperLeft) > 150 && frame.greenAt(lowerRight) < 60
        fun bottomMask(frame: Bitmap) = frame.greenAt(upperLeft) < 60 && frame.greenAt(lowerRight) > 150
        try {
            instrumentation.context.assets.open("track-matte-green.mp4").use { input ->
                store.retimedFile(id).outputStream().use { input.copyTo(it) }
            }
            compose.setContent {
                GradeLabTheme { model.state.source?.let { EditorScreen(it, model, {}, false, {}) } }
            }
            compose.waitUntil(10_000) { !model.loadingProjects }
            compose.runOnIdle { model.openProject(project) }
            awaitFrame(model, ::unmasked)
            compose.runOnIdle {
                model.selectClip(id)
                model.seekClipSource(id, time)
            }
            awaitFrame(model, ::unmasked)
            compose.runOnIdle {
                assertEquals(time, model.state.playheadMs)
                model.setLayerMask(id, LayerMask()
                    .with(LayerMaskField.X, .30f)
                    .with(LayerMaskField.Y, .34f)
                    .with(LayerMaskField.Width, .36f)
                    .with(LayerMaskField.Height, .36f))
            }
            val surface = awaitFrame(model, ::topMask)
            val player = compose.runOnIdle { model.player }
            compose.runOnIdle {
                model.setCompositingFields(id, listOf(LayerMaskField.X to .72f, LayerMaskField.Y to .66f))
            }
            assertSame(surface, awaitFrame(model, ::bottomMask))
            compose.runOnIdle {
                assertSame(player, model.player)
                assertEquals(time, model.state.playheadMs)
                assertFalse(model.state.playing)
                model.commitGrade()
                model.undoGrade()
            }
            assertSame(surface, awaitFrame(model, ::topMask))
            compose.runOnIdle {
                assertSame(player, model.player)
                assertEquals(time, model.state.playheadMs)
                model.setLayerMask(id, null)
            }
            awaitFrame(model, ::unmasked)
            compose.runOnIdle { assertEquals(time, model.state.playheadMs) }
        } finally {
            compose.runOnIdle { model.closeClip() }
            store.remove(project)
        }
    }

    @Test
    fun trackMatteTextVisibilityRefreshesThePausedVideoInPlace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val store = ProjectStore(compose.activity.application)
        val id = UUID.randomUUID().toString()
        val textId = UUID.randomUUID().toString()
        val video = VideoAsset(id, "Matte video", 3_000, 40, 192, 108, false)
        val artwork = video.copy(id = textId, type = TimelineMedia.Text)
        val title = artwork.fullClip(textId).copy(textLayer = TextLayer("TEXT").with(TextField.Size, 46f),
            trackMatte = TrackMatte(id, showSource = true))
        val track = TimelineTrackLayer(textId, TimelineMedia.Text, items = listOf(PlacedClip(title, 0)))
        val next = video.fullClip(UUID.randomUUID().toString()).copy(endMs = 1_200)
        val timeline = VideoTimeline(listOf(video.fullClip(id), next), layers = listOf(track))
        val project = SavedProject(id, video.name, assets = mapOf(id to video, textId to artwork), timeline = timeline)
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[EditorModel::class.java] }
        fun textPresent(frame: Bitmap) = (12..36).any { x ->
            (12..36).any { y -> Color.red(frame[x, y]) > 200 && Color.blue(frame[x, y]) > 200 }
        }
        fun greenPresent(frame: Bitmap) = (12..36).any { x -> (12..36).any { y -> Color.green(frame[x, y]) > 160 } }
        try {
            instrumentation.context.assets.open("track-matte-green.mp4").use { input ->
                store.retimedFile(id).outputStream().use { input.copyTo(it) }
            }
            compose.setContent {
                GradeLabTheme { model.state.source?.let { EditorScreen(it, model, {}, false, {}) } }
            }
            compose.waitUntil(10_000) { !model.loadingProjects }
            compose.runOnIdle { model.openProject(project) }
            awaitFrame(model, ::textPresent)
            compose.runOnIdle { model.seekClipSource(textId, 920) }
            awaitFrame(model, ::textPresent)
            val player = compose.runOnIdle { model.player }
            repeat(2) {
                compose.runOnIdle { model.setTrack(textId) { it.copy(hidden = true) } }
                awaitFrame(model) { greenPresent(it) && !textPresent(it) }
                compose.runOnIdle { model.setTrack(textId) { it.copy(hidden = false) } }
                awaitFrame(model, ::textPresent)
            }
            compose.runOnIdle {
                assertSame(player, model.player)
                assertEquals(920L, model.state.playheadMs)
                assertFalse(model.state.playing)
                model.setTrackMatte(textId, null)
            }
            awaitFrame(model) { greenPresent(it) }
            compose.runOnIdle { model.setTrackMatte(id, TrackMatte(textId)) }
            awaitFrame(model) { greenPresent(it) && Color.green(it[6, 6]) < 60 }
            compose.runOnIdle { model.setTrack(textId) { it.copy(hidden = true) } }
            awaitFrame(model) { !greenPresent(it) }
            compose.runOnIdle { model.undoGrade() }
            awaitFrame(model) { greenPresent(it) && Color.green(it[6, 6]) < 60 }
            compose.runOnIdle {
                assertEquals(false, model.state.timelineVideoColor?.composite)
                model.seekClipSource(id, 2_600)
                model.togglePlayback()
            }
            compose.waitUntil(10_000) { model.state.playheadMs >= 3_150 }
            awaitFrame(model) { Color.green(it[6, 6]) > 150 }
        } finally {
            compose.runOnIdle { model.closeClip() }
            store.remove(project)
        }
    }

    @Test
    fun slideLeftRendersAfterEditingAndReopening() {
        val store = ProjectStore(compose.activity.application)
        val id = UUID.randomUUID().toString()
        val video = VideoAsset(id, "Transition", 3_000, 40, 192, 108, false)
        val timeline = VideoTimeline(listOf(video.fullClip(id)))
        val project = SavedProject(id, video.name, assets = mapOf(id to video), timeline = timeline)
        val model = compose.runOnIdle { ViewModelProvider(compose.activity)[EditorModel::class.java] }
        try {
            compose.waitUntil(10_000) { !model.loadingProjects }
            InstrumentationRegistry.getInstrumentation().context.assets.open("track-matte-green.mp4").use { input ->
                store.retimedFile(id).outputStream().use { input.copyTo(it) }
            }
            val surfaceGeneration = mutableIntStateOf(0)
            compose.setContent {
                key(surfaceGeneration.intValue) {
                    GradeLabTheme { model.state.source?.let { EditorScreen(it, model, {}, false, {}) } }
                }
            }
            compose.runOnIdle { model.openProject(project) }
            awaitFrame(model)
            compose.runOnIdle {
                model.selectClip(id)
                model.seekClipSource(id, 1_440)
            }
            awaitFrame(model)
            compose.runOnIdle { model.chooseTransition(TransitionStyle.SlideLeft, null) {} }
            val firstSurface = awaitFrame(model)
            val pausedAt = compose.runOnIdle {
                surfaceGeneration.intValue++
                model.state.playheadMs
            }
            assertNotSame(firstSurface, awaitFrame(model))
            val edited = compose.runOnIdle {
                assertEquals(pausedAt, model.state.playheadMs)
                assertFalse(model.state.playbackFailed)
                val updated = requireNotNull(model.state.timeline)
                assertEquals(TransitionStyle.SlideLeft, updated.transitionAfter(id)?.style)
                model.closeClip()
                project.copy(timeline = updated)
            }
            compose.runOnIdle { model.openProject(edited) }
            awaitFrame(model)
        } finally {
            compose.runOnIdle { model.closeClip() }
            store.remove(project)
        }
    }

    private fun storeGreenImage(store: ProjectStore, asset: VideoAsset) {
        val fixture = createBitmap(asset.width, asset.height)
        try {
            fixture.eraseColor(Color.GREEN)
            store.storeTimelineImage(asset.id, fixture)
        } finally {
            fixture.recycle()
        }
    }

    private fun awaitFrame(
        model: EditorModel,
        matches: (Bitmap) -> Boolean = {
            Color.green(it.getPixel(24, 24)) > 150 && Color.green(it.getPixel(20, 24)) > 150
        },
    ): SurfaceView {
        compose.waitUntil(10_000) { model.state.ready && model.state.frameVisible }
        val surface = compose.runOnIdle {
            (compose.activity.window.decorView as ViewGroup).descendants.filterIsInstance<SurfaceView>().single()
        }
        val bitmap = createBitmap(48, 48)
        try {
            compose.waitUntil(10_000) {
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
        return surface
    }
}
