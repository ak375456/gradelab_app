package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi

/** Converts camera code values to working light, then applies Apple's Rec.709 display rendering. */
@UnstableApi
internal class AppleLogTransform(looks: LookLibrary, private val hdr: Boolean) : AutoCloseable {
    private val targets = MaskPassTargets(hdr = true)
    private val input = makeProgram(InputFragment)
    private val display = try {
        makeProgram(DisplayFragment)
    } catch (error: Exception) {
        input.delete()
        throw error
    }
    private var atlasTexture = 0
    private val atlas = looks.appleLogDisplayAtlas()

    fun draw(texture: Int, width: Int, height: Int, profile: AppleLogProfile, matte: Boolean, grade: (Int) -> Unit) {
        targets.prepare(width, height, 2)
        targets.use(0) {
            input.use()
            input.setFloatUniform("uWideGamut", if (profile == AppleLogProfile.AppleLog2) 1f else 0f)
            render(input, texture)
        }
        targets.use(1) { grade(targets.texture(0)) }
        if (atlasTexture == 0) {
            atlasTexture = GlUtil.createTexture(atlas.width, atlas.height, false)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlasTexture)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, atlas.width, atlas.height,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, atlas.pixels.duplicate())
            GlUtil.checkGlError()
        }
        display.use()
        display.setFloatUniform("uHdr", if (hdr) 1f else 0f)
        display.setFloatUniform("uMatte", if (matte) 1f else 0f)
        display.setSamplerTexIdUniform("uAtlas", atlasTexture, 1)
        display.setFloatsUniform("uLutLayout", floatArrayOf(atlas.edge.toFloat(), atlas.columns.toFloat(),
            atlas.width.toFloat(), atlas.height.toFloat()))
        render(display, targets.texture(1))
    }

    override fun close() {
        targets.close()
        try {
            if (atlasTexture != 0) GlUtil.deleteTexture(atlasTexture)
        } finally {
            try { display.delete() } finally { input.delete() }
        }
    }

    private fun render(program: GlProgram, texture: Int) {
        program.setFloatUniform("uFlip", 0f)
        program.setSamplerTexIdUniform("uFrame", texture, 0)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    companion object {
        private fun makeProgram(fragment: String) = GlProgram(GradeProgram.VERTEX, fragment).apply {
            setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }

        private const val Curve = """
            const float LOG_MINIMUM = -0.05641088;
            const float LOG_CUTOVER = 0.01;
            const float LOG_QUADRATIC = 47.28711236;
            const float LOG_BETA = 0.00964052;
            const float LOG_GAMMA = 0.08550479;
            const float LOG_DELTA = 0.69336945;
            const float DIFFUSE_WHITE = 0.9;

            vec3 encode709(vec3 light) {
                light = max(light, vec3(0.0));
                return mix(4.5 * light, 1.099 * pow(light, vec3(0.45)) - 0.099, step(vec3(0.018), light));
            }

            vec3 decode709(vec3 signal) {
                signal = max(signal, vec3(0.0));
                return mix(signal / 4.5, pow((signal + 0.099) / 1.099, vec3(1.0 / 0.45)), step(vec3(0.081), signal));
            }
        """

        private const val InputFragment = """
            precision highp float;
            varying vec2 vCoordinate;
            uniform sampler2D uFrame;
            uniform float uWideGamut;
            $HdrWorkingShader
            $Curve

            const float LOG_CODE_CUTOVER = LOG_QUADRATIC * (LOG_CUTOVER - LOG_MINIMUM) * (LOG_CUTOVER - LOG_MINIMUM);
            const mat3 APPLE_WIDE_GAMUT_TO_2020 = mat3(
                1.0281009382, 0.0025203419, -0.0220875732,
                0.0989788177, 1.1708496433, -0.0640503834,
                -0.1270797558, -0.1733699853, 1.0861379567);

            vec3 decodeAppleLog(vec3 signal) {
                vec3 low = sqrt(max(signal, vec3(0.0)) / LOG_QUADRATIC) + LOG_MINIMUM;
                vec3 high = exp2((signal - LOG_DELTA) / LOG_GAMMA) - LOG_BETA;
                return mix(low, high, step(vec3(LOG_CODE_CUTOVER), signal));
            }

            void main() {
                vec4 frame = texture2D(uFrame, vCoordinate);
                vec3 scene = decodeAppleLog(frame.rgb);
                if (uWideGamut > 0.0) scene = APPLE_WIDE_GAMUT_TO_2020 * scene;
                gl_FragColor = vec4(scene * (HDR_WHITE / DIFFUSE_WHITE), frame.a);
            }
        """

        private const val DisplayFragment = """
            precision highp float;
            varying vec2 vCoordinate;
            uniform sampler2D uFrame, uAtlas;
            uniform vec4 uLutLayout;
            uniform float uHdr, uMatte;
            $HdrWorkingShader
            $Curve

            vec3 encodeAppleLog(vec3 scene) {
                vec3 toe = max(scene - LOG_MINIMUM, vec3(0.0));
                vec3 low = LOG_QUADRATIC * toe * toe;
                vec3 high = LOG_GAMMA * log2(max(scene + LOG_BETA, vec3(LOG_BETA))) + LOG_DELTA;
                return clamp(mix(low, high, step(vec3(LOG_CUTOVER), scene)), 0.0, 1.0);
            }

            $LookAtlasSamplingShader

            void main() {
                vec4 frame = texture2D(uFrame, vCoordinate);
                vec3 normalized = frame.rgb / HDR_WHITE;
                vec3 signal = uMatte > 0.0 ? encode709(normalized) :
                    lookupLook(uAtlas, uLutLayout, encodeAppleLog(normalized * DIFFUSE_WHITE));
                gl_FragColor = vec4(uHdr > 0.0 ? HDR_WHITE * (TO_2020 * decode709(signal)) : signal, frame.a);
            }
        """
    }
}
