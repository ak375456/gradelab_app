package com.aftab.gradelab.editor

import android.opengl.GLES20
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer

internal fun GradeSettings.cubeGrade(includeLook: Boolean) = resolvingFilm().run { copy(
    look = if (includeLook && intensity > 0) look else Look.None,
    localMask = null, masks = emptyList(), cutout = null, relight = RelightSettings(),
    finishing = finishing.filterKeys { it == FinishControl.Fade || it == FinishControl.WarperStrength },
) }

@UnstableApi
internal object CubeExporter {
    val sizes = listOf(17, 33, 65)
    class MissingLook : Exception()

    // Keep the EGL context on the calling worker thread for the entire draw and readback.
    fun render(settings: GradeSettings, size: Int, looks: LookLibrary): ByteArray {
        require(size in sizes)
        val width = 768
        val height = (2 * size * size * size + width - 1) / width
        val pixels = ByteBuffer.allocateDirect(width * height * 4)
        PhotoContext(width).use {
            GradeProgram(looks, cubeEdge = size).use { program ->
                val texture = GlUtil.createTexture(1, 1, false)
                try {
                    GLES20.glDisable(GLES20.GL_DITHER)
                    GLES20.glViewport(0, 0, width, height)
                    program.draw(texture, settings.cubeGrade(true), width, height)
                    GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                    GlUtil.checkGlError()
                } finally {
                    GlUtil.deleteTexture(texture)
                }
            }
        }
        return encode(pixels, size)
    }

    fun encode(pixels: ByteBuffer, size: Int): ByteArray {
        val header = "# GradeLab - Rec.709 SDR\nLUT_3D_SIZE $size\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n".encodeToByteArray()
        val count = size * size * size
        val bytes = header.copyOf(header.size + count * 27)
        var offset = header.size
        // Write six locale-independent decimals without allocating per sample.
        for (i in 0 until count) for (channel in 0..2) {
            val index = i * 8 + channel
            val raw = (pixels[index].toInt() and 255) * 256 + (pixels[index + 4].toInt() and 255)
            val scaled = ((raw * 1_000_000L + 32767) / 65535).toInt()
            bytes[offset++] = if (scaled == 1_000_000) 49 else 48
            bytes[offset++] = 46
            var divisor = 100_000
            while (divisor > 0) {
                bytes[offset++] = (48 + scaled / divisor % 10).toByte()
                divisor /= 10
            }
            bytes[offset++] = if (channel == 2) 10 else 32
        }
        return bytes
    }
}
