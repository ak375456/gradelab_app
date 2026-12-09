package com.aftab.gradelab.editor

import kotlin.math.abs

internal data class GraphicPositionFields(
    val x: NumericAnimationProperty, val y: NumericAnimationProperty, val units: Float = 1f, val origin: Float = 0f,
) {
    fun center(item: PlacedClip, timeMs: Long): MaskUv {
        val clip = item.clip
        val time = clip.sourceTimeAt(timeMs - item.timeMs)
        fun at(field: NumericAnimationProperty) =
            origin + (clip.animation.value(field, time) ?: field.baseValue(clip)) / units
        return MaskUv(at(x), at(y))
    }

    fun track(item: PlacedClip, sourceId: String, anchorMs: Long, positions: List<Pair<Long, MaskUv>>): VideoClip {
        val clip = item.clip
        val origin = center(item, anchorMs)
        val points = positions.map { (time, delta) ->
            clip.sourceTimeAt(time - item.timeMs) to origin + delta
        }.distinctBy { it.first }.sortedBy { it.first }
        if (points.size < 2) return clip
        fun frames(field: NumericAnimationProperty, value: (MaskUv) -> Float) = points.map { (time, position) ->
            GradeKeyframe(time, AnimationValue.Number(field.normalized((value(position) - this.origin) * units)))
        }
        return clip.copy(
            animation = clip.animation.copy(tracks = clip.animation.tracks +
                (x to frames(x, MaskUv::x)) + (y to frames(y, MaskUv::y))),
            graphicTrackingSourceId = sourceId,
        )
    }

    fun offset(clip: VideoClip, delta: MaskUv): VideoClip {
        fun translated(field: NumericAnimationProperty, by: Float) = clip.animation.frames(field).map { frame ->
            val value = (frame.value as AnimationValue.Number).value
            frame.copy(value = AnimationValue.Number(field.normalized(value + by * units)))
        }
        return clip.copy(animation = clip.animation.copy(tracks = clip.animation.tracks +
            (x to translated(x, delta.x)) + (y to translated(y, delta.y))))
    }
}

internal fun LayerSelection.graphicPositionFields(): GraphicPositionFields? = when (track.kind) {
    TimelineMedia.Text -> GraphicPositionFields(TextField.X, TextField.Y).takeIf { item.clip.textLayer != null }
    TimelineMedia.Shape -> GraphicPositionFields(ShapeField.X, ShapeField.Y).takeIf { item.clip.shapeLayer != null }
    TimelineMedia.Image -> GraphicPositionFields(FramingControl.Horizontal, FramingControl.Vertical, units = 100f, origin = .5f)
    else -> null
}

internal fun VideoTimeline.graphicTrackingTargets(sourceId: String, timeMs: Long): List<LayerSelection> {
    val source = findClip(sourceId) ?: return emptyList()
    if (!canEditClip(sourceId) || source.track.settings.hidden || !source.item.contains(timeMs) || source.item.clip.audioOnly ||
        source.track.kind !in setOf(TimelineMedia.Footage, TimelineMedia.Overlay) || source.item.clip.freezeSourceMs != null) return emptyList()
    return trackRows().takeWhile { it.id != source.track.id }.filter { !it.settings.hidden && !it.settings.locked }
        .flatMap { row ->
            row.items.filter { it.contains(timeMs) && !it.clip.locked }.mapNotNull { item ->
                val selection = LayerSelection(row, item)
                val fields = selection.graphicPositionFields() ?: return@mapNotNull null
                val clip = item.clip
                val hasPosition = clip.animation.frames(fields.x).isNotEmpty() || clip.animation.frames(fields.y).isNotEmpty()
                selection.takeIf { !hasPosition || clip.graphicTrackingSourceId == sourceId }
            }
        }
}

internal fun graphicTrackingWindows(source: PlacedClip, target: PlacedClip, anchorMs: Long, frameMs: Long): List<TrackWindow> {
    val start = maxOf(source.timeMs, target.timeMs)
    val end = minOf(source.endMs, target.endMs) - 1
    if (anchorMs !in start..end) return emptyList()
    val first = source.clip.sourceTimeAt(start - source.timeMs)
    val last = source.clip.sourceTimeAt(end - source.timeMs)
    val anchor = source.clip.sourceTimeAt(anchorMs - source.timeMs)
    val step = maxOf(90L, frameMs * 2, abs(last - first) / (GradeAnimation.MaxFrames - 8) + 1)
    return listOf(first, last).distinct().filter { abs(anchor - it) >= frameMs }.map { TrackWindow(anchor, it, step) }
}

internal fun GraphicPositionFields.hasTrackingFor(clip: VideoClip, sourceId: String) =
    clip.graphicTrackingSourceId == sourceId && clip.animation.frames(x).size > 1 && clip.animation.frames(y).size > 1

internal fun VideoClip.trackedPicturePlacement(localMs: Long, sourceAspect: Float, canvasAspect: Float): ClipPlacement {
    val framing = picturePlacement(localMs, sourceAspect, canvasAspect)
    val motion = stabilization?.takeIf { it.enabled && it.covers(this) }?.at(sourceTimeAt(localMs))
    return if (motion == null) framing else framing.relightPlacement(motion, sourceAspect)
}

internal fun graphicTrackSamples(
    source: PlacedClip, target: PlacedClip, anchorMs: Long, point: MaskUv,
    sourceAspect: Float, canvasAspect: Float, samples: List<MaskMotionPoint>,
): List<Pair<Long, MaskUv>> {
    val video = source.clip
    val anchorSource = video.sourceTimeAt(anchorMs - source.timeMs)
    val origin = video.trackedPicturePlacement(anchorMs - source.timeMs, sourceAspect, canvasAspect).toCanvas(point)
    return samples.distinctBy(MaskMotionPoint::sourceMs).mapNotNull { sample ->
        val time = if (sample.sourceMs == anchorSource) anchorMs else source.timeMs +
            video.timelineOffsetAt(sample.sourceMs - video.startMs).coerceIn(0, video.durationMs - 1)
        if (!target.contains(time)) return@mapNotNull null
        val placement = video.trackedPicturePlacement(time - source.timeMs, sourceAspect, canvasAspect)
        time to (placement.toCanvas(point + sample.offset) - origin)
    }
}
