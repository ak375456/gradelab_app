package com.aftab.gradelab.editor

import kotlin.math.abs
import kotlin.math.roundToLong

internal enum class TimelineMedia { Footage, Overlay, Image, Audio, Text, Shape, Camera }

internal val TimelineMedia.isGraphic get() = this == TimelineMedia.Text || this == TimelineMedia.Shape
internal val TimelineMedia.isPicture get() = this == TimelineMedia.Footage || this == TimelineMedia.Overlay || this == TimelineMedia.Image
internal val TimelineMedia.isVisual get() = isPicture || isGraphic
internal enum class TrackHeight(val dp: Int) { Compact(64), Standard(78), Tall(106) }
internal enum class WaveformSize(val fraction: Float) { Off(0f), Small(.22f), Medium(.36f), Large(.48f) }
internal enum class LayerColor(val argb: Long) {
    Teal(0xFF47D1C9), Blue(0xFF62B5FF), Purple(0xFFBE9FF4), Pink(0xFFF38BB8), Amber(0xFFF2BF6E), Green(0xFF7ED9A1),
}

internal const val MainTrackId = "footage"

internal data class TrackSettings(
    val locked: Boolean = false,
    val hidden: Boolean = false,
    val muted: Boolean = false,
    val height: TrackHeight = TrackHeight.Standard,
    val waveform: WaveformSize = WaveformSize.Medium,
    val color: LayerColor = LayerColor.Teal,
    val name: String? = null,
) {
    val audioEnabled get() = !hidden && !muted

    companion object {
        fun defaults(kind: TimelineMedia) = TrackSettings(color = when (kind) {
            TimelineMedia.Footage -> LayerColor.Teal
            TimelineMedia.Overlay -> LayerColor.Blue
            TimelineMedia.Image -> LayerColor.Purple
            TimelineMedia.Audio -> LayerColor.Green
            TimelineMedia.Text -> LayerColor.Amber
            TimelineMedia.Shape -> LayerColor.Purple
            TimelineMedia.Camera -> LayerColor.Pink
        })
    }
}

internal data class PlacedClip(val clip: VideoClip, val timeMs: Long) {
    val endMs get() = timeMs + clip.durationMs
    fun contains(time: Long) = time in timeMs until endMs

    fun selectionTime(playheadMs: Long, fps: Double?): Long = when {
        contains(playheadMs) -> playheadMs
        // The out point itself belongs to the next clip. Use the last project frame inside this one.
        playheadMs == endMs -> if (fps == null) endMs - 1
            else steppedTimelineTime(endMs, 0, fps, endMs).coerceAtLeast(timeMs)
        else -> timeMs
    }
}

internal data class TimelineTrackLayer(
    val id: String,
    val kind: TimelineMedia,
    val settings: TrackSettings = TrackSettings.defaults(kind),
    val items: List<PlacedClip> = emptyList(),
) {
    val endMs get() = items.maxOfOrNull { it.endMs } ?: 0L
    val compactGraphic get() = kind.isGraphic && settings.height == TrackHeight.Compact
    val heightDp get() = if (compactGraphic) 48 else settings.height.dp

    // Items are sorted by start. Prefix ends also keep this valid for old projects with overlaps.
    private val prefixEnds by lazy {
        var end = 0L
        LongArray(items.size) { index ->
            end = maxOf(end, items[index].endMs)
            end
        }
    }

    fun visibleIndices(startMs: Double, endMs: Double): IntRange {
        val first = firstIndexWhere { prefixEnds[it] > startMs }
        val stop = firstIndexWhere { items[it].timeMs >= endMs }
        return first until stop
    }

    private inline fun firstIndexWhere(after: (Int) -> Boolean): Int {
        var low = 0
        var high = items.size
        while (low < high) {
            val mid = (low + high).ushr(1)
            if (after(mid)) high = mid else low = mid + 1
        }
        return low
    }
}

internal enum class MarkerColor(val argb: Long) {
    Yellow(0xFFF9C74F), Red(0xFFF26C69), Green(0xFF67D883), Blue(0xFF5CB6FF), Purple(0xFFC79CFF),
}

internal data class TimelineMarker(
    val id: String, val timeMs: Long, val name: String = "", val color: MarkerColor = MarkerColor.Yellow,
)

internal fun VideoTimeline.addMarker(id: String, timeMs: Long): VideoTimeline {
    val time = timeMs.coerceIn(0L, durationMs)
    if (markers.any { it.timeMs == time }) return this
    return copy(markers = (markers + TimelineMarker(id, time)).sortedBy(TimelineMarker::timeMs))
}

