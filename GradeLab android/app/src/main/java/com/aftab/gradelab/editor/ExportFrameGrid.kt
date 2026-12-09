package com.aftab.gradelab.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.C
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.Executor

@UnstableApi
internal class ExportFrameGrid(
    private val fps: Double, private val startUs: Long, private val endUs: Long,
    private val extendDuration: Boolean = false,
    private val interpolation: OpticalFlowQuality? = null,
    private val frameBlending: Boolean = false,
    private val bypassMotion: List<LongRange> = emptyList(),
) : GlEffect {
    override fun getDurationAfterEffectApplied(durationUs: Long): Long =
        if (extendDuration) endUs - startUs else durationUs

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        FrameGridProgram(fps, startUs, endUs, useHdr, interpolation, frameBlending, bypassMotion)
}

/** Stream the video on a fixed grid, holding the most recent picture until the next source PTS. */
@UnstableApi
private class FrameGridProgram(
    private val fps: Double, startUs: Long, private val endUs: Long, private val hdr: Boolean,
    interpolation: OpticalFlowQuality?, frameBlending: Boolean, private val bypassMotion: List<LongRange>,
) : GlShaderProgram {
    private val program = GlProgram(GradeProgram.VERTEX, Fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private var input: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var output: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errors: GlShaderProgram.ErrorListener? = null
    private var executor = Executor { it.run() }
    private var current: GlTextureInfo? = null
    private var standby: GlTextureInfo? = null
    private var queuedAt: Long? = null
    private var currentAt = 0L
    private var hasPicture = false
    private var inUse: GlTextureInfo? = null
    private val motion = if (interpolation != null || frameBlending) HdrMotionInterpolation(interpolation) else null
    private var ended = false
    private var sentEnd = false
    private val firstFrame = exportFrameAtOrAfter(startUs, fps)
    private var nextFrame = firstFrame

    override fun setInputListener(listener: GlShaderProgram.InputListener) {
        input = listener
        listener.onReadyToAcceptInputFrame()
    }

    override fun setOutputListener(listener: GlShaderProgram.OutputListener) {
        output = listener
    }

    override fun setErrorListener(executor: Executor, listener: GlShaderProgram.ErrorListener) {
        this.executor = executor
        errors = listener
    }

    override fun queueInputFrame(provider: GlObjectsProvider, texture: GlTextureInfo, presentationTimeUs: Long) {
        try {
            if (!hasPicture) {
                current = copy(texture, current)
                hasPicture = true
                currentAt = presentationTimeUs
                input.onInputFrameProcessed(texture)
                input.onReadyToAcceptInputFrame()
            } else {
                check(queuedAt == null)
                standby = copy(texture, standby)
                motion?.nextPair()
                queuedAt = presentationTimeUs
                input.onInputFrameProcessed(texture)
                drain()
            }
        } catch (error: Exception) {
            executor.execute { errors?.onError(VideoFrameProcessingException.from(error)) }
        }
    }

    private fun copy(source: GlTextureInfo, existing: GlTextureInfo?): GlTextureInfo {
        val target = if (existing != null && existing.width == source.width && existing.height == source.height) existing
        else {
            existing?.release()
            val id = GlUtil.createTexture(source.width, source.height, hdr)
            try {
                GlTextureInfo(id, GlUtil.createFboForTexture(id), C.INDEX_UNSET, source.width, source.height)
            } catch (error: GlUtil.GlException) {
                GlUtil.deleteTexture(id)
                throw error
            }
        }
        try {
            GlUtil.focusFramebufferUsingCurrentContext(target.fboId, target.width, target.height)
            program.use()
            program.setFloatUniform("uFlip", 0f)
            program.setSamplerTexIdUniform("uFrame", source.texId, 0)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: Exception) {
            if (target !== existing) target.release()
            throw error
        }
        return target
    }

    private fun drain() {
        if (inUse != null || sentEnd) return
        val time = exportFrameTimeUs(nextFrame, fps)
        val queued = queuedAt
        if (hasPicture && (queued != null || ended) && time < minOf(queued ?: endUs, endUs)) {
            val source = requireNotNull(current)
            val frame = if (motion != null && queued != null && time > currentAt && queued > currentAt && bypassMotion.none { time in it }) {
                val fraction = ((time - currentAt).toDouble() / (queued - currentAt)).toFloat()
                motion.draw(source, requireNotNull(standby), fraction)
            } else source
            nextFrame++
            inUse = frame
            output.onOutputFrameAvailable(frame, time)
        } else if (queued != null) {
            val previous = current
            current = standby
            standby = previous
            currentAt = queued
            queuedAt = null
            if (ended) drain() else input.onReadyToAcceptInputFrame()
        } else if (ended) {
            sentEnd = true
            output.onCurrentOutputStreamEnded()
        }
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        if (outputTexture !== inUse) return
        inUse = null
        try {
            drain()
        } catch (error: Exception) {
            executor.execute { errors?.onError(VideoFrameProcessingException.from(error)) }
        }
    }

    override fun signalEndOfCurrentInputStream() {
        ended = true
        drain()
    }

    override fun flush() {
        queuedAt = null
        hasPicture = false
        inUse = null
        motion?.nextPair()
        ended = false
        sentEnd = false
        nextFrame = firstFrame
        input.onFlush()
        input.onReadyToAcceptInputFrame()
    }

    override fun release() {
        try {
            current?.release()
        } finally {
            try {
                standby?.release()
            } finally {
                try { motion?.close() } finally { program.delete() }
            }
        }
    }

    private companion object {
        const val Fragment = """
            precision highp float;
            uniform sampler2D uFrame;
            varying vec2 vCoordinate;
            void main() { gl_FragColor = texture2D(uFrame, vCoordinate); }
        """
    }
}
