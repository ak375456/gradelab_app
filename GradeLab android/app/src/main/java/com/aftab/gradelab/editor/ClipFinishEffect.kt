package com.aftab.gradelab.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import kotlin.math.ceil
import kotlin.math.roundToInt

@UnstableApi
internal class ClipFinishEffect(
    private val clip: VideoClip,
    private val timelineStartMs: Long,
    private val finish: ClipFinish,
    private val frameMs: Long,
    private val inspectMask: () -> Boolean,
    private val framing: ((Long) -> ClipFraming)? = null,
    private val canvasBackground: Int? = null,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram {
        return FinishShader(clip, timelineStartMs, finish, frameMs, inspectMask, framing, canvasBackground, useHdr)
    }
}

@UnstableApi
private class FinishShader(
    private val clip: VideoClip,
    private val timelineStartMs: Long,
    private val finish: ClipFinish,
    private val frameMs: Long,
    private val inspectMask: () -> Boolean,
    private val framing: ((Long) -> ClipFraming)?,
    canvasBackground: Int?,
    private val hdr: Boolean,
) : BaseGlShaderProgram(hdr, 1) {
    private val canvasRgbAndEnabled = (canvasBackground?.let(::canvasRgb) ?: FloatArray(3)) +
        if (canvasBackground != null) 1f else 0f
    private val program = try {
        GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute(
                "aPosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
        }
    } catch (error: GlUtil.GlException) {
        throw VideoFrameProcessingException(error)
    }
    private var titleTexture = 0
    private val titleRect = floatArrayOf(0f, 0f, 1f, 1f)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        try {
            val title = finish.title
            if (title != null) {
                releaseTitle()
                val artwork = createTitle(title, inputWidth, inputHeight)
                try {
                    titleTexture = GlUtil.createTexture(artwork.bitmap.width, artwork.bitmap.height, false)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, titleTexture)
                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, artwork.bitmap, 0)
                    GlUtil.checkGlError()
                    artwork.rect.copyInto(titleRect)
                } finally {
                    artwork.bitmap.recycle()
                }
            }
            return Size(inputWidth, inputHeight)
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error)
        }
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            val local = clipLocalTime(presentationTimeUs, timelineStartMs, clip.durationMs)
            val matte = inspectMask()
            val titleVisible = !matte && titleTexture != 0 && finish.title?.visibleAt(clip.sourceTimeAt(local)) == true
            val (shade, amount) = if (matte) 0f to 0f else finish.fadeAt(local, clip.durationMs, frameMs)
            program.use()
            program.setSamplerTexIdUniform("uFrame", inputTexId, 0)
            program.setSamplerTexIdUniform("uTitle", if (titleVisible) titleTexture else inputTexId, 1)
            program.setFloatsUniform("uRect", titleRect)
            program.setFloatUniform("uHdr", if (hdr) 1f else 0f)
            program.setFloatUniform("uHasTitle", if (titleVisible) 1f else 0f)
            program.setFloatUniform("uShade", shade)
            program.setFloatUniform("uAmount", amount)
            val visual = if (matte) null else framing?.invoke(presentationTimeUs)
            program.setFloatUniform("uOpacity", visual?.opacity ?: 1f)
            program.setFloatUniform("uBlend", visual?.blend?.ordinal?.toFloat() ?: 0f)
            program.setFloatsUniform("uCanvas", canvasRgbAndEnabled)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (error: GlUtil.GlException) {
            throw VideoFrameProcessingException(error, presentationTimeUs)
        }
    }

    private fun releaseTitle() {
        if (titleTexture != 0) {
            GlUtil.deleteTexture(titleTexture)
            titleTexture = 0
        }
    }

    override fun release() {
        try {
            super.release()
        } finally {
            try {
                releaseTitle()
                program.delete()
            } catch (error: GlUtil.GlException) {
                throw VideoFrameProcessingException(error)
            }
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aPosition;
            varying vec2 vUv;
            void main() {
                gl_Position = aPosition;
                vUv = aPosition.xy * 0.5 + 0.5;
            }
        """
        const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uFrame;
            uniform sampler2D uTitle;
            uniform vec4 uRect;
            uniform float uHasTitle;
            uniform float uShade;
            uniform float uAmount;
            uniform float uOpacity;
            uniform float uBlend;
            uniform vec4 uCanvas;
            $VisualBlendShader
            uniform float uHdr;
            $HdrWorkingShader
            varying vec2 vUv;
            void main() {
                vec4 source = texture2D(uFrame, vUv);
                vec3 rgb = source.rgb;
                float coverage = source.a;
                if (uHasTitle > 0.0 && all(greaterThanEqual(vUv, uRect.xy)) && all(lessThanEqual(vUv, uRect.zw))) {
                    vec2 uv = (vUv - uRect.xy) / (uRect.zw - uRect.xy);
                    vec4 title = texture2D(uTitle, vec2(uv.x, 1.0 - uv.y));
                    vec3 overlay = title.rgb;
                    if (uHdr > 0.0) overlay = HDR_WHITE * title.a * (TO_2020 *
                        decodeSrgbLight(title.rgb / max(title.a, 0.0001)));
                    if (uCanvas.a > 0.0) {
                        float remaining = coverage * (1.0 - title.a);
                        coverage = remaining + title.a;
                        rgb = (rgb * remaining + overlay) / max(coverage, 0.0001);
                    } else {
                        rgb = rgb * (1.0 - title.a) + overlay;
                    }
                }
                vec3 finished = mix(rgb, vec3(uShade * (uHdr > 0.0 ? HDR_WHITE : 1.0)), uAmount);
                if (uBlend > 0.5) {
                    float white = mix(1.0, HDR_WHITE, uHdr);
                    vec3 signal = finished / white;
                    vec3 backdrop = uHdr > 0.0 ? TO_2020 * decodeSrgbLight(uCanvas.rgb) : uCanvas.rgb;
                    finished = (blendVisual(backdrop, clamp(signal, 0.0, 1.0), uBlend)
                        + max(signal - 1.0, 0.0)) * white;
                }
                gl_FragColor = uCanvas.a > 0.0 ? vec4(finished, coverage * uOpacity)
                    : vec4(finished * uOpacity, source.a);
            }
        """
    }
}