internal fun VideoTimeline.setMarkerColor(id: String, color: MarkerColor): VideoTimeline =
    copy(markers = markers.map { if (it.id == id) it.copy(color = color) else it })


internal data class LayerSelection(val track: TimelineTrackLayer, val item: PlacedClip)

internal data class SnapResult(val timeMs: Long, val targetMs: Long? = null)

/** Clip moves use a wide magnetic target. During a continuous scrub that
 * same distance can hide hundreds of milliseconds, especially near zero. */
internal fun snapScrub(proposedMs: Long, points: List<Long>, toleranceMs: Long, frameMs: Long): SnapResult =
    snapTimeline(proposedMs, 0, points, minOf(toleranceMs, frameMs.coerceIn(1L, 50L)))

/** Check both clip edges. Frame rounding is the fallback away from magnetic targets. */
internal fun snapTimeline(
    proposedMs: Long, lengthMs: Long, points: List<Long>, toleranceMs: Long, frameMs: Long = 1,
): SnapResult {
    val left = proposedMs.coerceAtLeast(0)
    val rounded = ((left + frameMs / 2) / frameMs) * frameMs
    if (toleranceMs <= 0) return SnapResult(rounded)
    var best = toleranceMs + 1
    var result = SnapResult(rounded)
    fun consider(aligned: Long, target: Long) {
        if (aligned < 0) return
        val distance = abs(aligned - left)
        if (distance < best) {
            best = distance
            result = SnapResult(aligned, target)
        }
    }
    for (target in points) {
        consider(target, target)
        if (lengthMs != 0L) consider(target - lengthMs, target)
    }
    return result
}

internal fun VideoTimeline.snapPoints(excluding: String? = null): List<Long> =
    listOf(0, durationMs) + markers.map { it.timeMs } + trackRows().flatMap { track ->
        track.items.filter { it.clip.id != excluding }.flatMap { item -> listOf(item.timeMs, item.endMs) }
    }

internal fun TimelineTrackLayer.accepts(clip: VideoClip, asset: VideoAsset): Boolean = when (kind) {
    TimelineMedia.Footage, TimelineMedia.Overlay -> (asset.type == TimelineMedia.Footage || clip.freezeSourceMs != null) && !clip.audioOnly
    TimelineMedia.Image -> asset.type == TimelineMedia.Image
    TimelineMedia.Text -> asset.type == TimelineMedia.Text && clip.textLayer != null
    TimelineMedia.Shape -> asset.type == TimelineMedia.Shape && clip.shapeLayer != null
    TimelineMedia.Camera -> asset.type == TimelineMedia.Camera && clip.sceneCamera != null
    TimelineMedia.Audio -> asset.hasAudio && (asset.type == TimelineMedia.Audio || clip.audioOnly)
}

/** Moving between layers keeps absolute placement. Existing contiguous main-track reorders still ripple. */
internal fun VideoTimeline.placeClip(
    clip: VideoClip, asset: VideoAsset, targetId: String, timeMs: Long, moving: Boolean,
): VideoTimeline {
    val from = if (moving) findClip(clip.id) ?: return this else null
    if (from != null && (from.track.settings.locked || from.item.clip.locked)) return this
    val target = trackRows().firstOrNull { it.id == targetId } ?: return this
    if (timeMs < 0 || target.settings.locked || !target.accepts(clip, asset)) return this

    val byPosition = targetId != MainTrackId || (from != null && from.track.id != MainTrackId) || hasMainGaps
    val others = target.items.filterNot { it.clip.id == clip.id }
    val sameTrack = from?.track?.id == targetId
    val placement = if (byPosition && sameTrack) {
        // Slide up to a neighboring edge when the requested slot is too small.
        val lower = others.lastOrNull { it.timeMs <= timeMs }?.endMs ?: 0L
        val upper = others.firstOrNull { it.timeMs > timeMs }?.timeMs?.minus(clip.durationMs) ?: Long.MAX_VALUE
        if (upper < lower) return this
        timeMs.coerceIn(lower, upper)
    } else timeMs
    val overlaps = others.any { placement < it.endMs && placement + clip.durationMs > it.timeMs }
    val ripple = !byPosition || (from == null && targetId == MainTrackId && overlaps)
    if (!ripple && overlaps) return this

    var updated = when (from?.track?.id) {
        MainTrackId -> if (targetId == MainTrackId) this
            else withMainPlacements(from.track.items.filterNot { it.clip.id == clip.id })
        null -> this
        else -> copy(layers = layers.map { row ->
            if (row.id == from.track.id) row.copy(items = row.items.filterNot { it.clip.id == clip.id }) else row
        })
    }
    if (targetId == MainTrackId) {
        updated = if (ripple) {
            val index = mainInsertionIndex(clip.id, timeMs)
            val order = updated.clips.filterNot { it.id == clip.id }.toMutableList().apply { add(index, clip) }
            updated.withMainOrder(order)
        } else updated.withMainPlacements(others + PlacedClip(clip, placement))
    } else {
        updated = updated.copy(layers = updated.layers.map {
            if (it.id != targetId) it else it.copy(items = (it.items + PlacedClip(clip, placement)).sortedBy(PlacedClip::timeMs))
        })
    }
    return updated.reconcileTransitions().takeIf { preservesLockedFootage(it) } ?: this
}

