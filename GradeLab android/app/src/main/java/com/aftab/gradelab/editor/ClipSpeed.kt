package com.aftab.gradelab.editor

import kotlin.math.roundToLong

internal const val NormalClipSpeed = 1_000
internal val ClipSpeedRange = 62..16_000

// Existing projects store thousandths. Reserve the previously invalid 62 for exactly 1/16.
internal val Int.clipRate: Double get() = if (this == ClipSpeedRange.first) 1.0 / 16 else this / 1_000.0
internal fun encodedSpeed(rate: Double) = if (rate <= 1.0 / 16) ClipSpeedRange.first
    else (rate * 1_000).roundToLong().coerceIn(63L, 16_000L).toInt()
internal const val DefaultFreezeMs = 2_000L
internal val FreezeDurationRange = 250L..10_000L

internal fun clipPlaybackDuration(sourceMs: Long, speed: Int): Long =
    (sourceMs / speed.clipRate).roundToLong().coerceAtLeast(1)

internal fun VideoClip.withConstantSpeed(speed: Int): VideoClip =
    copy(speed = speed.coerceIn(ClipSpeedRange), speedPoints = emptyList())

internal fun VideoTimeline.changeClipTiming(id: String, replacement: VideoClip): VideoTimeline {
    val selected = findClip(id) ?: return this
    if (selected.track.settings.hidden || !canEditClip(id) || selected.item.clip == replacement) return this
    return replaceTimedClip(selected, listOf(replacement))
}

internal fun VideoTimeline.resizeFreeze(id: String, durationMs: Long): VideoTimeline {
    val selected = findClip(id) ?: return this
    val clip = selected.item.clip
    if (clip.freezeSourceMs == null || !canEditClip(id) || selected.track.settings.hidden) return this
    val end = (clip.startMs + durationMs.coerceIn(FreezeDurationRange)).coerceAtMost(FreezeDurationRange.last)
    if (end <= clip.startMs) return this
    return replaceTimedClip(selected, listOf(clip.copy(endMs = end)))
}

internal fun VideoTimeline.insertFreeze(
    id: String, freeze: VideoClip, newRightId: String, sourceFrameMs: Long,
): VideoTimeline {
    val selected = findClip(id) ?: return this
    val clip = selected.item.clip
    if (freeze.freezeSourceMs == null || !canEditClip(id) || selected.track.settings.hidden) return this
    val frame = freeze.freezeSourceMs.coerceIn(clip.startMs, clip.endMs - 1)
    val before = if (clip.reversed) clip.endMs - frame else frame - clip.startMs
    val after = clip.sourceDurationMs - before
    val pieces = when {
        before < sourceFrameMs && before <= after -> listOf(freeze, clip)
        after < sourceFrameMs -> listOf(clip, freeze)
        else -> clip.splitAtSource(frame, newRightId).let { (left, right) -> listOf(left, freeze, right) }
    }
    return replaceTimedClip(selected, pieces)
}

/** Main video ripples while overlays continue to use absolute placement. */
private fun VideoTimeline.replaceTimedClip(selection: LayerSelection, replacement: List<VideoClip>): VideoTimeline {
    val (track, item) = selection
    val id = item.clip.id
    val cuts = transitions.map { cut ->
        cut.copy(
            outgoingId = if (cut.outgoingId == id) replacement.last().id else cut.outgoingId,
            incomingId = if (cut.incomingId == id) replacement.first().id else cut.incomingId,
        )
    }
    val changed = if (track.id == MainTrackId) {
        val gap = mainGapsMs[id]
        val gaps = if (gap != null && replacement.first().id != id) {
            mainGapsMs - id + (replacement.first().id to gap)
        } else mainGapsMs
        copy(clips = clips.flatMap { if (it.id == id) replacement else listOf(it) }, transitions = cuts, mainGapsMs = gaps)
    } else {
        var time = item.timeMs
        val placed = replacement.map { clip -> PlacedClip(clip, time).also { time = it.endMs } }
        if (track.items.any { it.clip.id != id && it.timeMs < time && it.endMs > item.timeMs }) return this
        copy(layers = layers.map { row ->
            if (row.id != track.id) row else row.copy(items = row.items.flatMap {
                if (it.clip.id == id) placed else listOf(it)
            })
        }, transitions = cuts)
    }
    return changed.reconcileTransitions().takeIf { preservesLockedFootage(it) } ?: this
}
