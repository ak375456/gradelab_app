package com.aftab.gradelab

import android.graphics.Bitmap
import android.graphics.Color
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aftab.gradelab.editor.*
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(UnstableApi::class)
class RelightDeviceTest {
    private val looks = LookLibrary(InstrumentationRegistry.getInstrumentation().targetContext)
    private val frame = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(96, 96, 96)) }
    private val depth = DepthFrame("test", 0, ByteArray(384 * 256 * 2) {
        if (it % 2 == 0) 127 else -1
    }, 0, 384, 256)

    private fun render(lights: List<SceneLight>, masks: List<MaskedGrade> = emptyList()) =
        gradedComparisonFrame(frame, GradeSettings(masks = masks, relight = RelightSettings("test", lights)),
            looks, photo = false, depth = depth)

    @Test fun firstAndSixthLightsRespectSeparateMasksWithoutLocalColorAdjustments() {
        val left = MaskedGrade("left", LocalMask(center = MaskUv(.25f, .5f), width = .4f))
        val right = MaskedGrade("right", left.mask.copy(center = MaskUv(.75f, .5f)))
        val key = SceneLight(intensity = 1f, azimuth = 0f, elevation = 0f, filter = Color.RED, maskId = left.id)
        val fill = key.copy(id = "fill", filter = Color.BLUE, maskId = right.id)
        val lights = listOf(key) + List(4) { SceneLight(enabled = false) } + fill
        val result = render(lights, listOf(left, right))
        val a = result.getPixel(24, 32)
        val b = result.getPixel(72, 32)
        val gap = result.getPixel(48, 32)
        assertTrue(Color.red(a) > Color.red(gap) + 10)
        assertTrue(Color.blue(b) > Color.blue(gap) + 10)
        assertTrue(Color.red(a) > Color.red(b) + 10)
        assertTrue(Color.blue(b) > Color.blue(a) + 10)
    }

    @Test fun shadingDarkensAwayFacingSurfacesAndSpecularAddsHighlights() {
        val rear = SceneLight(azimuth = 180f, elevation = 0f, softness = 0f, intensity = 1f)
        fun red(light: SceneLight) = Color.red(render(listOf(light)).getPixel(48, 32))
        assertTrue(red(rear.copy(shadowResponse = 1f)) < red(rear) - 5)
        val front = rear.copy(azimuth = 0f)
        assertTrue(red(front.copy(specular = 1f)) > red(front) + 5)
    }

    @Test fun spotlightFollowsAimAndPointLightRespectsFalloff() {
        val spot = SceneLight(kind = LightKind.Spot, x = .5f, y = .5f, intensity = 2f,
            radius = .08f, spotReach = 1f, distance = .55f, feather = .1f)
        val left = render(listOf(spot.aimAt(MaskUv(.2f, .5f))))
        val right = render(listOf(spot.aimAt(MaskUv(.8f, .5f))))
        assertTrue(Color.red(left.getPixel(19, 32)) > Color.red(right.getPixel(19, 32)) + 20)
        assertTrue(Color.red(right.getPixel(77, 32)) > Color.red(left.getPixel(77, 32)) + 20)

        val point = spot.copy(kind = LightKind.Point, radius = .35f)
        val soft = render(listOf(point.copy(falloff = 0f)))
        val steep = render(listOf(point.copy(falloff = 1f)))
        assertTrue(Color.red(soft.getPixel(19, 32)) > Color.red(steep.getPixel(19, 32)) + 5)
    }
}