/** Commit track creation and the first item together, after source selection succeeds. */
internal fun VideoTimeline.insertImportedClip(
    clip: VideoClip, asset: VideoAsset, kind: TimelineMedia, timeMs: Long, trackId: String?, newId: String,
): VideoTimeline {
    if (kind == TimelineMedia.Footage) return placeClip(clip, asset, MainTrackId, timeMs, moving = false)
    val matching = layers.filter { it.kind == kind }
    val target = if (trackId != null) matching.firstOrNull { it.id == trackId }
        else if (kind == TimelineMedia.Audio) matching.firstOrNull { row ->
            !row.settings.locked && !row.settings.hidden && !row.settings.muted &&
                row.items.none { timeMs < it.endMs && timeMs + clip.durationMs > it.timeMs }
        } else if (kind.isGraphic) null
        else matching.firstOrNull { it.items.isEmpty() && !it.settings.locked && !it.settings.hidden }
    if (target != null) return placeClip(clip, asset, target.id, timeMs, moving = false)
    if (trackId != null) return this
    val added = copy(layers = layers + TimelineTrackLayer(newId, kind))
    val placed = added.placeClip(clip, asset, newId, timeMs, moving = false)
    return if (placed == added) this else placed
}

internal fun List<TimelineTrackLayer>.canMoveLayer(index: Int, direction: Int): Boolean =
    (direction == -1 || direction == 1) && getOrNull(index)?.settings?.locked == false &&
        getOrNull(index + direction)?.settings?.locked == false

internal fun VideoTimeline.moveLayer(id: String, direction: Int): VideoTimeline {
    val rows = trackRows().filter { it.items.isNotEmpty() }
    val index = rows.indexOfFirst { it.id == id }
    if (!rows.canMoveLayer(index, direction)) return this
    val order = rows.map { it.id }.toMutableList()
    java.util.Collections.swap(order, index, index + direction)
    return copy(layerOrder = order)
}

private val TimelineMedia.layerBand: Int
    get() = when (this) {
        TimelineMedia.Camera -> 0
        TimelineMedia.Text, TimelineMedia.Shape -> 1
        TimelineMedia.Overlay, TimelineMedia.Image -> 2
        TimelineMedia.Footage -> 3
        TimelineMedia.Audio -> 4
    }

internal val TimelineMedia.detachedLayerKind: TimelineMedia
    get() = if (this == TimelineMedia.Footage) TimelineMedia.Overlay else this

internal fun List<TimelineTrackLayer>.layerBoundary(kind: TimelineMedia, requested: Int): Int {
    val first = indexOfFirst { it.kind.layerBand >= kind.layerBand }.takeIf { it >= 0 } ?: size
    val end = indexOfFirst { it.kind.layerBand > kind.layerBand }.takeIf { it >= 0 } ?: size
    return requested.coerceIn(first, end)
}

