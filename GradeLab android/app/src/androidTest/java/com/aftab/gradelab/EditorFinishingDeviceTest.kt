package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class EditorFinishingDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun offlineCutoutSeparatesMovingSubjectFromRoad() = kotlinx.coroutines.runBlocking {
        val file = java.io.File.createTempFile("cutout-", ".mp4", context.cacheDir)
        try {
            val res = context.resources.getIdentifier("onboarding_before", "raw", context.packageName)
            context.resources.openRawResource(res).use { input -> file.outputStream().use { input.copyTo(it) } }
            val uri = android.net.Uri.fromFile(file)
            val times = frameTimestamps(context, uri, 1799999).filter { it < 1800000 }.toLongArray()
            var previous: ByteArray? = null
            var count = 0
            var body = 0.0
            var outside = 0.0
            val pixels = IntArray(CutoutEdge * CutoutEdge)
            decodeRelightFrames(context, uri, DepthSize(614, 768), times.size, 0,
                beforeSample = {}, requestedUs = times) { bitmap ->
                val small = Bitmap.createScaledBitmap(bitmap, CutoutEdge, CutoutEdge, true)
                small.getPixels(pixels, 0, CutoutEdge, 0, 0, CutoutEdge, CutoutEdge)
                if (small !== bitmap) small.recycle()
                val matte = subjectMatte(pixels, previous)
                previous = matte
                fun mean(xs: IntRange, ys: IntRange): Double {
                    var sum = 0
                    for (y in ys) for (x in xs) sum += matte[y * CutoutEdge + x].toInt() and 255
                    return sum / (255.0 * xs.count() * ys.count())
                }
                body += mean(54..92, 85..89)
                outside += mean(6..23, 62..91)
                count++
            }
            assertEquals(times.size, count)
            assertTrue("Lower body coverage ${body / count}", body / count > .85)
            assertTrue("Background leakage ${outside / count}", outside / count < .05)
        } finally { file.delete() }
    }

    @Test fun lassoMatteUsesTranslationAndScaleAroundItsOwnCenter() {
        val square = LocalMask().freehand(listOf(
            MaskUv(.2f, .35f), MaskUv(.4f, .35f), MaskUv(.4f, .65f), MaskUv(.2f, .65f),
        ))
        val movement = MaskMotionPoint(0, MaskUv(.25f, 0f), MaskUv(2f, .5f))
        val grade = GradeSettings(cutout = BackgroundRemoval(CutoutMode.Lasso, feather = .02f,
            lasso = square.copy(motion = MaskMotion(listOf(movement))))).withCutoutMatte(true)
        val frame = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try {
            for (photo in listOf(false, true)) {
                val matte = gradedComparisonFrame(frame, grade, LookLibrary(context), photo)
                try {
                    assertEquals(Color.BLACK, matte.getPixel(29, 50))
                    assertEquals(Color.WHITE, matte.getPixel(39, 50))
                    assertEquals(Color.WHITE, matte.getPixel(70, 50))
                    assertEquals(Color.BLACK, matte.getPixel(55, 62))
                } finally { matte.recycle() }
            }
        } finally { frame.recycle() }
    }

    @Test fun lassoFollowsTurningSubjectInBothDirections() = kotlinx.coroutines.runBlocking {
        val file = java.io.File.createTempFile("tracking-", ".mp4", context.cacheDir)
        try {
            val res = context.resources.getIdentifier("onboarding_before", "raw", context.packageName)
            context.resources.openRawResource(res).use { input -> file.outputStream().use { input.copyTo(it) } }
            val mask = LocalMask().freehand(listOf(
                MaskUv(.2f, .45f), MaskUv(.74f, .41f), MaskUv(.88f, .72f), MaskUv(.13f, .73f),
            ))
            for (target in listOf(1799L, 0L)) {
                val result = analyzeMaskMotion(context, android.net.Uri.fromFile(file), mask,
                    TrackWindow(802, target, 42), adaptive = true) { _, _ -> }
                assertEquals("Last sample ${result.samples.lastOrNull()}", TrackingEnd.Complete, result.end)
                assertEquals(target, result.samples.last().sourceMs)
                for (sample in result.samples) {
                    assertTrue(sample.toString(), kotlin.math.abs(sample.offset.x) < .15f)
                    assertTrue(sample.toString(), kotlin.math.abs(sample.offset.y) < .1f)
                    assertTrue(sample.toString(), sample.scale.x in .75f..1.25f && sample.scale.y in .75f..1.25f)
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test fun stabilizationOnBundledPortraitVideo() = kotlinx.coroutines.runBlocking {
        val file = java.io.File.createTempFile("stabilize-", ".mp4", context.cacheDir)
        try {
            val res = context.resources.getIdentifier("onboarding_before", "raw", context.packageName)
            context.resources.openRawResource(res).use { input -> file.outputStream().use { input.copyTo(it) } }
            val asset = VideoAsset("portrait", "Test", 4041, 42, 864, 1080, false, nominalFrameRate = 24.0)
            val clip = asset.fullClip("first").copy(endMs = 500)
            val analysis = analyzeStabilization(context, android.net.Uri.fromFile(file), clip, asset) {}
            assertTrue(analysis.covers(clip))
            assertTrue(analysis.samples.size >= 12)
            assertTrue(analysis.at(240).zoom.isFinite())
        } finally {
            file.delete()
        }
    }

    @Test fun sampledChromaMatchesBrightnessChangesAndRejectsOtherSaturations() {
        val frame = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        val sample = GradeColorSample.fromColor(0f, .5f, 0f)
        assertEquals(0x008000, sample.rgb)
        for (y in 0 until 64) for (x in 0 until 96) {
            frame.setPixel(x, y, when {
                x < 32 -> Color.rgb(0, 128, 0)
                x < 64 -> Color.rgb(40, 168, 40)
                else -> Color.GREEN
            })
        }
        val grade = GradeSettings(cutout = BackgroundRemoval(hue = sample.hue, keyRgb = sample.rgb,
            tolerance = .09f, smoothness = .04f)).withCutoutMatte(true)
        for (photo in listOf(true, false)) {
            val result = gradedComparisonFrame(frame, grade, LookLibrary(context), photo)
            assertEquals(Color.BLACK, result.getPixel(16, 32))
            assertEquals(Color.BLACK, result.getPixel(48, 32))
            assertEquals(Color.WHITE, result.getPixel(80, 32))
            result.recycle()
        }
        frame.recycle()
    }

    @Test fun scopeAndAssistPreferencesSurviveReopen() {
        val prefs = context.getSharedPreferences("editor-test-" + UUID.randomUUID(), 0)
        val settings = ScopeDisplay(ViewerAssist.Zebras, .8f, ScopeMode.Parade, 2.5f)
        try {
            settings.save(prefs)
            assertEquals(settings, ScopeDisplay.load(prefs))
            prefs.edit().putFloat("scopes.intensity", .1f).apply()
            assertEquals(.4f, ScopeDisplay.load(prefs).intensity, .001f)
        } finally {
            prefs.edit().clear().apply()
        }
    }

    @Test fun savedTemperatureAnimationAndSampledKeySurviveReopen() {
        val id = UUID.randomUUID().toString()
        val asset = VideoAsset(id, "test", 2000, 33, 640, 480, false)
        val light = SceneLight(temperature = 3200f)
        val property = RelightLightProperty(light.id, RelightField.Temperature)
        val grade = GradeSettings(relight = RelightSettings(lights = listOf(light)),
            cutout = BackgroundRemoval(keyRgb = 0x107044))
        val clip = asset.fullClip(id, grade).copy(animation = GradeAnimation().put(property, 0, 3200f).put(property, 1000, 8000f))
        val project = SavedProject(id, "Test", assets = mapOf(id to asset), timeline = VideoTimeline(listOf(clip)))
        val store = ProjectStore(context)
        try {
            store.save(project, durable = true)
            val saved = store.list().single { it.id == id }.timeline!!.clips.single()
            assertEquals(grade.cutout, saved.grade.cutout)
            assertEquals(light, saved.grade.relight.lights.single())
            assertEquals(5600f, saved.gradeAt(500).relight.lights.single().kelvin, .01f)
        } finally {
            store.remove(project)
        }
    }
}
