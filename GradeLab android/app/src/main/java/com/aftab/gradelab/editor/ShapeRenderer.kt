package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Renders the shape in canvas space with premultiplied alpha for the layer compositor. */
@UnstableApi
internal class ShapeRenderer(private val size: Size, referenceWidth: Int) : AutoCloseable {
    private val styleScale = size.width.toFloat() / referenceWidth
    private val program = GlProgram(LayerVertexShader, Fragment).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }

    fun draw(layer: ShapeLayer, camera: CameraProjection = CameraProjection.Identity) {
        val position = camera.position(MaskUv(layer[ShapeField.X], layer[ShapeField.Y]), size.width.toFloat() / size.height)
        val radians = (layer[ShapeField.Rotation] + camera.rotation) * PI.toFloat() / 180
        val angle = layer[ShapeField.Angle] * PI.toFloat() / 180
        val w = layer[ShapeField.Width] * size.width
        val h = layer[ShapeField.Height] * size.width
        val opacity = layer[ShapeField.Opacity] * camera.opacity
        program.use()
        program.setFloatsUniform("uCanvas", floatArrayOf(size.width.toFloat(), size.height.toFloat(),
            position.x, position.y))
        program.setFloatsUniform("uAperture", floatArrayOf(camera.frameWidth, camera.frameHeight))
        program.setFloatsUniform("uGeometry", floatArrayOf(w, h, layer[ShapeField.Corner], layer[ShapeField.Inner]))
        program.setFloatsUniform("uPose", floatArrayOf(cos(radians), sin(radians),
            layer[ShapeField.Scale] * layer[ShapeField.ScaleX] * camera.scale,
            layer[ShapeField.Scale] * layer[ShapeField.ScaleY] * camera.scale))
        program.setFloatsUniform("uAnchor", floatArrayOf(layer[ShapeField.AnchorX] - .5f, layer[ShapeField.AnchorY] - .5f))
        program.setFloatsUniform("uStyle", floatArrayOf(layer.kind.ordinal.toFloat(), layer[ShapeField.Points], opacity,
            layer[ShapeField.Stroke] * styleScale))
        program.setFloatsUniform("uGradient", floatArrayOf(cos(angle), sin(angle)))
        val fillOpacity = layer[ShapeField.FillOpacity]
        program.setFloatsUniform("uFillA", rgba(layer[if (layer.gradient) ShapeInk.GradientStart else ShapeInk.Fill], fillOpacity))
        program.setFloatsUniform("uFillB", rgba(layer[if (layer.gradient) ShapeInk.GradientEnd else ShapeInk.Fill], fillOpacity))
        program.setFloatsUniform("uStroke", rgba(layer[ShapeInk.Stroke], 1f))
        program.setFloatsUniform("uShadow", rgba(layer[ShapeInk.Shadow], layer[ShapeField.ShadowOpacity]))
        program.setFloatsUniform("uGlow", rgba(layer[ShapeInk.Glow], layer[ShapeField.GlowOpacity]))
        program.setFloatsUniform("uLighting", floatArrayOf(layer[ShapeField.ShadowBlur] * styleScale, layer[ShapeField.GlowRadius] * styleScale,
            layer[ShapeField.ShadowX] * styleScale, layer[ShapeField.ShadowY] * styleScale))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun rgba(color: Int, opacity: Float) = floatArrayOf(
        (color ushr 16 and 255) / 255f, (color ushr 8 and 255) / 255f, (color and 255) / 255f,
        (color ushr 24) / 255f * opacity,
    )

    override fun close() = program.delete()

    private companion object {
        const val Fragment = """
            precision highp float;
            varying vec2 vUv;
            uniform vec4 uCanvas, uGeometry, uPose, uStyle, uLighting;
            uniform vec2 uAnchor, uGradient, uAperture;
            uniform vec4 uFillA, uFillB, uStroke, uShadow, uGlow;
            const float TAU = 6.28318530718;

            float roundBox(vec2 p, vec2 halfSize, float radius) {
                vec2 q = abs(p) - halfSize + radius;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
            }

            vec2 vertex(float index, float count, float inner) {
                float angle = TAU * index / count - 1.57079632679;
                float radius = mix(1.0, inner, mod(index, 2.0));
                return vec2(cos(angle), sin(angle)) * radius;
            }

            vec2 polygonDistance(vec2 p, vec2 a, vec2 b) {
                vec2 segment = b - a;
                float t = clamp(dot(p - a, segment) / dot(segment, segment), 0.0, 1.0);
                vec2 fromEdge = p - a - segment * t;
                float side = segment.x * (p.y - a.y) - segment.y * (p.x - a.x);
                return vec2(length(fromEdge), side);
            }

            float distanceToShape(vec2 p) {
                vec2 halfSize = max(uGeometry.xy * 0.5, vec2(0.01));
                float pixels = min(halfSize.x, halfSize.y);
                float kind = uStyle.x;
                if (kind < 0.5 || kind > 5.5) {
                    float radius = (kind > 5.5 ? 1.0 : uGeometry.z) * pixels;
                    return roundBox(p, halfSize, radius);
                }
                vec2 q = p / halfSize;
                if (kind < 1.5) return (length(q) - 1.0) * pixels;
                if (kind > 4.5) {
                    // Integrated arrowhead and shaft. The straight joins preserve the transparent corners.
                    float shaft = roundBox(q - vec2(-0.46, 0.0), vec2(0.54, 0.32), 0.0);
                    float head = max(max(-q.x - 0.18, (q.x + abs(q.y) * 1.18 - 1.0) * 0.65), q.x - 1.0);
                    return min(shaft, head) * pixels;
                }
                bool star = kind > 2.5 && kind < 3.5;
                float count = kind < 2.5 ? 3.0 : uStyle.y * (star ? 2.0 : 1.0);
                float angle = atan(q.y, q.x + 0.000001) + 1.57079632679;
                float sector = floor(mod(angle / TAU, 1.0) * count);
                float inner = star ? uGeometry.w : 1.0;
                vec2 edge = polygonDistance(q, vertex(sector, count, inner), vertex(sector + 1.0, count, inner));
                return (edge.y < 0.0 ? edge.x : -edge.x) * pixels;
            }

            vec4 over(vec4 below, vec4 ink, float coverage) {
                float a = ink.a * coverage;
                return vec4(ink.rgb * a + below.rgb * (1.0 - a), a + below.a * (1.0 - a));
            }

            float blurCoverage(float distance, float radius, float pixel) {
                if (radius <= 0.001) return 1.0 - smoothstep(-pixel, pixel, distance);
                float t = max(distance + pixel, 0.0) / max(radius * 0.53, pixel);
                return exp(-0.5 * t * t);
            }

            void main() {
                if (any(greaterThan(abs(vUv - 0.5) * 2.0, uAperture))) { gl_FragColor = vec4(0.0); return; }
                if (uStyle.z == 0.0) { gl_FragColor = vec4(0.0); return; }
                vec2 delta = (vec2(vUv.x, 1.0 - vUv.y) - uCanvas.zw) * uCanvas.xy;
                mat2 inverseTurn = mat2(uPose.x, -uPose.y, uPose.y, uPose.x);
                vec2 local = inverseTurn * delta / uPose.zw + uAnchor * uGeometry.xy;
                float pixel = 0.7 / min(uPose.z, uPose.w);
                float d = distanceToShape(local);
                float fill = 1.0 - smoothstep(-pixel, pixel, d);
                float stroke = uStyle.w > 0.0 ? 1.0 - smoothstep(-pixel, pixel, abs(d) - uStyle.w * 0.5) : 0.0;
                float gradientLength = max(dot(abs(uGradient), uGeometry.xy), 0.01);
                float t = clamp(dot(local, uGradient) / gradientLength + 0.5, 0.0, 1.0);
                vec4 result = vec4(0.0);
                float shadowD = distanceToShape(local - uLighting.zw);
                result = over(result, uShadow, blurCoverage(shadowD, uLighting.x, pixel));
                result = over(result, uGlow, blurCoverage(d, uLighting.y, pixel));
                result = over(result, mix(uFillA, uFillB, t), fill);
                result = over(result, uStroke, stroke);
                gl_FragColor = result * uStyle.z;
            }
        """
    }
}

internal const val LayerVertexShader = """
    attribute vec4 aPosition;
    varying vec2 vUv;
    void main() {
        gl_Position = aPosition;
        vUv = aPosition.xy * 0.5 + 0.5;
    }
"""
