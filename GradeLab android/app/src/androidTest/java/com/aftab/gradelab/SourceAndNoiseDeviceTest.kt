package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import com.aftab.gradelab.ui.theme.GradeLabTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class SourceAndNoiseDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val store = ProjectStore(context)

    @Test fun videoDetailsReadOriginalAndExposeScrollableColorRows() {
        val id = UUID.randomUUID().toString()
        val file = store.retimedFile(id)
        val asset = VideoAsset(id, "Source", 2500, 40, 192, 108, true)
        try {
            instrumentation.context.assets.open("split-overlay-audio.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            val details = readVideoMetadata(file, asset)
            assertEquals(file.length(), details.fileSize)
            assertEquals(6262L, details.bitrate)
            assertEquals(8, details.bitDepth)
            assertEquals(1, details.audioTracks)
            compose.setContent { GradeLabTheme { VideoSourceInfo(asset, false, { details }) {} } }
            for (label in listOf(R.string.video_source_bitrate, R.string.video_source_created,
                R.string.video_source_primaries, R.string.video_source_transfer,
                R.string.video_source_matrix, R.string.photo_source_depth, R.string.video_source_dynamic_range)) {
                compose.onNodeWithText(context.getString(label)).performScrollTo().assertIsDisplayed()
            }
        } finally {
            file.delete()
        }
    }

    @Test fun selectorChangesIndependentlyAndPersistsPerClip() {
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "Noise test", 1000, 40, 128, 128, false)
        val grade = GradeSettings(finishing = mapOf(FinishControl.NoiseLuma to 45f))
        val first = asset.fullClip(UUID.randomUUID().toString(), grade)
        val second = asset.fullClip(UUID.randomUUID().toString(), grade.copy(noiseQuality = NoiseQuality.High))
        val project = SavedProject(id, asset.name, assets = mapOf(id to asset), timeline = VideoTimeline(listOf(first, second)))
        try {
            store.save(project)
            val clips = store.list().single { it.id == id }.timeline!!.clips
            assertEquals(grade, clips[0].grade)
            assertEquals(second.grade, clips[1].grade)
            compose.setContent {
                GradeLabTheme {
                    var quality by remember { mutableStateOf(clips[0].grade.noiseQuality) }
                    Column { NoiseQualitySelector(quality, true) { quality = it } }
                }
            }
            compose.onNodeWithText(context.getString(R.string.noise_quality_preview)).assertIsSelected()
            compose.onNodeWithText(context.getString(R.string.noise_quality_high)).performClick().assertIsSelected()
        } finally {
            store.remove(project)
        }
    }

    @Test fun spatialPreviewDiffersAndBothExportChoicesUseHighQuality() {
        val input = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val looks = LookLibrary(context)
        val preview = GradeSettings(finishing = mapOf(FinishControl.NoiseLuma to 100f, FinishControl.NoiseRadius to 100f))
        val high = preview.copy(noiseQuality = NoiseQuality.High)
        fun render(settings: GradeSettings) = gradedComparisonFrame(input, settings, looks, photo = true)
        try {
            input.eraseColor(Color.rgb(110, 110, 110))
            for (x in 13..19) for (y in 13..19) input.setPixel(x, y, Color.rgb(140, 140, 140))
            val fast = render(preview)
            val full = render(high)
            val exported = render(preview.forNoiseExport())
            try {
                assertFalse(fast.sameAs(full))
                assertTrue(exported.sameAs(full))
            } finally {
                fast.recycle()
                full.recycle()
                exported.recycle()
            }
        } finally {
            input.recycle()
        }
    }
}
