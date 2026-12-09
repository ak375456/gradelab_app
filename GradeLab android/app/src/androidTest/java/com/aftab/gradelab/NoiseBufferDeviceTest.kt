package com.aftab.gradelab

import android.opengl.EGL14
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.DefaultGlObjectsProvider
import androidx.media3.effect.GlShaderProgram
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aftab.gradelab.editor.BufferedNoiseShader
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class NoiseBufferDeviceTest {
    @Test
    fun preservesTimestampsAndDrainsTailBeforeStartingAnotherStream() {
        val provider = DefaultGlObjectsProvider()
        val display = GlUtil.getDefaultEglDisplay()
        val context = provider.createEglContext(display, 2, GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_8888)
        val surface = provider.createFocusedPlaceholderEglSurface(context, display)
        try {
            val id = GlUtil.createTexture(8, 8, false)
            val texture = provider.createBuffersForTexture(id, 8, 8)
            try {
                GlUtil.focusFramebufferUsingCurrentContext(texture.fboId, 8, 8)
                GLES20.glClearColor(.5f, .5f, .5f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val observed = mutableListOf<Pair<Long, List<Long>>>()
                val delivered = mutableListOf<Long>()
                var finished = 0
                var credits = 0
                var output: GlTextureInfo? = null
                val shader = BufferedNoiseShader(false, { 2 }, { _, _, _, time, future ->
                    observed += time to future.map { it.timeUs }
                }, {}, {})
                try {
                    shader.setInputListener(object : GlShaderProgram.InputListener {
                        override fun onReadyToAcceptInputFrame() { credits++ }
                    })
                    shader.setOutputListener(object : GlShaderProgram.OutputListener {
                        override fun onOutputFrameAvailable(frame: GlTextureInfo, timeUs: Long) {
                            check(output == null)
                            output = frame
                            delivered += timeUs
                        }

                        override fun onCurrentOutputStreamEnded() { finished++ }
                    })
                    shader.setErrorListener({ it.run() }) { throw AssertionError(it) }

                    fun queue(timeUs: Long) {
                        assertEquals(1, credits)
                        credits--
                        shader.queueInputFrame(provider, texture, timeUs)
                    }
                    fun release() {
                        val frame = requireNotNull(output)
                        output = null
                        shader.releaseOutputFrame(frame)
                    }

                    queue(0L)
                    queue(40_000L)
                    assertEquals(emptyList<Long>(), delivered)
                    queue(80_000L)
                    assertEquals(listOf(0L), delivered)
                    release()
                    shader.signalEndOfCurrentInputStream()
                    release()
                    release()
                    assertEquals(listOf(0L, 40_000L, 80_000L), delivered)
                    assertEquals(listOf(listOf(40_000L, 80_000L), listOf(80_000L), emptyList()), observed.map { it.second })
                    assertEquals(1, finished)
                    queue(120_000L)
                    shader.signalEndOfCurrentInputStream()
                    release()
                    assertEquals(120_000L, delivered.last())
                    assertEquals(2, finished)
                } finally {
                    shader.release()
                }
            } finally {
                texture.release()
            }
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            provider.release(display)
        }
    }
}
