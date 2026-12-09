package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneCameraTest {
    @Test
    fun animatedCameraUsesTimelineTimeAndKeepsScreenLayersFixed() {
        val camera = VideoClip("camera", "camera", 500, 2_500, sceneCamera = SceneCamera.Default,
            animation = GradeAnimation().put(SceneCameraField.X, 500, 0f)
                .put(SceneCameraField.X, 2_000, .6f))
        val row = TimelineTrackLayer("camera-row", TimelineMedia.Camera, items = listOf(PlacedClip(camera, 200)))
        val picture = VideoClip("video", "video", 0, 3_000)
        val timeline = VideoTimeline(listOf(picture), layers = listOf(row))
        val position = timeline.sceneCameraAt(950)
        assertEquals(.3f, position[SceneCameraField.X], .0001f)
        val point = MaskUv(.5f, .5f)
        assertEquals(.2f, position.project(CameraDepth.Foreground).position(point, 1.5f).x, .0001f)
        assertEquals(.425f, position.project(CameraDepth.Background).position(point, 1.5f).x, .0001f)
        assertEquals(point, position.project(CameraDepth.Screen).position(point, 1.5f))
        assertEquals(SceneCamera.Default, timeline.sceneCameraAt(199))
        assertEquals(SceneCamera.Default, timeline.sceneCameraAt(2_200))
        assertFalse(LayerSelection(row, row.items.single()).isVisual())
        assertTrue(timeline.matchesPlayback(timeline.mapClip(camera.id) {
            it.copy(sceneCamera = SceneCamera.Default.with(SceneCameraField.Zoom, 2f))
        }))
    }

    @Test
    fun apertureAndDollyUseTheAssignedDepth() {
        val camera = SceneCamera.Default.with(SceneCameraField.Width, .6f).with(SceneCameraField.Z, 1f)
        val point = MaskUv(.1f, .5f)
        assertEquals(0f, camera.project(CameraDepth.Foreground).opacity, 0f)
        assertEquals(1f, camera.project(CameraDepth.Background).opacity, 0f)
        assertEquals(0f, requireNotNull(camera.project(CameraDepth.Background).aperture()).coverage(point), 0f)
        assertNull(camera.project(CameraDepth.Screen).aperture())
    }

    @Test
    fun durationLabelsUseProjectCadenceAndFallbackWithoutIt() {
        assertEquals("1 s 250 ms", DurationDisplayFormat.Milliseconds.format(1_250))
        assertEquals("1 s 06 f", DurationDisplayFormat.Frames.format(1_250, 24.0))
        assertEquals("1 s 15 f", DurationDisplayFormat.Frames.format(1_250, 60.0))
        assertEquals("1 s 00 f", DurationDisplayFormat.Frames.format(995, 29.97))
        assertEquals("250 ms", DurationDisplayFormat.Frames.format(250))
    }
}
