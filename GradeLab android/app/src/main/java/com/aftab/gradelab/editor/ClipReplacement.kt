package com.aftab.gradelab.editor

import android.net.Uri
import kotlin.math.roundToLong

internal enum class ReplacementTiming { KeepDuration, UseFullClip }

internal data class ReplacementSource(val asset: VideoAsset, val uri: Uri, val staged: Boolean = false)

internal data class ClipReplacementDraft(
    val projectId: String, val clipId: String, val original: VideoClip, val name: String, val kind: TimelineMedia,
    val source: ReplacementSource? = null, val importing: Boolean = false, val applying: Boolean = false,
    val error: Int? = null,
) {
    val busy get() = importing || applying
}

internal data class ClipReplacementPlan(
    val timeline: VideoTimeline, val clip: VideoClip, val durationChange: Long,
    val holdsLastFrame: Boolean, val removedTransitions: Int,
)

internal sealed interface ReplacementEdit {
    data class Ready(val plan: ClipReplacementPlan) : ReplacementEdit
    data object Locked : ReplacementEdit
    data object Overlap : ReplacementEdit
    data object Invalid : ReplacementEdit
}

internal fun TimelineMedia.acceptsReplacement(asset: VideoAsset): Boolean = when (this) {
    TimelineMedia.Footage, TimelineMedia.Overlay -> asset.type == TimelineMedia.Footage || asset.type == TimelineMedia.Overlay
    TimelineMedia.Image -> asset.type == TimelineMedia.Image
    TimelineMedia.Audio -> asset.type == TimelineMedia.Audio && asset.hasAudio
    else -> false
}

