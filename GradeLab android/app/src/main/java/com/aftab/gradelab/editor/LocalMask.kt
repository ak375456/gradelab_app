package com.aftab.gradelab.editor

import com.aftab.gradelab.R
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal enum class MaskShape(val label: Int, val shaderCode: Float) {
    Ellipse(R.string.mask_ellipse, 0f),
    Rectangle(R.string.mask_rectangle, 1f),
    Gradient(R.string.mask_gradient, 2f),
    Freehand(R.string.mask_freehand, 3f),
}

internal data class MaskUv(val x: Float, val y: Float) {
    operator fun plus(other: MaskUv) = MaskUv(x + other.x, y + other.y)
    operator fun minus(other: MaskUv) = MaskUv(x - other.x, y - other.y)

    fun rotated(degrees: Float): MaskUv {
        val radians = degrees * PI.toFloat() / 180f
        val c = cos(radians)
        val s = sin(radians)
        return MaskUv(c * x - s * y, s * x + c * y)
    }
}

/** The mask uses normalized coordinates with the source's top-left as its origin. */
internal data class LocalMask(
    val shape: MaskShape = MaskShape.Ellipse,
    val center: MaskUv = MaskUv(0.5f, 0.5f),
    val width: Float = 0.58f,
    val height: Float = 0.42f,
    val rotation: Float = 0f,
    val feather: Float = 0.25f,
    val opacity: Float = 1f,
    val inverted: Boolean = false,
    val adjustments: Map<Adjustment, Float> = emptyMap(),
    val motion: MaskMotion = MaskMotion(),
    val vertices: List<MaskUv> = emptyList(),
    val corners: Float = 0f,
    val scale: Float = 1f,
    val tangents: Map<Int, MaskTangents> = emptyMap(),
) {
    val scaledWidth get() = width * scale
    val scaledHeight get() = height * scale
    val path get() = FreehandPath(vertices, tangents)
    fun withPath(path: FreehandPath) = copy(vertices = path.points, tangents = path.tangents)

    fun anchorOnSource(point: MaskUv) =
        sourceAt(MaskUv((point.x - .5f) * scaledWidth, (point.y - .5f) * scaledHeight))

    fun anchorFromSource(point: MaskUv): MaskUv {
        val local = localAt(point)
        return MaskUv(local.x / scaledWidth + .5f, local.y / scaledHeight + .5f)
    }

    fun resolvedAt(sourceMs: Long): LocalMask {
        if (motion.points.isEmpty()) return this
        val sample = motion.sampleAt(sourceMs)
        val target = center + sample.offset
        val size = trackedSize(sample.scale, rotation)
        return copy(center = MaskUv(target.x.coerceIn(0f, 1f), target.y.coerceIn(0f, 1f)),
            width = (width * size.x).coerceIn(MinSize, MaxSize),
            height = (height * size.y).coerceIn(MinSize, MaxSize), motion = MaskMotion())
    }

    fun editingAt(sourceMs: Long, change: (LocalMask) -> LocalMask): LocalMask {
        if (motion.points.isEmpty()) return change(this)
        val resolved = resolvedAt(sourceMs)
        val updated = change(resolved)
        val sample = motion.sampleAt(sourceMs)
        val authored = if (updated.center == resolved.center) center else updated.center - sample.offset
        val size = trackedSize(sample.scale, updated.rotation)
        return updated.copy(center = MaskUv(authored.x.coerceIn(0f, 1f), authored.y.coerceIn(0f, 1f)),
            width = if (updated.width == resolved.width) width else (updated.width / size.x).coerceIn(MinSize, MaxSize),
            height = if (updated.height == resolved.height) height else (updated.height / size.y).coerceIn(MinSize, MaxSize),
            motion = motion)
    }

    private fun trackedSize(scale: MaskUv, degrees: Float): MaskUv {
        val angle = degrees * PI.toFloat() / 180f
        val x = cos(angle)
        val y = sin(angle)
        return MaskUv(kotlin.math.hypot(x * scale.x, y * scale.y), kotlin.math.hypot(y * scale.x, x * scale.y))
    }

    fun freehand(stroke: List<MaskUv>): LocalMask {
        val points = cleanMaskOutline(stroke)
        if (points.size < 3) return this
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val top = points.minOf { it.y }
        val bottom = points.maxOf { it.y }
        val w = right - left
        val h = bottom - top
        if (w < MinSize || h < MinSize) return this
        return copy(shape = MaskShape.Freehand, center = MaskUv((left + right) / 2, (top + bottom) / 2),
            width = w, height = h, rotation = 0f, motion = MaskMotion(), scale = 1f,
            vertices = points.map { MaskUv((it.x - left) / w, (it.y - top) / h) }, tangents = emptyMap())
    }

    fun sourceAt(local: MaskUv): MaskUv = center + local.rotated(rotation)
    fun localAt(source: MaskUv): MaskUv = (source - center).rotated(-rotation)

    fun moved(from: MaskUv, to: MaskUv): LocalMask {
        val target = center + (to - from)
        return copy(center = MaskUv(target.x.coerceIn(0f, 1f), target.y.coerceIn(0f, 1f)))
    }

    fun resized(from: MaskUv, to: MaskUv): LocalMask {
        val delta = localAt(to) - localAt(from)
        return copy(
            width = (width + 2 * delta.x / scale).coerceIn(MinSize, MaxSize),
            height = (height + 2 * delta.y / scale).coerceIn(MinSize, MaxSize),
        )
    }

    fun turned(from: MaskUv, to: MaskUv): LocalMask {
        val a = from - center
        val b = to - center
        if (b.x * b.x + b.y * b.y < 0.00001f) return this
        val delta = (atan2(b.y, b.x) - atan2(a.y, a.x)) * 180f / PI.toFloat()
        val degrees = rotation + delta
        return copy(rotation = ((degrees + 540f) % 360f) - 180f)
    }

    fun adjust(parameter: Adjustment, value: Float): LocalMask {
        val normalized = parameter.normalized(value)
        return copy(adjustments = if (normalized == 0f) adjustments - parameter else adjustments + (parameter to normalized))
    }

    companion object {
        const val MinSize = 0.01f
        const val MaxSize = 2f
    }
}

