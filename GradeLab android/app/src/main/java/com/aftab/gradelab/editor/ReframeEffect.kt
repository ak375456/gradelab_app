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
internal class ReframeEffect(private val canvas: VideoAsset, private val current: (Long) -> ClipReframe?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        object : BaseGlShaderProgram(useHdr, 1) {
            private val program = GlProgram(LayerVertexShader, Fragment).apply {
                setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
            private var sourceAspect = 1f
            private val canvasAspect = canvas.width.toFloat() / canvas.height

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                sourceAspect = inputWidth.toFloat() / inputHeight
                return Size(canvas.width, canvas.height)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                try {
                    program.use()
                    program.setSamplerTexIdUniform("uFrame", inputTexId, 0)
                    program.setReframe(current(presentationTimeUs) ?: ClipReframe(), sourceAspect, canvasAspect)
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GlUtil.checkGlError()
                } catch (error: GlUtil.GlException) {
                    throw VideoFrameProcessingException(error, presentationTimeUs)
                }
            }

            override fun release() {
                try { super.release() } finally { program.delete() }
            }
        }

    private companion object {
        const val Fragment = """
            precision highp float;
            varying vec2 vUv;
            uniform highp sampler2D uFrame;
            $ReframeUniforms
            vec4 reframeSource(vec2 source) {
                return texture2D(uFrame, vec2(source.x, 1.0 - source.y));
            }
            $ReframeSampling
            void main() {
                gl_FragColor = reframePixel(vec2(vUv.x, 1.0 - vUv.y));
            }
        """
    }
}

@UnstableApi
internal fun GlProgram.setReframe(reframe: ClipReframe?, sourceAspect: Float, canvasAspect: Float) {
    val frame = reframe?.frame(sourceAspect, canvasAspect)
    val map = frame?.map ?: ClipPlacement.Identity
    setFloatsUniform("uReframeRect", floatArrayOf(map.center.x, map.center.y, frame?.fit?.x ?: 1f, frame?.fit?.y ?: 1f))
    setFloatsUniform("uReframeAxes", floatArrayOf(map.right.x, map.right.y, map.down.x, map.down.y))
    setFloatsUniform("uReframeFocus", floatArrayOf(reframe?.focusX ?: .5f, reframe?.focusY ?: .5f,
        reframe?.radius ?: .24f, reframe?.blur ?: 0f))
    val aspect = if (frame == null) canvasAspect else frame.width / frame.height
    setFloatsUniform("uReframeMetric", floatArrayOf(maxOf(1f, aspect), maxOf(1f, 1f / aspect)))
}

internal const val ReframeUniforms = """
    uniform vec4 uReframeRect, uReframeFocus, uReframeAxes;
    uniform vec2 uReframeMetric;
"""

// Samples are clamped to the viewfinder. Keep the original alpha so blur preserves mask coverage.
internal const val ReframeSampling = """
    vec4 reframeTap(vec2 p) {
        vec2 uv = clamp(p, 0.0, 1.0) - 0.5;
        return reframeSource(uReframeRect.xy + uv.x * uReframeAxes.xy + uv.y * uReframeAxes.zw);
    }
    vec4 weightedTap(vec2 p) {
        vec4 c = reframeTap(p);
        return vec4(c.rgb * c.a, c.a);
    }
    vec4 reframePixel(vec2 canvasPoint) {
        vec2 p = (canvasPoint - 0.5) / uReframeRect.zw + 0.5;
        if (any(greaterThan(abs(p - 0.5), vec2(0.5)))) return vec4(0.0);
        vec4 sharp = reframeTap(p);
        if (uReframeFocus.w <= 0.0 || sharp.a <= 0.0) return sharp;
        float distanceToFocus = length((p - uReframeFocus.xy) * uReframeMetric);
        float softness = smoothstep(uReframeFocus.z, uReframeFocus.z + 0.18, distanceToFocus);
        if (softness <= 0.0) return sharp;
        vec2 stepSize = (0.032 * uReframeFocus.w) / uReframeMetric;
        vec4 sum = weightedTap(p) * 2.0;
        sum += weightedTap(p + stepSize * vec2(1.0, 0.0));
        sum += weightedTap(p - stepSize * vec2(1.0, 0.0));
        sum += weightedTap(p + stepSize * vec2(0.0, 1.0));
        sum += weightedTap(p - stepSize * vec2(0.0, 1.0));
        sum += weightedTap(p + stepSize * vec2(0.71, 0.71));
        sum += weightedTap(p - stepSize * vec2(0.71, 0.71));
        sum += weightedTap(p + stepSize * vec2(0.71, -0.71));
        sum += weightedTap(p - stepSize * vec2(0.71, -0.71));
        return vec4(mix(sharp.rgb, sum.rgb / max(sum.a, 0.0001), softness), sharp.a);
    }
"""
