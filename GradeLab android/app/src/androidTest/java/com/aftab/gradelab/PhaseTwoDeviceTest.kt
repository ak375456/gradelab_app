package com.aftab.gradelab

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

@OptIn(UnstableApi::class)
class PhaseTwoDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun sharedVideosRequireReadableExternalContent() {
        val media = Uri.parse("content://media/external/video/media/1")
        val second = Uri.parse("content://gallery/video/2")
        val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, media)
        val open = Intent(Intent.ACTION_VIEW).setDataAndType(media, "video/mp4")
        val many = Intent(Intent.ACTION_SEND_MULTIPLE).setType("video/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(media, second, media))
        assertEquals(listOf(media), sharedVideoUris(send, "test") { true })
        assertEquals(listOf(media), sharedVideoUris(open, "test") { true })
        assertEquals(listOf(media, second), sharedVideoUris(many, "test") { true })
        assertNull(sharedVideoUris(open, "test") { false })
        assertNull(sharedVideoUris(send.setType("image/jpeg"), "test") { true })
        for (uri in listOf("file:///data/local/tmp/sample.mp4", "https://example.org/clip", "content://test.exports/file")) {
            assertNull(sharedVideoUris(open.setDataAndType(Uri.parse(uri), "video/mp4"), "test") { true })
        }
    }

    @Test fun projectRoundTripKeepsEditsAndExcludesPreviewMatte() {
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "Test", 2000, 33, 640, 480, false, appleLog = AppleLogProfile.AppleLog2)
        val qualifier = MaskQualifier(saturation = .1f, saturationMax = .8f, inverted = true).withLumaBounds(.25f, .75f)
        val stroke = CutoutStroke(CutoutBrush.Add, listOf(MaskUv(.3f, .6f)), .04f, 1f, softness = .6f)
        val cutout = BackgroundRemoval(smoothness = .4f, spill = .8f, inverted = true, strokes = listOf(stroke))
        val mask = MaskedGrade(UUID.randomUUID().toString(), qualifier = qualifier)
        val layer = AdjustmentLayer("Auto Grade", exposure = .25f)
        val grade = GradeSettings(masks = listOf(mask), cutout = cutout, adjustmentLayers = listOf(layer))
            .withAdjustment(Adjustment.Exposure, 1f)
        val match = SavedMatch.capture(GradeSettings(), grade)
        val clip = asset.fullClip(id, grade.withCutoutMatte(true)).copy(savedMatch = match)
        val project = SavedProject(id, "Phase Two test", assets = mapOf(id to asset),
            timeline = VideoTimeline(listOf(clip), decodeAppleLog = false))
        val store = ProjectStore(context)
        try {
            store.save(project, durable = true)
            val reloaded = store.list().single { it.id == id }
            val timeline = requireNotNull(reloaded.timeline)
            val saved = timeline.clips.single()
            assertFalse(timeline.decodeAppleLog)
            assertEquals(asset.appleLog, reloaded.assets[id]?.appleLog)
            assertEquals(match, saved.savedMatch)
            assertEquals(qualifier, saved.grade.masks.single().qualifier)
            assertEquals(cutout, saved.grade.cutout)
            assertEquals(layer, saved.grade.adjustmentLayers.single())
        } finally {
            store.remove(project)
        }
    }

    @Test fun gpuRendersMatteAndInversionForPhotoAndVideo() {
        val input = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        input.eraseColor(Color.GREEN)
        val looks = LookLibrary(context)
        for (photo in listOf(true, false)) for (invert in listOf(false, true)) {
            val grade = GradeSettings(cutout = BackgroundRemoval(inverted = invert)).withCutoutMatte(true)
            val out = gradedComparisonFrame(input, grade, looks, photo)
            assertEquals(if (invert) Color.WHITE else Color.BLACK, out.getPixel(32, 32))
            out.recycle()
        }
        input.recycle()
    }
}