internal fun VideoTimeline.prepareReplacement(
    id: String, asset: VideoAsset, timing: ReplacementTiming, sourceStart: Long, useAudio: Boolean,
    finalFrame: Long? = null,
): ReplacementEdit {
    val (row, placed) = findClip(id) ?: return ReplacementEdit.Invalid
    if (!canEditClip(id)) return ReplacementEdit.Locked
    if (!row.kind.acceptsReplacement(asset) || asset.durationMs <= 0L) return ReplacementEdit.Invalid
    val old = placed.clip
    val still = asset.type == TimelineMedia.Image
    val keep = timing == ReplacementTiming.KeepDuration || still
    val start = if (keep && !still) sourceStart.coerceIn(0L, (asset.durationMs - asset.frameMs.coerceAtLeast(1)).coerceAtLeast(0))
        else 0L
    val available = asset.durationMs - start
    val length = when {
        still -> old.durationMs
        keep -> minOf(old.sourceDurationMs, available)
        else -> available
    }
    fun remap(time: Long, nextLength: Long = length): Long {
        val fraction = (time - old.startMs).toDouble() / old.sourceDurationMs
        return start + (fraction * nextLength).roundToLong()
    }
    val sourceGrade = old.grade.copy(
        cutout = old.grade.cutout?.takeIf { it.mode == CutoutMode.Chroma }?.copy(analysis = null, strokes = emptyList()),
        relight = old.grade.relight.copy(analysis = null),
        localMask = old.grade.localMask?.copy(motion = MaskMotion()),
        masks = old.grade.masks.map { it.copy(mask = it.mask.copy(motion = MaskMotion())) },
    )
    var next = old.copy(
        assetId = asset.id, startMs = start, endMs = start + length, grade = sourceGrade,
        freezeSourceMs = null, retimedPicture = null, stabilization = null,
        speed = if (still) NormalClipSpeed else old.speed,
        speedPoints = if (still) emptyList() else old.speedPoints
            .map { it.copy(sourceMs = remap(it.sourceMs).coerceIn(0L, asset.durationMs)) }.distinctBy(SpeedPoint::sourceMs),
        inlineFreezes = if (still) emptyList() else old.visibleFreezes().mapNotNull { freeze ->
            val inMs = remap(freeze.sourceMs).coerceIn(start, start + length)
            val outMs = remap(freeze.endMs).coerceIn(inMs, start + length)
            if (outMs == inMs) null else freeze.copy(sourceMs = inMs, widthMs = minOf(outMs - inMs, 1_000L))
        },
        reversed = !still && row.kind != TimelineMedia.Audio && old.reversed,
        opticalFlow = !still && old.opticalFlow, frameBlending = !still && old.frameBlending,
        audioOnly = row.kind == TimelineMedia.Audio,
        audioSeparated = !useAudio && row.kind != TimelineMedia.Audio,
        retimedAudio = when {
            row.kind == TimelineMedia.Audio && !useAudio -> RetimedAudio.Mute
            useAudio && old.retimedAudio == RetimedAudio.Mute -> RetimedAudio.PreservePitch
            else -> old.retimedAudio
        },
    )
    val holds = keep && next.durationMs < old.durationMs
    if (holds) {
        val estimated = if (next.reversed) start else next.endMs - minOf(asset.frameMs.coerceAtLeast(1), length)
        val at = finalFrame?.takeUnless { next.reversed }?.coerceIn(start, next.endMs - 1) ?: estimated
        val width = (if (next.reversed) minOf(asset.frameMs.coerceAtLeast(1), length) else next.endMs - at)
            .coerceAtMost(1_000L)
        val retained = next.visibleFreezes().filterNot { at < it.endMs && at + width > it.sourceMs }.take(31)
        val base = next.copy(inlineFreezes = retained)
        val inOffset = base.timelineOffsetAt(at - start)
        val outOffset = base.timelineOffsetAt(at + width - start)
        var duration = (old.durationMs - base.durationMs + kotlin.math.abs(outOffset - inOffset)).coerceAtLeast(1)
        for (attempt in 0 until 4) {
            next = base.copy(inlineFreezes = (retained + InlineFreeze(at, width, duration, replacementHold = true))
                .sortedBy(InlineFreeze::sourceMs))
            val correction = old.durationMs - next.durationMs
            if (correction == 0L) break
            duration = (duration + correction).coerceAtLeast(1)
        }
    }
    if (keep && next.durationMs != old.durationMs) return ReplacementEdit.Invalid

    val replacement = next
    // Remap authored animation by its position in the visible clip, even when the source is reversed or held.
    fun animationTime(sourceMs: Long): Long {
        val fraction = old.timelineOffsetAt(sourceMs.coerceIn(old.startMs, old.endMs) - old.startMs).toDouble() / old.durationMs
        return replacement.sourceTimeAt((fraction * replacement.durationMs).roundToLong())
    }
    next = next.copy(
        animation = GradeAnimation(old.animation.tracks.mapValues { (_, frames) ->
            frames.map { it.copy(sourceMs = animationTime(it.sourceMs)) }.sortedBy(GradeKeyframe::sourceMs)
                .distinctBy(GradeKeyframe::sourceMs)
        }),
        title = old.title?.let { title ->
            val a = remap(title.startMs).coerceIn(start, next.endMs)
            val b = remap(title.endMs).coerceIn(a, next.endMs)
            if (a < b) title.copy(startMs = a, endMs = b) else null
        },
    )

    val change = next.durationMs - old.durationMs
    val boundary = placed.endMs
    val mainRipple = row.id == MainTrackId
    val updated = mapClip(id) { next }
    if (change != 0L && !preservesLockedFootage(updated)) return ReplacementEdit.Locked
    val shifted = updated.layers.map { layer ->
        if (layer.id != row.id && (!mainRipple || layer.kind == TimelineMedia.Audio)) return@map layer
        val movingIds = if (change == 0L) emptySet() else layer.items.filter {
            it.clip.id != id && it.timeMs >= boundary
        }.mapTo(HashSet()) { it.clip.id }
        if (layer.items.any { it.clip.id in movingIds && (it.clip.locked || layer.settings.locked) }) {
            return ReplacementEdit.Locked
        }
        val items = layer.items.map { if (it.clip.id in movingIds) it.copy(timeMs = it.timeMs + change) else it }
        if (change != 0L && items.any { first ->
            (first.clip.id in movingIds || first.clip.id == id) && items.any { second ->
                first.clip.id != second.clip.id && !(first.clip.id in movingIds && second.clip.id in movingIds) &&
                    first.timeMs < second.endMs && second.timeMs < first.endMs
            }
        }) return ReplacementEdit.Overlap
        layer.copy(items = items.sortedBy(PlacedClip::timeMs))
    }
    val markers = if (mainRipple && change != 0L) markers.map {
        if (it.timeMs >= boundary) it.copy(timeMs = it.timeMs + change) else it
    }.sortedBy(TimelineMarker::timeMs) else markers
    val timeline = updated.copy(layers = shifted, markers = markers).reconcileTransitions().reconcileMattes()
    return ReplacementEdit.Ready(ClipReplacementPlan(timeline, next, change, holds, transitions.size - timeline.transitions.size))
}
