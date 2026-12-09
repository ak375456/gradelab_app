package com.aftab.gradelab.editor

internal data class LinkedSize(val width: Float, val height: Float) {
    fun scaledBy(ratio: Float, limits: ClosedFloatingPointRange<Float>): LinkedSize {
        val low = maxOf(limits.start / width, limits.start / height)
        val high = minOf(limits.endInclusive / width, limits.endInclusive / height)
        val scale = ratio.coerceIn(low, high)
        return LinkedSize((width * scale).coerceIn(limits), (height * scale).coerceIn(limits))
    }
}
