package com.aftab.gradelab.editor

import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlMatrixTransformation
import com.aftab.gradelab.R
import kotlin.math.roundToInt

internal enum class PreviewQuality(val label: Int, val longEdge: Int?) {
    Original(R.string.preview_quality_original, null),
    Medium(R.string.preview_quality_medium, 1920),
    Low(R.string.preview_quality_low, 960);

    fun playbackLimit(canvas: VideoAsset, timeline: VideoTimeline, assets: Map<String, VideoAsset>): Int? {
        val limit = longEdge ?: return null
        if (maxOf(canvas.width, canvas.height) > limit) return limit
        return limit.takeIf {
            timeline.trackRows().any { row ->
                !row.settings.hidden && row.kind != TimelineMedia.Audio && !row.kind.isGraphic &&
                    row.items.any { item -> assets[item.clip.assetId]?.let { maxOf(it.width, it.height) > limit } == true }
            }
        }
    }

    companion object {
        const val PreferenceKey = "preview_quality"

        fun restore(value: String?): PreviewQuality = entries.find { it.name == value } ?: Medium
    }
}

internal fun previewDimensions(width: Int, height: Int, longEdge: Int?): ExportDimensions {
    val edge = maxOf(width, height)
    if (longEdge == null || edge <= longEdge) return ExportDimensions(width, height)
    val scale = longEdge.toDouble() / edge
    return ExportDimensions((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
}

@UnstableApi
internal class PreviewResolutionEffect(private val longEdge: Int) : GlMatrixTransformation {
    private val identity = ClipPlacement.Identity.glMatrix()

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        val reduced = previewDimensions(inputWidth, inputHeight, longEdge)
        return Size(reduced.width, reduced.height)
    }

    override fun getGlMatrixArray(presentationTimeUs: Long): FloatArray = identity

    fun preservingPrecision(): GlEffect = GlEffect { context, _ -> toGlShaderProgram(context, true) }
}
