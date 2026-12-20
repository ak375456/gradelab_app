package com.aftab.gradelab.editor

import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EditorFinishingTest {
    @Test fun shotMatchRangesAreIndependent() {
        val controls = balanceRanges.values.flatten()
        val match = ShotMatchResult(controls.associateWith { 3f }, emptyList(), MatchMode.Shot)
        val ranges = listOf(MatchComponent.ShadowColor, MatchComponent.MidtoneColor, MatchComponent.HighlightColor)
        ranges.forEachIndexed { i, component ->
            val result = match.applied(GradeSettings(), setOf(component), 1f)
            for (axis in controls) assertEquals(axis in balanceRanges.values.elementAt(i), result[axis] != 0f)
        }
    }

    @Test fun keyframesAndSwatchesUseKelvinWithNeutralLuminance() {
        val light = SceneLight()
        val property = RelightLightProperty(light.id, RelightField.Temperature)
        val track = GradeAnimation().put(property, 0, 3200f).put(property, 1000, 8000f)
        assertEquals(5600f, track.value(property, 500)!!, .01f)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), lightColor(6500f), .0001f)
        for (temperature in listOf(1500f, 3200f, 4300f, 5600f, 8500f, 15000f)) {
            val (r, g, b) = lightColor(temperature)
            assertEquals(temperature < 6500, r > b)
            assertEquals(1f, .2126f * r + .7152f * g + .0722f * b, .001f)
        }
        assertEquals(1500f, property.normalized(-10f), 0f)
        assertEquals(15000f, property.normalized(30000f), 0f)
    }

    @Test fun clearTrackingRetainsOutlineCorrectionsAndPaint() {
        val path = LocalMask(motion = MaskMotion(listOf(MaskMotionPoint(50, MaskUv(.1f, .2f)))))
        val stroke = CutoutStroke(CutoutBrush.Add, listOf(MaskUv(.3f, .6f)), .04f, 1f)
        val original = BackgroundRemoval(CutoutMode.Lasso, lasso = path, strokes = listOf(stroke),
            corrections = listOf(CutoutLassoCorrection(100, path)), trackingLostMs = 200)
        val reset = original.withoutTracking()
        assertFalse(reset.hasTracking)
        assertEquals(path.copy(motion = MaskMotion()), reset.lasso)
        assertEquals(100L, reset.corrections.single().sourceMs)
        assertEquals(original.strokes, reset.strokes)
        assertTrue(original.hasTracking)
    }

    @Test fun indexedAndLegacyMattesSeekAndRoundTrip() = runBlocking {
        val file = File.createTempFile("matte", ".mask")
        try {
            val times = longArrayOf(0, 16667, 41667, 125000)
            val masks = times.mapIndexed { i, _ -> kotlin.random.Random(i).nextBytes(768 * 432) }
            MatteIndex.write(file, 768, 432, times) { append -> masks.forEach(append) }
            val index = MatteIndex.open(file)
            assertEquals(2, index.indexAt(42))
            assertEquals(3, index.indexAt(1000))
            assertEquals(0, index.indexAt(-1))
            for (i in times.indices.reversed()) assertArrayEquals(masks[i], index.read(file, "a", i).coverage)
            DataOutputStream(file.outputStream()).use {
                it.writeInt(0x474C4231)
                it.writeLong(100)
                it.writeLong(100)
                it.writeInt(2)
                it.write(ByteArray(128 * 128 * 2) { i -> (i / (128 * 128)).toByte() })
            }
            val legacy = MatteIndex.open(file)
            assertEquals(1, legacy.read(file, "b", legacy.indexAt(200)).coverage.first().toInt())
        } finally {
            file.delete()
        }
    }

    @Test fun transitionPrefetchIncludesAllVisibleSamplesAndFitsBudget() {
        val asset = VideoAsset("v", "Video", 5000, 17, 1920, 1080, false, nominalFrameRate = 60.0)
        val assets = mapOf(asset.id to asset)
        val timeline = VideoTimeline(listOf(asset.fullClip("a"))).splitForTransition("a", 2500, "b", 17)
            .withTransition(ClipTransition("a", "b", TransitionStyle.SlideRight, 800))
        val span = timeline.transitionSpans(timeline.trackRows().single()).single()
        val plan = span.motionPlan(assets)
        assertTrue(plan.size > 24)
        for (time in span.startMs until span.endMs) {
            val edge = span.motionEdge(time >= 2500, time, assets)
            if (edge.motion) assertTrue(edge in plan)
        }
        assertEquals(720, motionPreviewEdge(asset, 12))
        val size = previewDimensions(asset.width, asset.height, motionPreviewEdge(asset, 96))
        assertTrue(size.width * size.height * 4 * 96 <= 48 * 1024 * 1024)
    }
}
