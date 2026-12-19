package com.aftab.gradelab.editor

/**
 * A continuous run of non-overlapping pictures can share one decoder in preview even
 * when the edit places them on separate tracks. Keep the authored timeline for editing
 * and export, and pass this view only to the player.
 */
internal fun VideoTimeline.sequentialPicturePreview(assets: Map<String, VideoAsset>): VideoTimeline? {
    val pictureRows = trackRows().filter { row ->
        row.kind.isPicture && row.items.isNotEmpty()
    }
    if (graphicsBelowPicture || pictureRows.none { it.id != MainTrackId } || transitions.isNotEmpty() ||
        hasTrackMattes() || usesVisualBlend() || pictureRows.any { it.settings.hidden }) return null

    val items = pictureRows.flatMap { row ->
        row.items.map { item ->
            if (row.settings.muted) item.copy(clip = item.clip.copy(audioSeparated = true))
            else item
        }
    }.sortedBy(PlacedClip::timeMs)
    if (items.first().timeMs != 0L || items.last().endMs != durationMs ||
        items.zipWithNext().any { (left, right) -> left.endMs != right.timeMs }) return null

    // Keep mixed-transfer and synthetic frames on the existing compositor.
    val sources = items.map { assets[it.clip.assetId] ?: return null }
    if (sources.any { it.type == TimelineMedia.Image } || sources.map(VideoAsset::videoColor).distinct().size != 1) return null

    return copy(
        clips = items.map(PlacedClip::clip),
        mainTrack = TrackSettings(),
        layers = layers.filter { !it.kind.isPicture },
        mainGapsMs = emptyMap(),
    )
}
