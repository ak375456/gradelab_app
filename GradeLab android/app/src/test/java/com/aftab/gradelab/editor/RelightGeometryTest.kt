package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelightGeometryTest {
    @Test
    fun directionDiskPreservesFrontSideAndRearLightAngles() {
        val light = SceneLight()
        assertEquals(MaskUv(0f, 0f), light.copy(azimuth = 0f, elevation = 0f).directionOnDisk())
        assertEquals(1f, light.copy(azimuth = 90f, elevation = 0f).directionOnDisk().x, .001f)
        val rearLight = light.copy(azimuth = -120f, elevation = -19f)
        val disk = rearLight.directionOnDisk()
        assertTrue(disk.x < -1f)
        assertTrue(disk.y > 0f)
        val restored = light.pointFromDisk(disk)
        assertEquals(-120f, restored.azimuth, .001f)
        assertEquals(-19f, restored.elevation, .001f)
        val camera = rearLight.pointFromDisk(MaskUv(0f, 0f))
        assertEquals(0f, camera.azimuth, .001f)
        assertEquals(0f, camera.elevation, .001f)
    }

    @Test
    fun spotlightAimRoundTripsBetweenTheHandleAndTheShaderAngles() {
        val lamp = SceneLight(kind = LightKind.Spot, x = .2f, y = .24f, distance = .55f)
        val target = MaskUv(.63f, .8f)
        val position = lamp.aimAt(target).aimOnPicture()
        assertEquals(target.x, position.x, .001f)
        assertEquals(target.y, position.y, .001f)
        val horizontalAim = lamp.copy(azimuth = 0f, elevation = 0f).aimOnPicture()
        assertEquals(1f, horizontalAim.x, .001f)
        assertEquals(lamp.y, horizontalAim.y, .001f)
    }

    @Test
    fun aClippedReachHandleChangesRadiusRelativeToItsGrabPoint() {
        val light = SceneLight(kind = LightKind.Point, x = .5f, y = .5f, radius = 1f)
        val handle = MaskUv(.9f, .5f)
        assertEquals(light.radius, light.dragReach(handle, handle).radius, .001f)
        assertTrue(light.dragReach(handle, MaskUv(.8f, .5f)).radius < light.radius)
        assertEquals(RelightReachRange.endInclusive, light.dragReach(handle, MaskUv(3f, .5f)).radius, .001f)
    }

    @Test
    fun lightControlsProjectThroughStabilizationAndFraming() {
        val transform = ClipPlacement.Identity.relightPlacement(CameraCorrection(.1f, -.05f, 0f, 1.2f), 2f)
        val center = transform.toCanvas(MaskUv(.5f, .5f))
        assertEquals(.56f, center.x, .001f)
        assertEquals(.44f, center.y, .001f)
        val hit = transform.toSource(center)
        assertEquals(.5f, hit.x, .001f)
        assertEquals(.5f, hit.y, .001f)
    }

    @Test
    fun sceneBypassKeepsTheLightsButMakesTheEffectInactive() {
        val scene = RelightSettings(lights = listOf(SceneLight()))
        assertTrue(scene.isLightingActive)
        assertFalse(scene.copy(enabled = false).isLightingActive)
        assertFalse(scene.copy(strength = 0f).isLightingActive)
        assertFalse(scene.copy(lights = scene.lights.map { it.copy(enabled = false) }).isLightingActive)
    }

    @Test
    fun exposureChangesOnlyTheSelectedLightContributionAndDefaultsToThePreviousGain() {
        val light = SceneLight(intensity = .6f)
        val brighter = light.copy(exposure = 2f)
        assertEquals(.6f, light.uniform()[1], .001f)
        assertEquals(1.8f, brighter.uniform()[1], .001f)
        assertEquals(light.intensity, brighter.intensity)
        val dark = light.copy(exposure = 0f)
        assertEquals(0f, dark.uniform()[1], .001f)
        assertFalse(RelightSettings(lights = listOf(dark)).isLightingActive)
    }

    @Test
    fun negativeFillAndPlacementAnimateTogetherOnTheSameLight() {
        val light = SceneLight(id = "light", kind = LightKind.Point, intensity = 0f)
        val intensity = RelightLightProperty(light.id, RelightField.Intensity)
        val position = RelightLightProperty(light.id, RelightField.X)
        val grade = GradeSettings(relight = RelightSettings(analysis = "depth", lights = listOf(light)))
        val animation = GradeAnimation().put(intensity, 0, 0f).put(intensity, 1_000, -.8f)
            .put(position, 0, .2f).put(position, 1_000, .8f)
        val clip = VideoClip("clip", "source", 0, 2_000, grade, animation = animation)
        val evaluated = clip.gradeAt(500).relight.lights.single()
        assertTrue(evaluated.contributesLight)
        assertEquals(-.4f, evaluated.uniform()[1], .001f)
        assertEquals(.5f, evaluated.x, .001f)
        assertEquals("depth", clip.usedRelightAnalysis())
    }

    @Test
    fun exposureKeyframesFollowSourceTimeAndAffectOnlyTheirLight() {
        val key = SceneLight(id = "key", intensity = .6f)
        val fill = SceneLight(id = "fill", exposure = .5f)
        val exposure = RelightLightExposure(key.id)
        val grade = GradeSettings(relight = RelightSettings(lights = listOf(key, fill)))
        val animation = GradeAnimation().put(exposure, 400, 1f).put(exposure, 1_400, 3f)
        val clip = VideoClip("clip", "source", 400, 2_000, grade, animation = animation, speed = 2_000)

        assertEquals(1.45f, exposure.normalized(1.43f), .0001f)
        assertEquals(1f, clip.gradeAt(0).relight.lights.first().exposure, .001f)
        val evaluated = clip.gradeAt(250).relight.lights
        assertEquals(2f, evaluated.first().exposure, .001f)
        assertEquals(1.8f, evaluated.first().uniform()[1], .001f)
        assertEquals(fill, evaluated.last())
    }

    @Test
    fun removingALightDropsOnlyItsOwnExposureKeyframes() {
        val key = SceneLight(id = "key")
        val fill = SceneLight(id = "fill")
        val settings = RelightSettings(lights = listOf(key, fill))
        val keyExposure = RelightLightExposure(key.id)
        val fillExposure = RelightLightExposure(fill.id)
        val animation = GradeAnimation().put(keyExposure, 400, 2f).put(fillExposure, 500, 3f)
            .put(Adjustment.Exposure, 600, .25f)
        val clip = VideoClip("clip", "source", 0, 2_000, GradeSettings(relight = settings), animation = animation)

        val edited = clip.withRelight(settings.copy(lights = listOf(fill)))
        assertEquals(listOf(fill), edited.grade.relight.lights)
        assertEquals(animation.tracks - keyExposure, edited.animation.tracks)
    }

    @Test
    fun exportChecksRelightAnalysisWhenAnExposureKeyframeMakesTheLightVisible() {
        val light = SceneLight(id = "key", exposure = 0f)
        val settings = RelightSettings(analysis = "depth", lights = listOf(light))
        val exposure = RelightLightExposure(light.id)
        val animation = GradeAnimation().put(exposure, 400, 0f).put(exposure, 800, 0f)
            .put(exposure, 1_200, 2f).put(exposure, 1_600, 0f)
        val clip = VideoClip("clip", "source", 0, 2_000, GradeSettings(relight = settings), animation = animation)

        assertEquals("depth", clip.usedRelightAnalysis())
        assertEquals(null, clip.copy(endMs = 750).usedRelightAnalysis())
        assertEquals("depth", clip.copy(startMs = 950, endMs = 1_000).usedRelightAnalysis())
        assertEquals(null, clip.withRelight(settings.copy(enabled = false)).usedRelightAnalysis())
    }
}
