package com.aftab.gradelab.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect

@UnstableApi
internal class CanvasBackgroundEffect(private val color: Int, private val premultiplied: Boolean) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        CanvasBackgroundProgram(color, premultiplied, useHdr)
}

@UnstableApi
private class CanvasBackgroundProgram(
    color: Int, private val premultiplied: Boolean, private val hdr: Boolean,
) : BaseGlShaderProgram(hdr, 1) {
    private val rgb = canvasRgb(color)
    private val gl = GlProgram(GradeProgram.VERTEX, Fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            gl.use()
            gl.setFloatUniform("uFlip", 0f)
            gl.setSamplerTexIdUniform("uFrame", inputTexId, 0)
            gl.setFloatsUniform("uBackground", rgb)
            gl.setFloatUniform("uHdr", if (hdr) 1f else 0f)
            gl.setFloatUniform("uPremultiplied", if (premultiplied) 1f else 0f)
            gl.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    override fun release() {
        try {
            super.release()
        } finally {
            gl.delete()
        }
    }

    private companion object {
        const val Fragment = """
            precision highp float;
            uniform sampler2D uFrame;
            uniform vec3 uBackground;
            uniform float uHdr;
            uniform float uPremultiplied;
            varying vec2 vCoordinate;
            $HdrWorkingShader

            void main() {
                vec4 frame = texture2D(uFrame, vCoordinate);
                vec3 background = uHdr > 0.0 ? HDR_WHITE * (TO_2020 * decodeSrgbLight(uBackground)) : uBackground;
                gl_FragColor = vec4(frame.rgb * mix(frame.a, 1.0, uPremultiplied) + background * (1.0 - frame.a), 1.0);
            }
        """
    }
}
