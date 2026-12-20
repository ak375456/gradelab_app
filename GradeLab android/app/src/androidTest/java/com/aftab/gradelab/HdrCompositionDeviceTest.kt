package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.opengl.EGLDisplay
import android.opengl.GLES20
import android.opengl.GLES30
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.MimeTypes
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultGlObjectsProvider
import androidx.media3.effect.DefaultVideoCompositor
import androidx.media3.effect.GlTextureProducer
import androidx.media3.effect.VideoCompositor
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.ClipTransition
import com.aftab.gradelab.editor.DirectProResExport
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.ProResEncoder
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
import com.aftab.gradelab.editor.TrackMatte
import com.aftab.gradelab.editor.TransitionStyle
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoCodec
import com.aftab.gradelab.editor.VideoColor
import com.aftab.gradelab.editor.VideoQuality
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.deviceCanEncodeHdr
import com.aftab.gradelab.editor.inspectVideo
import com.aftab.gradelab.editor.matchesHdrExport
import com.aftab.gradelab.editor.mediaColorInfo
import com.aftab.gradelab.editor.timelineComposition
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class HdrCompositionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun compositorBlendsHdrAboveReferenceWhiteAndRetainsFractionalAlpha() {
        val executor = Executors.newSingleThreadExecutor()
        val base = DefaultGlObjectsProvider()
        val provider = object : GlObjectsProvider by base {
            override fun createEglContext(display: EGLDisplay, openGlVersion: Int, attributes: IntArray) =
                base.createEglContext(display, 3, attributes)
        }
        val result = CompletableFuture<FloatArray>()
        val textures = mutableListOf<GlTextureInfo>()
        val listener = object : VideoCompositor.Listener {
            override fun onError(exception: VideoFrameProcessingException) {
                result.completeExceptionally(exception)
            }

            override fun onEnded() = Unit
        }
        val compositor = DefaultVideoCompositor(context, provider, executor, listener, { _, texture, _, _ ->
            GlUtil.focusFramebufferUsingCurrentContext(texture.fboId, texture.width, texture.height)
            val buffer = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asFloatBuffer()
            GLES30.glReadPixels(0, 0, 1, 1, GLES20.GL_RGBA, GLES20.GL_FLOAT, buffer)
            GlUtil.checkGlError()
            result.complete(FloatArray(4) { buffer.get(it) })
        }, 1)
        try {
            compositor.registerInputSource(0)
            compositor.registerInputSource(1)
            executor.submit {
                fun texture(red: Float, alpha: Float): GlTextureInfo {
                    val id = GlUtil.createTexture(2, 2, true)
                    val texture = provider.createBuffersForTexture(id, 2, 2)
                    textures += texture
                    GlUtil.focusFramebufferUsingCurrentContext(texture.fboId, 2, 2)
                    GLES30.glClearBufferfv(GLES30.GL_COLOR, 0, floatArrayOf(red, 0f, 0f, alpha), 0)
                    return texture
                }
                val producer = GlTextureProducer { }
                val color = VideoColor.Hlg.mediaColorInfo()
                compositor.queueInputTexture(1, producer, texture(.4f, .8f), color, 0)
                compositor.queueInputTexture(0, producer, texture(3.2f, .5f), color, 0)
                compositor.signalEndOfInputSource(1)
            }.get(10, TimeUnit.SECONDS)
            val (red, _, _, alpha) = result.get(10, TimeUnit.SECONDS)
            assertEquals(1.76f, red, .015f)
            assertEquals(.9f, alpha, .005f)
        } finally {
            executor.submit {
                textures.forEach(GlTextureInfo::release)
            }.get(10, TimeUnit.SECONDS)
            compositor.release()
            executor.submit { provider.release(GlUtil.getDefaultEglDisplay()) }.get(10, TimeUnit.SECONDS)
            executor.shutdownNow()
        }
    }

    @Test
    fun exportsCenteredTransitionAndOverlappingTrackMatteAsHlg() {
        assumeTrue("This phone has no HDR HEVC encoder", deviceCanEncodeHdr(VideoColor.Hlg))
        exportLayeredTimeline(VideoColor.Hlg)
    }

    @Test
    fun layeredHdrTimelineCanStillExportToSdr() = exportLayeredTimeline(VideoColor.Sdr)

    @Test
    fun directProResKeepsHlgWithTransitionAndMatte() = exportLayeredTimeline(VideoColor.Hlg, proRes = true)

    private fun exportLayeredTimeline(color: VideoColor, proRes: Boolean = false) {
        val folder = context.cacheDir.resolve("hdr-composition-${System.nanoTime()}").also { check(it.mkdir()) }
        try {
            // Keep both edges above hardware encoders' 128 px minimum so the test
            // verifies composition dimensions without triggering a codec resize.
            val size = ExportDimensions(320, 192)
            fun image(name: String, ink: Int): Uri {
                val file = folder.resolve("$name.png")
                val bitmap = createBitmap(size.width, size.height)
                try {
                    bitmap.eraseColor(ink)
                    file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally {
                    bitmap.recycle()
                }
                return Uri.fromFile(file)
            }
            val paths = mapOf("red" to image("red", Color.RED), "blue" to image("blue", Color.BLUE),
                "white" to image("white", Color.WHITE), "green" to image("green", Color.GREEN))
            val assets = paths.keys.associateWith { id ->
                VideoAsset(id, id, 800, 40, size.width, size.height, false, type = TimelineMedia.Image,
                    videoColor = if (id == "red") VideoColor.Hlg else VideoColor.Sdr)
            }
            val outgoing = assets.getValue("red").fullClip("out")
            val incoming = assets.getValue("blue").fullClip("in")
            val mask = assets.getValue("white").fullClip("mask")
            val overlay = assets.getValue("green").fullClip("overlay").copy(trackMatte = TrackMatte(mask.id))
            fun track(id: String, clip: com.aftab.gradelab.editor.VideoClip) =
                TimelineTrackLayer(id, TimelineMedia.Image, items = listOf(PlacedClip(clip, 600)))
            val timeline = VideoTimeline(listOf(outgoing, incoming), layers = listOf(track("masks", mask), track("over", overlay)))
                .withTransition(ClipTransition(outgoing.id, incoming.id, TransitionStyle.CrossDissolve, 400, centered = true))
            val project = SavedProject("hdr-composition", "HDR composition", assets = assets, timeline = timeline)
            val looks = LookLibrary(context)
            val composition = timelineComposition(project, timeline, { paths.getValue(it.id) },
                clockUri = { image("clock", Color.TRANSPARENT) }, outputColor = color, exportFps = 25.0) { clip, start ->
                GradeEffect(looks, clip, start)
            }
            val output = folder.resolve(if (proRes) "out.mov" else "out.mp4")
            val done = CompletableFuture<Unit>()
            var transformer: Transformer? = null
            try {
                instrumentation.runOnMainSync {
                    val mime = if (color.isHdr) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264
                    val builder = Transformer.Builder(context).setVideoMimeType(mime)
                        .setEncoderFactory(DefaultEncoderFactory.Builder(context).setEnableFallback(false).build())
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                done.complete(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                done.completeExceptionally(exportException)
                            }
                        })
                    if (proRes) {
                        val settings = ExportSettings.Video(size, VideoQuality.High,
                            color = color, codec = VideoCodec.ProRes422, fps = 25.0)
                        DirectProResExport(settings, timeline.durationMs * 1_000) { !done.isDone }
                            .configure(builder, DefaultEncoderFactory.Builder(context).build())
                    }
                    transformer = builder.build().also { it.start(composition, output.absolutePath) }
                }
                done.get(40, TimeUnit.SECONDS)
                if (proRes) {
                    val report = ProResEncoder.inspect(output, expectedColor = color)
                    assertEquals("ProRes 422", report.codec)
                    assertEquals(size, report.size)
                    return
                }
                if (color.isHdr) assertTrue("Exported video did not retain HLG", matchesHdrExport(output, color))
                val exported = inspectVideo(context, Uri.fromFile(output), "output", "Output")
                assertEquals(color, exported.videoColor)
                assertEquals(size.width, exported.width)
                assertEquals(size.height, exported.height)
                assertTrue(exported.durationMs in 1_550..1_650)
            } finally {
                instrumentation.runOnMainSync { transformer?.cancel() }
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
