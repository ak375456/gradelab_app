package com.aftab.gradelab

import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.aftab.gradelab.editor.EditorModel
import com.aftab.gradelab.editor.ExportDimensions
import com.aftab.gradelab.editor.ExportFileType
import com.aftab.gradelab.editor.ExportSettings
import com.aftab.gradelab.editor.ExportState
import com.aftab.gradelab.editor.VideoCodec
import com.aftab.gradelab.editor.VideoQuality
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.TimelineMarker
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoTimeline
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ClipReplacementDeviceTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun keepsDurationAndThenRipplesTheFullSourceThroughTheEditor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val store = ProjectStore(context)
        var cleanup: (() -> Unit)? = null
        val id = UUID.randomUUID().toString()
        val startId = UUID.randomUUID().toString()
        val followingId = UUID.randomUUID().toString()
        val otherId = UUID.randomUUID().toString()
        val input = VideoAsset(id, "Original take", 3_000, 40, 192, 108, false)
        val other = input.copy(id = otherId, name = "Replacement sample")
        val timeline = VideoTimeline(listOf(input.fullClip(startId).copy(endMs = 1_000),
            input.fullClip(followingId).copy(startMs = 1_000)), markers = listOf(TimelineMarker("marker", 1_200)))
        val project = SavedProject(id, "Replacement device check", assets = listOf(input, other).associateBy(VideoAsset::id),
            timeline = timeline)
        try {
            for (asset in listOf(input, other)) {
                instrumentation.context.assets.open("track-matte-green.mp4").use { fixture ->
                    store.retimedFile(asset.id).outputStream().use { fixture.copyTo(it) }
                }
            }
            store.save(project, durable = true)
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/${MainActivity::class.java.name}"),
            ).bufferedReader().use { it.readText() }
            val activity = compose.runOnIdle {
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<MainActivity>().single()
            }
            val model = compose.runOnIdle { ViewModelProvider(activity)[EditorModel::class.java] }
            cleanup = { compose.runOnIdle { activity.finish() } }
            val open = hasText(project.name) and hasClickAction() and isEnabled()
            compose.waitUntil(15_000) { compose.onAllNodes(open).fetchSemanticsNodes().size == 1 }
            compose.onNode(open).performClick()
            compose.waitUntil(20_000) { model.state.ready && !model.state.importing }
            compose.runOnIdle { model.selectClip(startId) }

            val clipOptions = hasContentDescription(context.getString(R.string.clip_options)) and isEnabled()
            val replace = hasText(context.getString(R.string.timeline_replace)) and hasClickAction() and isEnabled()
            fun openReplacement() {
                compose.onNode(clipOptions).performClick()
                compose.onNode(replace).performScrollTo().performClick()
                compose.onNodeWithText(other.name).performScrollTo().performClick()
            }
            openReplacement()
            val preview = hasText(context.getString(R.string.replacement_play_preview)) and isEnabled()
            compose.waitUntil(12_000) { compose.onAllNodes(preview).fetchSemanticsNodes().size == 1 }
            compose.onNode(preview).performClick()
            val slider = compose.onNode(hasContentDescription(context.getString(R.string.replacement_start_frame)))
            slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(2_680f) }
            compose.onNodeWithText(context.getString(R.string.replacement_hold)).performScrollTo().assertExists()
            compose.onNode(replace).performClick()
            compose.waitUntil(20_000) { model.state.replacement == null && model.state.ready }
            val kept = requireNotNull(model.state.timeline)
            assertEquals(other.id, kept.clips.first().assetId)
            assertEquals(2_680L, kept.clips.first().startMs)
            assertTrue(kept.clips.first().inlineFreezes.single().replacementHold)
            assertEquals(1_000L, kept.startOf(followingId))
            assertEquals(1_200L, kept.markers.single().timeMs)
            assertEquals(kept, store.list().single { it.id == id }.timeline)

            compose.runOnIdle {
                model.exportTimelineClip(startId)
                model.startExport(ExportSettings.Video(ExportDimensions(640, 360), VideoQuality.High,
                    codec = VideoCodec.H264, type = ExportFileType.Mp4, fps = 25.0))
            }
            compose.waitUntil(25_000) { model.state.export is ExportState.Saved || model.state.export is ExportState.Problem }
            val output = model.state.export as? ExportState.Saved
            checkNotNull(output) { "Export failed: ${model.state.export}" }
            MediaMetadataRetriever().use { reader ->
                reader.setDataSource(output.file.path)
                val duration = requireNotNull(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toInt()
                assertTrue("Replacement export should retain the one-second slot, got ${duration}ms", duration in 960..1_040)
            }
            compose.runOnIdle { model.dismissExport() }

            compose.runOnIdle { model.undoGrade() }
            compose.waitUntil(20_000) { model.state.ready && model.state.timeline == timeline }
            openReplacement()
            compose.onNodeWithText(context.getString(R.string.replacement_full_clip)).performScrollTo().performClick()
            compose.onNode(replace).performClick()
            compose.waitUntil(20_000) { model.state.replacement == null && model.state.ready }
            val expanded = requireNotNull(model.state.timeline)
            assertEquals(0L, expanded.clips.first().startMs)
            assertEquals(3_000L, expanded.startOf(followingId))
            assertEquals(3_200L, expanded.markers.single().timeMs)
            compose.runOnIdle { model.closeClip() }
            assertEquals(expanded, store.list().single { it.id == id }.timeline)
        } finally {
            cleanup?.invoke()
            store.remove(store.list().firstOrNull { it.id == id } ?: project)
        }
    }
}
