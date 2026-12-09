package com.aftab.gradelab.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect

@UnstableApi
internal class ScopePreview(private val feed: ScopeFeed, private val color: VideoColor) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        object : BaseGlShaderProgram(useHdr, 1) {
            private val scopeColor = if (useHdr) color else VideoColor.Sdr
            private val sampler = HistogramSampler(feed, scopeColor)
            init { feed.onVideoColor(color, useHdr) }
            private val program = GlProgram(GradeProgram.VERTEX, Fragment).apply {
                setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(),
                    GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }

            override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                fun draw(display: ScopeDisplay, meter: Boolean) {
                    program.use()
                    program.setFloatUniform("uFlip", 0f)
                    program.setFloatUniform("uHdrTransfer", scopeColor.ordinal.toFloat())
                    program.setFloatUniform("uMeter", if (meter) 1f else 0f)
                    program.setSamplerTexIdUniform("uTexture", inputTexId, 0)
                    program.setFloatsUniform("uViewerAssist", display.uniform())
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }
                draw(feed.display, false)
                sampler.sample { draw(ScopeDisplay(), true) }
                GlUtil.checkGlError()
            }

            override fun release() {
                try {
                    super.release()
                } finally {
                    sampler.close()
                    program.delete()
                }
            }
        }

    private companion object {
        val Fragment = """
            precision highp float;
            varying vec2 vCoordinate;
            uniform sampler2D uTexture;
            $ViewerAssistShader
            $HdrWorkingShader
            uniform float uHdrTransfer, uMeter;

            vec3 hdrForMeter(vec3 linear) {
                if (uHdrTransfer < 1.5) {
                    linear = clamp(linear, 0.0, 1.0);
                    return mix(sqrt(3.0 * linear),
                        0.17883277 * log(max(12.0 * linear - 0.28466892, 0.000001)) + 0.55991073,
                        step(vec3(1.0 / 12.0), linear));
                }
                vec3 n = pow(clamp(linear / HDR_PEAK, 0.0, 1.0), vec3(2610.0 / 16384.0));
                return pow((0.8359375 + 18.8515625 * n) / (1.0 + 18.6875 * n), vec3(2523.0 / 32.0));
            }

            void main() {
                vec4 signal = texture2D(uTexture, vCoordinate);
                vec3 rgb = signal.rgb;
                if (uHdrTransfer < 0.5) {
                    rgb = applyViewerAssist(rgb);
                } else if (uMeter > 0.0) {
                    rgb = hdrForMeter(rgb);
                } else if (uViewerAssist.x > 0.5) {
                    float y = dot(hdrForMeter(rgb), LUMA_2020);
                    if (uViewerAssist.x < 1.5) {
                        if (zebraStripe(y)) rgb = mix(rgb, HDR_WHITE * (TO_2020 *
                            decodeSrgbLight(vec3(1.0, 0.82, 0.14))), 0.85);
                    } else {
                        rgb = HDR_WHITE * (TO_2020 * decodeSrgbLight(applyViewerAssist(vec3(y))));
                    }
                }
                gl_FragColor = vec4(rgb, signal.a);
            }
        """
    }
}

internal fun ScopeDisplay.uniform() = floatArrayOf(assist.ordinal.toFloat(), threshold)

internal const val ViewerAssistShader = """
    uniform vec2 uViewerAssist;
    bool zebraStripe(float y) {
        float hatch = mod(floor((gl_FragCoord.x + gl_FragCoord.y) / 4.0), 2.0);
        return y >= uViewerAssist.y && hatch > 0.0;
    }

    vec3 applyViewerAssist(vec3 rgb) {
        if (uViewerAssist.x < 0.5) return rgb;
        float y = dot(clamp(rgb, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
        if (uViewerAssist.x < 1.5) {
            return zebraStripe(y) ? mix(rgb, vec3(1.0, 0.82, 0.14), 0.85) : rgb;
        }
        if (y < 0.04) return vec3(0.43, 0.10, 0.65);
        if (y < 0.12) return vec3(0.14, 0.27, 0.82);
        if (y > 0.98) return vec3(0.96, 0.14, 0.11);
        if (y > 0.88) return vec3(1.0, 0.82, 0.04);
        if (y > 0.57 && y < 0.63) return vec3(0.84, 0.41, 0.64);
        if (y > 0.39 && y < 0.45) return vec3(0.19, 0.77, 0.40);
        return vec3(y);
    }
"""
