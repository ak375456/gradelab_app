package com.aftab.gradelab.editor

import kotlin.math.abs
import kotlin.math.roundToLong

internal data class VideoAsset(
    val id: String,
    val name: String,
    val durationMs: Long,
    val frameMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val type: TimelineMedia = TimelineMedia.Footage,
    val videoColor: VideoColor = VideoColor.Sdr,
    val nominalFrameRate: Double? = null,
    val videoMime: String? = null,
    val sourceBitrate: Int? = null,
    val appleLog: AppleLogProfile? = null,
    val appleLogFullRange: Boolean = true,
    val originalLogSize: ExportDimensions? = null,
) {
    val exportFps: Double get() = nominalFrameRate ?: run {
        val fps = 1_000.0 / frameMs
        listOf(24.0, 25.0, 30.0, 50.0, 60.0, 90.0, 120.0).minBy { abs(fps - it) }
            .takeIf { abs(1_000.0 / it - frameMs) <= .5 } ?: fps.coerceIn(1.0, 240.0)
    }

    fun fullClip(clipId: String, grade: GradeSettings = GradeSettings()) =
        VideoClip(clipId, id, 0, durationMs, grade)
}

internal data class VideoClip(
    val id: String,
    val assetId: String,
    val startMs: Long,
    val endMs: Long,
    val grade: GradeSettings = GradeSettings(),
    val audio: ClipAudio = ClipAudio.Default,
    val animation: GradeAnimation = GradeAnimation(),
    val title: ClipTitle? = null,
    val framing: ClipFraming = ClipFraming.Default,
    val locked: Boolean = false,
    val color: LayerColor? = null,
    val audioOnly: Boolean = false,
    val audioSeparated: Boolean = false,
    val textLayer: TextLayer? = null,
    val speed: Int = NormalClipSpeed,
    val freezeSourceMs: Long? = null,
    val speedPoints: List<SpeedPoint> = emptyList(),
    val reversed: Boolean = false,
    val opticalFlow: Boolean = false,
    val retimedPicture: RetimedPicture? = null,
    val shapeLayer: ShapeLayer? = null,
    val layerMask: LayerMask? = null,
    val trackMatte: TrackMatte? = null,
    val opticalFlowQuality: OpticalFlowQuality = OpticalFlowQuality.Preview,
    val stabilization: Stabilization? = null,
    val frameBlending: Boolean = false,
    val retimedAudio: RetimedAudio = RetimedAudio.PreservePitch,
    val inlineFreezes: List<InlineFreeze> = emptyList(),
    val reframe: ClipReframe? = null,
    val graphicTrackingSourceId: String? = null,
    val sceneCamera: SceneCamera? = null,
    val cameraDepth: CameraDepth = CameraDepth.Screen,
    val savedMatch: SavedMatch? = null,
) {
    val frameInterpolation get() = when {
        opticalFlow -> FrameInterpolation.Flow
        frameBlending -> FrameInterpolation.Blending
        else -> FrameInterpolation.Sampling
    }
    val usesTimeMap get() = speedPoints.isNotEmpty() || visibleFreezes().isNotEmpty()
    val sourceDurationMs get() = endMs - startMs
    val timing: ClipTiming by lazy { ClipTiming(this) }
    val durationMs get() = if (!usesTimeMap) clipPlaybackDuration(sourceDurationMs, speed) else timing.durationMs
    val playbackRate get() = sourceDurationMs.toDouble() / durationMs

    fun sourceOffsetAt(localMs: Long): Long = playbackSourceOffset(localMs.toDouble()).roundToLong()

    fun playbackSourceOffset(localMs: Double): Double =
        if (!usesTimeMap) localMs * playbackRate else timing.sourceOffset(localMs)

    fun timelineOffsetAt(sourceOffsetMs: Long): Long {
        val forward = if (reversed) sourceDurationMs - sourceOffsetMs else sourceOffsetMs
        return if (!usesTimeMap) (forward / playbackRate).roundToLong() else timing.timelineOffset(forward)
    }

    fun sourceBoundaryAt(localMs: Long): Long =
        if (reversed) endMs - sourceOffsetAt(localMs) else startMs + sourceOffsetAt(localMs)

    fun sourceTimeAt(localMs: Long): Long =
        (sourceBoundaryAt(localMs) - if (reversed) 1 else 0).coerceIn(startMs, endMs - 1)

    fun splitAtSource(time: Long, rightId: String): Pair<VideoClip, VideoClip> {
        val left = if (reversed) copy(startMs = time) else copy(endMs = time)
        val right = if (reversed) copy(endMs = time) else copy(startMs = time)
        return left.copy(audio = audio.copy(fadeOutMs = 0)) to right.copy(id = rightId, audio = audio.copy(fadeInMs = 0))
    }

    fun trimPlacementOffset(newStart: Long, newEnd: Long): Long =
        timelineOffsetAt((if (reversed) newEnd else newStart) - startMs)

    fun gradeAt(localMs: Long): GradeSettings = animation.evaluate(grade, sourceTimeAt(localMs))

    fun framingAt(localMs: Long): ClipFraming = animation.evaluate(framing, sourceTimeAt(localMs))

    fun reframeAt(localMs: Long): ClipReframe? {
        val base = reframe ?: return null
        val time = sourceTimeAt(localMs)
        return ReframeField.entries.fold(base) { result, field ->
            animation.value(field, time)?.let { result.with(field, it) } ?: result
        }
    }

    fun visibleKeyframes(property: AnimationProperty): List<GradeKeyframe> =
        animation.frames(property).filter { it.sourceMs in startMs until endMs }

    fun visibleKeyframeTimes(): List<Long> = animation.tracks.values.asSequence().flatten().map { it.sourceMs }
        .filter { it in startMs until endMs }.distinct().sorted().toList()

    fun sourceFrameAt(localMs: Long, frameMs: Long): Long {
        val source = sourceTimeAt(localMs)
        return (((source + frameMs / 2) / frameMs) * frameMs).coerceIn(startMs, endMs - 1)
    }
}

