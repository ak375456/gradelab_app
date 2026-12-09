package com.aftab.gradelab.editor

import androidx.media3.common.C
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi

internal data class TransitionVideoSource(
    val item: PlacedClip,
    val startMs: Long = item.timeMs,
    val endMs: Long = item.endMs,
    val sourceStartMs: Long = item.clip.startMs,
    val sourceEndMs: Long = item.clip.endMs,
    val lead: SourceSpeed? = null,
    val tail: SourceSpeed? = null,
    val middleRate: Float = item.clip.playbackRate.toFloat(),
    val retimedEdgeMs: Long? = null,
) {
    fun contains(timeMs: Long) = timeMs in startMs until endMs

    @UnstableApi
    fun speed(): SpeedProvider {
        retimedEdgeMs?.let { edge ->
            return item.clip.timing.speedProvider(item.clip.retimedPicture?.scale ?: 1,
                item.timeMs - startMs, endMs - item.endMs, edge)
        }
        if (lead == null && tail == null) return constantSpeedProvider(middleRate)
        val headEnd = lead?.endUs ?: 0L
        val tailStart = tail?.startUs ?: Long.MAX_VALUE
        return object : SpeedProvider {
            override fun getSpeed(timeUs: Long): Float = when {
                lead != null && timeUs < headEnd -> lead.speed
                tail != null && timeUs >= tailStart -> tail.speed
                else -> middleRate
            }
            override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = when {
                timeUs < headEnd && headEnd != tailStart -> headEnd
                timeUs < tailStart && tail != null -> tailStart
                else -> C.TIME_UNSET
            }
        }
    }
}

internal data class SourceSpeed(val startUs: Long, val endUs: Long, val speed: Float)

/**
 * Supply both source pictures around a cut without moving the timeline or its audio.
 * At an asset boundary a short edge segment fills the missing handle at a slower rate.
 */
internal fun transitionVideoSource(
    item: PlacedClip, asset: VideoAsset, leadMs: Long, tailMs: Long,
): TransitionVideoSource {
    val clip = item.clip
    val timelineStart = item.timeMs - leadMs
    val timelineEnd = item.endMs + tailMs
    if (asset.type == TimelineMedia.Image) {
        return TransitionVideoSource(item, timelineStart, timelineEnd, middleRate = 1f)
    }
    if (clip.usesTimeMap || clip.retimedPicture != null) {
        return TransitionVideoSource(item, timelineStart, timelineEnd, retimedEdgeMs = asset.frameMs)
    }
    val availableLead = minOf(clip.sourceOffsetAt(leadMs), clip.startMs)
    val availableTail = minOf(clip.sourceOffsetAt(tailMs), (asset.durationMs - clip.endMs).coerceAtLeast(0))
    val sourceStart = clip.startMs - availableLead
    val sourceEnd = clip.endMs + availableTail
    val sourceLengthMs = sourceEnd - sourceStart
    // Keep the two speed segments within their own edge frame and leave the middle timed as authored.
    val edgeSlice = minOf(asset.frameMs.coerceAtLeast(1), clip.sourceDurationMs / 2)
    val leadSource = if (leadMs > 0) availableLead + edgeSlice else 0L
    val tailSource = if (tailMs > 0) availableTail + edgeSlice else 0L
    val leadOutput = if (leadSource > 0) leadMs + clip.timelineOffsetAt(edgeSlice) else 0L
    val tailOutput = if (tailSource > 0) tailMs + clip.durationMs -
        clip.timelineOffsetAt(clip.sourceDurationMs - edgeSlice) else 0L
    val middleSource = sourceLengthMs - leadSource - tailSource
    val middleOutput = timelineEnd - timelineStart - leadOutput - tailOutput
    val middleRate = if (middleSource > 0 && middleOutput > 0) middleSource.toFloat() / middleOutput
        else clip.playbackRate.toFloat()
    fun edge(startMs: Long, lengthMs: Long, outputMs: Long): SourceSpeed? {
        if (lengthMs <= 0 || outputMs <= 0) return null
        val speed = lengthMs.toFloat() / outputMs
        return if (speed == middleRate) null
        else SourceSpeed(startMs * 1_000L, (startMs + lengthMs) * 1_000L, speed)
    }

    return TransitionVideoSource(item, timelineStart, timelineEnd, sourceStart, sourceEnd,
        lead = edge(0L, leadSource, leadOutput),
        tail = edge(sourceLengthMs - tailSource, tailSource, tailOutput),
        middleRate = middleRate,
    )
}

internal fun transitionVideoLanes(
    row: TimelineTrackLayer, spans: List<TransitionSpan>, assets: Map<String, VideoAsset>,
): List<List<TransitionVideoSource>> {
    val heads = spans.associate { it.cut.incomingId to it.half }
    val tails = spans.associate { it.cut.outgoingId to it.half }
    val lanes = mutableListOf<MutableList<TransitionVideoSource>>()
    val sources = row.items.map {
        transitionVideoSource(it, assets.getValue(it.clip.assetId), heads[it.clip.id] ?: 0L, tails[it.clip.id] ?: 0L)
    }.sortedBy { it.startMs }
    for (source in sources) {
        val lane = lanes.firstOrNull { it.last().endMs <= source.startMs }
            ?: mutableListOf<TransitionVideoSource>().also { lanes.add(it) }
        lane += source
    }
    return lanes
}
