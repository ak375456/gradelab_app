package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextLayerTest {
    private val footage = VideoAsset("video", "Video", 8_000, 40, 1920, 1080, true, videoColor = VideoColor.Hlg)
    private val textAsset = VideoAsset("title-source", "Text", TextMaximumDuration, 40, 1920, 1080, false, TimelineMedia.Text)
    private val title = VideoClip("title", textAsset.id, 0, 3_000, textLayer = TextLayer("Title"))
    private val base = VideoTimeline(listOf(footage.fullClip("main")))
    private val assets = listOf(footage, textAsset).associateBy(VideoAsset::id)

    @Test
    fun textIsAnIndependentOverlayAndDoesNotFlattenHdrFootage() {
        val withTitle = base.insertImportedClip(title, textAsset, TimelineMedia.Text, 1_200, null, "text")
        assertEquals(1_200L, withTitle.findClip(title.id)?.item?.timeMs)
        assertEquals(TimelineMedia.Text, withTitle.trackRows().first().kind)
        assertEquals("main", withTitle.editingPosition(1_200, null)?.clip?.id)
        assertEquals(title.id, withTitle.editingPosition(1_200, title.id)?.clip?.id)
        assertEquals(TimelineVideoColor(true, VideoColor.Hlg, false), withTitle.videoColor(assets))
        assertEquals(withTitle, withTitle.placeClip(title, textAsset, MainTrackId, 0, moving = true))

        val moved = withTitle.placeClip(title, textAsset, "text", 8_000, moving = true)
        assertEquals(11_000L, moved.durationMs)
        assertTrue(moved.videoColor(assets).composite)
        assertFalse(moved.matchesPlayback(withTitle))
    }

    @Test
    fun addingMovingHidingAndRemovingATitleWithinFootageKeepsThePreparedPlayer() {
        val withTitle = base.insertImportedClip(title, textAsset, TimelineMedia.Text, 1_200, null, "text")
        assertTrue(base.matchesPlayback(withTitle))
        val moved = withTitle.placeClip(title, textAsset, "text", 3_600, moving = true)
        assertTrue(withTitle.matchesPlayback(moved))
        val hidden = moved.copy(layers = moved.layers.map { it.copy(settings = it.settings.copy(hidden = true)) })
        assertTrue(moved.matchesPlayback(hidden))
        assertTrue(hidden.matchesPlayback(base))
    }

    @Test
    fun titleOnAnAudioTailReconfiguresTheClockEvenWithTheSameDuration() {
        val audio = TimelineTrackLayer("audio", TimelineMedia.Audio, items = listOf(
            PlacedClip(footage.fullClip("sound").copy(audioOnly = true), 2_000),
        ))
        val withAudio = base.copy(layers = listOf(audio))
        val withTitle = withAudio.insertImportedClip(title, textAsset, TimelineMedia.Text, 7_000, null, "text")
        assertEquals(withAudio.durationMs, withTitle.durationMs)
        assertTrue(withTitle.needsTextClock())
        assertFalse(withAudio.matchesPlayback(withTitle))
    }

    @Test
    fun textChangesAreLiveAndHiddenTracksProduceNoTextFrames() {
        val timeline = base.insertImportedClip(title, textAsset, TimelineMedia.Text, 2_000, null, "text")
        val styled = timeline.mapClip(title.id) { it.copy(textLayer = TextLayer("Updated", bold = true)) }
        assertTrue(styled.matchesPlayback(timeline))
        assertEquals("Updated", styled.visibleText().single().clip.textLayer?.text)
        val hidden = styled.copy(layers = styled.layers.map { it.copy(settings = it.settings.copy(hidden = true)) })
        assertTrue(hidden.visibleText().isEmpty())
        assertTrue(snapTimeline(1_971, 1_200, styled.snapPoints(), 30, 40).targetMs == 2_000L)
    }

    @Test
    fun textKeyframesRetainSourceTimingThroughTrimAndBlendEachColorChannel() {
        val track = GradeAnimation().put(TextField.Scale, 0, 1f).put(TextField.Scale, 1_000, 3f)
            .put(TextInk.Fill, 0, 0x001000FF).put(TextInk.Fill, 1_000, 0xFF102000.toInt())
        val timeline = base.insertImportedClip(title.copy(animation = track), textAsset, TimelineMedia.Text, 0, null, "text")
        val trimmed = timeline.trimPlaced(title.id, 400, 3_000, textAsset).findClip(title.id)!!.item
        val layer = trimmed.clip.textAt(100)!!
        assertEquals(400L, trimmed.timeMs)
        assertEquals(2f, layer[TextField.Scale], 0f)
        assertEquals(0x80101080.toInt(), layer[TextInk.Fill])
        assertEquals(GradeSettings(), trimmed.clip.gradeAt(100))
    }

    @Test
    fun motionFitsShortClipsAndLeavesManualTransformAtTheHandoff() {
        val motion = TextMotion(incoming = TextMotionPreset.SlideUp, outgoing = TextMotionPreset.Wipe,
            incomingMs = 600, outgoingMs = 400)
        val (enter, exit) = motion.windows(600)
        assertEquals(360f, enter, .001f)
        assertEquals(240f, exit, .001f)
        val atStart = motion.pose(0, 600, 64f)
        assertEquals(.25f, atStart.y, 0f)
        assertEquals(0f, atStart.alpha, 0f)
        assertEquals(TextPose(), motion.pose(360, 600, 64f))
        val atEnd = motion.pose(590, 600, 64f)
        assertTrue(atEnd.wipeFromRight)
        assertTrue(atEnd.wipe < .1f)
    }

    @Test
    fun addingATitleSnapsToAFrameAndFitsTheRemainingTimeline() {
        assertEquals(1_240L to 3_000L, textInsertionTiming(1_229, 8_000, 40))
        assertEquals(1_266L to 1_234L, textInsertionTiming(1_266, 2_500, 33, atPictureBoundary = true))
        assertEquals(7_960L to 40L, textInsertionTiming(8_000, 8_000, 40))
        assertEquals(0L to 3_000L, textInsertionTiming(0, 0, 40))
    }

    @Test
    fun presetsKeepTheUsersTypographyMotionAndOtherDecorations() {
        val original = TextLayer("Port", font = "typeface.ttf", motion = TextMotion(loop = TextMotionPreset.Wave))
            .with(TextField.Size, 100f).with(TextField.GlowOpacity, .6f).with(TextField.X, .25f)
        val preset = original.applying(textPresets.first { it.title == com.aftab.gradelab.R.string.style_sunset }.style)
        assertTrue(preset.gradient)
        assertEquals(original.text, preset.text)
        assertEquals(original.font, preset.font)
        assertEquals(original.motion, preset.motion)
        assertEquals(100f, preset[TextField.Size], 0f)
        assertEquals(.6f, preset[TextField.GlowOpacity], 0f)
        assertEquals(.25f, preset[TextField.X], 0f)
    }
}