internal data class ClipPosition(val clip: VideoClip, val startMs: Long, val localMs: Long) {
    val sourceMs get() = clip.sourceTimeAt(localMs)
}

internal data class VideoTimeline(
    val clips: List<VideoClip>,
    val transitions: List<ClipTransition> = emptyList(),
    val mainTrack: TrackSettings = TrackSettings(),
    val layers: List<TimelineTrackLayer> = emptyList(),
    val markers: List<TimelineMarker> = emptyList(),
    // Older projects omit this map and retain contiguous main-track timing.
    val mainGapsMs: Map<String, Long> = emptyMap(),
    // Explicit top-to-bottom order, including the main track. Empty preserves legacy projects.
    val layerOrder: List<String> = emptyList(),
    val decodeAppleLog: Boolean = true,
) {
    private val mainItems by lazy {
        var time = 0L
        clips.map { clip ->
            time += mainGapsMs[clip.id] ?: 0L
            PlacedClip(clip, time).also { time = it.endMs }
        }
    }
    val hasMainGaps get() = mainGapsMs.isNotEmpty()
    val footageDurationMs: Long by lazy { mainItems.lastOrNull()?.endMs ?: 0L }
    val durationMs: Long by lazy { maxOf(footageDurationMs, layers.maxOfOrNull { it.endMs } ?: 0L) }

    val cameraRows by lazy { rows.filter { it.kind == TimelineMedia.Camera } }

    private val rows by lazy {
        val defaults = layers.filter { it.kind == TimelineMedia.Camera }.asReversed() +
            layers.filter { it.kind.isGraphic }.asReversed() +
            layers.filter { it.kind == TimelineMedia.Overlay || it.kind == TimelineMedia.Image }.asReversed() +
            TimelineTrackLayer(MainTrackId, TimelineMedia.Footage, mainTrack, mainItems) +
            layers.filter { it.kind == TimelineMedia.Audio }
        if (layerOrder.isEmpty()) defaults else {
            // New tracks keep their native insertion slot without reshuffling existing layers.
            val byId = defaults.associateBy { it.id }
            val ordered = layerOrder.distinct().mapNotNull(byId::get).iterator()
            val known = layerOrder.toSet()
            defaults.map { if (it.id in known) ordered.next() else it }
        }
    }

    // Text normally uses a final overlay pass. Once placed behind a picture it must
    // participate in the same blend pass as footage, both in the player and in export.
    val graphicsBelowPicture by lazy {
        val firstPicture = rows.indexOfFirst { it.kind.isPicture && !it.settings.hidden && it.items.isNotEmpty() }
        firstPicture >= 0 && rows.indexOfLast { it.kind.isGraphic && !it.settings.hidden && it.items.isNotEmpty() } > firstPicture
    }

    private val selections by lazy {
        rows.flatMap { row -> row.items.map { item -> item.clip.id to LayerSelection(row, item) } }.toMap()
    }

    fun trackRows(): List<TimelineTrackLayer> = rows

    fun findClip(id: String): LayerSelection? = selections[id]

    fun startOf(id: String): Long? =
        findClip(id)?.takeIf { it.track.id == MainTrackId }?.item?.timeMs

    fun at(positionMs: Long): ClipPosition? {
        val time = positionMs.coerceIn(0, durationMs)
        val item = if (time == footageDurationMs) mainItems.lastOrNull()
            else mainItems.firstOrNull { it.contains(time) }
        return item?.let { ClipPosition(it.clip, it.timeMs, time - it.timeMs) }
    }

    fun update(id: String, transform: (VideoClip) -> VideoClip): VideoTimeline =
        copy(clips = clips.map { if (it.id == id) transform(it) else it })

    fun trim(id: String, startMs: Long, endMs: Long, asset: VideoAsset): VideoTimeline {
        if (startMs < 0 || endMs > asset.durationMs || endMs - startMs < asset.frameMs) return this
        if (findClip(id)?.item?.clip?.retimedPicture?.contains(startMs, endMs) == false) return this
        return update(id) { it.copy(startMs = startMs, endMs = endMs) }
    }

    fun split(positionMs: Long, rightId: String, minimumMs: Long): VideoTimeline {
        val position = at(positionMs) ?: return this
        val clip = position.clip
        val sourceCut = clip.sourceBoundaryAt(position.localMs)
        if (sourceCut - clip.startMs < minimumMs || clip.endMs - sourceCut < minimumMs) return this
        val (left, right) = clip.splitAtSource(sourceCut, rightId)
        return copy(
            clips = clips.flatMap { if (it.id == clip.id) listOf(left, right) else listOf(it) },
            transitions = transitions.map { if (it.outgoingId == clip.id) it.copy(outgoingId = rightId) else it },
        )
    }

    fun move(id: String, offset: Int): VideoTimeline {
        val from = clips.indexOfFirst { it.id == id }
        val to = from + offset
        if (from < 0 || to !in clips.indices || from == to) return this
        val order = clips.toMutableList()
        order.add(to, order.removeAt(from))
        return withMainOrder(order)
    }

    fun remove(id: String): VideoTimeline =
        if (clips.size <= 1) this else withMainOrder(clips.filterNot { it.id == id })

    internal fun withMainOrder(order: List<VideoClip>, previousTransitions: List<ClipTransition> = transitions): VideoTimeline {
        val gaps = if (hasMainGaps) mainGapsMs.filterKeys { id -> order.any { it.id == id } } else emptyMap()
        return copy(clips = order, transitions = previousTransitions, mainGapsMs = gaps).reconcileTransitions()
    }

    internal fun withMainPlacements(items: List<PlacedClip>): VideoTimeline {
        val ordered = items.sortedBy(PlacedClip::timeMs)
        var end = 0L
        val gaps = buildMap {
            for (item in ordered) {
                if (item.timeMs > end) put(item.clip.id, item.timeMs - end)
                end = item.endMs
            }
        }
        return copy(clips = ordered.map(PlacedClip::clip), mainGapsMs = gaps)
    }

    fun transitionAfter(id: String): ClipTransition? = transitions.firstOrNull { it.outgoingId == id }

    fun withTransition(transition: ClipTransition): VideoTimeline {
        if (transitionCut(transition.outgoingId, transition.incomingId) == null) return this
        val kept = transitions.filterNot { it.outgoingId == transition.outgoingId }
        val replacement = if (transition.style == TransitionStyle.Cut) kept else
            kept + transition.copy(durationMs = transition.durationMs.coerceIn(ClipTransition.MinDuration, ClipTransition.MaxDuration))
        val ordered = trackRows().flatMap { row ->
            row.items.mapNotNull { clip -> replacement.firstOrNull { it.outgoingId == clip.clip.id } }
        }
        return copy(transitions = ordered)
    }

    fun finishAt(index: Int): ClipFinish {
        val clip = clips[index]
        val incoming = clips.getOrNull(index - 1)?.let { previous ->
            transitionAfter(previous.id)?.takeIf { !it.centered }?.let { transition ->
                val span = transition.spanOnEachClip(previous, clip)
                if (span > 0) ClipFade(transition.style, span) else null
            }
        }
        val outgoing = clips.getOrNull(index + 1)?.let { next ->
            transitionAfter(clip.id)?.takeIf { !it.centered }?.let { transition ->
                val span = transition.spanOnEachClip(clip, next)
                if (span > 0) ClipFade(transition.style, span) else null
            }
        }
        val visibleTitle = clip.title?.takeIf { it.startMs < clip.endMs && it.endMs > clip.startMs }
        return ClipFinish(visibleTitle, incoming, outgoing)
    }

    /** Keep the same source frame selected when a cut, reorder or trim changes the timeline position. */
    fun positionAfterEdit(before: VideoTimeline, oldPositionMs: Long, selected: String? = null): Long {
        val previous = if (selected == null) before.at(oldPositionMs) else before.editingPosition(oldPositionMs, selected)
        val edited = previous?.let { findClip(it.clip.id)?.item }
            ?: return oldPositionMs.coerceIn(0, durationMs)
        val sourceMs = previous.sourceMs
        val local = edited.clip.timelineOffsetAt(sourceMs - edited.clip.startMs).coerceIn(0, edited.clip.durationMs - 1)
        return edited.timeMs + local
    }

    fun usesVisualBlend(): Boolean = trackRows().any { row ->
        !row.settings.hidden && row.kind.isPicture &&
            row.items.any { it.clip.framing.blend != VisualBlend.Normal }
    }

    fun needsTextClock(): Boolean =
        (mainTrack.hidden || hasMainGaps || footageDurationMs < durationMs) &&
            layers.any { it.kind.isGraphic && it.items.isNotEmpty() }

    fun matchesPlayback(other: VideoTimeline): Boolean {
        fun VideoClip.playbackIdentity() = copy(savedMatch = null, grade = GradeSettings(cutout = grade.cutout?.let { BackgroundRemoval() }), animation = GradeAnimation(),
            framing = ClipFraming.Default, locked = false, color = null, textLayer = null, shapeLayer = null,
            layerMask = layerMask?.let { LayerMask() }, trackMatte = null, reframe = reframe?.let { ClipReframe() },
            graphicTrackingSourceId = null, cameraDepth = CameraDepth.Screen,
            stabilization = stabilization?.copy(preset = StabilizationPreset.Balanced, strength = 0f, enabled = true))
        fun VideoTimeline.playbackLayers(): List<TimelineTrackLayer> {
            val graphics = usesGraphicsCompositor()
            val liveTextMatteVisibility = graphics && hasTrackMattes()
            return layers.asSequence()
                .filter { it.kind != TimelineMedia.Camera && (!it.kind.isGraphic || graphics) && it.items.isNotEmpty() }
                .map { layer ->
                    val hidden = layer.settings.hidden && !(liveTextMatteVisibility && layer.kind == TimelineMedia.Text)
                    layer.copy(settings = TrackSettings(hidden = hidden, muted = layer.settings.muted),
                        items = layer.items.map { it.copy(clip = it.clip.playbackIdentity()) })
                }.toList()
        }
        // Matte compositions keep their text inputs attached. The compositor reads text visibility live.
        return decodeAppleLog == other.decodeAppleLog && layerOrder == other.layerOrder && cameraRows.isEmpty() == other.cameraRows.isEmpty() &&
            durationMs == other.durationMs && needsTextClock() == other.needsTextClock() &&
            usesLayerCompositor() == other.usesLayerCompositor() && usesGraphicsCompositor() == other.usesGraphicsCompositor() &&
            hasTrackMattes() == other.hasTrackMattes() &&
            mainTrack.hidden == other.mainTrack.hidden && mainTrack.muted == other.mainTrack.muted &&
            transitions == other.transitions && mainGapsMs == other.mainGapsMs && clips.map { it.playbackIdentity() } == other.clips.map { it.playbackIdentity() } &&
            playbackLayers() == other.playbackLayers() && usesVisualBlend() == other.usesVisualBlend()
    }
}

internal data class EditorEdit(
    val photoGrade: GradeSettings = GradeSettings(),
    val timeline: VideoTimeline? = null,
    val canvas: ProjectCanvas = ProjectCanvas(),
)

internal fun VideoTimeline.renderAssets(assets: Map<String, VideoAsset>): Map<String, VideoAsset> =
    if (decodeAppleLog) assets else assets.mapValues { (_, asset) ->
        if (asset.appleLog == null) asset else asset.copy(appleLog = null)
    }