internal fun VideoTimeline.moveClipToNewLayer(
    id: String, asset: VideoAsset, rowIndex: Int, timeMs: Long, newId: String,
): VideoTimeline {
    val (origin, item) = findClip(id) ?: return this
    if (!canEditClip(id) || timeMs < 0 || trackRows().any { it.id == newId }) return this
    val kind = origin.kind.detachedLayerKind
    val visible = trackRows().filter { it.items.isNotEmpty() }
    val boundary = if (layerOrder.isEmpty()) visible.layerBoundary(kind, rowIndex) else rowIndex.coerceIn(0, visible.size)
    val below = visible.getOrNull(boundary)?.takeIf { it.kind.layerBand == kind.layerBand }
    val last = visible.lastOrNull { it.kind.layerBand == kind.layerBand }
    val insertion = if (kind == TimelineMedia.Audio) {
        below?.let(layers::indexOf) ?: ((last?.let(layers::indexOf) ?: (layers.size - 1)) + 1)
    } else {
        below?.let { layers.indexOf(it) + 1 } ?: last?.let(layers::indexOf) ?: layers.size
    }
    val settings = if (origin.id != MainTrackId && origin.items.size == 1) origin.settings
        else TrackSettings.defaults(kind)
    val layer = TimelineTrackLayer(newId, kind, settings)
    val order = if (layerOrder.isEmpty()) emptyList() else visible.map { it.id }.toMutableList().apply { add(boundary, newId) }
    val draft = copy(layers = layers.toMutableList().apply { add(insertion, layer) }, layerOrder = order)
    val moved = draft.placeClip(item.clip, asset, newId, timeMs, moving = true)
    return if (moved === draft) this else moved.withoutEmptyTracks().reconcileTransitions()
}

internal fun VideoTimeline.mainInsertionIndex(excluding: String, timeMs: Long): Int {
    val items = trackRows().first { it.id == MainTrackId }.items.filter { it.clip.id != excluding }
    val index = items.indexOfFirst { timeMs < it.timeMs + it.clip.durationMs / 2 }
    return if (index < 0) items.size else index
}

internal fun VideoTimeline.withoutClip(id: String): VideoTimeline =
    withMainOrder(clips.filterNot { it.id == id }).copy(layers = layers.map {
        it.copy(items = it.items.filterNot { item -> item.clip.id == id })
    })

internal fun VideoTimeline.withoutEmptyTracks(): VideoTimeline {
    val populated = layers.filter { it.items.isNotEmpty() }
    val main = if (clips.isEmpty()) TrackSettings.defaults(TimelineMedia.Footage) else mainTrack
    val order = layerOrder.filter { id -> (id == MainTrackId && clips.isNotEmpty()) || populated.any { it.id == id } }
    return if (populated.size == layers.size && main == mainTrack && layerOrder == order) this
    else copy(layers = populated, mainTrack = main, layerOrder = order)
}

internal fun VideoTimeline.preservesLockedFootage(after: VideoTimeline): Boolean =
    clips.filter { it.locked }.all { before ->
        startOf(before.id) == after.startOf(before.id) && after.clips.any { it.id == before.id && it.durationMs == before.durationMs }
    }

internal const val TrackNameLimit = 60

internal fun trackName(value: String): String? =
    value.trim().replace(Regex("\\s+"), " ").take(TrackNameLimit).trimEnd().ifEmpty { null }

internal val FrameStepRange = 1..120

internal data class TimelinePreferences(
    val frameStep: Int = 1,
    val showClipNames: Boolean = true,
    val showClipDurations: Boolean = true,
    val durationFormat: DurationDisplayFormat = DurationDisplayFormat.Milliseconds,
    val showCanvasOutline: Boolean = false,
)

internal fun timelineFrameAt(ms: Long, fps: Double): Long =
    ((ms.coerceAtLeast(0) + .5) * fps / 1_000.0).toLong()

internal fun steppedTimelineTime(ms: Long, frames: Int, fps: Double, durationMs: Long): Long {
    val lastFrame = timelineFrameAt((durationMs - 1).coerceAtLeast(0), fps)
    val frame = (timelineFrameAt(ms, fps) + frames).coerceIn(0, lastFrame)
    return (exportFrameTimeUs(frame, fps) / 1_000.0).roundToLong().coerceIn(0, (durationMs - 1).coerceAtLeast(0))
}

internal data class TimelineGroupMove(val timeline: VideoTimeline, val deltaMs: Long)

