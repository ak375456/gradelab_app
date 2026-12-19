package com.aftab.gradelab.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlMatrixTransformation
import kotlin.math.roundToInt

/** Scale and translation in fitted picture coordinates, never written to the project. */
internal data class PreviewViewport(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    val percent get() = (scale * 100).roundToInt()
    fun gesture(from: MaskUv, to: MaskUv, factor: Float): PreviewViewport {
        if (!factor.isFinite() || factor <= 0f) return this
        val next = (scale * factor).coerceIn(.5f, 8f)
        if (next <= 1f) return PreviewViewport(next)
        val edge = (next - 1f) * .5f
        fun offset(before: Float, after: Float, pan: Float) =
            (after - .5f - (before - .5f - pan) * next / scale).coerceIn(-edge, edge)
        return PreviewViewport(next, offset(from.x, to.x, x), offset(from.y, to.y, y))
    }
}

@UnstableApi
internal class InspectionEffect(private val view: () -> PreviewViewport) : GlMatrixTransformation {
    private var last = PreviewViewport()
    private var matrix = ClipPlacement.Identity.glMatrix()
    override fun getGlMatrixArray(presentationTimeUs: Long): FloatArray {
        val current = view()
        if (current != last) {
            matrix = ClipPlacement.Identity.zoomed(current).glMatrix()
            last = current
        }
        return matrix
    }
}

@UnstableApi
internal fun Modifier.inspectPicture(model: EditorModel, aspect: Float?, enabled: Boolean): Modifier {
    if (!enabled || aspect == null) return this
    return pointerInput(model, aspect) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val fitted = MaskRect(0f, 0f, size.width.toFloat(), size.height.toFloat()).fit(aspect)
            var navigating = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                    val from = event.calculateCentroid(useCurrent = false)
                    val to = event.calculateCentroid()
                    model.inspect(model.state.viewport.gesture(
                        fitted.toSource(MaskUv(from.x, from.y)), fitted.toSource(MaskUv(to.x, to.y)),
                        event.calculateZoom()))
                    navigating = true
                }
                if (navigating) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }
}
