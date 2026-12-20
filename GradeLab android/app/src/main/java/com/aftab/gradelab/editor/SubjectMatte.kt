package com.aftab.gradelab.editor

import kotlin.math.abs
import kotlin.math.sqrt

internal fun ByteArray.hasConfidentPerson(): Boolean =
    count { (it.toInt() and 255) >= 192 } >= size * .03f && hasSubject()

internal fun ByteArray.hasSubject(): Boolean =
    count { (it.toInt() and 255) >= 128 } in (size / 100)..(size * 99 / 100)

/**
 * Fallback for non-person subjects. Estimate background from the image perimeter.
 * For each pixel find the weakest boundary separating it from any border, then
 * keep the strongest connected foreground, preferring overlap with the last frame.
 */
internal fun subjectMatte(rgb: IntArray, previous: ByteArray? = null): ByteArray {
    val edge = CutoutEdge
    val size = edge * edge
    require(rgb.size == size)
    // Suppress single-pixel texture before measuring barriers. Keep the
    // original samples for edge recovery and full-resolution refinement.
    val filtered = rgb.copyOf()
    for (y in 1 until edge - 1) for (x in 1 until edge - 1) {
        val i = y * edge + x
        fun channel(shift: Int): Int {
            fun at(p: Int) = (rgb[p] ushr shift) and 255
            return ((4 * at(i) + at(i - 1) + at(i + 1) + at(i - edge) + at(i + edge) + 4) / 8) shl shift
        }
        filtered[i] = channel(0) or channel(8) or channel(16)
    }
    val costs = IntArray(size) { 256 }
    val buckets = Array(256) { ArrayDeque<Int>() }
    for (i in rgb.indices) {
        if (i % edge == 0 || i % edge == edge - 1 || i < edge || i >= size - edge) {
            costs[i] = 0
            buckets[0].add(i)
        }
    }
    fun visit(from: Int, to: Int) {
        if (costs[to] <= costs[from]) return
        val a = filtered[from]
        val b = filtered[to]
        fun difference(shift: Int) = abs(((a ushr shift) and 255) - ((b ushr shift) and 255))
        val barrier = maxOf(costs[from], difference(0), difference(8), difference(16))
        if (barrier < costs[to]) {
            costs[to] = barrier
            buckets[barrier].add(to)
        }
    }
    for ((cost, queue) in buckets.withIndex()) while (queue.isNotEmpty()) {
        val i = queue.removeFirst()
        if (cost != costs[i]) continue
        if (i % edge > 0) visit(i, i - 1)
        if (i % edge < edge - 1) visit(i, i + 1)
        if (i >= edge) visit(i, i - edge)
        if (i < size - edge) visit(i, i + edge)
    }
    val labels = IntArray(size)
    val queue = IntArray(size)
    var best = -1
    var score = 0.0
    val threshold = maxOf(8, costs.sortedArray()[size * 95 / 100].coerceAtMost(40) / 3)
    for (seed in costs.indices) {
        if (costs[seed] < threshold || labels[seed] != 0) continue
        var tail = 0
        var head = 0
        var weight = 0.0
        fun enqueue(i: Int) {
            if (labels[i] != 0 || costs[i] < threshold) return
            labels[i] = seed
            queue[tail++] = i
        }
        enqueue(seed)
        while (head < tail) {
            val i = queue[head++]
            val x = i % edge - edge / 2
            val y = i / edge - edge / 2
            weight += 1.0 - sqrt((x*x + y*y).toDouble()) / edge +
                (previous?.get(i)?.toInt()?.and(255) ?: 0) / 255.0
            // The perimeter has cost zero and never enters the queue.
            enqueue(i - 1)
            enqueue(i + 1)
            enqueue(i - edge)
            enqueue(i + edge)
        }
        if (tail >= size / 100 && weight > score) {
            best = seed
            score = weight
        }
    }
    if (best < 0) return ByteArray(size)
    // Exclude narrow, weakly attached background bands from the seed. Retain
    // thin details where an actual edge separates them from the surroundings.
    val columns = IntArray(edge)
    for (i in labels.indices) if (labels[i] == best) columns[i % edge]++
    val support = maxOf(1, columns.max() / 3)
    for (i in labels.indices) {
        if (labels[i] == best && columns[i % edge] < support && costs[i] < threshold + 5) labels[i] = 0
    }
    val left = columns.indexOfFirst { it >= support }
    val right = columns.indexOfLast { it >= support }
    recoverLowContrastEdges(rgb, labels, best, queue, previous, left, right)
    return ByteArray(size) { i ->
        var sum = 0
        if (i in edge until size - edge && i % edge in 1 until edge - 1) {
            for (y in -1..1) for (x in -1..1) if (labels[i + y * edge + x] == best) sum++
        }
        (255 * sum / 9).toByte()
    }
}

