package com.aftab.gradelab.editor

import org.json.JSONArray
import kotlin.math.hypot

internal data class MaskTangents(val incoming: MaskUv? = null, val outgoing: MaskUv? = null)

internal data class MaskOutlineDraft(
    val clipId: String?,
    val stackId: String?,
    val layer: Boolean,
    val points: List<MaskUv> = emptyList(),
)

/** Points and tangent offsets live in the mask's normalized bounds. */
internal data class FreehandPath(
    val points: List<MaskUv> = emptyList(),
    val tangents: Map<Int, MaskTangents> = emptyMap(),
) {
    fun suggested(index: Int): MaskTangents {
        val before = points[(index + points.size - 1) % points.size]
        val after = points[(index + 1) % points.size]
        val along = (after - before) * (1f / 6)
        val stored = tangents[index]
        return MaskTangents(stored?.incoming ?: along * -1f, stored?.outgoing ?: along)
    }

    fun smooth(index: Int) = copy(tangents = tangents + (index to suggested(index)))

    fun corner(index: Int) = copy(tangents = tangents - index)

    fun handle(index: Int, incoming: Boolean, target: MaskUv): FreehandPath {
        val knot = points[index]
        val offset = (target - knot).let { MaskUv(it.x.coerceIn(-.5f, .5f), it.y.coerceIn(-.5f, .5f)) }
        val previous = tangents[index] ?: MaskTangents()
        val next = if (incoming) previous.copy(incoming = offset) else previous.copy(outgoing = offset)
        return copy(tangents = tangents + (index to next))
    }

    fun move(index: Int, target: MaskUv) =
        copy(points = points.toMutableList().apply { this[index] = target.clamped() })

    fun delete(index: Int): FreehandPath {
        if (points.size <= 3 || index !in points.indices) return this
        val remaining = tangents.filterKeys { it != index }.mapKeys { (key, _) -> if (key > index) key - 1 else key }
        return copy(points = points.filterIndexed { i, _ -> i != index }, tangents = remaining)
    }

    fun insertAfter(index: Int): FreehandPath {
        if (index !in points.indices || points.size >= MaxMaskVertices) return this
        val next = (index + 1) % points.size
        val a = points[index]
        val b = points[next]
        val outgoing = tangents[index]?.outgoing
        val incoming = tangents[next]?.incoming
        val adjusted = tangents.toMutableMap()
        val point = if (outgoing == null && incoming == null) (a + b) * .5f else {
            val c = a + (outgoing ?: MaskUv(0f, 0f))
            val d = b + (incoming ?: MaskUv(0f, 0f))
            val ac = (a + c) * .5f
            val cd = (c + d) * .5f
            val db = (d + b) * .5f
            val left = (ac + cd) * .5f
            val right = (cd + db) * .5f
            val middle = (left + right) * .5f
            adjusted[index] = (adjusted[index] ?: MaskTangents()).copy(outgoing = ac - a)
            adjusted[next] = (adjusted[next] ?: MaskTangents()).copy(incoming = db - b)
            middle.clamped()
        }
        val following = adjusted.mapKeys { (key, _) -> if (key > index) key + 1 else key }.toMutableMap()
        if (outgoing != null || incoming != null) {
            val c = a + (outgoing ?: MaskUv(0f, 0f))
            val d = b + (incoming ?: MaskUv(0f, 0f))
            following[index + 1] = MaskTangents((a + c * 2f + d) * .25f - point,
                (c + d * 2f + b) * .25f - point)
        }
        return FreehandPath(points.toMutableList().apply { add(index + 1, point) }, following)
    }

    fun outline(): List<MaskUv> {
        if (points.size < 3 || tangents.isEmpty()) return points
        val steps = (144 / points.size).coerceIn(2, 10)
        return buildList {
            for ((index, a) in points.withIndex()) {
                val next = (index + 1) % points.size
                val b = points[next]
                add(a)
                val out = tangents[index]?.outgoing
                val into = tangents[next]?.incoming
                if (out == null && into == null) continue
                val c = a + (out ?: MaskUv(0f, 0f))
                val d = b + (into ?: MaskUv(0f, 0f))
                for (step in 1 until steps) {
                    val t = step.toFloat() / steps
                    val u = 1 - t
                    add(a * (u * u * u) + c * (3 * u * u * t) + d * (3 * u * t * t) + b * (t * t * t))
                }
            }
        }
    }
}

internal operator fun MaskUv.times(scale: Float) = MaskUv(x * scale, y * scale)
internal fun MaskUv.clamped() = MaskUv(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

internal fun cleanMaskOutline(source: List<MaskUv>): List<MaskUv> {
    val points = ArrayList<MaskUv>(source.size)
    for (point in source) {
        val p = point.clamped()
        val last = points.lastOrNull()
        if (last == null || hypot(last.x - p.x, last.y - p.y) >= .0015f) points.add(p)
    }
    if (points.size > 3 && hypot(points.first().x - points.last().x, points.first().y - points.last().y) < .008f) {
        points.removeAt(points.lastIndex)
    }
    return if (points.size <= MaxMaskVertices) points else
        List(MaxMaskVertices) { points[it * points.size / MaxMaskVertices] }
}

// Keep the existing two-number vertex arrays readable in both directions.
internal fun FreehandPath.toJson() = JSONArray().apply {
    points.forEachIndexed { index, point ->
        put(JSONArray().apply {
            put(point.x.toDouble()).put(point.y.toDouble())
            val handles = tangents[index]
            fun addHandle(handle: MaskUv?) {
                if (handle == null) put(org.json.JSONObject.NULL).put(org.json.JSONObject.NULL)
                else put(handle.x.toDouble()).put(handle.y.toDouble())
            }
            if (handles != null) {
                addHandle(handles.incoming)
                addHandle(handles.outgoing)
            }
        })
    }
}

internal fun readFreehandPath(json: JSONArray?): FreehandPath {
    if (json == null) return FreehandPath()
    val points = ArrayList<MaskUv>()
    val tangents = mutableMapOf<Int, MaskTangents>()
    for (index in 0 until minOf(json.length(), MaxMaskVertices)) {
        val pair = json.optJSONArray(index) ?: continue
        fun uv(at: Int, range: ClosedFloatingPointRange<Float>): MaskUv? {
            val x = pair.optDouble(at).toFloat()
            val y = pair.optDouble(at + 1).toFloat()
            return if (x in range && y in range) MaskUv(x, y) else null
        }
        val point = uv(0, 0f..1f) ?: continue
        val incoming = uv(2, -.5f.. .5f)
        val outgoing = uv(4, -.5f.. .5f)
        if (incoming != null || outgoing != null) tangents[points.size] = MaskTangents(incoming, outgoing)
        points.add(point)
    }
    return FreehandPath(points, tangents)
}
