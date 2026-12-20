package com.aftab.gradelab.editor

import android.opengl.GLES20
import android.os.SystemClock
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import com.aftab.gradelab.R

internal data class Histogram(val red: IntArray, val green: IntArray, val blue: IntArray)

internal enum class ScopeMode(val label: Int) {
    Histogram(R.string.histogram), Waveform(R.string.scope_waveform),
    Parade(R.string.scope_parade), Vector(R.string.scope_vector),
}

internal enum class ViewerAssist(val label: Int) {
    Off(R.string.scope_assist_off), Zebras(R.string.scope_zebras), FalseColor(R.string.scope_false_color),
}

internal data class ScopeDisplay(
    val assist: ViewerAssist = ViewerAssist.Off, val threshold: Float = .95f,
    val mode: ScopeMode = ScopeMode.Histogram, val intensity: Float = 1f,
) {
    companion object {
        fun load(prefs: android.content.SharedPreferences) = ScopeDisplay(
            ViewerAssist.entries.find { it.name == prefs.getString("viewer.assist", null) } ?: ViewerAssist.Off,
            prefs.getFloat("viewer.threshold", .95f).coerceIn(.5f, 1f),
            ScopeMode.entries.find { it.name == prefs.getString("scopes.type", null) } ?: ScopeMode.Histogram,
            prefs.getFloat("scopes.intensity", 1f).coerceIn(.4f, 2.5f),
        )
    }

    fun save(prefs: android.content.SharedPreferences) {
        prefs.edit().putString("viewer.assist", assist.name).putFloat("viewer.threshold", threshold)
            .putString("scopes.type", mode.name).putFloat("scopes.intensity", intensity).apply()
    }
}

internal data class ScopeFrame(
    val histogram: Histogram, val waveform: IntArray, val parade: List<IntArray>, val vector: IntArray,
    val videoColor: VideoColor = VideoColor.Sdr,
)

internal class ScopeFeed(
    val onFrame: (ScopeFrame) -> Unit,
    val onVideoColor: (requested: VideoColor, hdr: Boolean) -> Unit,
) {
    @Volatile var visible = false
    @Volatile var refresh = false
    @Volatile var display = ScopeDisplay()
}

@UnstableApi
internal class HistogramSampler(private val feed: ScopeFeed, private val videoColor: VideoColor = VideoColor.Sdr) : AutoCloseable {
    private var lastSampleMs = -1L
    private val previousFramebuffer = IntArray(1)
    private val previousViewport = IntArray(4)
    private val pixels = ByteBuffer.allocateDirect(Width * Height * 4)
    private var framebuffer = 0
    private var texture = 0

    fun sample(force: Boolean = false, draw: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        if (!feed.visible || (!force && !feed.refresh && lastSampleMs >= 0 && now - lastSampleMs < 160)) return
        feed.refresh = false
        lastSampleMs = now
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, previousFramebuffer, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, previousViewport, 0)
        try {
            if (framebuffer == 0) {
                texture = GlUtil.createTexture(Width, Height, false)
                framebuffer = GlUtil.createFboForTexture(texture)
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, framebuffer)
            GLES20.glViewport(0, 0, Width, Height)
            draw()
            pixels.rewind()
            GLES20.glReadPixels(0, 0, Width, Height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
            GlUtil.checkGlError()
            feed.onFrame(analyzeScopes(pixels, Width, Height, videoColor))
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, previousFramebuffer[0])
            GLES20.glViewport(previousViewport[0], previousViewport[1], previousViewport[2], previousViewport[3])
        }
    }

    override fun close() {
        if (framebuffer != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
        if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    private companion object {
        const val Width = 64
        const val Height = 36
    }
}

internal const val HistogramBins = 64
internal const val TraceBins = 64

internal fun analyzeScopes(rgba: ByteBuffer, width: Int, height: Int, color: VideoColor = VideoColor.Sdr): ScopeFrame {
    val waveform = IntArray(TraceBins * TraceBins)
    val parade = List(3) { IntArray(TraceBins * TraceBins) }
    val vector = IntArray(TraceBins * TraceBins)
    for (y in 0 until height) for (x in 0 until width) {
        val offset = (y * width + x) * 4
        val red = (rgba.get(offset).toInt() and 255) / 255f
        val green = (rgba.get(offset + 1).toInt() and 255) / 255f
        val blue = (rgba.get(offset + 2).toInt() and 255) / 255f
        val luma = if (color.isHdr) .2627f * red + .6780f * green + .0593f * blue
            else .2126f * red + .7152f * green + .0722f * blue
        val column = x * TraceBins / width
        fun bin(value: Float) = (value.coerceIn(0f, 1f) * (TraceBins - 1)).roundToInt()
        waveform[bin(luma) * TraceBins + column]++
        parade[0][bin(red) * TraceBins + column]++
        parade[1][bin(green) * TraceBins + column]++
        parade[2][bin(blue) * TraceBins + column]++
        val cb = .5f + (blue - luma) / if (color.isHdr) 1.8814f else 1.8556f
        val cr = .5f + (red - luma) / if (color.isHdr) 1.4746f else 1.5748f
        vector[bin(cr) * TraceBins + bin(cb)]++
    }
    return ScopeFrame(binRgb(rgba, width * height), waveform, parade, vector, color)
}

internal fun binRgb(rgba: ByteBuffer, count: Int): Histogram {
    val red = IntArray(HistogramBins)
    val green = IntArray(HistogramBins)
    val blue = IntArray(HistogramBins)
    for (i in 0 until count * 4 step 4) {
        red[(rgba.get(i).toInt() and 255) / 4]++
        green[(rgba.get(i + 1).toInt() and 255) / 4]++
        blue[(rgba.get(i + 2).toInt() and 255) / 4]++
    }
    return Histogram(red, green, blue)
}
