package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.Executor

/** Keeps up to two decoded pictures ahead of the output, without changing timestamps. */
@UnstableApi
internal class BufferedNoiseShader(
    private val hdr: Boolean,
    private val lookAhead: (Long) -> Int,
    private val render: (Int, Int, Int, Long, List<NoiseInputFrame>) -> Unit,
    private val resetRenderer: () -> Unit,
    private val closeRenderer: () -> Unit,
) : GlShaderProgram {
    private data class Picture(val surface: GlTextureInfo, val timeUs: Long)

    private val copier = GlProgram(GradeProgram.VERTEX, CopyFragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private val pending = ArrayDeque<Picture>(3)
    private val available = ArrayDeque<GlTextureInfo>(3)
    private var rendered: GlTextureInfo? = null
    private var input: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var output: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errors: GlShaderProgram.ErrorListener? = null
    private var executor = Executor { it.run() }
    private var inUse = false
    private var awaitingInput = false
    private var ended = false
    private var sentEnd = false

    override fun setInputListener(listener: GlShaderProgram.InputListener) {
        input = listener
        awaitingInput = false
        requestInput()
    }

    override fun setOutputListener(listener: GlShaderProgram.OutputListener) { output = listener }

    override fun setErrorListener(executor: Executor, listener: GlShaderProgram.ErrorListener) {
        this.executor = executor
        errors = listener
    }

    override fun queueInputFrame(provider: GlObjectsProvider, texture: GlTextureInfo, presentationTimeUs: Long) = guarded {
        awaitingInput = false
        sentEnd = false
        val surface = prepare(provider, available.removeFirstOrNull(), texture.width, texture.height)
        pending.addLast(Picture(surface, presentationTimeUs))
        GlUtil.focusFramebufferUsingCurrentContext(surface.fboId, surface.width, surface.height)
        copier.use()
        copier.setFloatUniform("uFlip", 0f)
        copier.setSamplerTexIdUniform("uFrame", texture.texId, 0)
        copier.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
        outputProvider = provider
        input.onInputFrameProcessed(texture)
        drain()
    }

    private var outputProvider: GlObjectsProvider? = null

    private fun prepare(provider: GlObjectsProvider, existing: GlTextureInfo?, width: Int, height: Int): GlTextureInfo {
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.release()
        val id = GlUtil.createTexture(width, height, hdr)
        try {
            return provider.createBuffersForTexture(id, width, height)
        } catch (error: Exception) {
            GlUtil.deleteTexture(id)
            throw error
        }
    }

    private fun drain() {
        if (inUse || sentEnd) return
        val head = pending.firstOrNull()
        if (head == null) {
            if (ended) {
                sentEnd = true
                ended = false
                resetRenderer()
                output.onCurrentOutputStreamEnded()
                requestInput()
            } else requestInput()
            return
        }
        if (!ended && pending.size <= lookAhead(head.timeUs)) {
            requestInput()
            return
        }
        val surface = head.surface
        val target = prepare(requireNotNull(outputProvider), rendered, surface.width, surface.height)
        rendered = target
        pending.removeFirst()
        available.addLast(surface)
        val future = pending.takeWhile { it.surface.width == surface.width && it.surface.height == surface.height }
            .map { NoiseInputFrame(it.surface.texId, it.timeUs) }
        GlUtil.focusFramebufferUsingCurrentContext(target.fboId, target.width, target.height)
        render(surface.texId, surface.width, surface.height, head.timeUs, future)
        inUse = true
        output.onOutputFrameAvailable(target, head.timeUs)
    }

    private fun requestInput() {
        if (awaitingInput || ended) return
        awaitingInput = true
        input.onReadyToAcceptInputFrame()
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) = guarded {
        if (outputTexture === rendered && inUse) {
            inUse = false
            drain()
        }
    }

    override fun signalEndOfCurrentInputStream() = guarded {
        if (!sentEnd) {
            ended = true
            drain()
        }
    }

    override fun flush() = guarded {
        resetRenderer()
        while (pending.isNotEmpty()) available.addLast(pending.removeFirst().surface)
        inUse = false
        ended = false
        sentEnd = false
        awaitingInput = false
        input.onFlush()
        requestInput()
    }

    override fun release() {
        try {
            rendered?.release()
            available.forEach(GlTextureInfo::release)
            pending.forEach { it.surface.release() }
        } finally {
            try { copier.delete() } finally { closeRenderer() }
        }
    }

    private inline fun guarded(block: () -> Unit) {
        try { block() }
        catch (error: Exception) { executor.execute { errors?.onError(VideoFrameProcessingException.from(error)) } }
    }

    private companion object {
        const val CopyFragment = """
            precision highp float;
            uniform sampler2D uFrame;
            varying vec2 vCoordinate;
            void main() { gl_FragColor = texture2D(uFrame, vCoordinate); }
        """
    }
}
