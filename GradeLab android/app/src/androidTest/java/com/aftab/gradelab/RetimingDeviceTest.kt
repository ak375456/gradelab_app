package com.aftab.gradelab

import android.app.Application
import android.content.Context
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.RetimedPicture
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.SpeedEase
import com.aftab.gradelab.editor.SpeedPoint
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.renderRetimedPicture
import com.aftab.gradelab.editor.timelineComposition
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class RetimingDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Test
    fun preparedReverseAndFlowPictureReopensAndExportsInReverseOrder() {
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val proxyId = UUID.randomUUID().toString()
        val red = File.createTempFile("retiming-red-", ".png", context.cacheDir)
        val blue = File.createTempFile("retiming-blue-", ".png", context.cacheDir)
        val result = File.createTempFile("retiming-export-", ".mp4", context.cacheDir)
        var saved: SavedProject? = null
        try {
            val inputs = listOf(image(red, Color.RED), image(blue, Color.BLUE))
            val inputUri = Uri.fromFile(store.retimedFile(id))
            export(Composition.Builder(EditedMediaItemSequence.withVideoFrom(inputs)).build(), File(requireNotNull(inputUri.path)))
            val source = VideoAsset(id, "Footage", 1_000, 42, 160, 96, false, nominalFrameRate = 24.0)
            val proxy = RetimedPicture(proxyId, 0, 1_000, 2, true)
            val prepared = runBlocking {
                renderRetimedPicture(context, inputUri, source, proxy, store.retimedFile(proxyId), 24.0) {}
            }
            val clip = source.fullClip(id).copy(reversed = true, opticalFlow = true, retimedPicture = proxy,
                speedPoints = listOf(SpeedPoint(0, 500, SpeedEase.Hold), SpeedPoint(500, 1_000)))
            val timeline = VideoTimeline(listOf(clip))
            val project = SavedProject(id, source.name, assets = listOf(source, prepared).associateBy(VideoAsset::id), timeline = timeline)
            store.save(project)
            saved = project
            assertEquals(project, store.list().single { it.id == id })
            val looks = LookLibrary(context)
            for (fps in listOf(null, 24.0)) {
                val composition = timelineComposition(project, timeline, store::videoUri, exportFps = fps) { item, start ->
                    GradeEffect(looks, item, start)
                }
                val sequence = composition.sequences.single()
                val media = sequence.editedMediaItems.single()
                assertEquals(store.videoUri(prepared), media.mediaItem.localConfiguration?.uri)
                assertEquals(setOf(C.TRACK_TYPE_VIDEO), sequence.trackTypes)
                if (fps != null) export(composition, result)
            }
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(result.absolutePath)
                fun center(timeUs: Long): Int {
                    val frame = requireNotNull(retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        return frame[frame.width / 2, frame.height / 2]
                    } finally {
                        frame.recycle()
                    }
                }
                val first = center(125_000)
                val last = center(1_300_000)
                assertTrue(Color.blue(first) > Color.red(first) + 100)
                assertTrue(Color.red(last) > Color.blue(last) + 100)
            }
        } finally {
            saved?.let(store::remove) ?: listOf(id, proxyId).forEach { store.deleteSource(it, com.aftab.gradelab.editor.MediaKind.Video) }
            red.delete()
            blue.delete()
            result.delete()
        }
    }

    @Test
    fun cancellingReverseRestoresTheEditorAndAllowsAnImmediateRetry() {
        val store = ProjectStore(context)
        val id = UUID.randomUUID().toString()
        val still = File.createTempFile("retiming-cancel-", ".png", context.cacheDir)
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val source = VideoAsset(id, "Footage", 500, 42, 160, 96, false, nominalFrameRate = 24.0)
        val clip = source.fullClip(id)
        val timeline = VideoTimeline(listOf(clip))
        val project = SavedProject(id, source.name, assets = mapOf(id to source), timeline = timeline)
        try {
            val item = image(still, Color.RED)
            export(Composition.Builder(EditedMediaItemSequence.withVideoFrom(listOf(item))).build(), store.retimedFile(id))
            store.save(project)
            runBlocking {
                withContext(Dispatchers.Main) {
                    val application = context.applicationContext as Application
                    val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(application)
                    val model = ViewModelProvider(owner, factory)[EditorModel::class.java]
                    withTimeout(15_000) { while (model.loadingProjects) delay(20) }
                    model.openProject(project)
                    withTimeout(15_000) { while (!model.state.ready || model.state.importing) delay(20) }

                    model.setReverse(id, true)
                    assertEquals(0, model.state.retimingProgress)
                    model.cancelRetiming()
                    assertNull(model.state.retimingProgress)
                    assertFalse(model.state.importing)
                    assertEquals(timeline, model.state.timeline)
                    assertEquals(project.assets, model.state.assets)
                    assertEquals(timeline, store.list().single { it.id == id }.timeline)

                    model.setReverse(id, true)
                    assertEquals(0, model.state.retimingProgress)
                    withTimeout(30_000) { while (model.state.retimingProgress != null) delay(20) }
                    assertFalse(model.state.importing)
                    assertNull(model.state.message)
                    val reversed = requireNotNull(model.state.timeline?.clips?.single())
                    assertTrue(reversed.reversed)
                    assertEquals(setOf(id, requireNotNull(reversed.retimedPicture).assetId), model.state.assets.keys)
                }
            }
        } finally {
            instrumentation.runOnMainSync { owner.viewModelStore.clear() }
            store.remove(store.list().firstOrNull { it.id == id } ?: project)
            still.delete()
        }
    }

    private fun image(file: File, color: Int): EditedMediaItem {
        val bitmap = createBitmap(160, 96)
        try {
            bitmap.eraseColor(color)
            file.outputStream().use { check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val media = MediaItem.Builder().setUri(Uri.fromFile(file)).setMimeType(MimeTypes.IMAGE_PNG)
            .setImageDurationMs(500).build()
        return EditedMediaItem.Builder(media).setDurationUs(500_000).setFrameRate(24).build()
    }

    private fun export(composition: Composition, output: File) {
        val done = CountDownLatch(1)
        val error = AtomicReference<ExportException>()
        var transformer: Transformer? = null
        try {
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
            assertTrue("Timed out exporting a retimed fixture", done.await(60, TimeUnit.SECONDS))
            error.get()?.let { throw AssertionError("Retimed export failed", it) }
        } finally {
            instrumentation.runOnMainSync { transformer?.cancel() }
        }
    }
}
