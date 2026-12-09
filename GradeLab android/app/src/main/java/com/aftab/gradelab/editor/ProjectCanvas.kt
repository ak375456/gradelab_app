package com.aftab.gradelab.editor

import kotlin.math.roundToLong

internal const val CanvasBlack = -0x1000000

internal data class ProjectCanvas(
    val size: ExportDimensions? = null,
    val frameRate: ExportFrameRate = ExportFrameRate.Canvas,
    val background: Int = CanvasBlack,
    val exportFollowsCanvas: Boolean = true,
) {
    fun resolve(source: VideoAsset): VideoAsset {
        val fps = frameRate.fps
        return source.copy(
            width = size?.width ?: source.width,
            height = size?.height ?: source.height,
            frameMs = fps?.let { (1000.0 / it).roundToLong() } ?: source.frameMs,
            nominalFrameRate = fps ?: source.nominalFrameRate,
        )
    }

    fun matchesPreview(other: ProjectCanvas): Boolean =
        size == other.size && frameRate == other.frameRate && background == other.background

    fun needsBackgroundClock(timeline: VideoTimeline): Boolean =
        background != CanvasBlack && (timeline.mainTrack.hidden || timeline.hasMainGaps || timeline.footageDurationMs < timeline.durationMs)
}

internal val CanvasDimensionRange = 64..4096

internal fun canvasDimensions(width: Int, height: Int): ExportDimensions? =
    ExportDimensions(width, height).takeIf {
        width in CanvasDimensionRange && height in CanvasDimensionRange && width % 2 == 0 && height % 2 == 0
    }

internal fun canvasRgb(argb: Int) = FloatArray(3) { index -> ((argb shr (16 - index * 8)) and 255) / 255f }
