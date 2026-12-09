package com.aftab.gradelab.editor

import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlMatrixTransformation

@UnstableApi
internal class ClipFramingEffect(
    private val canvas: VideoAsset,
    private val current: (Long) -> ClipFraming,
) : GlMatrixTransformation {
    private var sourceAspect = 1f
    private var lastFraming: ClipFraming? = null
    private var matrix = ClipPlacement.Identity.glMatrix()

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        sourceAspect = inputWidth.toFloat() / inputHeight
        lastFraming = null
        return Size(canvas.width, canvas.height)
    }

    override fun getGlMatrixArray(presentationTimeUs: Long): FloatArray {
        val framing = current(presentationTimeUs)
        if (framing != lastFraming) {
            matrix = framing.placement(sourceAspect, canvas.width.toFloat() / canvas.height).glMatrix()
            lastFraming = framing
        }
        return matrix
    }
}
