package com.aftab.gradelab.editor

import kotlin.math.abs

internal data class TransitionCut(val trackId: String, val outgoing: PlacedClip, val incoming: PlacedClip) {
    val timeMs get() = incoming.timeMs
    val outgoingId get() = outgoing.clip.id
    val incomingId get() = incoming.clip.id
}

internal data class TransitionSpan(val cut: TransitionCut, val transition: ClipTransition, val half: Long) {
    val startMs get() = cut.timeMs - half
    val endMs get() = cut.timeMs + half

    fun progress(timeUs: Long): Float? =
        if (timeUs < startMs * 1_000L || timeUs >= endMs * 1_000L) null
        else (timeUs - startMs * 1_000L).toFloat() / (2_000L * half)
}

internal fun TimelineTrackLayer.transitionCuts(): List<TransitionCut> {
    if (kind != TimelineMedia.Footage && kind != TimelineMedia.Overlay) return emptyList()
    return items.zipWithNext().mapNotNull { (outgoing, incoming) ->
        if (outgoing.endMs != incoming.timeMs || outgoing.clip.audioOnly || incoming.clip.audioOnly) null
        else TransitionCut(id, outgoing, incoming)
    }
}

internal fun VideoTimeline.transitionCut(outgoingId: String, incomingId: String? = null): TransitionCut? =
    findClip(outgoingId)?.track?.transitionCuts()?.firstOrNull {
        it.outgoingId == outgoingId && (incomingId == null || it.incomingId == incomingId)
    }

internal fun VideoTimeline.canEditTransition(cut: TransitionCut): Boolean {
    val row = findClip(cut.outgoingId)?.track ?: return false
    return !row.settings.hidden && !row.settings.locked && !cut.outgoing.clip.locked && !cut.incoming.clip.locked
}

internal fun VideoTimeline.transitionSpans(row: TimelineTrackLayer): List<TransitionSpan> {
    if (row.settings.hidden) return emptyList()
    var previousEnd = 0L
    return row.transitionCuts().mapNotNull { cut ->
        val transition = transitionAfter(cut.outgoingId)?.takeIf { it.incomingId == cut.incomingId && it.centered }
            ?: return@mapNotNull null
        val half = minOf(transition.durationMs / 2, cut.outgoing.clip.durationMs, cut.incoming.clip.durationMs,
            (cut.timeMs - previousEnd).coerceAtLeast(0))
        if (half <= 0) return@mapNotNull null
        TransitionSpan(cut, transition, half).also { previousEnd = it.endMs }
    }
}

internal fun VideoTimeline.hasCenteredTransitions(): Boolean =
    transitions.any(ClipTransition::centered) && trackRows().any { transitionSpans(it).isNotEmpty() }

internal fun VideoTimeline.transitionAt(timeMs: Long, frameMs: Long, preferredTrack: String?): TransitionCut? {
    return trackRows().filterNot { it.settings.hidden }.flatMap { row ->
        val spans = transitionSpans(row).associateBy { it.cut.outgoingId }
        row.transitionCuts().filter { cut ->
            val transition = transitionAfter(cut.outgoingId)
            val span = spans[cut.outgoingId]
            val legacyHalf = transition?.takeIf { !it.centered }
                ?.spanOnEachClip(cut.outgoing.clip, cut.incoming.clip) ?: 0
            (span?.progress(timeMs * 1_000) != null) || abs(cut.timeMs - timeMs) <= maxOf(frameMs * 2, legacyHalf)
        }
    }.minWithOrNull(compareBy<TransitionCut> { abs(it.timeMs - timeMs) }.thenBy {
        when (it.trackId) {
            preferredTrack -> 0
            MainTrackId -> 1
            else -> 2
        }
    })
}

internal fun VideoTimeline.transitionDurationLimits(cut: TransitionCut, frameMs: Long): LongRange? {
    val quantum = 2L * frameMs.coerceAtLeast(1)
    val smallest = ((ClipTransition.MinDuration + quantum - 1) / quantum) * quantum
    val row = findClip(cut.outgoingId)?.track ?: return null
    var half = minOf(cut.outgoing.clip.durationMs, cut.incoming.clip.durationMs, ClipTransition.MaxDuration / 2)
    for (neighbor in transitionSpans(row)) {
        if (neighbor.cut.incomingId == cut.outgoingId) half = minOf(half, cut.timeMs - neighbor.endMs)
        if (neighbor.cut.outgoingId == cut.incomingId) half = minOf(half, neighbor.startMs - cut.timeMs)
    }
    val maximum = 2L * half / quantum * quantum
    return if (smallest <= maximum) smallest..maximum else null
}

