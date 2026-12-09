package com.aftab.gradelab.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import kotlin.math.cos
import kotlin.math.sin

@UnstableApi
internal class StabilizationEffect(private val correction: (Long) -> CameraCorrection?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        object : BaseGlShaderProgram(useHdr, 1) {
            private val program = GlProgram(LayerVertexShader, Fragment).apply {
                setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
            private var aspect = 1f

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                aspect = inputWidth.toFloat() / inputHeight
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                val motion = correction(presentationTimeUs) ?: CameraCorrection(0f, 0f, 0f, 1f)
                program.use()
                program.setSamplerTexIdUniform("uFrame", inputTexId, 0)
                program.setFloatsUniform("uPose", floatArrayOf(motion.x, motion.y, cos(motion.roll), sin(motion.roll)))
                program.setFloatsUniform("uCanvas", floatArrayOf(aspect, motion.zoom))
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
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
            uniform vec4 uPose;
            uniform vec2 uCanvas;
            void main() {
                vec2 aspect = vec2(uCanvas.x, 1.0);
                vec2 centered = (vec2(vUv.x, 1.0 - vUv.y) - 0.5) * aspect;
                vec2 offset = centered / uCanvas.y - uPose.xy;
                vec2 source = mat2(uPose.z, -uPose.w, uPose.w, uPose.z) * offset / aspect + 0.5;
                gl_FragColor = texture2D(uFrame, vec2(source.x, 1.0 - source.y));
            }
        """
    }
}