// A shadow or gradient can connect part of an object to the perimeter without
// crossing a sharp edge. Grow from the selected component only where the color
// is also distinct from the background on both sides of this scan line.
private fun recoverLowContrastEdges(
    rgb: IntArray, labels: IntArray, subject: Int, queue: IntArray, previous: ByteArray?, left: Int, right: Int,
) {
    val edge = CutoutEdge
    val band = edge / 12
    val distinct = BooleanArray(rgb.size)
    val sides = IntArray(band * 2)
    val background = BooleanArray(rgb.size) { true }
    for (y in 1 until edge - 1) {
        val row = y * edge
        for (channel in 0..2) {
            fun component(x: Int) = (rgb[row + x] ushr (8 * channel)) and 255
            for (x in 0 until band) {
                sides[x] = component(x)
                sides[x + band] = component(edge - 1 - x)
            }
            sides.sort()
            val low = sides[band / 3]
            val high = sides[sides.lastIndex - band / 3]
            for (x in band until edge - band) {
                val i = row + x
                val margin = if ((previous?.get(i)?.toInt()?.and(255) ?: 0) >= 128) 18 else 24
                val value = component(x)
                if (high - low > 8 || value !in low - 4..high + 4) background[i] = false
                if (value < low - margin || value > high + margin) distinct[i] = true
            }
        }
    }
    var tail = 0
    for (i in labels.indices) if (labels[i] == subject) {
        // An enclosed patch matching a uniform backdrop can have high barrier
        // cost even though it belongs to the background (e.g. a handle).
        if (i % edge in band until edge - band && background[i]) labels[i] = 0
        else queue[tail++] = i
    }
    if (tail == 0) return
    // A horizontal background band (for example a horizon) can have a different
    // color at the center. Do not extend it sideways beyond the object's flanks.
    val area = tail
    val reach = (sqrt(area.toDouble()) * .36).toInt().coerceIn(2, edge / 8)
    val flank = reach / 5
    var head = 0
    fun grow(i: Int) {
        if (labels[i] == subject || !distinct[i] || i % edge !in left - flank..right + flank) return
        labels[i] = subject
        queue[tail++] = i
    }
    // Limit propagation relative to the object, even for very long gradients.
    repeat(reach) {
        val end = tail
        while (head < end) {
            val i = queue[head++]
            grow(i - 1)
            grow(i + 1)
            grow(i - edge)
            grow(i + edge)
        }
    }
    // Close short breaks in the silhouette where foreground detail crosses a
    // similar-colored band. Keep gaps revealing a consistent backdrop open.
    for (x in left..right) {
        var last = -edge
        for (y in 1 until edge - 1) {
            val i = y * edge + x
            if (labels[i] != subject) continue
            if (y - last <= reach && last + 1 < y) {
                for (row in last + 1 until y) {
                    val gap = row * edge + x
                    if (!background[gap]) labels[gap] = subject
                }
            }
            last = y
        }
    }
    // A gap between two edges can be a reflection. Only bridge a wider gap
    // when the preceding mask also covered it, without copying trailing edges.
    if (previous != null) for (y in 1 until edge - 1) {
        var last = -edge
        for (x in left..right) {
            val i = y * edge + x
            if (labels[i] != subject) continue
            if (x - last <= reach * 2 && last + 1 < x) {
                for (col in last + 1 until x) {
                    val gap = y * edge + col
                    if (!background[gap] && (previous[gap].toInt() and 255) >= 128) labels[gap] = subject
                }
            }
            last = x
        }
    }
    // Seal small enclosed gaps, leaving larger openings and exterior pixels alone.
    val seen = BooleanArray(rgb.size)
    for (seed in labels.indices) {
        if (labels[seed] == subject || seen[seed]) continue
        head = 0
        tail = 0
        var exterior = false
        fun visit(i: Int) {
            if (labels[i] == subject || seen[i]) return
            seen[i] = true
            queue[tail++] = i
        }
        visit(seed)
        while (head < tail) {
            val i = queue[head++]
            if (i % edge == 0 || i % edge == edge - 1 || i < edge || i >= rgb.size - edge) {
                exterior = true
                continue
            }
            visit(i - 1)
            visit(i + 1)
            visit(i - edge)
            visit(i + edge)
        }
        if (!exterior && tail <= maxOf(reach * 2, area / 10)) {
            for (i in 0 until tail) if (tail <= reach * 2 || !background[queue[i]]) labels[queue[i]] = subject
        }
    }
}
