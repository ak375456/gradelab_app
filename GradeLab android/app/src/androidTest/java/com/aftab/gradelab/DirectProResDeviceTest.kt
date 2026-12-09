package com.aftab.gradelab

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.DirectProResExport
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.ProResEncoder
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.VideoCodec
import com.aftab.gradelab.editor.VideoColor
import com.aftab.gradelab.editor.VideoQuality
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.inspectVideo
import com.aftab.gradelab.editor.timelineComposition
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class DirectProResDeviceTest {
    @Test
    fun exportsFinalFramesAndSourceAudioToProResMov() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val directory = context.cacheDir.resolve("direct-prores-${System.nanoTime()}").also { check(it.mkdir()) }
        val done = CompletableFuture<ExportResult>()
        var transformer: Transformer? = null
        try {
            val source = directory.resolve("source.mp4")
            instrumentation.context.assets.open("split-overlay-audio.mp4").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            val uri = Uri.fromFile(source)
            val asset = inspectVideo(context, uri, "asset", "Source")
            val timeline = VideoTimeline(listOf(asset.fullClip("clip")))
            val project = SavedProject("direct-prores", "Direct ProRes", assets = mapOf(asset.id to asset), timeline = timeline)
            val settings = ExportSettings.Video(ExportDimensions(160, 90), VideoQuality.High, codec = VideoCodec.ProRes422HQ, fps = 24.0)
            val looks = LookLibrary(context)
            val composition = timelineComposition(project, timeline, { uri }, settings.size,
                outputColor = settings.color, exportFps = settings.fps) { clip, start -> GradeEffect(looks, clip, start) }
            val output = directory.resolve("graded.mov")
            instrumentation.runOnMainSync {
                val builder = Transformer.Builder(context).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            done.complete(exportResult)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            done.completeExceptionally(exportException)
                        }
                    })
                DirectProResExport(settings, timeline.durationMs * 1_000) { !done.isDone }
                    .configure(builder, DefaultEncoderFactory.Builder(context).build())
                transformer = builder.build().also { it.start(composition, output.absolutePath) }
            }
            val result = done.get(60, TimeUnit.SECONDS)
            assertEquals("GradeLab ProRes", result.videoEncoderName)
            assertTrue(result.videoFrameCount in 58..61)
            assertTrue(result.channelCount > 0)
            val report = ProResEncoder.inspect(output, VideoColor.Sdr)
            assertEquals("ProRes 422 HQ", report.codec)
            assertEquals(settings.size, report.size)
        } finally {
            instrumentation.runOnMainSync { transformer?.cancel() }
            directory.deleteRecursively()
        }
    }
}
