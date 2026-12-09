package com.aftab.gradelab.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreehandMaskTest {
    private val square = FreehandPath(listOf(
        MaskUv(0f, 0f), MaskUv(1f, 0f), MaskUv(1f, 1f), MaskUv(0f, 1f),
    ))

    @Test
    fun insertingAnAnchorPreservesTheCurveAndReindexesItsHandles() {
        val oldOutline = square.handle(0, incoming = false, MaskUv(0f, .4f))
            .handle(1, incoming = true, MaskUv(1f, .4f))
        val split = oldOutline.insertAfter(0)
        assertEquals(5, split.points.size)
        assertEquals(.5f, split.points[1].x, .00001f)
        assertEquals(.3f, split.points[1].y, .00001f)
        assertTrue(split.outline().all { point ->
            kotlin.math.abs(polygonDistance(oldOutline.outline(), point.x, point.y)) < .012f
        })
        assertEquals(square.points, square.smooth(0).corner(0).outline())
        assertEquals(3, split.delete(0).delete(0).delete(0).points.size)
    }

    @Test
    fun layerCoverageUsesTheSameCurveAsTheGradeMaskAndFollowsMotion() {
        val geometry = LocalMask().freehand(listOf(
            MaskUv(.2f, .2f), MaskUv(.6f, .2f), MaskUv(.6f, .6f), MaskUv(.2f, .6f),
        ))
        val path = geometry.path.handle(0, incoming = false, MaskUv(0f, .4f))
            .handle(1, incoming = true, MaskUv(1f, .4f))
        val motion = MaskMotion(listOf(
            MaskMotionPoint(0, MaskUv(0f, 0f)),
            MaskMotionPoint(1000, MaskUv(.2f, .1f), MaskUv(1.5f, 1.25f)),
        ))
        val layer = LayerMask(kind = LayerMaskKind.Freehand).withGeometry(
            geometry.copy(tangents = path.tangents, motion = motion),
        )
        assertEquals(geometry.vertices, layer.geometry().vertices)
        assertEquals(path, layer.geometry().path)
        assertEquals(0f, layer.coverage(MaskUv(.4f, .24f)), .001f)
        assertEquals(1f, layer.coverage(MaskUv(.4f, .45f)), .001f)
        assertEquals(1f, layer.copy(inverted = true).coverage(MaskUv(.4f, .24f)), .001f)
        val moved = layer.resolvedAt(1000)
        assertEquals(.6f, moved[LayerMaskField.X], .001f)
        assertEquals(.6f, moved.width, .001f)
        assertEquals(.5f, moved.height, .001f)
        assertEquals(path, moved.path)
        assertEquals(1f, moved.coverage(MaskUv(.6f, .52f)), .001f)
        assertEquals(1f, layer.copy(path = FreehandPath()).coverage(MaskUv(.95f, .95f)), .001f)
    }
}
