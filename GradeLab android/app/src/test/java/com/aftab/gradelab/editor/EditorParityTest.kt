package com.aftab.gradelab.editor

import org.junit.Assert.*
import org.junit.Test

class EditorParityTest {
    private val asset = VideoAsset("video", "Test", 4000, 40, 1920, 1080, true)

    @Test fun presetsChangeBaseAndPreserveAnimation() {
        val keys = GradeAnimation().put(Adjustment.Exposure, 100, 1f).put(FinishControl.Grain, 200, 50f)
        val clip = asset.fullClip("a").copy(animation = keys, grade = GradeSettings(localMask = LocalMask()))
        val applied = clip.applyingPreset(GradeSettings(look = Look.SoftFilm))
        assertEquals(keys, applied.animation)
        assertEquals(clip.grade.localMask, applied.grade.localMask)
        assertEquals(Look.SoftFilm, applied.grade.look)
        assertEquals(1f, applied.gradeAt(100)[Adjustment.Exposure], .001f)
    }

    @Test fun liveTransitionHasOverlappingLanesAndContinuousTime() {
        val assets = mapOf(asset.id to asset)
        val timeline = VideoTimeline(listOf(asset.fullClip("one")))
            .splitForTransition("one", 2000, "two", asset.frameMs)
            .withTransition(ClipTransition("one", "two", TransitionStyle.SlideLeft, 480))
        val row = timeline.trackRows().single()
        val span = timeline.transitionSpans(row).single()
        val plan = span.motionPlan(assets)
        for (ms in span.startMs until span.endMs) {
            val edge = span.motionEdge(ms >= 2000, ms, assets)
            if (edge.motion) assertTrue(edge in plan)
        }
        assertTrue(plan.count { it.sourceMs < 2000 } > 1)
        assertTrue(plan.count { it.sourceMs > 2000 } > 1)
        val lanes = transitionVideoLanes(row, timeline.transitionSpans(row), assets).flatten()
        assertTrue(timeline.videoColor(assets, interactivePreview = true).composite)
        assertEquals(2, lanes.count { it.contains(1900) && it.contains(2100) })
        assertEquals(4000L, timeline.durationMs)
        assertTrue(lanes.first().sourceEndMs > 2000)
        assertTrue(lanes.last().sourceStartMs < 2000)
    }

    @Test fun onlyUnbrokenSourceSplitsShareAPreviewDecoder() {
        val source = asset.copy(hasAudio = false)
        val inputs = mapOf(asset.id to source)
        val left = source.fullClip("a").copy(startMs = 120, endMs = 2000)
        val right = source.fullClip("b").copy(startMs = 2000, endMs = 3600, grade = GradeSettings(look = Look.SoftFilm))
        fun preview(second: VideoClip): VideoClip? {
            val timeline = VideoTimeline(listOf(left, second)).withTransition(ClipTransition("a", "b", TransitionStyle.SlideLeft, 480))
            val main = timeline.trackRows().single()
            return main.continuousTransitionClip(timeline.transitionSpans(main), inputs, timeline.durationMs)
        }
        assertEquals(left.copy(endMs = right.endMs), preview(right))
        assertNull(preview(right.copy(assetId = "other")))
        assertNull(preview(right.copy(startMs = 2100)))
        assertNull(preview(right.copy(speed = NormalClipSpeed * 2)))
        assertNull(preview(right.copy(reversed = true)))
        assertNull(preview(right.copy(layerMask = LayerMask())))
        assertNull(preview(right.copy(grade = GradeSettings(finishing = mapOf(FinishControl.TemporalLuma to 50f)))))
    }

    @Test fun speedRangeAndRampEndpointsUseExactTiming() {
        for (rate in listOf(.0625, .1, .125, 1.0, 8.0, 16.0)) {
            val stored = encodedSpeed(rate)
            assertEquals(rate, stored.clipRate, 0.0)
            val clip = asset.fullClip("a").withConstantSpeed(stored)
            val ramp = clip.copy(speedPoints = listOf(SpeedPoint(0, stored), SpeedPoint(4000, stored)))
            assertEquals((4000 / rate).toLong(), clip.durationMs)
            assertEquals(clip.durationMs, ramp.durationMs)
            assertEquals(2000L, ramp.sourceOffsetAt(ramp.durationMs / 2))
        }
        assertEquals(0f, speedFraction(.0625), 0f)
        assertEquals(1f, speedFraction(16.0), 0f)
    }

    @Test fun pinchAnchorAndPanRoundTrip() {
        val anchor = MaskUv(.3f, .6f)
        val target = MaskUv(.4f, .5f)
        val zoom = PreviewViewport().gesture(anchor, target, 2f)
        val mapped = ClipPlacement.Identity.zoomed(zoom).toCanvas(anchor)
        assertEquals(target.x, mapped.x, .0001f)
        assertEquals(target.y, mapped.y, .0001f)
        assertEquals(8f, zoom.gesture(anchor, anchor, 20f).scale, 0f)
        assertEquals(PreviewViewport(.5f), zoom.gesture(anchor, target, .01f))
    }

    @Test fun relightResumesAtCursorAndSkipsCompleteSamples() {
        val window = DepthWindow(240000, true, 670, 1340)
        val ready = ByteArray(window.count)
        ready[14] = 1
        ready[16] = 1
        assertEquals(listOf(15..15, 17..20, 10..13), window.missing(ready, 1005))
        assertNotEquals(depthKey("id", true), depthKey("id", false))
        assertTrue(window.count > 720)
        ready.fill(1)
        assertTrue(window.missing(ready, 1005).isEmpty())
    }

    @Test fun cropStaysInBoundsAndFitsWithoutStretching() {
        for (aspect in listOf(.5625f, 1f, 1.778f)) for (degree in -180..180 step 15) {
            val camera = ClipReframe(x = 0f, y = 1f, cropFit = true, cropWidth = .8f, cropHeight = .5f, roll = degree.toFloat())
            val frame = camera.frame(aspect, .75f)
            for (point in frame.map.corners()) {
                assertTrue(point.x in -.0001f..1.0001f && point.y in -.0001f..1.0001f)
            }
            assertEquals(frame.width / frame.height, .75f * frame.fit.x / frame.fit.y, .0001f)
            val clip = asset.fullClip("a").copy(reframe = camera)
            val projected = clip.picturePlacement(0, aspect, .75f).toCanvas(frame.map.center)
            assertEquals(.5f, projected.x, .0001f)
            assertEquals(.5f, projected.y, .0001f)
        }
    }

    @Test fun edgeGripKeepsOppositeEdgeFixedAndCropAnimates() {
        val camera = ClipReframe(cropFit = true)
        val narrower = camera.resized(MaskUv(1f, .5f), MaskUv(-.35f, 0f), 1f, 1f)
        assertEquals(.65f, narrower.cropWidth, .0001f)
        assertEquals(1f, narrower.cropHeight, 0f)
        assertEquals(0f, narrower.crop(1f, 1f).left, .0001f)
        val animation = GradeAnimation().put(ReframeField.Roll, 0, 0f).put(ReframeField.Roll, 1000, 30f)
            .put(ReframeField.Width, 0, 1f).put(ReframeField.Width, 1000, .5f)
        val middle = asset.fullClip("a").copy(reframe = camera, animation = animation).reframeAt(500)!!
        assertEquals(15f, middle.roll, .001f)
        assertEquals(.75f, middle.cropWidth, .001f)
    }
}
