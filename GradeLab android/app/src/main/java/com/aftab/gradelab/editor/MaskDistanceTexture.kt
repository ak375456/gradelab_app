package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** A shared signed-distance field for grade masks, layer alpha, and transition previews. */
@UnstableApi
internal class MaskDistanceTexture : AutoCloseable {
    private val textures = LinkedHashMap<FreehandPath, Int>(8, .75f, true)
    private val pixels by lazy { ByteBuffer.allocateDirect(MaskFieldSize * MaskFieldSize * 4) }

    fun texture(path: FreehandPath): Int {
        textures[path]?.let { return it }
        val outline = path.outline()
        val texture = GlUtil.createTexture(MaskFieldSize, MaskFieldSize, false)
        try {
            pixels.clear()
            for (y in 0 until MaskFieldSize) for (x in 0 until MaskFieldSize) {
                val u = (x + .5f) * 1.5f / MaskFieldSize - .25f
                val v = (y + .5f) * 1.5f / MaskFieldSize - .25f
                val distance = polygonDistance(outline, u, v).coerceIn(-.25f, .25f)
                pixels.put(((distance * 2f + .5f) * 255f).roundToInt().toByte())
                    .put(0).put(0).put(0xff.toByte())
            }
            pixels.rewind()
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
            GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, MaskFieldSize, MaskFieldSize,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            GlUtil.checkGlError()
        } catch (error: Exception) {
            GlUtil.deleteTexture(texture)
            throw error
        }
        textures[path] = texture
        if (textures.size > MaxGradeMasks) {
            val oldest = textures.entries.iterator()
            GlUtil.deleteTexture(oldest.next().value)
            oldest.remove()
        }
        return texture
    }

    override fun close() {
        textures.values.forEach(GlUtil::deleteTexture)
        textures.clear()
    }
}

internal const val FreehandCoverageGlsl = """
    float freehandCoverage(sampler2D field, vec2 local, float feather) {
        vec2 at = (local + 0.75) / 1.5;
        if (any(lessThan(at, vec2(0.0))) || any(greaterThan(at, vec2(1.0)))) return 0.0;
        float soft = max(0.008, feather * 0.22);
        float distance = (texture2D(field, at).r - 0.5) * 0.5;
        return 1.0 - smoothstep(-soft, soft, distance);
    }
"""
