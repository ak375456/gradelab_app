package com.aftab.gradelab.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class LookFrameSource(val source: EditorSource, val sourceMs: Long = 0)

internal class LookPreviewFrame private constructor(
    val original: Bitmap,
    val isReference: Boolean,
    private val pixels: IntArray,
    private val photo: Boolean,
) {
    fun render(atlas: LookAtlas): Bitmap {
        val convert = if (photo) SrgbTo709 else Encoded
        val output = IntArray(pixels.size) { index ->
            val color = pixels[index]
            atlas.sample(
                convert[color ushr 16 and 255], convert[color ushr 8 and 255], convert[color and 255], photo,
            )
        }
        return Bitmap.createBitmap(output, original.width, original.height, Bitmap.Config.ARGB_8888)
    }

    companion object {
        private const val Width = 112
        private const val Height = 128

        fun create(bitmap: Bitmap?, photo: Boolean): LookPreviewFrame {
            val image = createBitmap(Width, Height)
            val canvas = Canvas(image)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawColor(android.graphics.Color.BLACK)
            if (bitmap != null) {
                val width = minOf(bitmap.width, (bitmap.height * Width.toFloat() / Height).roundToInt()).coerceAtLeast(1)
                val height = minOf(bitmap.height, (bitmap.width * Height.toFloat() / Width).roundToInt()).coerceAtLeast(1)
                val left = (bitmap.width - width) / 2
                val top = (bitmap.height - height) / 2
                canvas.drawBitmap(bitmap, Rect(left, top, left + width, top + height), Rect(0, 0, Width, Height), paint)
            } else {
                val rampEnd = Height * .45f
                for (column in 0 until Width) {
                    val gray = column * 255 / (Width - 1)
                    paint.color = android.graphics.Color.rgb(gray, gray, gray)
                    canvas.drawRect(column.toFloat(), 0f, column + 1f, rampEnd, paint)
                }
                val patchHeight = (Height - rampEnd) / 3f
                for ((index, color) in listOf(0xffc29178, 0xff5c8ccc, 0xff477333).withIndex()) {
                    paint.color = color.toInt()
                    canvas.drawRect(0f, rampEnd + index * patchHeight, Width.toFloat(),
                        rampEnd + (index + 1) * patchHeight, paint)
                }
            }
            val pixels = IntArray(Width * Height)
            image.getPixels(pixels, 0, Width, 0, 0, Width, Height)
            return LookPreviewFrame(image, bitmap == null, pixels, photo)
        }
    }
}

// Same trilinear sample and SDR transfer functions as the photo/video GradeProgram.
private val Encoded = FloatArray(256) { it / 255f }
internal val SrgbTo709 = FloatArray(256) {
    val value = Encoded[it]
    val linear = if (value < 0.04045f) value / 12.92f else ((value + 0.055f) / 1.055f).pow(2.4f)
    if (linear < 0.018f) linear * 4.5f else 1.099f * linear.pow(0.45f) - 0.099f
}

private fun toSrgb(value: Float): Float {
    val linear = if (value < 0.081f) value / 4.5f else ((value + 0.099f) / 1.099f).pow(1f / 0.45f)
    return if (linear < 0.0031308f) linear * 12.92f else 1.055f * linear.pow(1f / 2.4f) - 0.055f
}

internal fun LookAtlas.sample(red: Float, green: Float, blue: Float, photo: Boolean): Int {
    val last = edge - 1
    val r = red * last
    val g = green * last
    val b = blue * last
    val r0 = r.toInt()
    val g0 = g.toInt()
    val b0 = b.toInt()
    val r1 = minOf(r0 + 1, last)
    val g1 = minOf(g0 + 1, last)
    val b1 = minOf(b0 + 1, last)
    fun index(r: Int, g: Int, slice: Int) = (((slice / columns * edge + g) * width) + slice % columns * edge + r) * 4
    val p000 = pixels.getInt(index(r0, g0, b0))
    val p100 = pixels.getInt(index(r1, g0, b0))
    val p010 = pixels.getInt(index(r0, g1, b0))
    val p110 = pixels.getInt(index(r1, g1, b0))
    val p001 = pixels.getInt(index(r0, g0, b1))
    val p101 = pixels.getInt(index(r1, g0, b1))
    val p011 = pixels.getInt(index(r0, g1, b1))
    val p111 = pixels.getInt(index(r1, g1, b1))
    fun mix(left: Float, right: Float, ratio: Float) = left + (right - left) * ratio
    fun channel(shift: Int): Int {
        fun value(pixel: Int) = (pixel ushr shift and 255).toFloat()
        val bottom = mix(mix(value(p000), value(p100), r - r0), mix(value(p010), value(p110), r - r0), g - g0)
        val top = mix(mix(value(p001), value(p101), r - r0), mix(value(p011), value(p111), r - r0), g - g0)
        val sample = mix(bottom, top, b - b0)
        return (if (photo) toSrgb(sample / 255f) * 255f else sample).roundToInt().coerceIn(0, 255)
    }
    return (0xff shl 24) or (channel(24) shl 16) or (channel(16) shl 8) or channel(8)
}
