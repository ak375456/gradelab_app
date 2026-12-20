package com.aftab.gradelab.editor

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class PhaseTwoTest {
    @Test fun autoRecoversConnectedShadedEdgesWithoutFillingLargeOpenings() {
        val frame = IntArray(CutoutEdge * CutoutEdge) { i ->
            val x = i % CutoutEdge
            val y = i / CutoutEdge
            val gray = when {
                x in 48..70 && y in 36..60 -> 120
                x in 31..96 && y in 20..74 -> 210
                x in 38..88 && y in 75..89 -> 60 + (y - 75) * 4
                else -> 120
            }
            gray * 0x010101
        }
        val matte = subjectMatte(frame)
        assertEquals(255, matte[81 * CutoutEdge + 60].toInt() and 255)
        assertEquals(0, matte[48 * CutoutEdge + 60].toInt())
        assertEquals(0, matte[92 * CutoutEdge + 60].toInt())
    }

    @Test fun autoGradeIgnoresBordersAndProtectsHighlights() {
        val gray = 0xff404040.toInt()
        val pixels = IntArray(100) { gray }
        val layer = requireNotNull(CinemaDNA.autoGrade(pixels, "Auto Grade"))
        assertTrue(layer.exposure > 0f)
        assertEquals(0f, layer.temperature, .001f)
        assertNull(CinemaDNA.autoGrade(IntArray(20), "Auto Grade"))
        pixels.fill(-1, 80)
        assertEquals(0f, CinemaDNA.autoGrade(pixels, "Grade")!!.exposure, .001f)
    }

    @Test fun balanceIsOptionalAndConfidenceReflectsSourceDifference() {
        val neutral = shotProfile(listOf(IntArray(128) { 0xff777777.toInt() }))!!
        val warm = shotProfile(listOf(IntArray(128) { 0xffaa6644.toInt() }))!!
        val result = solveShotMatch(neutral, warm, MatchMode.Shot)
        assertEquals(MatchConfidence.High, solveShotMatch(neutral, neutral, MatchMode.Shot).confidence)
        assertEquals(MatchConfidence.Low, result.confidence)
        assertEquals(GradeSettings(), result.applied(GradeSettings(), emptySet(), 1f))
        val matched = result.applied(GradeSettings(), setOf(MatchComponent.MidtoneColor), 1f)
        assertTrue(matched[Adjustment.MidtoneCyanRed] > 0f)
        assertEquals(0f, matched[Adjustment.Exposure], 0f)
    }

    @Test fun replaceAndAddPreserveUnrelatedChanges() {
        val original = GradeSettings().withAdjustment(Adjustment.Exposure, .5f)
        val first = original.withAdjustment(Adjustment.Exposure, 1f)
        val second = first.withAdjustment(Adjustment.Exposure, 1.5f)
        val saved = SavedMatch.capture(original, first)
        val added = SavedMatch.capture(first, second)
        val manual = first.withAdjustment(Adjustment.Contrast, 25f)
        assertEquals(original.withAdjustment(Adjustment.Contrast, 25f), saved.restored(manual))
        assertEquals(first, added.restored(second))
        assertEquals(second, added.applied(first))
    }

    @Test fun subjectFollowsAnObjectAndRejectsAnEmptyScene() {
        fun frame(left: Int) = IntArray(CutoutEdge * CutoutEdge) { i ->
            if (i % CutoutEdge in left..left+32 && i / CutoutEdge in 31..92) 0xffdd4422.toInt() else 0xff222222.toInt()
        }
        val first = subjectMatte(frame(26))
        assertTrue(first.hasSubject())
        val next = subjectMatte(frame(41), first)
        assertEquals(255, next[60 * CutoutEdge + 65].toInt() and 255)
        assertEquals(0, next[60 * CutoutEdge + 32].toInt())
        assertFalse(subjectMatte(frame(200), next).hasSubject())
    }

    @Test fun matteIsDisplayOnlyAndBrushSoftnessAffectsEdges() {
        val grade = GradeSettings(cutout = BackgroundRemoval(inverted = true))
        assertTrue(grade.withCutoutMatte(true).cutout!!.showMatte)
        assertFalse(grade.cutout!!.showMatte)
        fun opacity(softness: Float): Int {
            val pixels = ByteBuffer.allocate(64 * 64 * 4)
            val stroke = CutoutStroke(CutoutBrush.Add, listOf(MaskUv(.5f, .5f)), .1f, 1f, softness = softness)
            rasterizeCutoutStrokes(listOf(stroke), pixels, 64)
            return pixels[(32 * 64 + 36) * 4 + 1].toInt() and 255
        }
        assertTrue(opacity(0f) > opacity(1f))
    }

    @Test fun qualifierRangesAreIndependentOfGeometry() {
        val q = MaskQualifier(saturation = .2f, saturationMax = .6f, inverted = true).withLumaBounds(.25f, .75f)
        assertEquals(.25f, q.lumaMin, .001f)
        assertEquals(.75f, q.lumaMax, .001f)
        assertEquals(.6f, q.saturationMax, .001f)
        assertTrue(q.inverted)
        assertFalse(MaskQualifier().inverted)
    }

    @Test fun clearingGeometryKeepsTheDisplayedPositionAndLocalGradeKeys() {
        val motion = MaskMotion(listOf(MaskMotionPoint(500, MaskUv(.1f, 0f))))
        val grade = GradeSettings(masks = listOf(MaskedGrade("a", LocalMask(motion = motion)), MaskedGrade("b")))
        val position = MaskGeometryControl("a", MaskField.CenterX)
        val other = MaskGeometryControl("b", MaskField.Width)
        val local = MaskLayerControl("a", Adjustment.Contrast)
        val animation = GradeAnimation().put(position, 500, 60f).put(local, 500, 20f).put(other, 500, 40f)
        val clip = VideoClip("c", "asset", 0, 1000, grade, animation = animation)
        val cleared = clip.clearMaskGeometry(500, "a", false)
        assertEquals(.7f, cleared.grade.maskAt("a")!!.center.x, .001f)
        assertTrue(cleared.grade.maskAt("a")!!.motion.points.isEmpty())
        assertEquals(setOf(local, other), cleared.animation.tracks.keys)
        assertEquals(0L, trackWindow(clip.copy(reversed = true), 500, 33, TrackDirection.Forward)!!.targetMs)
    }

    @Test fun originalLogChangesPlaybackWithoutMutatingSourceMetadata() {
        val assets = AppleLogProfile.entries.associate { profile ->
            profile.name to VideoAsset(profile.name, "Log", 1000, 33, 640, 480, false, appleLog = profile)
        }
        val decoded = VideoTimeline(assets.values.map { it.fullClip(it.id) })
        val original = decoded.copy(decodeAppleLog = false)
        assertFalse(original.matchesPlayback(decoded))
        assertTrue(original.renderAssets(assets).values.all { it.appleLog == null })
        assertEquals(AppleLogProfile.entries, decoded.renderAssets(assets).values.map { it.appleLog })
    }
}