internal data class MaskRect(val left: Float, val top: Float, val width: Float, val height: Float) {
    fun fit(aspect: Float): MaskRect {
        val w = minOf(width, height * aspect)
        val h = minOf(height, width / aspect)
        return MaskRect(left + (width - w) / 2, top + (height - h) / 2, w, h)
    }

    fun toScreen(source: MaskUv) = MaskUv(left + source.x * width, top + source.y * height)

    fun toSource(screen: MaskUv) = MaskUv((screen.x - left) / width, (screen.y - top) / height)

    fun contains(point: MaskUv): Boolean =
        point.x in left..(left + width) && point.y in top..(top + height)
}

/** Used by still export so the same mask spans all output tiles. */
internal data class MaskFrame(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun uniform() = floatArrayOf(x, y, width, height)

    companion object {
        val Full = MaskFrame(0f, 0f, 1f, 1f)

        fun tile(x: Int, y: Int, w: Int, h: Int, fullWidth: Int, fullHeight: Int) =
            MaskFrame(x.toFloat() / fullWidth, y.toFloat() / fullHeight, w.toFloat() / fullWidth, h.toFloat() / fullHeight)
    }
}

internal const val MaxGradeMasks = 8
internal const val MaxMaskVertices = 72
internal const val MaskFieldSize = 96

internal data class MaskedGrade(
    val id: String,
    val mask: LocalMask = LocalMask(),
    val advanced: AdvancedGrade = AdvancedGrade(),
    val enabled: Boolean = true,
    val qualifier: MaskQualifier? = null,
) {
    val visible get() = enabled && mask.opacity > 0f &&
        (mask.shape != MaskShape.Freehand || mask.vertices.size >= 3) &&
        (mask.adjustments.isNotEmpty() || advanced != AdvancedGrade())
}

internal fun GradeSettings.maskAt(id: String?): LocalMask? =
    if (id == null) localMask else masks.firstOrNull { it.id == id }?.mask

internal fun GradeSettings.withMask(id: String?, change: (LocalMask) -> LocalMask): GradeSettings =
    if (id == null) localMask?.let { copy(localMask = change(it)) } ?: this
    else copy(masks = masks.map { if (it.id == id) it.copy(mask = change(it.mask)) else it })

internal fun polygonDistance(points: List<MaskUv>, x: Float, y: Float): Float {
    var inside = false
    var distance = 1f
    var a = points.lastOrNull() ?: return 1f
    for (b in points) {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val at = ((dx * (x - a.x) + dy * (y - a.y)) / (dx * dx + dy * dy).coerceAtLeast(0.000001f)).coerceIn(0f, 1f)
        val ex = x - a.x - at * dx
        val ey = y - a.y - at * dy
        distance = minOf(distance, ex * ex + ey * ey)
        if ((a.y > y) != (b.y > y) && x < a.x + (y - a.y) * dx / dy) inside = !inside
        a = b
    }
    return kotlin.math.sqrt(distance) * if (inside) -1f else 1f
}

internal data class MaskQualifier(
    val hue: Float = 0f,
    val width: Float = .12f,
    val saturation: Float = 0f,
    val luma: Float = .5f,
    val lumaWidth: Float = .5f,
    val softness: Float = .25f,
    val saturationMax: Float = 1f,
    val inverted: Boolean = false,
) {
    val lumaMin get() = (luma - lumaWidth).coerceAtLeast(0f)
    val lumaMax get() = (luma + lumaWidth).coerceAtMost(1f)

    fun withLumaBounds(low: Float, high: Float) =
        copy(luma = (low + high) / 2, lumaWidth = (high - low) / 2)
}
