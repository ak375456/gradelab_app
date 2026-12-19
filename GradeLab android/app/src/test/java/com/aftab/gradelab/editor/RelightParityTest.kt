package com.aftab.gradelab.editor

import android.os.PowerManager
import java.io.DataOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class RelightParityTest {
    @Test fun sixthLightHasIndependentAnimationAndRemovalCleansUpItsTracks() {
        val lights = List(7) { SceneLight(id = "light$it", kind = LightKind.Spot).aimAt(MaskUv(.5f, .45f)) }
        val scene = RelightSettings(lights = lights)
        val clip = VideoClip("clip", "asset", 0, 2000, GradeSettings()).withRelight(scene)
        assertEquals(6, clip.grade.relight.lights.size)
        val last = lights[5].id
        val color = RelightFilter(last)
        val keep = RelightFilter(lights.first().id)
        val fields = listOf(RelightField.AimX, RelightField.AimY, RelightField.Falloff, RelightField.Tint,
            RelightField.Feather, RelightField.ShadowResponse, RelightField.Specular, RelightField.Roughness,
            RelightField.LightWrap, RelightField.Reach)
        val tracks = fields.fold(GradeAnimation().put(color, 0, 0xffff0000.toInt()).put(color, 1000, 0xff0000ff.toInt())
            .put(keep, 0, -1)) { animation, field ->
            val property = RelightLightProperty(last, field)
            animation.put(property, 0, .2f).put(property, 1000, .6f)
        }
        val animated = clip.copy(animation = tracks)
        val result = animated.gradeAt(500).relight.lights
        assertEquals(lights.take(5), result.take(5))
        assertEquals(0xff800080.toInt(), result.last().filter)
        fields.forEach { assertEquals(it.name, .4f, it.read(result.last()), .001f) }
        val removed = animated.withRelight(scene.copy(lights = lights.take(5)))
        assertEquals(setOf(keep), removed.animation.tracks.keys)
    }

    @Test fun duplicateKeepsMaskAndKeyframesButUsesItsOwnIdentity() {
        val light = SceneLight(id = "key", maskId = "mask", kind = LightKind.Spot, name = "Window")
        val grade = GradeSettings(relight = RelightSettings(lights = listOf(light)))
        val animation = GradeAnimation().put(RelightFilter("key"), 0, 0xffff0000.toInt())
            .put(RelightLightProperty("key", RelightField.Cone), 0, .87f)
        val clip = VideoClip("clip", "asset", 0, 2000, grade, animation = animation)
        val copy = clip.duplicateRelightLight("key", "fill")
        val result = copy.gradeAt(0).relight.lights.last()
        assertEquals("fill", result.id)
        assertEquals("mask", result.maskId)
        assertEquals(.87f, result.radius, .001f)
        assertEquals(.45f, result.spotReach, .001f)
        assertEquals(0xffff0000.toInt(), result.filter)
        assertEquals(4, copy.animation.tracks.size)
        assertEquals(2, clip.animation.tracks.size)
    }

    @Test fun targetStaysFixedAsSpotlightMovesAndUpdatesShaderAngles() {
        val light = SceneLight(kind = LightKind.Spot, x = .3f, y = .2f).aimAt(MaskUv(.3f, 1.2f))
        assertEquals(90f, light.geometry().first(), .001f)
        val moved = light.copy(x = .6f)
        assertEquals(light.aimOnPicture(), moved.aimOnPicture())
        assertTrue(moved.geometry().first() > 90f)
        assertEquals(MaskUv(-.5f, 1.5f), moved.aimAt(MaskUv(-2f, 2f)).aimOnPicture())
        val point = SceneLight(kind = LightKind.Point)
        assertTrue(point.copy(falloff = 1f).halfReach < point.copy(falloff = 0f).halfReach)
    }

    @Test fun filterTintAndTemperatureCombineWithoutChangingIntensity() {
        val original = SceneLight(warmth = .6f)
        val tinted = original.copy(tint = 1f)
        val filtered = tinted.copy(filter = 0xff00ffff.toInt())
        assertTrue(tinted.colorGain()[1] < original.colorGain()[1])
        assertEquals(0f, filtered.colorGain()[0], 0f)
        assertEquals(tinted.colorGain()[2], filtered.colorGain()[2], 0f)
        assertArrayEquals(original.uniform(), filtered.uniform(), 0f)
    }

    @Test fun analysisGridFollowsTheDisplayedAspectAndKeepsWidthEven() {
        assertEquals(DepthSize(224, 126), depthSize(1920, 1080, false))
        assertEquals(DepthSize(216, 384), depthSize(1080, 1920, true))
        assertEquals(DepthSize(384, 384), depthSize(640, 640, true))
        assertEquals(0, depthSize(671, 853, false).width % 2)
    }

    @Test fun depthSamplesUseTheNearestPresentationTimeAtVariableFrameRates() {
        val times = longArrayOf(3_000, 33_000, 83_000, 150_000)
        assertEquals(3_000L, closestDepthTime(times, 0))
        assertEquals(33_000L, closestDepthTime(times, 33_000))
        assertEquals(33_000L, closestDepthTime(times, 58_000))
        assertEquals(83_000L, closestDepthTime(times, 67_000))
        assertEquals(150_000L, closestDepthTime(times, 134_000))
        assertEquals(150_000L, closestDepthTime(times, 335_000))
    }

    @Test fun depthReaderSeeksSizedAndLegacyFramesAndRejectsTruncatedArchives() {
        val file = File.createTempFile("relight", ".depth")
        try {
            for (sized in listOf(false, true)) {
                val size = if (sized) depthSize(9, 16, true) else DepthSize(96, 56)
                DataOutputStream(file.outputStream()).use {
                    it.writeLong(if (sized) -2 else 0)
                    it.writeLong(100)
                    it.writeInt(2)
                    if (sized) {
                        it.writeInt(size.width)
                        it.writeInt(size.height)
                    }
                    it.write(ByteArray(size.bytes) { 8 })
                    it.write(ByteArray(size.bytes) { 42 })
                }
                val archive = readDepthArchive(file)
                assertEquals(size, archive.size)
                assertEquals(0, archive.indexAt(49))
                assertEquals(1, archive.indexAt(5000))
                val second = archive.frame(archive.indexAt(51))
                assertEquals(size.width, second.width)
                assertEquals(size.height, second.height)
                assertEquals(size.bytes, second.data.size)
                assertEquals(42, second.data.first().toInt())
                file.appendBytes(byteArrayOf(1))
                assertTrue(runCatching { readDepthArchive(file) }.isFailure)
                file.writeBytes(file.readBytes().dropLast(3).toByteArray())
                assertTrue(runCatching { readDepthArchive(file) }.isFailure)
            }
        } finally {
            file.delete()
        }
    }

    @Test fun criticalHeatPausesAndResumesAndCancelClearsPause() = runBlocking {
        val events = mutableListOf<Boolean>()
        val waits = mutableListOf<Long>()
        val statuses = listOf(PowerManager.THERMAL_STATUS_CRITICAL, PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SEVERE).iterator()
        awaitRelightTemperature({ statuses.next() }, { events.add(it) }) { waits.add(it) }
        assertEquals(listOf(true, false), events)
        assertEquals(listOf(1000L, 1000L, 120L), waits)
        events.clear()
        val error = runCatching {
            awaitRelightTemperature({ PowerManager.THERMAL_STATUS_CRITICAL }, { events.add(it) }) {
                throw CancellationException()
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(listOf(true, false), events)
    }
}
