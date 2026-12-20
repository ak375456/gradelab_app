package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.sqrt

internal enum class LayerMaskKind(val label: Int, val shape: MaskShape) {
    Ellipse(R.string.mask_ellipse, MaskShape.Ellipse),
    Rectangle(R.string.mask_rectangle, MaskShape.Rectangle),
    Linear(R.string.layer_mask_linear, MaskShape.Gradient),
    Freehand(R.string.mask_freehand, MaskShape.Freehand),
}

internal enum class LayerMaskField(
    override val label: Int, val range: ClosedFloatingPointRange<Float>, override val default: Float,
) : NumericAnimationProperty {
    X(R.string.framing_x, 0f..1f, .5f),
    Y(R.string.framing_y, 0f..1f, .5f),
    Width(R.string.shape_width, .01f..2f, .7f),
    Height(R.string.shape_height, .01f..2f, .5f),
    Scale(R.string.text_scale, .05f..6f, 1f),
    Rotation(R.string.text_rotation, -180f..180f, 0f),
    Feather(R.string.layer_mask_feather, 0f..1f, .12f);

    override val key get() = "LayerMask.$name"
    override fun normalized(value: Float) = value.coerceIn(range)
}

internal data class LayerMask(
    val kind: LayerMaskKind = LayerMaskKind.Ellipse,
    val enabled: Boolean = true,
    val inverted: Boolean = false,
    val fields: Map<LayerMaskField, Float> = emptyMap(),
    val lockAspect: Boolean = false,
    val path: FreehandPath = FreehandPath(),
    val motion: MaskMotion = MaskMotion(),
) {
    operator fun get(field: LayerMaskField) = fields[field] ?: field.default
    val width get() = this[LayerMaskField.Width] * this[LayerMaskField.Scale]
    val height get() = this[LayerMaskField.Height] * this[LayerMaskField.Scale]
    fun with(field: LayerMaskField, value: Float): LayerMask {
        val number = field.normalized(value)
        return copy(fields = if (number == field.default) fields - field else fields + (field to number))
    }

    fun geometry() = LocalMask(
        shape = kind.shape,
        center = MaskUv(this[LayerMaskField.X], this[LayerMaskField.Y]),
        width = this[LayerMaskField.Width], height = this[LayerMaskField.Height],
        scale = this[LayerMaskField.Scale], rotation = this[LayerMaskField.Rotation],
        feather = this[LayerMaskField.Feather], inverted = inverted, motion = motion,
        vertices = path.points, tangents = path.tangents,
    )

    fun withGeometry(mask: LocalMask): LayerMask =
        with(LayerMaskField.X, mask.center.x).with(LayerMaskField.Y, mask.center.y)
            .with(LayerMaskField.Width, mask.width).with(LayerMaskField.Height, mask.height)
            .with(LayerMaskField.Scale, mask.scale).with(LayerMaskField.Rotation, mask.rotation)
            .copy(path = mask.path, motion = mask.motion)

    fun resolvedAt(sourceMs: Long): LayerMask =
        if (motion.points.isEmpty()) this else withGeometry(geometry().resolvedAt(sourceMs))

    fun coverage(uv: MaskUv): Float {
        if (!enabled || kind == LayerMaskKind.Freehand && path.points.size < 3) return 1f
        val center = MaskUv(this[LayerMaskField.X], this[LayerMaskField.Y])
        val p = (uv - center).rotated(-this[LayerMaskField.Rotation])
        val feather = this[LayerMaskField.Feather]
        fun fade(edge: Float, width: Float, distance: Float): Float {
            if (width == 0f) return if (distance <= edge) 1f else 0f
            val t = ((distance - edge + width) / width).coerceIn(0f, 1f)
            return 1f - t * t * (3f - 2f * t)
        }
        val x = kotlin.math.abs(p.x) * 2 / width
        val y = kotlin.math.abs(p.y) * 2 / height
        val weight = when (kind) {
            LayerMaskKind.Ellipse -> fade(1f, feather, sqrt(x * x + y * y))
            LayerMaskKind.Rectangle -> fade(1f, feather, maxOf(x, y))
            LayerMaskKind.Linear -> fade(feather * .25f, feather * .5f, p.x)
            LayerMaskKind.Freehand -> {
                val soft = maxOf(.008f, feather * .22f)
                fade(soft, 2 * soft, polygonDistance(path.outline(), p.x / width + .5f, p.y / height + .5f))
            }
        }
        return if (inverted) 1f - weight else weight
    }
}

internal fun VideoClip.layerMaskAt(localMs: Long, resolveMotion: Boolean = true): LayerMask? {
    var mask = layerMask ?: return null
    val time = sourceTimeAt(localMs)
    for (field in LayerMaskField.entries) {
        val value = animation.value(field, time) ?: continue
        mask = mask.with(field, value)
    }
    return if (resolveMotion) mask.resolvedAt(time) else mask
}

internal enum class TrackMatteMode(val label: Int) {
    Alpha(R.string.matte_alpha), AlphaInverted(R.string.matte_inverted);
}

