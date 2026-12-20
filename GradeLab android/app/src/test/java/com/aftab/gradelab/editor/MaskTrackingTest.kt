package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class MaskTrackingTest {
    private val width = 96
    private val height = 68
    private val texture = texturedFrame(1175)
    private val mask = LocalMask(width = 0.44f, height = 0.46f, rotation = 23f)

    @Test
    fun rotatedMasksFollowTranslationAcrossSamplesAndExposureChanges() {
        for (shape in listOf(MaskShape.Ellipse, MaskShape.Rectangle)) {
            val matcher = requireNotNull(MaskMatcher.create(frame(texture), mask.copy(shape = shape)))
            val first = TrackingShift(6, -4)
            assertEquals(first, matcher.match(translated(first, 24), TrackingShift(0, 0)))
            // This sample is outside the search window around the original center.
            val second = TrackingShift(13, -7)
            assertEquals(second, matcher.match(translated(second, -19), first))

            val backward = TrackingShift(-5, 3)
            assertEquals(backward, matcher.match(translated(backward), TrackingShift(0, 0)))
        }
    }

    @Test
    fun trackerRejectsMissingAndRepeatingDetail() {
        val flat = frame(ByteArray(width * height) { 100 })
        assertNull(MaskMatcher.create(flat, mask))
        assertNull(MaskMatcher.create(frame(texture), mask.copy(shape = MaskShape.Gradient)))

        val matcher = requireNotNull(MaskMatcher.create(frame(texture), mask))
        assertNull(matcher.match(flat, TrackingShift(0, 0)))
        assertNull(matcher.match(frame(texturedFrame(9087)), TrackingShift(0, 0)))

        val pattern = frame(ByteArray(width * height) { index ->
            val x = index % width % 6
            val y = index / width % 6
            (26 + (x + y * 13) * 17 % 145).toByte()
        })
        val ambiguous = requireNotNull(MaskMatcher.create(pattern, mask))
        assertNull(ambiguous.match(pattern, TrackingShift(0, 0)))
    }

    @Test
    fun denseTrackingRefinesSizeAndRejectsSceneChanges() {
        val outline = LocalMask().freehand(listOf(
            MaskUv(.15f, .15f), MaskUv(.85f, .15f), MaskUv(.85f, .85f), MaskUv(.15f, .85f),
        ))
        fun sample(sx: Float, sy: Float) = frame(ByteArray(width * height) { index ->
            val x = (index % width + .5 - width * .5) / sx
            val y = (index / width + .5 - height * .5) / sy
            (128 + 52 * kotlin.math.sin(x * .53 + y * .13) +
                39 * kotlin.math.cos(y * .78 - x * .2) + 27 * kotlin.math.sin((x - y) * .23)).toInt().toByte()
        })
        val anchor = sample(1f, 1f)
        val matcher = requireNotNull(MaskMatcher.create(anchor, outline))
        val still = TrackingShift(0, 0)
        assertEquals(still, matcher.match(anchor, still, refineSize = true))
        val match = requireNotNull(matcher.match(sample(1.05f, .95f), still, refineSize = true))
        assertEquals(1.05f, match.widthScale, .015f)
        assertEquals(.95f, match.heightScale, .015f)
        assertNull(matcher.match(frame(texturedFrame(1234)), match, refineSize = true))
    }

    @Test
    fun trackingWindowsBeginAtThePlayheadAndEndInsideTheTrim() {
        val clip = VideoClip("clip", "asset", 500, 1_500)
        val forward = requireNotNull(trackWindow(clip, 1_000, 33, TrackDirection.Forward))
        val backward = requireNotNull(trackWindow(clip, 1_000, 33, TrackDirection.Backward))
        assertEquals(1_000L, forward.anchorMs)
        assertEquals(listOf(1_125L, 1_250L, 1_375L, 1_499L), forward.times().toList())
        assertEquals(listOf(875L, 750L, 625L, 500L), backward.times().toList())
        assertNull(trackWindow(clip, 1_500, 33, TrackDirection.Forward))
        assertNull(trackWindow(clip, 500, 33, TrackDirection.Backward))
        assertNotNull(trackWindow(clip, 500, 33, TrackDirection.Forward))
    }

    @Test
    fun backwardTrackingRetainsForwardSamplesAndHoldsWhenTrackingStops() {
        val anchor = MaskMotionPoint(500, MaskUv(0f, 0f))
        val forward = MaskMotionPoint(750, MaskUv(0.125f, -0.25f))
        val original = MaskMotion(listOf(anchor, forward))
        val lastMatch = MaskMotionPoint(250, MaskUv(-0.25f, 0.125f))
        val motion = original.replacing(TrackWindow(500, 0, 125), listOf(anchor, lastMatch))
        assertEquals(listOf(0L, 250L, 500L, 750L), motion.points.map { it.sourceMs })
        assertEquals(lastMatch.offset, motion.offsetAt(110))
        assertEquals(MaskUv(-0.125f, 0.0625f), motion.offsetAt(375))
        assertEquals(forward.offset, motion.offsetAt(750))
        assertEquals(original, original.replacing(TrackWindow(500, 0, 125), listOf(anchor)))
    }

    @Test
    fun trimmingAndSplittingKeepTheMotionAtTheSameSourceFrame() {
        val tracked = mask.copy(motion = MaskMotion(listOf(
            MaskMotionPoint(500, MaskUv(0f, 0f)),
            MaskMotionPoint(1_500, MaskUv(0.25f, -0.125f)),
        )))
        val asset = VideoAsset("asset", "Test", 2_000, 33, width, height, false)
        val timeline = VideoTimeline(listOf(asset.fullClip("clip", GradeSettings(localMask = tracked))))
        val trimmed = timeline.trim("clip", 500, 1_800, asset)
        val split = trimmed.split(400, "right", asset.frameMs)
        val expected = MaskUv(0.625f, 0.4375f)
        for (position in listOf(timeline.at(1_000), trimmed.at(500), split.at(500))) {
            val frame = requireNotNull(position)
            assertEquals(1_000L, frame.sourceMs)
            assertEquals(expected, frame.clip.grade.localMask?.resolvedAt(frame.sourceMs)?.center)
        }
        assertEquals("right", split.at(500)?.clip?.id)
    }

    @Test
    fun editingTheVisibleMaskCenterDoesNotApplyItsMotionTwice() {
        val motion = MaskMotion(listOf(MaskMotionPoint(500, MaskUv(0.25f, -0.125f))))
        val tracked = mask.copy(motion = motion)
        val desired = MaskUv(0.625f, 0.5f)
        val edited = tracked.editingAt(500) { it.copy(center = desired) }
        assertEquals(desired, edited.resolvedAt(500).center)
        assertEquals(motion, edited.motion)
        assertEquals(edited.center, edited.editingAt(500) { it.copy(opacity = 0.75f) }.center)
    }

    @Test
    fun trackerFollowsIndependentSubjectSizeChanges() {
        val reference = ByteArray(width * height) { index ->
            val x = index % width
            val y = index / width
            ((texture[index].toInt() and 255) / 3 +
                31 * kotlin.math.sin(x * .48).let { it + 1 } +
                30 * kotlin.math.cos(y * .44 + x * .24).let { it + 1 }).toInt().toByte()
        }
        val cx = width / 2f - .5f
        val cy = height / 2f - .5f
        val scaled = ByteArray(reference.size) { index ->
            val x = kotlin.math.round(cx + (index % width - cx - 4) / 1.19f).toInt()
            val y = kotlin.math.round(cy + (index / width - cy + 3) / .89f).toInt()
            if (x in 0 until width && y in 0 until height) reference[y * width + x] else 0
        }
        val matcher = requireNotNull(MaskMatcher.create(frame(reference), mask))
        val match = requireNotNull(matcher.matchSize(frame(scaled), TrackingShift(0, 0)))
        assertEquals(4f, match.x.toFloat(), 1f)
        assertEquals(-3f, match.y.toFloat(), 1f)
        assertEquals(1.19f, match.widthScale, .08f)
        assertEquals(.89f, match.heightScale, .08f)

        val tracked = mask.copy(rotation = 90f, motion = MaskMotion(listOf(
            MaskMotionPoint(0, MaskUv(0f, 0f)),
            MaskMotionPoint(200, MaskUv(.1f, 0f), MaskUv(1.6f, .8f)),
        )))
        val resolved = tracked.resolvedAt(100)
        assertEquals(mask.height * 1.3f, resolved.height, .0001f)
        assertEquals(mask.width * .9f, resolved.width, .0001f)
        assertEquals(.6f, tracked.editingAt(100) { it.copy(height = .6f) }.resolvedAt(100).height, .0001f)
    }

    private fun frame(pixels: ByteArray) = TrackingLuma(width, height, pixels)

    private fun texturedFrame(seed: Int): ByteArray {
        val random = Random(seed)
        return ByteArray(width * height) { random.nextInt(40, 200).toByte() }
    }

    private fun translated(shift: TrackingShift, exposure: Int = 0): TrackingLuma {
        val pixels = ByteArray(texture.size) { index ->
            val x = index % width - shift.x
            val y = index / width - shift.y
            if (x in 0 until width && y in 0 until height) {
                ((texture[y * width + x].toInt() and 255) + exposure).toByte()
            } else 0
        }
        return frame(pixels)
    }
}