internal fun snapTransitionDuration(durationMs: Long, limits: LongRange, frameMs: Long): Long {
    val quantum = 2L * frameMs.coerceAtLeast(1)
    val duration = durationMs.coerceIn(limits)
    return ((duration + quantum / 2) / quantum * quantum).coerceIn(limits)
}

internal fun VideoTimeline.splitForTransition(id: String, requestedMs: Long, rightId: String, frameMs: Long): VideoTimeline {
    val location = findClip(id) ?: return this
    val (row, item) = location
    if (row.settings.hidden || !canEditClip(id) ||
        (row.kind != TimelineMedia.Footage && row.kind != TimelineMedia.Overlay)) return this
    val timeMs = ((requestedMs + frameMs / 2) / frameMs) * frameMs
    if (!item.contains(timeMs)) return this
    val clip = item.clip
    val sourceMs = clip.sourceBoundaryAt(timeMs - item.timeMs)
    if (sourceMs - clip.startMs < frameMs || clip.endMs - sourceMs < frameMs) return this
    if (row.id == MainTrackId) return split(timeMs, rightId, frameMs)
    val (leftClip, rightClip) = clip.splitAtSource(sourceMs, rightId)
    val left = item.copy(clip = leftClip)
    val right = PlacedClip(rightClip, left.endMs)
    if (row.items.any { it.clip.id != id && it.timeMs < right.endMs && it.endMs > item.timeMs }) return this
    return copy(layers = layers.map { layer ->
        if (row.id != layer.id) layer else layer.copy(items = layer.items.flatMap {
            if (it.clip.id == id) listOf(left, right) else listOf(it)
        })
    }, transitions = transitions.map { if (it.outgoingId == id) it.copy(outgoingId = rightId) else it })
}

internal fun VideoTimeline.reconcileTransitions(): VideoTimeline {
    val valid = transitions.filter { transitionCut(it.outgoingId, it.incomingId) != null }
    return if (valid == transitions) this else copy(transitions = valid)
}

// A split in one video need not flush the decoder or rebuild its shaders at
// the cut. Only use this for an unbroken, normal-speed strip with one effect
// chain. Independent sources and clips needing extra passes keep their items.
internal fun TimelineTrackLayer.continuousTransitionClip(
    spans: List<TransitionSpan>, assets: Map<String, VideoAsset>, durationMs: Long,
): VideoClip? {
    if (items.size < 2 || spans.size != items.size - 1 || settings.hidden ||
        items.first().timeMs != 0L || items.last().endMs != durationMs) return null
    val first = items.first().clip
    val source = assets[first.assetId] ?: return null
    if (source.type != TimelineMedia.Footage || source.appleLog != null || source.videoColor.isHdr) return null
    var next = first.startMs
    for ((clip, time) in items) {
        if (clip.assetId != source.id || clip.startMs != next || time != next - first.startMs ||
            clip.speed != NormalClipSpeed || clip.reversed || clip.usesTimeMap || clip.retimedPicture != null ||
            clip.freezeSourceMs != null || clip.title != null || clip.stabilization != null || clip.reframe != null ||
            clip.layerMask != null || clip.trackMatte != null || clip.mayUseTemporalNoise()) return null
        next = clip.endMs
    }
    return first.copy(endMs = next)
}

/** A visual transition within an unbroken stretch of source audio needs just one decoder item. */
internal fun transitionAudioRuns(
    row: TimelineTrackLayer, spans: List<TransitionSpan>, assets: Map<String, VideoAsset>,
): List<List<PlacedClip>> {
    val next = spans.associate { it.cut.outgoingId to it.cut.incomingId }
    val runs = mutableListOf<MutableList<PlacedClip>>()
    for (item in row.items) {
        val run = runs.lastOrNull()
        val previous = run?.last()
        val clip = item.clip
        if (run != null && previous != null && next[previous.clip.id] == clip.id &&
            previous.endMs == item.timeMs && previous.clip.assetId == clip.assetId &&
            previous.clip.endMs == clip.startMs && previous.clip.speed == clip.speed &&
            !previous.clip.usesTimeMap && !clip.usesTimeMap && previous.clip.retimedAudio == clip.retimedAudio &&
            previous.clip.hasSourceAudio(assets.getValue(clip.assetId)) && clip.hasSourceAudio(assets.getValue(clip.assetId)) &&
            clipPlaybackDuration(clip.endMs - run.first().clip.startMs, clip.speed) == item.endMs - run.first().timeMs) {
            run += item
        } else {
            runs += mutableListOf(item)
        }
    }
    return runs
}
