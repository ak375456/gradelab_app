package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineEditingTest {
    private val asset = VideoAsset("asset", "Source", 12_000L, 40, 1920, 1080, true)
    private val first = VideoClip("first", asset.id, 1_000, 4_000)
    private val second = VideoClip("second", asset.id, 0, 7_000)
    private val overlay = TimelineTrackLayer("overlay", TimelineMedia.Overlay)
    private val audio = TimelineTrackLayer("sound", TimelineMedia.Audio)
    private val base = VideoTimeline(listOf(first, second), layers = listOf(overlay, audio))

    @Test
    fun selectionKeepsExactTimeAndResolvesTheOutPointToTheLastProjectFrame() {
        val placed = PlacedClip(first, 2_000)
        assertEquals(2_000L, placed.selectionTime(1_950, 25.0))
        assertEquals(3_417L, placed.selectionTime(3_417, 25.0))
        assertEquals(4_999L, placed.selectionTime(4_999, 25.0))
        assertEquals(4_960L, placed.selectionTime(5_000, 25.0))
        assertEquals(4_967L, placed.selectionTime(5_000, 30.0))
        assertEquals(4_999L, placed.selectionTime(5_000, null))
        assertEquals(2_000L, placed.selectionTime(8_000, 25.0))
        val short = PlacedClip(first.copy(endMs = 1_005), 2_013)
        assertEquals(2_013L, short.selectionTime(short.endMs, 25.0))
    }

    @Test
    fun onlyCompactTextAndShapeTracksUseTheSmallerHeight() {
        for (kind in TimelineMedia.entries) for (height in TrackHeight.entries) {
            val row = TimelineTrackLayer("row", kind, TrackSettings(height = height))
            val smaller = kind in listOf(TimelineMedia.Text, TimelineMedia.Shape) && height == TrackHeight.Compact
            assertEquals(if (smaller) 48 else height.dp, row.heightDp)
        }
    }

    @Test
    fun moveSnapsEitherEdgeAndKeepsRawTravelOutsideTolerance() {
        val targets = listOf(0L, 2_000L, 4_000L)
        assertEquals(SnapResult(1_000, 2_000), snapTimeline(945, 1_000, targets, 80, 40))
        assertEquals(SnapResult(4_000, 4_000), snapTimeline(3_947, 1_000, targets, 80, 40))
        assertEquals(SnapResult(3_800), snapTimeline(3_800, 0, targets, 80, 40))
        assertEquals(SnapResult(3_960), snapTimeline(3_947, 0, targets, 0, 40))
    }

    @Test
    fun viewportCullsClipsAtTheEdgesAndKeepsOverlappingLegacyClips() {
        val row = overlay.copy(items = listOf(
            PlacedClip(first, 0),
            PlacedClip(second, 3_000),
            PlacedClip(first.copy(id = "overlapping"), 4_000),
            PlacedClip(first.copy(id = "trailing"), 10_000),
        ))
        assertEquals(listOf(1), row.visibleIndices(3_000.0, 4_000.0).toList())
        assertEquals(listOf(1, 2), row.visibleIndices(6_900.0, 7_050.0).toList())
        assertEquals(listOf(1, 2), row.visibleIndices(7_000.0, 10_000.0).toList())
        assertTrue(row.visibleIndices(13_000.0, 14_000.0).isEmpty())
        assertTrue(overlay.visibleIndices(0.0, 1_000.0).isEmpty())
    }

    @Test
    fun liftingAClipLeavesEveryOtherClipAtItsOriginalTime() {
        val moved = base.placeClip(first, asset, overlay.id, 10_000, moving = true)
        assertEquals(listOf(second), moved.clips)
        assertEquals(3_000L, moved.startOf(second.id))
        assertEquals(10_000L, moved.findClip(first.id)?.item?.timeMs)
        assertEquals(13_000L, moved.durationMs)
        assertEquals(11_200L, moved.positionAfterEdit(base, 1_200, first.id))
        assertNull(moved.at(1_200))
        assertEquals(second.id, moved.at(3_000)?.clip?.id)
        assertEquals(first.id, moved.editingPosition(10_100, null)?.clip?.id)
        assertEquals(moved, moved.placeClip(first, asset, MainTrackId, 7_000, moving = true))
        val back = moved.placeClip(first, asset, MainTrackId, 0, moving = true)
        assertEquals(listOf(first, second), back.clips)
        assertTrue(back.mainGapsMs.isEmpty())
    }

    @Test
    fun liftingTheSecondClipKeepsTheCutAndLetsItMoveEarlierOrLater() {
        val lifted = base.moveClipToNewLayer(second.id, asset, 0, 3_000, "new")
        assertEquals(3_000L, lifted.findClip(second.id)?.item?.timeMs)
        assertEquals(0L, lifted.startOf(first.id))
        val later = lifted.placeClip(second, asset, "new", 4_120, moving = true)
        assertEquals(4_120L, later.findClip(second.id)?.item?.timeMs)
        assertNull(later.editingPosition(3_500, null))
        val earlier = later.placeClip(second, asset, "new", 1_600, moving = true)
        assertEquals(1_600L, earlier.findClip(second.id)?.item?.timeMs)
        assertEquals(0L, earlier.startOf(first.id))
    }

    @Test
    fun liftingTheOnlyMainClipCreatesAnOverlayAndKeepsItsPositionAndEdits() {
        val graded = first.copy(grade = GradeSettings().withAdjustment(Adjustment.Exposure, .5f))
        val before = VideoTimeline(listOf(graded))
        val moved = before.moveClipToNewLayer(graded.id, asset, 0, 120, "new")
        assertTrue(moved.clips.isEmpty())
        assertEquals(listOf("new", MainTrackId), moved.trackRows().map(TimelineTrackLayer::id))
        assertEquals(TimelineMedia.Overlay, moved.layers.single().kind)
        assertEquals(PlacedClip(graded, 120), moved.layers.single().items.single())
        assertEquals(3_120L, moved.durationMs)
    }

    @Test
    fun layerInsertionRespectsVisualOrderAndRemovesTheEmptiedTrack() {
        val existing = overlay.copy(items = listOf(PlacedClip(second, 0)))
        val before = VideoTimeline(listOf(first), layers = listOf(existing))
        val top = before.moveClipToNewLayer(first.id, asset, 0, 0, "top")
        assertEquals(listOf("top", overlay.id, MainTrackId), top.trackRows().map(TimelineTrackLayer::id))
        val bottom = top.moveClipToNewLayer(first.id, asset, 2, 640, "bottom")
        assertEquals(listOf(overlay.id, "bottom", MainTrackId), bottom.trackRows().map(TimelineTrackLayer::id))
        assertEquals(640L, bottom.findClip(first.id)?.item?.timeMs)
    }

    @Test
    fun liftingRespectsLockedClipsAndCreatesAudioTracksBelowPicture() {
        val locked = base.copy(clips = listOf(first, second.copy(locked = true)))
        val lifted = locked.moveClipToNewLayer(first.id, asset, 0, 0, "new")
        assertEquals(3_000L, lifted.startOf(second.id))
        assertEquals("new", lifted.findClip(first.id)?.track?.id)
        assertEquals(locked, locked.moveClipToNewLayer(second.id, asset, 0, 3_000, "new"))
        val recorded = first.copy(id = "recorded", audioOnly = true)
        val music = audio.copy(items = listOf(PlacedClip(recorded, 400), PlacedClip(recorded.copy(id = "other"), 3_500)))
        val mixed = VideoTimeline(listOf(first), layers = listOf(music))
        val inserted = mixed.moveClipToNewLayer(recorded.id, asset, 0, 500, "new-audio")
        assertEquals(listOf(MainTrackId, "new-audio", audio.id), inserted.trackRows().map(TimelineTrackLayer::id))
        assertEquals(TimelineMedia.Audio, inserted.findClip(recorded.id)?.track?.kind)
    }

    @Test
    fun lockedFootageCannotBeMovedOrDisplacedByRippleEdits() {
        val locked = base.copy(clips = listOf(first, second.copy(locked = true)))
        assertEquals(3_000L, locked.placeClip(first, asset, overlay.id, 0, moving = true).startOf(second.id))
        assertEquals(locked, locked.trimPlaced(first.id, 1_100, 4_000, asset))
        assertEquals(locked, locked.placeClip(second, asset, overlay.id, 3_000, moving = true))
        assertFalse(locked.canEditClip(second.id))
        assertTrue(locked.canEditClip(first.id))
    }

    @Test
    fun groupMoveKeepsOffsetsAcrossTracksAndCanBeUndoneInOneStep() {
        val picture = first.copy(id = "picture")
        val sound = first.copy(id = "music", audioOnly = true)
        val timeline = base.copy(layers = listOf(
            overlay.copy(items = listOf(PlacedClip(picture, 2_000))),
            audio.copy(items = listOf(PlacedClip(sound, 2_500))),
        ))
        val moved = requireNotNull(timeline.moveClipGroup(setOf(picture.id, sound.id), 1_000))
        assertEquals(1_000L, moved.deltaMs)
        assertEquals(3_000L, moved.timeline.findClip(picture.id)?.item?.timeMs)
        assertEquals(3_500L, moved.timeline.findClip(sound.id)?.item?.timeMs)
        assertEquals(audio.id, moved.timeline.findClip(sound.id)?.track?.id)
        assertEquals(timeline.clips, moved.timeline.clips)
        val history = EditHistory(timeline)
        history.adjust(moved.timeline)
        assertTrue(history.commit())
        assertTrue(history.undo())
        assertEquals(timeline, history.current)
        assertTrue(history.redo())
        assertEquals(moved.timeline, history.current)
    }

    @Test
    fun mixedGroupUsesTheActualRippleOffsetAndKeepsItsInternalTransition() {
        val third = first.copy(id = "third")
        val image = first.copy(id = "title")
        val timeline = base.copy(clips = listOf(first, second, third),
            layers = listOf(overlay.copy(items = listOf(PlacedClip(image, 800)))))
            .withTransition(ClipTransition(first.id, second.id, TransitionStyle.CrossDissolve, 500))
        val group = setOf(first.id, second.id, image.id)
        val moved = requireNotNull(timeline.moveClipGroup(group, 2_800))
        assertEquals(listOf(third, first, second), moved.timeline.clips)
        assertEquals(3_000L, moved.deltaMs)
        assertEquals(3_800L, moved.timeline.findClip(image.id)?.item?.timeMs)
        assertEquals(timeline.transitions, moved.timeline.transitions)
        assertNull(timeline.moveClipGroup(setOf(first.id, third.id), 2_800))
        assertNull(timeline.copy(clips = listOf(first, second, third.copy(locked = true))).moveClipGroup(group, 2_800))
    }

    @Test
    fun groupMoveClampsAtZeroAndRejectsCollisionsAndLockedMembers() {
        val a = first.copy(id = "a")
        val b = first.copy(id = "b")
        val other = first.copy(id = "other")
        val timeline = base.copy(layers = listOf(
            overlay.copy(items = listOf(PlacedClip(a, 1_000), PlacedClip(other, 6_000))),
            audio.copy(items = listOf(PlacedClip(b, 2_000))),
        ))
        val group = setOf(a.id, b.id)
        val clamped = requireNotNull(timeline.moveClipGroup(group, -2_000))
        assertEquals(-1_000L, clamped.deltaMs)
        assertEquals(0L, clamped.timeline.findClip(a.id)?.item?.timeMs)
        assertEquals(1_000L, clamped.timeline.findClip(b.id)?.item?.timeMs)
        assertNull(timeline.moveClipGroup(group, 3_000))
        assertNull(timeline.mapClip(b.id) { it.copy(locked = true) }.moveClipGroup(group, 1_000))
    }

    @Test
    fun frameStepUsesProjectFrameBoundariesInBothDirections() {
        assertEquals(1L, timelineFrameAt(33, 30.0))
        assertEquals(167L, steppedTimelineTime(0, 5, 30.0, 2_000))
        assertEquals(0L, steppedTimelineTime(167, -5, 30.0, 2_000))
        assertEquals(1_967L, steppedTimelineTime(0, 120, 30.0, 2_000))
        assertEquals(1_001L, steppedTimelineTime(0, 30, 30_000 / 1_001.0, 2_000))
    }

    @Test
    fun audioTracksRejectVideoAndLayersRejectOverlap() {
        assertEquals(base, base.placeClip(first, asset, audio.id, 2_000, moving = true))
        val separated = first.copy(id = "audio", audioOnly = true)
        val withAudio = base.placeClip(separated, asset, audio.id, 5_000, moving = false)
        assertEquals(5_000L, withAudio.findClip(separated.id)?.item?.timeMs)
        assertEquals(withAudio, withAudio.placeClip(separated.copy(id = "collision"), asset, audio.id, 7_000, false))
        assertNull(withAudio.findClip("collision"))
        assertEquals(withAudio, withAudio.placeClip(separated, asset, overlay.id, 0, true))
    }

    @Test
    fun appendingAnOverlayPastFootageExtendsProjectAndTrimKeepsItsTimelinePosition() {
        val placed = base.placeClip(first.copy(id = "image"), asset, overlay.id, 11_000, false)
        val trimmed = placed.trimPlaced("image", 1_500, 3_500, asset)
        assertEquals(11_500L, trimmed.findClip("image")?.item?.timeMs)
        assertEquals(13_500L, trimmed.durationMs)
        assertNull(trimmed.editingPosition(10_500, null))
        assertEquals(2_000L, trimmed.editingPosition(12_000, null)?.sourceMs)
    }

    @Test
    fun markersAndAppearanceAvoidRebuildingPlaybackButMuteAndHideDo() {
        val placed = base.placeClip(first.copy(id = "copy"), asset, overlay.id, 5_000, false)
        val appearance = placed.copy(
            markers = listOf(TimelineMarker("mark", 900, "Beat")),
            mainTrack = placed.mainTrack.copy(locked = true, height = TrackHeight.Tall, name = "Main edit"),
            layers = placed.layers.map { it.copy(settings = it.settings.copy(name = "Custom layer")) },
        ).mapClip("copy") { it.copy(color = LayerColor.Pink, locked = true) }
        assertTrue(placed.matchesPlayback(appearance))
        assertEquals("B roll", trackName("  B\n   roll "))
        assertNull(trackName("   "))
        assertEquals(TrackNameLimit, trackName("x".repeat(100))?.length)
        assertTrue(900L in appearance.snapPoints())
        assertFalse(appearance.matchesPlayback(appearance.copy(mainTrack = appearance.mainTrack.copy(muted = true))))
        assertFalse(appearance.matchesPlayback(appearance.copy(layers = appearance.layers.map {
            it.copy(settings = it.settings.copy(hidden = true))
        })))
    }

    @Test
    fun mediaSelectionCreatesTrackAndClipInTheSameEdit() {
        val image = VideoAsset("still", "Still", 10_000, 33, 720, 1280, false, TimelineMedia.Image)
        val picture = VideoClip("picture", image.id, 0, 3_000)
        val added = base.insertImportedClip(picture, image, TimelineMedia.Image, 850, null, "images")
        assertEquals(850L, added.findClip(picture.id)?.item?.timeMs)
        assertEquals(TimelineMedia.Image, added.findClip(picture.id)?.track?.kind)
        assertEquals(base, base.insertImportedClip(picture, image, TimelineMedia.Overlay, 850, null, "wrong"))
    }

    @Test
    fun aSecondSoundAtTheSameTimeFindsAnUnoccupiedAudioLane() {
        val audioAsset = VideoAsset("sound-asset", "FX", 4_000, 10, 1, 1, true, TimelineMedia.Audio)
        val sound = audioAsset.fullClip("fx").copy(audioOnly = true)
        val placed = base.insertImportedClip(sound, audioAsset, TimelineMedia.Audio, 1_000, null, "audio2")
        assertEquals(audio.id, placed.findClip(sound.id)?.track?.id)
        val again = placed.insertImportedClip(sound.copy(id = "second-fx"), audioAsset, TimelineMedia.Audio, 1_050, null, "audio2")
        assertEquals("audio2", again.findClip("second-fx")?.track?.id)
        assertEquals(1_050L, again.findClip("second-fx")?.item?.timeMs)
    }

    @Test
    fun removingTheLastClipPrunesEachTrackAndUndoRestoresItsSettings() {
        val kinds = TimelineMedia.entries.filter { it != TimelineMedia.Footage }
        for (kind in kinds) {
            val clip = first.copy(id = "remove")
            val keep = second.copy(id = "keep")
            val track = TimelineTrackLayer("edited", kind, TrackSettings.defaults(kind).copy(height = TrackHeight.Tall),
                listOf(PlacedClip(clip, 0), PlacedClip(keep, 4_000)))
            val unchanged = overlay.copy(items = listOf(PlacedClip(first.copy(id = "other"), 1_000)))
            val timeline = VideoTimeline(listOf(first, second), layers = listOf(track, unchanged))
            val oneLeft = timeline.withoutClip(clip.id).withoutEmptyTracks()
            assertEquals(track.copy(items = listOf(PlacedClip(keep, 4_000))), oneLeft.layers.first())
            val history = EditHistory(oneLeft)
            history.adjust(oneLeft.withoutClip(keep.id).withoutEmptyTracks())
            assertTrue(history.commit())
            assertEquals(listOf(unchanged), history.current.layers)
            assertTrue(history.undo())
            assertEquals(oneLeft, history.current)
            assertTrue(history.redo())
            assertEquals(listOf(unchanged), history.current.layers)
        }
    }

    @Test
    fun movingTheLastOverlayPrunesItsOldTrackAfterPlacement() {
        val origin = overlay.copy(id = "origin", items = listOf(PlacedClip(first.copy(id = "moving"), 0)))
        val destination = overlay.copy(id = "destination")
        val timeline = base.copy(layers = listOf(origin, destination))
        val clip = origin.items.single().clip
        val moved = timeline.placeClip(clip, asset, destination.id, 500, moving = true).withoutEmptyTracks()
        assertEquals(listOf(destination.copy(items = listOf(PlacedClip(clip, 500)))), moved.layers)
    }

    @Test
    fun refillingAnEmptyMainTrackStartsWithDefaultSettings() {
        val layer = overlay.copy(items = listOf(PlacedClip(second, 0)))
        val timeline = VideoTimeline(emptyList(), mainTrack = TrackSettings(hidden = true, locked = true),
            layers = listOf(layer))
        val cleaned = timeline.withoutEmptyTracks()
        assertEquals(listOf(layer), cleaned.layers)
        val refilled = cleaned.insertImportedClip(first, asset, TimelineMedia.Footage, 0, null, "new")
        assertEquals(listOf(first), refilled.clips)
        assertEquals(TrackSettings.defaults(TimelineMedia.Footage), refilled.mainTrack)
    }

    @Test
    fun addingMarkerAtSameTimePreservesMarkerColor() {
        val marked = base.addMarker("one", 700).setMarkerColor("one", MarkerColor.Red)
        val repeated = marked.addMarker("two", 700)
        assertEquals(listOf(TimelineMarker("one", 700, color = MarkerColor.Red)), repeated.markers)
        assertTrue(700L in repeated.snapPoints())
    }

}
