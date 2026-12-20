package com.aftab.gradelab

import android.graphics.Color
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.ClipTitle
import com.aftab.gradelab.editor.GradeAnimation
import com.aftab.gradelab.editor.GradeEffect
import com.aftab.gradelab.editor.KeyframeInterpolation
import com.aftab.gradelab.editor.LookLibrary
import com.aftab.gradelab.editor.PlacedClip
import com.aftab.gradelab.editor.ProjectStore
import com.aftab.gradelab.editor.SavedProject
import com.aftab.gradelab.editor.TextArtworkStyle
import com.aftab.gradelab.editor.TextField
import com.aftab.gradelab.editor.TextFontLibrary
import com.aftab.gradelab.editor.TextInk
import com.aftab.gradelab.editor.TextLayer
import com.aftab.gradelab.editor.TextMaximumDuration
import com.aftab.gradelab.editor.TextMotion
import com.aftab.gradelab.editor.TextMotionPreset
import com.aftab.gradelab.editor.TextOverlayEffect
import com.aftab.gradelab.editor.TextPose
import com.aftab.gradelab.editor.TimelineMedia
import com.aftab.gradelab.editor.TimelineTrackLayer
import com.aftab.gradelab.editor.VideoAsset
import com.aftab.gradelab.editor.VideoClip
import com.aftab.gradelab.editor.VideoTimeline
import com.aftab.gradelab.editor.makeTextArtwork
import com.aftab.gradelab.editor.renderTextStylePreview
import com.aftab.gradelab.editor.textPresets
import com.aftab.gradelab.editor.timelineComposition
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class TextLayerDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun id() = UUID.randomUUID().toString()

    @Test
    fun completeTextRoundTripsAndLegacyTitleStillLoads() {
        val store = ProjectStore(context)
        val source = VideoAsset(id(), "Video", 5_000, 40, 1280, 720, false)
        val virtual = VideoAsset(id(), "Text", TextMaximumDuration, 40, 1280, 720, false, TimelineMedia.Text)
        val layer = TextLayer("First line\nSecond line", font = "import/${id()}", italic = true,
            gradient = true, motion = TextMotion(incoming = TextMotionPreset.Typewriter, loop = TextMotionPreset.Breathing))
            .with(TextInk.GradientStart, 0x983569FF.toInt()).with(TextField.Padding, 20.5f)
        val animation = GradeAnimation().put(TextField.Scale, 400, 1.3f).put(TextInk.Fill, 800, Color.YELLOW)
            .interpolation(TextField.Scale, 400, KeyframeInterpolation.EaseOut)
        val text = VideoClip(id(), virtual.id, 0, 2_000, textLayer = layer, animation = animation)
        val oldTitle = source.fullClip(id()).copy(title = ClipTitle("Legacy title", 0, 2_000))
        val timeline = VideoTimeline(listOf(oldTitle), layers = listOf(
            TimelineTrackLayer(id(), TimelineMedia.Text, items = listOf(PlacedClip(text, 500))),
        ))
        val project = SavedProject(source.id, "Text test", assets = listOf(source, virtual).associateBy(VideoAsset::id), timeline = timeline)
        try {
            store.save(project)
            assertEquals(project, store.list().single { it.id == source.id })
        } finally {
            store.remove(project)
        }
    }

    @Test
    fun textUsesSharedCompositionEffectWithoutOpeningAFileForTheTitle() {
        val store = ProjectStore(context)
        val asset = VideoAsset(id(), "Text", TextMaximumDuration, 40, 1280, 720, false, TimelineMedia.Text)
        val text = VideoClip(id(), asset.id, 0, 2_000, textLayer = TextLayer())
        val timeline = VideoTimeline(emptyList(), layers = listOf(
            TimelineTrackLayer(id(), TimelineMedia.Text, items = listOf(PlacedClip(text, 0))),
        ))
        val project = SavedProject(asset.id, "Text test", assets = mapOf(asset.id to asset), timeline = timeline)
        val composition = timelineComposition(project, timeline, videoUri = { error("Text needs no media file") },
            clockUri = store::timelineClockUri, textFonts = TextFontLibrary(context), exportFps = 25.0) { clip, time ->
            GradeEffect(LookLibrary(context), clip, time)
        }
        assertEquals(1, composition.sequences.size)
        assertTrue(composition.effects.videoEffects.any { it is TextOverlayEffect })
    }

    @Test
    fun titleEffectIsInstalledBeforeTheFirstTitleInPreview() {
        val footage = VideoAsset(id(), "Video", 5_000, 40, 1280, 720, true)
        val timeline = VideoTimeline(listOf(footage.fullClip(id())))
        val project = SavedProject(footage.id, "Text preview", assets = mapOf(footage.id to footage), timeline = timeline)
        val fonts = TextFontLibrary(context)
        val looks = LookLibrary(context)
        val preview = timelineComposition(project, timeline, { Uri.parse("file:///preview.mp4") },
            textFonts = fonts, liveTextLayers = { emptyList() }) { clip, time -> GradeEffect(looks, clip, time) }
        val export = timelineComposition(project, timeline, { Uri.parse("file:///preview.mp4") },
            textFonts = fonts) { clip, time -> GradeEffect(looks, clip, time) }
        assertTrue(preview.effects.videoEffects.any { it is TextOverlayEffect })
        assertTrue(export.effects.videoEffects.none { it is TextOverlayEffect })
        assertEquals(1, preview.sequences.size)
    }

    @Test
    fun styleArtworkUsesAFixedTransparentArtboardAndLargerCenteredSamples() {
        val fonts = TextFontLibrary(context)
        for (name in listOf(R.string.style_clean, R.string.style_yellow_label, R.string.style_sunset)) {
            val bitmap = renderTextStylePreview(textPresets.first { it.title == name }, fonts)
            try {
                assertEquals(228, bitmap.width)
                assertEquals(180, bitmap.height)
                assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                assertTrue(pixels.count { Color.alpha(it) >= 160 } > 1_200)
                if (name == R.string.style_yellow_label) assertTrue(pixels.any {
                    Color.red(it) > 225 && Color.green(it) > 190 && Color.blue(it) < 35
                })
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun bundledFontRendersAntialiasedMultilineInkAndTransparentMargins() {
        val fonts = TextFontLibrary(context)
        val face = fonts.faces().first { it.family == "Raleway" }
        val title = TextLayer("GradeLab\nRaleway", font = face.id).with(TextInk.Fill, Color.CYAN)
            .with(TextField.Size, 48f)
        val artwork = makeTextArtwork(TextArtworkStyle.from(title, TextPose()), fonts, 640, 360, 512, unit = 1f)
        try {
            val bitmap = artwork.bitmap
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            assertTrue(pixels.any { Color.alpha(it) == 255 && Color.green(it) > 240 && Color.red(it) < 10 })
            assertTrue(pixels.any { Color.alpha(it) in 1..254 })
            assertEquals(0, Color.alpha(pixels.first()))
            assertTrue(artwork.pivotFrame.height() > 65)
        } finally {
            artwork.bitmap.recycle()
        }
    }
}
