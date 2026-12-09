package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi

@UnstableApi
internal class MaskPassTargets(private val hdr: Boolean) : AutoCloseable {
    private val textures = IntArray(2)
    private val framebuffers = IntArray(2)
    private val savedFramebuffer = IntArray(1)
    private val viewport = IntArray(4)
    private var width = 0
    private var height = 0

    fun prepare(width: Int, height: Int, count: Int) {
        if (this.width != width || this.height != height) {
            close()
            this.width = width
            this.height = height
        }
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, savedFramebuffer, 0)
        try {
            repeat(count) { index ->
                if (textures[index] == 0) {
                    textures[index] = GlUtil.createTexture(width, height, hdr)
                    framebuffers[index] = GlUtil.createFboForTexture(textures[index])
                }
            }
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, savedFramebuffer[0])
        }
    }

    fun texture(index: Int) = textures[index]

    fun use(index: Int, draw: () -> Unit) {
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, savedFramebuffer, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, viewport, 0)
        val scissor = GLES20.glIsEnabled(GLES20.GL_SCISSOR_TEST)
        try {
            if (scissor) GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffers[index])
            GLES20.glViewport(0, 0, width, height)
            draw()
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, savedFramebuffer[0])
            GLES20.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
            if (scissor) GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        }
    }

    override fun close() {
        GLES20.glDeleteFramebuffers(framebuffers.size, framebuffers, 0)
        GLES20.glDeleteTextures(textures.size, textures, 0)
        framebuffers.fill(0)
        textures.fill(0)
    }
}
