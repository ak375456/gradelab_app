package com.aftab.gradelab.editor

import com.aftab.gradelab.R

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.text.LineBreaker
import android.icu.text.BreakIterator
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class TextArtworkStyle(
    val layer: TextLayer,
    val tracking: Int,
    val reveal: Int,
    val characterPop: Int,
    val characterFade: Int,
    val wave: Int?,
    val waveStrength: Int,
) {
    companion object {
        fun from(layer: TextLayer, pose: TextPose) = TextArtworkStyle(
            layer.copy(fields = layer.fields.filterKeys { !it.transform }, motion = TextMotion(),
                blend = VisualBlend.Normal, lockAspect = true),
            ((layer[TextField.Tracking] + pose.tracking) * 2).roundToInt(),
            (pose.reveal * 1_000).roundToInt(),
            (pose.characterPop * 1_000).roundToInt(), (pose.characterFade * 1_000).roundToInt(),
            pose.waveTime?.let { (it * 20).roundToInt() }, (pose.waveStrength * 100).roundToInt(),
        )
    }
}

internal data class TextArtwork(val bitmap: Bitmap, val width: Float, val height: Float, val pivotFrame: RectF)

internal fun makeTextArtwork(style: TextArtworkStyle, fonts: TextFontLibrary, width: Int, height: Int, limit: Int, unit: Float = minOf(width, height) / 1080f): TextArtwork {
    val layer = style.layer
    val text = layer.letterCase.apply(layer.text)
    fun px(field: TextField) = layer[field] * unit
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = px(TextField.Size)
        typeface = fonts.typeface(layer.font, layer.bold, layer.italic)
        isUnderlineText = layer.underline
        strokeJoin = Paint.Join.ROUND
    }
    val tracking = style.tracking * unit / 2f
    val customGlyphs = tracking != 0f || layer[TextField.Curve] != 0f || style.wave != null ||
        style.reveal < 1000 || style.characterPop < 1000 || style.characterFade < 1000
    val clusters = if (customGlyphs) characterBoundaries(text) else emptyList()
    val requestedWidth = (width * layer[TextField.Width]).roundToInt().coerceAtLeast(1)
    val explicitLineWidth = text.split('\n').maxOfOrNull { paint.measureText(it) } ?: 1f
    val layoutWidth = minOf(requestedWidth, ceil(explicitLineWidth + 2).toInt()).coerceAtLeast(1)
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, layoutWidth)
        .setAlignment(when (layer.alignment) {
            TextAlignment.Left -> Layout.Alignment.ALIGN_NORMAL
            TextAlignment.Right -> Layout.Alignment.ALIGN_OPPOSITE
            TextAlignment.Center -> Layout.Alignment.ALIGN_CENTER
            TextAlignment.Justified -> Layout.Alignment.ALIGN_NORMAL
        })
        .setJustificationMode(if (layer.alignment == TextAlignment.Justified) LineBreaker.JUSTIFICATION_MODE_INTER_WORD
            else LineBreaker.JUSTIFICATION_MODE_NONE)
        .setLineSpacing(px(TextField.LineSpacing), 1f)
        .build()
    val curve = layer[TextField.Curve]
    val amplitude = curve * minOf(layoutWidth * .22f, paint.textSize * 2)
    val extraTracking = if (tracking > 0) (0 until layout.lineCount).maxOfOrNull { line ->
        (layout.getLineEnd(line) - layout.getLineStart(line)) * tracking
    } ?: 0f else 0f
    val inkWidth = layoutWidth + extraTracking
    val inkHeight = layout.height.toFloat()
    val stroke = px(TextField.Stroke)
    val padding = if (layer[TextField.BackgroundOpacity] > 0f) px(TextField.Padding) else 0f
    val wavePadding = if (style.wave != null) paint.textSize * style.waveStrength / 100f * .16f else 0f
    val glowPadding = if (layer[TextField.GlowOpacity] > 0f) px(TextField.GlowRadius) * 2 else 0f
    val shadowPadding = if (layer[TextField.ShadowOpacity] > 0f) px(TextField.ShadowRadius) * 2 +
        maxOf(abs(px(TextField.ShadowX)), abs(px(TextField.ShadowY))) else 0f
    val margin = maxOf(padding, glowPadding, shadowPadding, stroke) + paint.textSize * .22f + 2
    val top = margin + abs(amplitude) + wavePadding
    val fullWidth = (inkWidth + 2 * margin).coerceAtLeast(2f)
    val fullHeight = (inkHeight + 2 * top).coerceAtLeast(2f)
    val raster = minOf(1f, limit / fullWidth, limit / fullHeight)
    val bitmap = createBitmap(ceil(fullWidth * raster).toInt().coerceAtLeast(1),
        ceil(fullHeight * raster).toInt().coerceAtLeast(1))
    val pivot = RectF(margin, top + minOf(0f, -amplitude), margin + inkWidth, top + inkHeight + maxOf(0f, -amplitude))
    try {
        val canvas = Canvas(bitmap).apply { scale(raster, raster) }
        val bubble = opacity(layer[TextInk.Background], layer[TextField.BackgroundOpacity])
        if (Color.alpha(bubble) != 0) {
            val bounds = RectF(pivot).apply { inset(-padding, -padding) }
            val corner = px(TextField.Corner)
            canvas.drawRoundRect(bounds, corner, corner, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bubble })
        }
        val paintX = margin + if (layer.alignment == TextAlignment.Center) extraTracking / 2 else
            if (layer.alignment == TextAlignment.Right) extraTracking else 0f
        canvas.translate(paintX, top)
        fun drawGlyphs() {
            if (!customGlyphs) {
                layout.draw(canvas)
                return
            }
            val count = clusters.size
            val reveal = (count * style.reveal / 1000f).toInt()
            var clusterIndex = 0
            for (line in 0 until layout.lineCount) {
                val lineStart = layout.getLineStart(line)
                val lineEnd = layout.getLineVisibleEnd(line)
                if (lineEnd <= lineStart) continue
                while (clusterIndex < count && clusters[clusterIndex].first < lineStart) clusterIndex++
                val start = clusterIndex
                while (clusterIndex < count && clusters[clusterIndex].first < lineEnd) clusterIndex++
                val number = clusterIndex - start
                val lineWidth = (layout.getLineWidth(line) + (number - 1).coerceAtLeast(0) * tracking).coerceAtLeast(1f)
                val left = when (layer.alignment) {
                    TextAlignment.Center -> (layoutWidth - lineWidth) / 2f
                    TextAlignment.Right -> layoutWidth - lineWidth
                    else -> 0f
                }
                val baseline = layout.getLineBaseline(line).toFloat()
                val alpha = paint.alpha
                for (index in start until clusterIndex) {
                    if (index >= reveal) break
                    val cluster = clusters[index]
                    val end = cluster.last + 1
                    val rightToLeft = layout.isRtlCharAt(cluster.first)
                    val advance = paint.getRunAdvance(text, cluster.first, end, lineStart, lineEnd, rightToLeft, end)
                    val nativeLeft = minOf(layout.getPrimaryHorizontal(cluster.first),
                        layout.getPrimaryHorizontal(end)).takeIf { end < lineEnd }
                        ?: if (rightToLeft) layout.getPrimaryHorizontal(cluster.first) - advance else layout.getPrimaryHorizontal(cluster.first)
                    val linePosition = nativeLeft - layout.getLineLeft(line) + (index - start) * tracking
                    val x = left + linePosition
                    val t = (2f * (linePosition + advance / 2) / lineWidth - 1f).coerceIn(-1f, 1f)
                    val arc = -amplitude * (1 - t * t)
                    val degrees = Math.toDegrees(kotlin.math.atan(4 * amplitude * t / lineWidth).toDouble()).toFloat()
                    val y = baseline + arc + (style.wave?.let {
                        sin(it / 20f - index * (PI.toFloat() * 3.2f / maxOf(count, 6))) * paint.textSize * style.waveStrength / 100f * .16f
                    } ?: 0f)
                    val pop = (style.characterPop * (count + 3) / 1000f - index).coerceIn(0f, 3f) / 3
                    val fade = (style.characterFade * (count + 3) / 1000f - (count - 1 - index)).coerceIn(0f, 3f) / 3
                    paint.alpha = (alpha * pop * fade).roundToInt()
                    if (paint.alpha == 0) continue
                    canvas.withRotation(degrees, x + advance / 2, y) {
                        if (pop < 1) scale(.45f + .55f * pop, .45f + .55f * pop, x + advance / 2, y)
                        drawTextRun(text, cluster.first, end, lineStart, lineEnd, x, y, rightToLeft, paint)
                    }
                }
                paint.alpha = alpha
            }
        }
        val fill = opacity(layer[TextInk.Fill], layer[TextField.FillOpacity])
        // Draw decoration from an isolated glyph mask so translucent fill stays translucent.
        fun shade(color: Int, radius: Float, dx: Float, dy: Float) {
            if (Color.alpha(color) == 0) return
            paint.color = Color.WHITE
            paint.setShadowLayer(radius.coerceAtLeast(.01f), dx, dy, color)
            val save = canvas.saveLayer(null, null)
            drawGlyphs()
            paint.clearShadowLayer()
            paint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
            drawGlyphs()
            paint.xfermode = null
            canvas.restoreToCount(save)
        }
        shade(opacity(layer[TextInk.Shadow], layer[TextField.ShadowOpacity]),
            px(TextField.ShadowRadius), px(TextField.ShadowX), px(TextField.ShadowY))
        shade(opacity(layer[TextInk.Glow], layer[TextField.GlowOpacity]), px(TextField.GlowRadius), 0f, 0f)
        if (stroke > 0f) {
            paint.color = layer[TextInk.Stroke]
            paint.strokeWidth = 2f * stroke
            paint.style = Paint.Style.STROKE
            drawGlyphs()
            paint.style = Paint.Style.FILL
        }
        paint.color = fill
        if (layer.gradient) {
            val angle = layer[TextField.GradientAngle] * PI.toFloat() / 180f
            val x = cos(angle)
            val y = -sin(angle)
            val extent = (abs(x) * inkWidth + abs(y) * inkHeight) / 2
            val centerX = margin + inkWidth / 2 - paintX
            val centerY = inkHeight / 2
            val alpha = layer[TextField.FillOpacity]
            paint.color = Color.WHITE
            paint.shader = LinearGradient(centerX - x * extent, centerY - y * extent,
                centerX + x * extent, centerY + y * extent, opacity(layer[TextInk.GradientStart], alpha),
                opacity(layer[TextInk.GradientEnd], alpha), Shader.TileMode.CLAMP)
        }
        drawGlyphs()
        return TextArtwork(bitmap, fullWidth, fullHeight, pivot)
    } catch (error: Exception) {
        bitmap.recycle()
        throw error
    }
}

