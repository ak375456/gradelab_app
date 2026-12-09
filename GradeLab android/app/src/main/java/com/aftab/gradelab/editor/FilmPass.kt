package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi

@UnstableApi
internal class FilmPass(private val hdr: Boolean) : AutoCloseable {
    private val program = GlProgram(GradeProgram.VERTEX, Fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private val previousFramebuffer = IntArray(1)
    private val previousViewport = IntArray(4)
    private var frame = 0
    private var buffer = 0
    private var width = 0
    private var height = 0

    fun draw(
        width: Int, height: Int, grade: GradeSettings, photo: Boolean, flip: Boolean, frameRect: MaskFrame,
        display: ScopeDisplay, previewCutout: Boolean, gradeFrame: () -> Unit,
    ) {
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, previousFramebuffer, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, previousViewport, 0)
        val scissor = GLES20.glIsEnabled(GLES20.GL_SCISSOR_TEST)
        try {
            if (this.width != width || this.height != height) {
                releaseBuffers()
                frame = GlUtil.createTexture(width, height, hdr)
                buffer = GlUtil.createFboForTexture(frame)
                this.width = width
                this.height = height
            }
            if (scissor) GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, buffer)
            GLES20.glViewport(0, 0, width, height)
            gradeFrame()
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, previousFramebuffer[0])
            GLES20.glViewport(previousViewport[0], previousViewport[1], previousViewport[2], previousViewport[3])
            if (scissor) GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        }
        fun amount(control: FinishControl) = control.value(grade) / 100f
        val reference = if (photo) (maxOf(width / frameRect.width, height / frameRect.height) / 960f)
            .coerceIn(.65f, 7.5f) else 1f
        program.use()
        program.setFloatUniform("uHdr", if (hdr) 1f else 0f)
        program.setFloatUniform("uPreviewCutout", if (previewCutout) 1f else 0f)
        program.setFloatUniform("uFlip", if (flip) 1f else 0f)
        program.setSamplerTexIdUniform("uFrame", frame, 0)
        program.setFloatsUniform("uStep", floatArrayOf(1f / width, 1f / height))
        program.setFloatUniform("uWide", reference)
        program.setFloatsUniform("uEffect", floatArrayOf(
            amount(FinishControl.Sharpen), amount(FinishControl.Clarity), amount(FinishControl.Bloom), amount(FinishControl.Glow),
        ))
        program.setFloatUniform("uHalation", amount(FinishControl.Halation))
        program.setFloatsUniform("uViewerAssist", display.uniform())
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun releaseBuffers() {
        if (buffer != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(buffer), 0)
        if (frame != 0) GlUtil.deleteTexture(frame)
        frame = 0
        buffer = 0
    }

    override fun close() {
        releaseBuffers()
        program.delete()
    }

    private companion object {
        const val Fragment = """
            precision highp float;
            varying vec2 vCoordinate;
            uniform sampler2D uFrame;
            uniform vec2 uStep;
            uniform float uWide, uHalation, uPreviewCutout;
            uniform vec4 uEffect;
            $ViewerAssistShader
            $HdrWorkingShader
            uniform float uHdr;
            vec3 filmLuma() { return uHdr > 0.0 ? LUMA_2020 : LUMA_709; }
            vec3 readAt(vec2 d) {
                vec3 value = texture2D(uFrame, vCoordinate + d * uStep).rgb;
                return uHdr > 0.0 ? packHdr(value) : value;
            }
            vec4 halo(vec2 d) {
                vec3 rgb = readAt(d);
                float y = dot(rgb, filmLuma());
                return vec4(rgb * smoothstep(0.62, 0.97, y), y);
            }
            void main() {
                vec4 inputColor = texture2D(uFrame, vCoordinate);
                vec3 inputSignal = uHdr > 0.0 ? packHdr(inputColor.rgb) : inputColor.rgb;
                vec3 color = inputSignal;
                if (uEffect.x > 0.0) {
                    vec3 near = (readAt(vec2(1.0, 0.0)) + readAt(vec2(-1.0, 0.0)) +
                                 readAt(vec2(0.0, 1.0)) + readAt(vec2(0.0, -1.0))) * 0.25;
                    color += (color - near) * uEffect.x * 1.6;
                }
                if (uEffect.y + uEffect.z + uEffect.w + uHalation > 0.0) {
                    float y = dot(inputSignal, filmLuma());
                    vec4 glow = halo(vec2(0.0)) * 0.16;
                    for (int index = 0; index < 8; index++) {
                        float angle = float(index) * 0.78539816;
                        vec2 dir = vec2(cos(angle), sin(angle)) * uWide;
                        glow += halo(dir * 4.0) * 0.065 + halo(dir * 12.0) * 0.04;
                    }
                    float tone = smoothstep(0.04, 0.28, y) * (1.0 - smoothstep(0.70, 0.99, y));
                    float detail = (y - glow.a) / max(0.08, y + glow.a);
                    float mag = abs(detail);
                    color *= exp2(2.8 * uEffect.y * tone * smoothstep(0.008, 0.05, mag) * detail / (1.0 + 3.0 * mag));
                    color += glow.rgb * uEffect.z * 0.9;
                    color = mix(color, max(color, vec3(glow.a)), uEffect.w * 0.55);
                    float highlights = max(0.0, dot(glow.rgb, filmLuma()) - y * smoothstep(0.62, 0.97, y) * 0.45);
                    color += highlights * uHalation * vec3(1.0, 0.32, 0.08);
                }
                vec3 outputColor = uHdr > 0.0 ? unpackHdr(color) : applyViewerAssist(clamp(color, 0.0, 1.0));
                if (uPreviewCutout > 0.0) {
                    vec2 cell = floor(gl_FragCoord.xy / 14.0);
                    vec3 checker = vec3(mix(0.17, 0.24, mod(cell.x + cell.y, 2.0)));
                    gl_FragColor = vec4(mix(checker, outputColor, inputColor.a), 1.0);
                } else gl_FragColor = vec4(outputColor, inputColor.a);
            }
        """
    }
}