/** Move selected clips in their current tracks, preserving offsets in absolute-time layers. */
internal fun VideoTimeline.moveClipGroup(ids: Set<String>, requestedDeltaMs: Long): TimelineGroupMove? {
    if (ids.isEmpty()) return null
    val selected = ids.map { findClip(it) ?: return null }
    if (selected.any { it.track.settings.locked || it.item.clip.locked }) return null
    val earliest = selected.minOf { it.item.timeMs }
    var delta = requestedDeltaMs.coerceAtLeast(-earliest)
    var updated = this
    val main = trackRows().first { it.id == MainTrackId }.items
    val moving = main.filter { it.clip.id in ids }
    if (moving.isNotEmpty() && hasMainGaps) {
        val remaining = main.filterNot { it.clip.id in ids }
        val shifted = moving.map { it.copy(timeMs = it.timeMs + delta) }
        if (shifted.any { item -> remaining.any { item.timeMs < it.endMs && item.endMs > it.timeMs } }) return null
        updated = withMainPlacements(remaining + shifted)
    } else if (moving.isNotEmpty()) {
        // The contiguous main track ripples, so only a contiguous block can retain all relative offsets.
        if (moving.last().endMs - moving.first().timeMs != moving.sumOf { it.clip.durationMs }) return null
        val remaining = main.filterNot { it.clip.id in ids }.map(PlacedClip::clip)
        val wanted = moving.first().timeMs + delta
        val boundaries = remaining.runningFold(0L) { time, clip -> time + clip.durationMs }
        val index = boundaries.indices.filter { boundaries[it] >= moving.first().timeMs - earliest }
            .minByOrNull { abs(boundaries[it] - wanted) } ?: return null
        delta = boundaries[index] - moving.first().timeMs
        updated = withMainOrder(remaining.take(index) + moving.map(PlacedClip::clip) + remaining.drop(index))
    }
    if (delta == 0L) return TimelineGroupMove(this, 0)
    val layers = layers.map { row ->
        if (row.items.none { it.clip.id in ids }) row else {
            val moved = row.items.filter { it.clip.id in ids }.map { it.copy(timeMs = it.timeMs + delta) }
            val fixed = row.items.filterNot { it.clip.id in ids }
            if (moved.any { item -> fixed.any { item.timeMs < it.endMs && item.endMs > it.timeMs } }) return null
            row.copy(items = (fixed + moved).sortedBy(PlacedClip::timeMs))
        }
    }
    val after = updated.copy(layers = layers).reconcileTransitions()
    return TimelineGroupMove(after, delta).takeIf { preservesLockedFootage(after) }
}

internal fun VideoTimeline.mapClip(id: String, transform: (VideoClip) -> VideoClip): VideoTimeline {
    if (clips.any { it.id == id }) return update(id, transform)
    return copy(layers = layers.map { layer ->
        layer.copy(items = layer.items.map { if (it.clip.id == id) it.copy(clip = transform(it.clip)) else it })
    })
}

internal fun VideoTimeline.trimPlaced(id: String, start: Long, end: Long, asset: VideoAsset): VideoTimeline {
    val selection = findClip(id) ?: return this
    val (track, item) = selection
    if (track.settings.locked || item.clip.locked || start < 0 || end > asset.durationMs || end - start < asset.frameMs) return this
    if (track.id == MainTrackId) return trim(id, start, end, asset).takeIf { preservesLockedFootage(it) } ?: this
    if (item.clip.retimedPicture?.contains(start, end) == false) return this
    val time = item.timeMs + item.clip.trimPlacementOffset(start, end)
    val trimmed = item.clip.copy(startMs = start, endMs = end)
    if (time < 0 || track.items.any { it.clip.id != id && time < it.endMs && time + trimmed.durationMs > it.timeMs }) return this
    return copy(layers = layers.map { layer ->
        if (layer.id != track.id) layer else layer.copy(items = layer.items.map {
            if (it.clip.id == id) PlacedClip(trimmed, time) else it
        }.sortedBy(PlacedClip::timeMs))
    })
}

internal fun VideoTimeline.editingPosition(timeMs: Long, selected: String?): ClipPosition? {
    val time = timeMs.coerceIn(0, (durationMs - 1).coerceAtLeast(0))
    val preferred = selected?.let(::findClip)?.item?.takeIf { it.contains(time) }
    fun active(row: TimelineTrackLayer) = if (row.settings.hidden) null else row.items.firstOrNull { it.contains(time) }
    val rows = trackRows()
    val item = preferred ?: rows.firstNotNullOfOrNull { row -> if (row.kind.isPicture || row.kind == TimelineMedia.Audio) active(row) else null }
        ?: rows.firstNotNullOfOrNull { row -> if (row.kind.isGraphic) active(row) else null } ?: return null
    return ClipPosition(item.clip, item.timeMs, time - item.timeMs)
}

internal fun VideoTimeline.canEditClip(id: String): Boolean =
    findClip(id)?.let { !it.track.settings.locked && !it.item.clip.locked } == true
