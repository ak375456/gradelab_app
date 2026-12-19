package com.aftab.gradelab

import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.ImageReader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.CompositionPlayer
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class RelightPlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val looks = LookLibrary(context)

    @Test fun fastAndHighPlayback() = checkVideo(play = true)

    @Test fun highQualityExport() = checkVideo(play = false)

    @Test fun trimmedAnalysisSurvivesCancellationAndReopen() = runBlocking {
        val input = File.createTempFile("depth-trim-", ".mp4", context.cacheDir)
        val asset = VideoAsset(UUID.randomUUID().toString(), "Trim", 2400, 40, 320, 180, false)
        val clip = asset.fullClip("test").copy(startMs = 400, endMs = 1800)
        val store = RelightStore(context)
        try {
            instrumentation.context.assets.open("graphic-track-motion.mp4").use { data ->
                input.outputStream().use { data.copyTo(it) }
            }
            suspend fun run(maps: RelightStore, high: Boolean, report: (Int) -> Unit) =
                maps.analyze(context, Uri.fromFile(input), asset.durationMs, depthSize(320, 180, high), high,
                    asset.id, clip.depthWindow(asset, high), 1200, paused = {}, progress = report)
            val job = launch { run(store, false) { if (it > 10) cancel() } }
            job.join()
            assertTrue(job.isCancelled)
            val reopened = RelightStore(context)
            assertTrue(reopened.coverage(asset, clip, false) in 1..99)
            assertEquals(0, reopened.coverage(asset, clip, true))
            val key = depthKey(asset.id, false)
            val first = requireNotNull(reopened.frame(key, 1200))
            assertNull(reopened.frame(key, 400))
            assertEquals(key, run(reopened, false) {})
            assertEquals(100, reopened.coverage(asset, clip, false))
            assertArrayEquals(first.data, requireNotNull(RelightStore(context).frame(key, 1200)).data)
            assertNull(reopened.frame(key, 2300))
            val high = run(reopened, true) {}
            assertEquals(100, reopened.coverage(asset, clip, true))
            assertEquals(384, requireNotNull(reopened.frame(high, 1200)).width)
            val reused = mutableListOf<Int>()
            run(reopened, true) { reused.add(it) }
            assertEquals(listOf(100), reused)
            reopened.clear(asset.id)
            assertNull(reopened.frame(high, 1200))
            assertEquals(0, reopened.coverage(asset, clip, false))
        } finally {
            store.clear(asset.id)
            input.delete()
        }
    }

    @Test fun cancelledAnalysisCanRestartWithoutPartialDepth() = runBlocking {
        val root = File(context.cacheDir, "relight-${UUID.randomUUID()}")
        check(root.mkdir())
        try {
            val isolated = object : ContextWrapper(context) {
                override fun getNoBackupFilesDir() = root
            }
            val input = File(root, "motion.mp4")
            instrumentation.context.assets.open("graphic-track-motion.mp4").use { stream ->
                input.outputStream().use { stream.copyTo(it) }
            }
            val uri = Uri.fromFile(input)
            val maps = RelightStore(isolated)
            val size = depthSize(320, 180, true)
            var samples = 0
            val job = launch {
                maps.analyze(isolated, uri, 2400, size, true, paused = {}) {
                    if (++samples == 3) cancel()
                }
            }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals(3, samples)
            assertTrue(requireNotNull(File(root, "relight").list()).isEmpty())
            val id = maps.analyze(isolated, uri, 2400, size, true, paused = {}) {}
            assertEquals(35, maps.frame(id, 2399)?.index)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun checkVideo(play: Boolean) = runBlocking {
        val input = File.createTempFile("relight-source-", ".mp4", context.cacheDir)
        val output = File(context.cacheDir, "relight-${UUID.randomUUID()}.mp4")
        val archives = mutableListOf<File>()
        try {
            instrumentation.context.assets.open("graphic-track-motion.mp4").use { stream ->
                input.outputStream().use { stream.copyTo(it) }
            }
            val uri = Uri.fromFile(input)
            val asset = VideoAsset(UUID.randomUUID().toString(), "Motion", 2400, 40, 320, 180, false)
            val maps = RelightStore(context)
            for (high in if (play) listOf(false, true) else listOf(true)) {
                val size = depthSize(asset.width, asset.height, high)
                val progress = mutableListOf<Int>()
                val id = maps.analyze(context, uri, asset.durationMs, size, high, paused = {}) { progress.add(it) }
                archives.add(File(context.noBackupFilesDir, "relight/$id.depth"))
                assertEquals(100, progress.last())
                assertTrue(progress.zipWithNext().all { it.first <= it.second })
                val first = requireNotNull(maps.frame(id, 0))
                val last = requireNotNull(maps.frame(id, asset.durationMs - 1))
                assertEquals(size.width, first.width)
                assertEquals(size.height, last.height)
                assertTrue(last.index > first.index)
                assertFalse(first.data.contentEquals(last.data))
                println("Relight depth ${size.width}x${size.height} frames ${last.index + 1}")
                val composition = composition(asset, uri, id, high, exporting = !play)
                if (play) {
                    val preview = preview(composition)
                    assertTrue("Missing red light in playback: $preview", preview > 15)
                } else {
                    export(composition, output)
                    MediaMetadataRetriever().use { decoder ->
                        decoder.setDataSource(output.absolutePath)
                        val duration = requireNotNull(decoder.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                        assertTrue("Export duration $duration", abs(duration - asset.durationMs) < 150)
                        for (time in listOf(100_000L, 1_200_000L, 2_200_000L)) {
                            val frame = requireNotNull(decoder.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST))
                            val left = frame.getPixel(52, 45)
                            val right = frame.getPixel(268, 45)
                            frame.recycle()
                            val red = Color.red(left) - Color.blue(left)
                            val blue = Color.blue(right) - Color.red(right)
                            println("Relight export $time us red delta $red blue delta $blue")
                            assertTrue(red > 15 && blue > 15)
                        }
                    }
                }
            }
        } finally {
            input.delete()
            output.delete()
            archives.forEach { it.delete() }
        }
    }

    private fun composition(asset: VideoAsset, uri: Uri, id: String, high: Boolean, exporting: Boolean): Composition {
        val masks = List(6) { index ->
            MaskedGrade(UUID.randomUUID().toString(), LocalMask(center = MaskUv(
                when (index) { 0 -> .16f; 5 -> .84f; else -> .5f },
                if (index in 1..4) .75f else .25f), width = .26f, height = .3f))
        }
        val lights = masks.mapIndexed { index, mask ->
            SceneLight(maskId = mask.id, azimuth = 0f, elevation = 0f,
                intensity = if (index in 1..4) .2f else 2f, exposure = 2f,
                filter = when (index) { 0 -> Color.RED; 5 -> Color.BLUE; else -> Color.WHITE })
        }
        val grade = GradeSettings(masks = masks, relight = RelightSettings(id, lights, blackProtection = 0f, highQuality = high))
        val timeline = VideoTimeline(listOf(asset.fullClip(UUID.randomUUID().toString(), grade)))
        val project = SavedProject(UUID.randomUUID().toString(), "Relight", assets = mapOf(asset.id to asset), timeline = timeline)
        val reopened = RelightStore(context)
        return timelineComposition(project, timeline, { uri }, exportFps = if (exporting) 25.0 else null) { clip, start ->
            GradeEffect(looks, clip, start, relight = reopened)
        }
    }

    private suspend fun preview(composition: Composition): Int = withContext(Dispatchers.Main) {
        val player = CompositionPlayer.Builder(context).build()
        val frames = AtomicInteger()
        val firstDelta = AtomicInteger()
        val done = CompletableDeferred<Unit>()
        val surface = ImageReader.newInstance(320, 180, PixelFormat.RGBA_8888, 3)
        try {
            surface.setOnImageAvailableListener({ reader ->
                reader.acquireLatestImage()?.use { image ->
                    val plane = image.planes.first()
                    val pixel = 45 * plane.rowStride + 52 * plane.pixelStride
                    val red = plane.buffer.get(pixel).toInt() and 255
                    val blue = plane.buffer.get(pixel + 2).toInt() and 255
                    if (frames.incrementAndGet() == 1) firstDelta.set(red - blue)
                }
            }, Handler(Looper.getMainLooper()))
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { done.completeExceptionally(error) }
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) done.complete(Unit) }
            })
            player.setVideoSurface(surface.surface, Size(320, 180))
            player.setComposition(composition, 0L)
            player.prepare()
            player.play()
            withTimeout(25_000) { done.await() }
            println("Relight playback ${frames.get()} frames red delta ${firstDelta.get()}")
            assertTrue(frames.get() > 5)
            firstDelta.get()
        } finally {
            player.release()
            surface.close()
        }
    }

    private suspend fun export(composition: Composition, output: File) = withContext(Dispatchers.Main) {
        val done = CompletableDeferred<Unit>()
        val transformer = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) { done.complete(Unit) }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    done.completeExceptionally(exportException)
                }
            }).build()
        try {
            transformer.start(composition, output.absolutePath)
            withTimeout(60_000) { done.await() }
        } finally {
            transformer.cancel()
        }
    }
}
