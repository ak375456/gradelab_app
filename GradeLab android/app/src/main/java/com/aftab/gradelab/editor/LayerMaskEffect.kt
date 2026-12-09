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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@UnstableApi
internal class LayerMaskEffect(private val mask: (Long) -> LayerMask?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        LayerMaskShader(mask, useHdr)
}

@UnstableApi
private class LayerMaskShader(
    private val mask: (Long) -> LayerMask?, hdr: Boolean,
) : BaseGlShaderProgram(hdr, 1) {
    private val polygons = MaskDistanceTexture()
    private val program = GlProgram(LayerVertexShader, Fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uFrame", inputTexId, 0)
            program.setLayerMask(mask(presentationTimeUs), polygons, inputTexId, 1)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }
    override fun release() {
        try { super.release() } finally {
            polygons.close()
            program.delete()
        }
    }

    private companion object {
        const val Fragment = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uFrame;
            $LayerMaskGlsl
            void main() {
                vec4 pixel = texture2D(uFrame, vUv);
                pixel.a *= layerCoverage(vec2(vUv.x, 1.0 - vUv.y));
                gl_FragColor = pixel;
            }
        """
    }
}

@UnstableApi
internal fun GlProgram.setLayerMask(value: LayerMask?, polygons: MaskDistanceTexture, fallback: Int, unit: Int) {
    val mask = value ?: LayerMask(enabled = false)
    val freehand = mask.kind == LayerMaskKind.Freehand
    val enabled = mask.enabled && (!freehand || mask.path.points.size >= 3)
    setSamplerTexIdUniform("uLayerPolygon", if (enabled && freehand) polygons.texture(mask.path) else fallback, unit)
    val angle = -mask[LayerMaskField.Rotation] * PI.toFloat() / 180
    setFloatsUniform("uMaskGeometry", floatArrayOf(mask[LayerMaskField.X], mask[LayerMaskField.Y],
        mask.width, mask.height))
    setFloatsUniform("uMaskOptions", floatArrayOf(cos(angle), sin(angle), mask[LayerMaskField.Feather],
        if (!enabled) -1f else (mask.kind.ordinal + if (mask.inverted) 4 else 0).toFloat()))
}

internal const val LayerMaskGlsl = """
    uniform vec4 uMaskGeometry, uMaskOptions;
    uniform sampler2D uLayerPolygon;
    $FreehandCoverageGlsl
    float layerCoverage(vec2 uv) {
        float flags = uMaskOptions.w;
        if (flags < 0.0) return 1.0;
        vec2 p = mat2(uMaskOptions.x, uMaskOptions.y, -uMaskOptions.y, uMaskOptions.x) * (uv - uMaskGeometry.xy);
        float type = mod(flags, 4.0);
        float feather = uMaskOptions.z;
        if (type > 2.5) {
            float coverage = freehandCoverage(uLayerPolygon, p / uMaskGeometry.zw, feather);
            return flags >= 4.0 ? 1.0 - coverage : coverage;
        }
        vec2 unit = abs(p) * 2.0 / uMaskGeometry.zw;
        float d = type > 1.5 ? p.x : (type > 0.5 ? max(unit.x, unit.y) : length(unit));
        float end = type > 1.5 ? feather * 0.25 : 1.0;
        float width = type > 1.5 ? feather * 0.5 : feather;
        float a = width <= 0.0001 ? (d <= end ? 1.0 : 0.0) : 1.0 - smoothstep(end - width, end, d);
        return flags >= 4.0 ? 1.0 - a : a;
    }
"""