private fun opacity(color: Int, opacity: Float) =
    color and 0x00FFFFFF or ((Color.alpha(color) * opacity).roundToInt().coerceIn(0, 255) shl 24)

private fun characterBoundaries(text: String): List<IntRange> {
    val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
    return buildList {
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            if (text[start] != '\n' && text[start] != '\r') add(start until end)
            start = end
            end = iterator.next()
        }
    }
}


internal enum class TextCanvasAlignment(val label: Int) {
    Left(R.string.ui_left),
    Center(R.string.title_center),
    Right(R.string.ui_right),
    Top(R.string.title_top),
    Middle(R.string.camera_depth_middle),
    Bottom(R.string.title_bottom);

    fun adjustment(bounds: RectF) = when (this) {
        Left -> TextField.X to -bounds.left
        Center -> TextField.X to (.5f - bounds.centerX())
        Right -> TextField.X to (1f - bounds.right)
        Top -> TextField.Y to -bounds.top
        Middle -> TextField.Y to (.5f - bounds.centerY())
        Bottom -> TextField.Y to (1f - bounds.bottom)
    }
}

internal fun textCanvasBounds(layer: TextLayer, fonts: TextFontLibrary, width: Int, height: Int): RectF {
    val art = makeTextArtwork(TextArtworkStyle.from(layer, TextPose()), fonts, width, height, 64, unit = 1f)
    art.bitmap.recycle()
    val bounds = RectF(art.pivotFrame)
    if (layer[TextField.BackgroundOpacity] > 0f) bounds.inset(-layer[TextField.Padding], -layer[TextField.Padding])
    val pivot = art.pivotFrame
    bounds.offset(-pivot.left - pivot.width() * layer[TextField.PivotX],
        -pivot.top - pivot.height() * layer[TextField.PivotY])
    val matrix = android.graphics.Matrix().apply {
        setScale(layer[TextField.Scale] * layer[TextField.ScaleX], layer[TextField.Scale] * layer[TextField.ScaleY])
        postRotate(layer[TextField.Rotation])
        postScale(1f / width, 1f / height)
        postTranslate(layer[TextField.X], layer[TextField.Y])
    }
    matrix.mapRect(bounds)
    return bounds
}
