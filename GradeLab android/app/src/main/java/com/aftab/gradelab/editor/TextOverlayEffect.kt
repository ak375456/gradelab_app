package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.RectF
import android.opengl.GLES20
import android.opengl.GLUtils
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
internal class TextOverlayEffect(
    private val fonts: TextFontLibrary,
    private val canvas: VideoAsset,
    private val layers: () -> List<PlacedClip>,
    private val isolated: Boolean = false,
    private val camera: ((Long) -> SceneCamera)? = null,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        TextOverlayShader(fonts, canvas, layers, useHdr, isolated, camera)
}

internal data class TextRenderFrame(
    val id: String, val layer: TextLayer, val pose: TextPose,
    val camera: CameraProjection = CameraProjection.Identity,
)

internal fun PlacedClip.textRenderFrame(time: Long, camera: SceneCamera? = null): TextRenderFrame? {
    if (!contains(time)) return null
    val local = time - timeMs
    val layer = clip.textAt(local)?.takeIf { it.text.isNotBlank() } ?: return null
    val pose = layer.motion.pose(local, clip.durationMs, layer[TextField.Size])
    return TextRenderFrame(clip.id, layer, pose, camera?.project(clip.cameraDepth) ?: CameraProjection.Identity).takeIf { pose.alpha * layer[TextField.Opacity] > 0f }
}

@UnstableApi
private class TextOverlayShader(
    fonts: TextFontLibrary,
    private val canvas: VideoAsset,
    private val layers: () -> List<PlacedClip>,
    hdr: Boolean,
    private val isolated: Boolean,
    private val camera: ((Long) -> SceneCamera)?,
) : BaseGlShaderProgram(hdr, 1) {
    private val targets = MaskPassTargets(hdr)
    private val renderer = TextFrameRenderer(fonts, Size(canvas.width, canvas.height), hdr)
    private var width = 1
    private var height = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        try {
            val w = if (isolated) canvas.width else inputWidth
            val h = if (isolated) canvas.height else inputHeight
            renderer.setSize(w, h)
            width = w
            height = h
            return if (isolated) Size(canvas.width, canvas.height) else Size(width, height)
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error)
        }
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val time = presentationTimeUs.coerceAtLeast(0) / 1_000
            val scene = camera?.invoke(time)
            val onscreen = layers().mapNotNull { it.textRenderFrame(time, scene) }
            renderer.retain(onscreen.mapTo(HashSet(), TextRenderFrame::id))
            if (onscreen.isEmpty()) {
                renderer.draw(inputTexId, null, isolated = isolated)
                return
            }
            if (onscreen.size > 1) targets.prepare(width, height, minOf(2, onscreen.size - 1))
            var input = inputTexId
            onscreen.forEachIndexed { index, frame ->
                if (index == onscreen.lastIndex) renderer.draw(input, frame, isolated = isolated)
                else {
                    val target = index % 2
                    targets.use(target) { renderer.draw(input, frame, isolated = isolated) }
                    input = targets.texture(target)
                }
            }
        } catch (error: Exception) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    override fun release() {
        try {
            super.release()
        } finally {
            targets.close()
            renderer.close()
        }
    }
}