internal data class TrackMatte(
    val sourceId: String, val mode: TrackMatteMode = TrackMatteMode.Alpha, val showSource: Boolean = false,
)

internal fun LayerSelection.isVisual() = !item.clip.audioOnly && track.kind.isVisual

internal fun VideoTimeline.canUseMatte(target: String, source: String): Boolean {
    if (target == source || findClip(target)?.isVisual() != true || findClip(source)?.isVisual() != true) return false
    val visited = hashSetOf(target)
    var next: String? = source
    while (next != null) {
        if (!visited.add(next)) return false
        next = findClip(next)?.item?.clip?.trackMatte?.sourceId
    }
    return true
}

internal fun VideoTimeline.reconcileMattes(): VideoTimeline {
    var changed = this
    for (item in trackRows().flatMap { it.items }) {
        val matte = item.clip.trackMatte ?: continue
        if (!changed.canUseMatte(item.clip.id, matte.sourceId)) {
            changed = changed.mapClip(item.clip.id) { it.copy(trackMatte = null) }
        }
    }
    return changed
}

internal data class TimelineMattes(val configurations: Map<String, TrackMatte> = emptyMap()) {
    val consumed = configurations.values.filterNot(TrackMatte::showSource).map(TrackMatte::sourceId).toSet()
}

internal fun VideoTimeline.trackMattes() = TimelineMattes(trackRows().asSequence().flatMap { it.items.asSequence() }
    .mapNotNull { item -> item.clip.trackMatte?.let { item.clip.id to it } }.toMap())

internal fun VideoTimeline.usesLayerCompositor(includeMasks: Boolean = true): Boolean = trackRows().any { row ->
    row.items.any { it.clip.trackMatte != null || (includeMasks && !row.settings.hidden && it.clip.layerMask != null) }
}

internal fun VideoTimeline.hasVisibleShapes() = layers.any { row ->
    row.kind == TimelineMedia.Shape && !row.settings.hidden && row.items.any { it.clip.shapeLayer != null }
}

internal fun VideoTimeline.hasTrackMattes(): Boolean = usesLayerCompositor(includeMasks = false)

internal fun VideoTimeline.usesGraphicsCompositor(): Boolean =
    hasVisibleShapes() || hasTrackMattes() || graphicsBelowPicture

internal fun VideoTimeline.graphicLayers() = trackRows().filter { it.kind.isGraphic && !it.settings.hidden }
    .associate { it.id to it.items }

/** Keep a standalone render aligned with any matte sources, with their audio and visible pictures omitted. */
internal fun VideoTimeline.isolateVisualClip(selection: LayerSelection): VideoTimeline {
    val item = selection.item
    val target = item.clip
    fun VideoClip.forIsolatedExport() = copy(trackMatte = trackMatte?.copy(showSource = false))
    val targetLayer = selection.track.kind
    val layers = mutableListOf<TimelineTrackLayer>()
    if (targetLayer != TimelineMedia.Footage) {
        layers += TimelineTrackLayer("export", targetLayer,
            items = listOf(PlacedClip(target.forIsolatedExport(), 0)))
    }
    val visited = hashSetOf(target.id)
    var reference = target.trackMatte
    while (reference != null && visited.add(reference.sourceId)) {
        val dependency = findClip(reference.sourceId) ?: break
        if (dependency.track.settings.hidden || !dependency.isVisual()) break
        val source = dependency.item
        val overlapStart = maxOf(source.timeMs, item.timeMs)
        val overlapEnd = minOf(source.endMs, item.endMs)
        if (overlapStart >= overlapEnd) break
        val from = source.clip.sourceBoundaryAt(overlapStart - source.timeMs)
        val to = source.clip.sourceBoundaryAt(overlapEnd - source.timeMs)
        if (from == to) break
        val clipped = source.clip.forIsolatedExport().copy(startMs = minOf(from, to), endMs = maxOf(from, to))
        val layerKind = if (dependency.track.kind == TimelineMedia.Footage) TimelineMedia.Overlay else dependency.track.kind
        layers += TimelineTrackLayer("matte-" + clipped.id, layerKind, TrackSettings(muted = true),
            items = listOf(PlacedClip(clipped, overlapStart - item.timeMs)))
        reference = clipped.trackMatte
    }
    for (row in cameraRows.asReversed().filterNot { it.settings.hidden }) {
        val cameras = row.items.mapNotNull { camera ->
            val start = maxOf(camera.timeMs, item.timeMs)
            val end = minOf(camera.endMs, item.endMs)
            if (end <= start) null else PlacedClip(camera.clip.copy(
                startMs = camera.clip.sourceBoundaryAt(start - camera.timeMs),
                endMs = camera.clip.sourceBoundaryAt(end - camera.timeMs),
            ), start - item.timeMs)
        }
        if (cameras.isNotEmpty()) layers += row.copy(items = cameras)
    }
    val main = if (targetLayer == TimelineMedia.Footage) listOf(target.forIsolatedExport()) else emptyList()
    return VideoTimeline(main, layers = layers, decodeAppleLog = decodeAppleLog)
}
