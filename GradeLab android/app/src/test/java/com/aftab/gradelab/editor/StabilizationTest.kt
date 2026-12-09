package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class StabilizationTest {
    @Test
    fun estimatesCameraMotionWithMovingForeground() {
        val roll = .037
        val shiftX = .024
        val shiftY = -.031
        val matches = List(30) { index ->
            val x = (index % 6 - 2.5) / 4
            val y = (index / 6 - 2.0) / 5
            if (index % 4 == 0) MotionMatch(x, y, -.15, .25)
            else MotionMatch(x, y, cos(roll) * x - sin(roll) * y + shiftX - x,
                sin(roll) * x + cos(roll) * y + shiftY - y)
        }
        val result = requireNotNull(estimateGlobalMotion(matches))
        assertEquals(shiftX, result.x, .0001)
        assertEquals(shiftY, result.y, .0001)
        assertEquals(roll, result.roll, .0001)
    }

    @Test
    fun distributedBackgroundWinsAgainstMoreForegroundMatches() {
        val background = List(16) { index ->
            val angle = index * Math.PI / 8
            MotionMatch(cos(angle) * .65, sin(angle) * .46, .032, -.018)
        }
        val foreground = List(64) { index ->
            MotionMatch((index % 8 - 3.5) * .034, (index / 8 - 3.5) * .034, -.19, .14)
        }
        val result = requireNotNull(estimateGlobalMotion((foreground + background).shuffled(Random(48))))
        assertEquals(.032, result.x, .0001)
        assertEquals(-.018, result.y, .0001)
        assertEquals(0.0, result.roll, .0001)
    }

    @Test
    fun estimatesTranslationFromActualImagePixels() {
        val width = 192
        val height = 136
        val random = Random(18)
        val texture = IntArray(48 * 34) { random.nextInt(38, 218) }
        val first = IntArray(width * height) { i ->
            val gray = texture[(i / width / 4) * 48 + (i % width / 4)]
            0xff000000.toInt() or (gray shl 16) or (gray shl 8) or gray
        }
        val second = IntArray(first.size) { i ->
            val x = (i % width - 8).coerceIn(0, width - 1)
            val y = (i / width + 4).coerceIn(0, height - 1)
            first[y * width + x]
        }
        val flow = OpticalFlow(first, second, width, height, OpticalFlowQuality.High)
        val correction = requireNotNull(estimateGlobalMotion(flow.reliableMatches()))
        assertEquals(8.0 / height, correction.x, .012)
        assertEquals(-4.0 / height, correction.y, .012)
    }

    @Test
    fun removesJitterWhilePreservingPanAndKeepingCropFixed() {
        val poses = List(90) { i -> CameraSample(i * 33L, i * .002 + if (i % 2 == 0) .038 else -.038, 0.0, 0.0, 0) }
        val corrected = smoothCameraPath(poses)
        for (i in 12..77) assertTrue(abs(poses[i].x + corrected[i].x - i * .002) < .004)
        val stabilization = Stabilization(0, 3000, 16.0 / 9, corrected)
        assertTrue(stabilization.zoom > 1f)
        assertTrue(stabilization.zoom <= StabilizationPreset.Balanced.maxCrop)
        assertEquals(stabilization.at(0).zoom, stabilization.at(2910).zoom)
    }

    @Test
    fun cameraCutBreaksSmoothingAndRegistration() {
        val first = List(20) { CameraSample(it * 33L, 0.0, 0.0, 0.0, 0) }
        val second = List(20) { CameraSample(660 + it * 33L, .4, -.35, .1, 1) }
        assertTrue(smoothCameraPath(first + second).all { abs(it.x) < .0001 && abs(it.y) < .0001 })
        val flat = FloatArray(DepthWidth * DepthHeight) { .18f }
        assertNull(registerDepthFrame(flat, FloatArray(flat.size) { .62f }))
    }
}