@UnstableApi
internal class TextFrameRenderer(
    private val fonts: TextFontLibrary, private val reference: Size, private val hdr: Boolean,
) : AutoCloseable {
    private data class Texture(val style: TextArtworkStyle, val id: Int, val width: Float, val height: Float, val pivot: RectF)

    private val program = GlProgram(LayerVertexShader, FRAGMENT).apply {
        setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
    }
    private val textures = LinkedHashMap<String, Texture>(8, .75f, true)
    private var width = 1
    private var height = 1
    private val unit get() = minOf(width, height).toFloat() / minOf(reference.width, reference.height)

    fun setSize(width: Int, height: Int) {
        if (width == this.width && height == this.height) return
        clearTextures()
        this.width = width
        this.height = height
    }

    fun retain(ids: Set<String>) {
        for (id in textures.keys - ids) textures.remove(id)?.let { GlUtil.deleteTexture(it.id) }
    }

    private fun texture(frame: TextRenderFrame): Texture {
        val style = TextArtworkStyle.from(frame.layer, frame.pose)
        val previous = textures[frame.id]
        if (previous?.style == style) return previous
        if (previous != null) {
            textures.remove(frame.id)
            GlUtil.deleteTexture(previous.id)
        }
        val artwork = makeTextArtwork(style, fonts, width, height, 3072, unit = unit)
        var tex = 0
        try {
            tex = GlUtil.createTexture(artwork.bitmap.width, artwork.bitmap.height, false)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, artwork.bitmap, 0)
            GlUtil.checkGlError()
            if (textures.size >= 8) textures.remove(textures.keys.first())?.let { GlUtil.deleteTexture(it.id) }
            return Texture(style, tex, artwork.width, artwork.height, artwork.pivotFrame).also { textures[frame.id] = it }
        } catch (error: Exception) {
            if (tex != 0) GlUtil.deleteTexture(tex)
            throw error
        } finally {
            artwork.bitmap.recycle()
        }
    }

    fun draw(source: Int, frame: TextRenderFrame?, isolated: Boolean, premultiplied: Boolean = false) {
        val texture = frame?.let(::texture)
        val layer = frame?.layer ?: TextLayer()
        val pose = frame?.pose ?: TextPose()
        val camera = frame?.camera ?: CameraProjection.Identity
        val position = camera.position(MaskUv(layer[TextField.X] + pose.x, layer[TextField.Y] + pose.y), width.toFloat() / height)
        val angle = (layer[TextField.Rotation] + pose.rotation + camera.rotation) * PI.toFloat() / 180f
        val frameWidth = texture?.width ?: 1f
        val frameHeight = texture?.height ?: 1f
        val pivot = texture?.pivot
        val pivotX = (pivot?.let { it.left + it.width() * layer[TextField.PivotX] } ?: 0f) / frameWidth
        val pivotY = (pivot?.let { it.top + it.height() * layer[TextField.PivotY] } ?: 0f) / frameHeight
        val scale = layer[TextField.Scale] * pose.scale * camera.scale
        program.use()
        program.setSamplerTexIdUniform("uFrame", source, 0)
        program.setSamplerTexIdUniform("uText", texture?.id ?: source, 1)
        program.setFloatsUniform("uPosition", floatArrayOf(
            width * position.x, height * position.y, pivotX, pivotY,
        ))
        program.setFloatsUniform("uDimensions", floatArrayOf(width.toFloat(), height.toFloat(),
            frameWidth * scale * layer[TextField.ScaleX], frameHeight * scale * layer[TextField.ScaleY]))
        program.setFloatsUniform("uMotion", floatArrayOf(cos(angle), sin(angle), pose.wipe, pose.blur * unit))
        program.setFloatsUniform("uAperture", floatArrayOf(camera.frameWidth, camera.frameHeight))
        program.setFloatUniform("uIsolated", if (premultiplied) 2f else if (isolated) 1f else 0f)
        program.setFloatsUniform("uLook", floatArrayOf(
            if (texture == null) 0f else layer[TextField.Opacity] * pose.alpha * camera.opacity,
            layer.blend.ordinal.toFloat(), if (hdr) 1f else 0f,
            if (pose.wipeFromRight) 1f else 0f,
        ))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
    }

    private fun clearTextures() {
        textures.values.forEach { GlUtil.deleteTexture(it.id) }
        textures.clear()
    }

    override fun close() {
        clearTextures()
        program.delete()
    }

    private companion object {
        const val FRAGMENT = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uFrame;
            uniform sampler2D uText;
            uniform vec4 uPosition;
            uniform vec4 uDimensions;
            uniform vec4 uMotion;
            uniform vec4 uLook;
            uniform float uIsolated;
            uniform vec2 uAperture;
            $HdrWorkingShader

            vec4 glyph(vec2 p) {
                if (p.x < 0.0 || p.y < 0.0 || p.x > 1.0 || p.y > 1.0) return vec4(0.0);
                if (mix(p.x, 1.0 - p.x, uLook.w) > uMotion.z) return vec4(0.0);
                return texture2D(uText, p);
            }
            $VisualBlendShader

            void main() {
                vec4 source = uIsolated > 0.0 ? vec4(0.0) : texture2D(uFrame, vUv);
                if (uLook.x <= 0.0) { gl_FragColor = source; return; }
                vec2 delta = vec2(vUv.x, 1.0 - vUv.y) * uDimensions.xy - uPosition.xy;
                vec2 local = mat2(uMotion.x, -uMotion.y, uMotion.y, uMotion.x) * delta;
                vec2 p = local / uDimensions.zw + uPosition.zw;
                if (any(greaterThan(abs(vUv - 0.5) * 2.0, uAperture))) { gl_FragColor = source; return; }
                vec4 text = glyph(p);
                if (uMotion.w > 0.0) {
                    vec2 d = uMotion.w / uDimensions.zw;
                    text = (4.0 * text + 2.0 * (glyph(p + vec2(d.x, 0.0)) + glyph(p - vec2(d.x, 0.0))
                        + glyph(p + vec2(0.0, d.y)) + glyph(p - vec2(0.0, d.y)))
                        + glyph(p + d) + glyph(p - d) + glyph(p + vec2(d.x, -d.y)) + glyph(p + vec2(-d.x, d.y))) / 16.0;
                }
                if (text.a <= 0.0) { gl_FragColor = source; return; }
                vec3 rgb = clamp(text.rgb / text.a, 0.0, 1.0);
                if (uLook.z > 0.0) rgb = TO_2020 * decodeSrgbLight(rgb);
                float white = mix(1.0, HDR_WHITE, uLook.z);
                if (uIsolated > 0.0) {
                    float alpha = text.a * uLook.x;
                    gl_FragColor = vec4(rgb * white * (uIsolated > 1.0 ? alpha : 1.0), alpha);
                    return;
                }
                vec3 backdrop = source.rgb / white;
                vec3 result = blendVisual(clamp(backdrop, 0.0, 1.0), rgb, uLook.y);
                if (uLook.y > 0.5) result += max(backdrop - 1.0, 0.0);
                float alpha = text.a * uLook.x;
                gl_FragColor = vec4(mix(source.rgb, result * white, alpha), source.a + alpha * (1.0 - source.a));
            }
        """
    }
}