private data class TitleArtwork(val bitmap: Bitmap, val rect: FloatArray)

private fun createTitle(title: ClipTitle, width: Int, height: Int): TitleArtwork {
    val renderScale = (1280f / maxOf(width, height)).coerceAtMost(1f)
    val w = width * renderScale
    val h = height * renderScale
    val fontSize = (minOf(w, h) * 0.062f * title.size / 100f).coerceAtLeast(2f)
    val padX = (fontSize * 0.55f).roundToInt().coerceAtLeast(1)
    val padY = (fontSize * 0.3f).roundToInt().coerceAtLeast(1)
    val textWidth = (w * 0.82f).roundToInt().coerceAtLeast(padX * 2 + 1) - padX * 2
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = fontSize
        color = Color.WHITE
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    val layout = StaticLayout.Builder.obtain(title.text, 0, title.text.length, paint, textWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setEllipsize(TextUtils.TruncateAt.END)
        .setMaxLines(3)
        .setIncludePad(true)
        .build()
    val bitmapWidth = textWidth + padX * 2
    val bitmapHeight = layout.height + padY * 2
    val bitmap = createBitmap(bitmapWidth, bitmapHeight)
    val canvas = Canvas(bitmap)
    val textExtent = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
    val bubbleHalfWidth = (ceil(textExtent) * 0.5f + padX).coerceAtMost(bitmapWidth * 0.5f)
    val radius = fontSize * 0.25f
    val center = bitmapWidth * 0.5f
    val bubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(172, 8, 10, 14) }
    canvas.drawRoundRect(center - bubbleHalfWidth, 0f, center + bubbleHalfWidth, bitmapHeight.toFloat(), radius, radius, bubble)
    canvas.withTranslation(padX.toFloat(), padY.toFloat()) {
        layout.draw(this)
    }
    val widthFraction = (bitmapWidth / w).coerceIn(0.001f, 1f)
    val heightFraction = (bitmapHeight / h).coerceIn(0.001f, 1f)
    val margin = minOf(0.075f, (1f - heightFraction) * 0.5f)
    val bottom = when (title.placement) {
        TitlePlacement.Top -> 1f - margin - heightFraction
        TitlePlacement.Center -> (1f - heightFraction) * 0.5f
        TitlePlacement.Bottom -> margin
    }
    return TitleArtwork(bitmap, floatArrayOf((1f - widthFraction) * 0.5f, bottom, (1f + widthFraction) * 0.5f, bottom + heightFraction))
}
