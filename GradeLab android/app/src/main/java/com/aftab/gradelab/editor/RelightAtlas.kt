package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

/** Share the depth sampler with light mattes so the grade still fits eight texture units.
 * Tile zero contains depth and confidence. Shared masks are rendered only once per frame.
 */
@UnstableApi
internal class RelightAtlas : AutoCloseable {
    private val target = MaskPassTargets(false)
    private var pixels = ByteBuffer.allocate(0)
    private var lastDepth: DepthFrame? = null
    private var masks: List<MaskedGrade> = emptyList()
    val texture get() = target.texture(0)
    var depthMap = FloatArray(4)
        private set
    var maskTile = FloatArray(4)
        private set

    fun slot(id: String?): Float {
        if (id == null) return 0f
        val index = masks.indexOfFirst { it.id == id }
        if (index < 0) return 0f
        return if (masks[index].enabled) index + 1f else -1f
    }

    fun prepare(depth: DepthFrame, grade: GradeSettings, draw: (MaskedGrade) -> Unit) {
        val last = lastDepth
        val sameFrame = last?.id == depth.id && last.index == depth.index &&
            last.width == depth.width && last.height == depth.height
        // Playback usually shows multiple video frames per depth sample.
        if (sameFrame && masks.isEmpty() && grade.masks.isEmpty()) return
        val previousTiles = maskTile
        masks = if (grade.masks.isEmpty()) emptyList() else {
            val ids = grade.relight.lights.take(MaxSceneLights).mapNotNull { it.maskId }.toSet()
            grade.masks.filter { it.id in ids }.distinctBy { it.id }
        }
        val columns = if (masks.isEmpty()) 1 else 2
        val rows = (masks.size + 2) / 2
        val scale = if (masks.isEmpty()) 1 else 512 / maxOf(depth.width, depth.height)
        val w = depth.width * scale
        val h = depth.height * scale
        target.prepare(w * columns, h * rows, 1)
        depthMap = floatArrayOf(1f / (scale * columns), 1f / (scale * rows), 1f / depth.width, 1f / depth.height)
        maskTile = floatArrayOf(1f / columns, 1f / rows, .5f / w, .5f / h)
        if (!sameFrame || previousTiles[0] != maskTile[0] || previousTiles[1] != maskTile[1]) {
            upload(depth)
            lastDepth = depth
        }
        if (masks.isNotEmpty()) target.use(0) {
            masks.forEachIndexed { index, layer ->
                if (layer.enabled) {
                    val slot = index + 1
                    GLES20.glViewport(slot % 2 * w, slot / 2 * h, w, h)
                    draw(layer)
                }
            }
        }
    }

    private fun upload(depth: DepthFrame) {
        val count = depth.width * depth.height
        if (!pixels.hasArray() || pixels.capacity() < count * 4) {
            pixels = ByteBuffer.allocate(count * 4)
            val packed = pixels.array()
            for (i in 3 until packed.size step 4) packed[i] = 0xff.toByte()
        }
        // Only R and G change. Write straight into the array backing the GLES upload.
        val packed = pixels.array()
        val source = depth.data
        var src = depth.offset
        for (dst in 0 until count * 4 step 4) {
            packed[dst] = source[src++]
            packed[dst + 1] = source[src++]
        }
        pixels.clear()
        pixels.limit(count * 4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, depth.width, depth.height,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        GlUtil.checkGlError()
    }

    override fun close() = target.close()
}
