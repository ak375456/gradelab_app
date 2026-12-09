package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.C
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Motion is estimated from small luminance images. Only the original float textures are warped or encoded. */
@UnstableApi
internal class HdrMotionInterpolation(private val quality: OpticalFlowQuality?) : AutoCloseable {
    private val readTarget = MaskPassTargets(hdr = false)
    private var readback = ByteBuffer.allocateDirect(0)
    private var samplePixels = arrayOf(IntArray(0), IntArray(0))
    private var lumaProgram: GlProgram? = null
    private var warpProgram: GlProgram? = null
    private val fields = IntArray(2)
    private var output: GlTextureInfo? = null
    private var estimate: OpticalFlow? = null

    fun nextPair() {
        estimate = null
    }

    fun draw(first: GlTextureInfo, second: GlTextureInfo, fraction: Float): GlTextureInfo {
        if (first.width != second.width || first.height != second.height) return if (fraction < .5f) first else second
        val limit = if (quality == OpticalFlowQuality.High) 960 else 640
        val ratio = (limit.toDouble() / maxOf(first.width, first.height)).coerceAtMost(1.0)
        val width = (first.width * ratio).roundToInt().coerceAtLeast(1)
        val height = (first.height * ratio).roundToInt().coerceAtLeast(1)
        val flow = quality?.let { estimate ?: estimate(first, second, width, height, it).also { found -> estimate = found } }
        if (flow?.usable == false) return if (fraction < .5f) first else second

        val target = warpTarget(first.width, first.height)
        GlUtil.focusFramebufferUsingCurrentContext(target.fboId, target.width, target.height)
        val program = warpProgram ?: program(RetimeMotionShader).also { warpProgram = it }
        program.use()
        program.setSamplerTexIdUniform("uFrame", first.texId, 0)
        program.setSamplerTexIdUniform("uNext", second.texId, 1)
        program.setSamplerTexIdUniform("uForward", if (flow != null) fields[0] else first.texId, 2)
        program.setSamplerTexIdUniform("uBackward", if (flow != null) fields[1] else second.texId, 3)
        program.setFloatUniform("uMotionEnabled", if (flow != null) 1f else 0f)
        program.setFloatsUniform("uFrameSize", floatArrayOf(width.toFloat(), height.toFloat()))
        program.setFloatsUniform("uFieldSize", floatArrayOf(
            (flow?.let { it.fieldWidth * it.step } ?: width).toFloat(),
            (flow?.let { it.fieldHeight * it.step } ?: height).toFloat()))
        program.setFloatUniform("uTime", fraction)
        render(program)
        return target
    }

    private fun estimate(
        first: GlTextureInfo, second: GlTextureInfo, width: Int, height: Int, quality: OpticalFlowQuality,
    ): OpticalFlow {
        val count = width * height
        if (readback.capacity() < count * 4) readback = ByteBuffer.allocateDirect(count * 4)
        if (samplePixels[0].size != count) samplePixels = arrayOf(IntArray(count), IntArray(count))
        val program = lumaProgram ?: program(LumaFragment).also { lumaProgram = it }
        readTarget.prepare(width, height, 1)
        for ((index, source) in listOf(first, second).withIndex()) {
            readTarget.use(0) {
                program.use()
                program.setSamplerTexIdUniform("uFrame", source.texId, 0)
                render(program)
                readback.clear()
                GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readback)
                GlUtil.checkGlError()
                val pixels = samplePixels[index]
                for (pixel in 0 until count) {
                    val value = readback.get(pixel * 4).toInt() and 255
                    pixels[pixel] = value * 0x010101
                }
            }
        }
        val flow = OpticalFlow(samplePixels[0], samplePixels[1], width, height, quality)
        if (flow.usable) {
            if (fields[0] == 0) {
                for (index in fields.indices) fields[index] = GlUtil.createTexture(1, 1, false)
            }
            for (index in fields.indices) {
                readback.clear()
                for (pixel in flow.packedField(index == 1)) {
                    readback.put((pixel ushr 16).toByte()).put((pixel ushr 8).toByte())
                        .put(pixel.toByte()).put(255.toByte())
                }
                readback.flip()
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fields[index])
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, flow.fieldWidth, flow.fieldHeight,
                    0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readback)
                GlUtil.checkGlError()
            }
        }
        return flow
    }

    private fun warpTarget(width: Int, height: Int): GlTextureInfo {
        val previous = output
        if (previous != null && previous.width == width && previous.height == height) return previous
        output = null
        previous?.release()
        val texture = GlUtil.createTexture(width, height, true)
        try {
            return GlTextureInfo(texture, GlUtil.createFboForTexture(texture), C.INDEX_UNSET, width, height).also { output = it }
        } catch (error: Exception) {
            GlUtil.deleteTexture(texture)
            throw error
        }
    }

    private fun program(fragment: String) = GlProgram(GradeProgram.VERTEX, fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    private fun render(program: GlProgram) {
        program.setFloatUniform("uFlip", 0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    override fun close() {
        try {
            output?.release()
        } finally {
            readTarget.close()
            GLES20.glDeleteTextures(fields.size, fields, 0)
            try { lumaProgram?.delete() } finally { warpProgram?.delete() }
        }
    }

    private companion object {
        const val LumaFragment = """
            precision highp float;
            uniform sampler2D uFrame;
            varying vec2 vCoordinate;
            $HdrWorkingShader
            void main() {
                float luminance = dot(max(texture2D(uFrame, vCoordinate).rgb, 0.0), LUMA_2020);
                gl_FragColor = vec4(vec3(luminance / (luminance + HDR_WHITE)), 1.0);
            }
        """
    }
}
