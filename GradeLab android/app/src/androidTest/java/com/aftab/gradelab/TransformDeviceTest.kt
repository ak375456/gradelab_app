package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.ClipFraming
import com.aftab.gradelab.editor.FramingControl
import com.aftab.gradelab.editor.GradeAnimation
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.LayerMask
import com.aftab.gradelab.editor.LayerMaskField
import com.aftab.gradelab.editor.LayerMaskKind
import com.aftab.gradelab.editor.ShapeField
import com.aftab.gradelab.editor.ShapeInk
import com.aftab.gradelab.editor.ShapeKind
import com.aftab.gradelab.editor.ShapeLayer
import com.aftab.gradelab.editor.TrackMatte
import com.aftab.gradelab.editor.TrackMatteMode
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
import com.aftab.gradelab.editor.VideoBlendEffect
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.VisualBlend
import com.aftab.gradelab.editor.mapClip
import com.aftab.gradelab.editor.timelineComposition
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class TransformDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = ProjectStore(context)

    @Test
    fun transformAndKeyframesReopenWithTheSamePlacementAndBlend() {
        val footage = asset("Source", TimelineMedia.Footage)
        val framing = ClipFraming(x = 60, zoom = 420, turns = 1, rotation = 17.5f, widthScale = 1.8f,
            heightScale = .65f, opacity = .65f, mirrored = true, flipped = true, blend = VisualBlend.Screen)
        val animation = GradeAnimation().put(FramingControl.Width, 100, 1.8f).put(FramingControl.Opacity, 250, .65f)
        val clip = footage.fullClip(id()).copy(animation = animation, framing = framing)
        val project = SavedProject(footage.id, "Transform test", assets = mapOf(footage.id to footage),
            timeline = VideoTimeline(listOf(clip)))
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == project.id })
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun exportBlendsOnlyPixelsCoveredByTheTransformedLayer() {
        val background = asset("Red", TimelineMedia.Image)
        val foreground = asset("Green", TimelineMedia.Image)
        val top = foreground.fullClip(id()).copy(framing =
            ClipFraming(zoom = 58, rotation = 31f, opacity = .6f, blend = VisualBlend.Multiply))
        val timeline = VideoTimeline(emptyList(), layers = listOf(
            TimelineTrackLayer(id(), TimelineMedia.Image, items = listOf(PlacedClip(background.fullClip(id()), 0))),
            TimelineTrackLayer(id(), TimelineMedia.Image, items = listOf(PlacedClip(top, 0))),
        ))
        val project = SavedProject(background.id, "Blend test", assets = listOf(background, foreground).associateBy(VideoAsset::id),
            timeline = timeline)
        try {
            writeSolid(background, Color.RED)
            writeSolid(foreground, Color.GREEN)
            val frame = render(project, timeline)
            try {
                val outside = frame[7, 7]
                val inside = frame[frame.width / 2, frame.height / 2]
                assertTrue(Color.red(outside) > 200 && Color.green(outside) < 35)
                assertTrue(Color.red(inside) in 40..225 && Color.green(inside) < 35)
                assertTrue(Color.red(outside) - Color.red(inside) > 35)
            } finally {
                frame.recycle()
            }
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun structuralMaskAndAnimatedShapeMatteRoundTripAndRenderTogether() {
        val background = asset("Red", TimelineMedia.Image)
        val foreground = asset("Green", TimelineMedia.Image)
        val virtual = asset("Shape", TimelineMedia.Shape)
        val matteId = id()
        val mask = LayerMask(LayerMaskKind.Rectangle)
            .with(LayerMaskField.Width, .5f).with(LayerMaskField.Height, .5f)
        val target = foreground.fullClip(id()).copy(layerMask = mask, trackMatte = TrackMatte(matteId))
        val artwork = ShapeLayer(ShapeKind.Ellipse, gradient = true).with(ShapeField.Height, .7f)
            .with(ShapeInk.GradientStart, Color.BLUE).with(ShapeInk.GradientEnd, Color.YELLOW)
        val animation = GradeAnimation().put(ShapeField.X, 0, .4f).put(ShapeField.X, 500, .6f)
        val matte = virtual.fullClip(matteId).copy(shapeLayer = artwork, animation = animation)
        val timeline = VideoTimeline(emptyList(), layers = listOf(
            TimelineTrackLayer(id(), TimelineMedia.Image, items = listOf(PlacedClip(background.fullClip(id()), 0))),
            TimelineTrackLayer(id(), TimelineMedia.Image, items = listOf(PlacedClip(target, 0))),
            TimelineTrackLayer(id(), TimelineMedia.Shape, items = listOf(PlacedClip(matte, 0))),
        ))
        val project = SavedProject(background.id, "Layer compositing test",
            assets = listOf(background, foreground, virtual).associateBy(VideoAsset::id), timeline = timeline)
        try {
            writeSolid(background, Color.RED)
            writeSolid(foreground, Color.GREEN)
            store.save(project)
            val reopened = store.list().single { it.id == project.id }
            assertEquals(project, reopened)
            val inverted = timeline.mapClip(target.id) { it.copy(trackMatte = TrackMatte(matteId, TrackMatteMode.AlphaInverted)) }
            for ((edit, inkAtCenter) in listOf(timeline to Color.GREEN, inverted to Color.RED)) {
                val frame = render(project, edit)
                try {
                    val center = frame[frame.width / 2, frame.height / 2]
                    val outsideMask = frame[frame.width / 2, frame.height / 8]
                    val outsideMatte = frame[frame.width * 7 / 10, frame.height / 2]
                    assertTrue(Color.red(outsideMask) > 190 && Color.green(outsideMask) < 45)
                    if (inkAtCenter == Color.GREEN) {
                        assertTrue(Color.green(center) > 160 && Color.red(center) < 60)
                        assertTrue(Color.red(outsideMatte) > 175 && Color.green(outsideMatte) < 70)
                    } else {
                        assertTrue(Color.red(center) > 175 && Color.green(center) < 70)
                        assertTrue(Color.green(outsideMatte) > 130 && Color.red(outsideMatte) < 80)
                    }
                } finally {
                    frame.recycle()
                }
            }
        } finally {
            store.remove(project)
        }
    }

    private fun render(project: SavedProject, timeline: VideoTimeline): Bitmap {
        val output = File.createTempFile("transform-blend-", ".mp4", context.cacheDir)
        val done = CountDownLatch(1)
        val error = AtomicReference<ExportException>()
        var transformer: Transformer? = null
        try {
            val looks = LookLibrary(context)
            val composition = timelineComposition(project, timeline, store::videoUri, clockUri = store::timelineClockUri,
                exportFps = 24.0) { clip, start -> GradeEffect(looks, clip, start) }
            assertTrue(composition.effects.videoEffects.any { it is VideoBlendEffect })
            instrumentation.runOnMainSync {
                transformer = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) = done.countDown()

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            error.set(exportException)
                            done.countDown()
                        }
                    }).build().also { it.start(composition, output.absolutePath) }
            }
            assertTrue("Timed out exporting the blended clip", done.await(30, TimeUnit.SECONDS))
            error.get()?.let { throw AssertionError("Blend export failed", it) }
            return MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(output.absolutePath)
                requireNotNull(retriever.getFrameAtTime(260_000, MediaMetadataRetriever.OPTION_CLOSEST))
            }
        } finally {
            instrumentation.runOnMainSync { transformer?.cancel() }
            output.delete()
        }
    }

    private fun asset(name: String, type: TimelineMedia) =
        VideoAsset(id(), name, 600, 42, 128, 128, false, type, nominalFrameRate = 24.0)

    private fun writeSolid(asset: VideoAsset, color: Int) {
        val image = createBitmap(asset.width, asset.height, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            store.storeTimelineImage(asset.id, image)
        } finally {
            image.recycle()
        }
    }

    private fun id(): String = UUID.randomUUID().toString()
}
