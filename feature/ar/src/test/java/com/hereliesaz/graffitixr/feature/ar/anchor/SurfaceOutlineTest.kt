package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.feature.ar.anchor.SurfaceOutline.Validity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceOutlineTest {
    private val rect = floatArrayOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f)             // 4 x 3 m, counter-clockwise
    private val rectCw = floatArrayOf(0f, 0f, 0f, 3f, 4f, 3f, 4f, 0f)
    private val lShape = floatArrayOf(0f, 0f, 4f, 0f, 4f, 1f, 1f, 1f, 1f, 3f, 0f, 3f)
    private val bowtie = floatArrayOf(0f, 0f, 4f, 3f, 4f, 0f, 0f, 3f)

    @Test fun areaPerimeterAndEdges() {
        assertEquals(12f, SurfaceOutline.area(rect), 1e-5f)
        assertEquals(12f, SurfaceOutline.area(rectCw), 1e-5f)
        assertTrue(SurfaceOutline.signedArea(rect) > 0f)
        assertTrue(SurfaceOutline.signedArea(rectCw) < 0f)
        assertEquals(14f, SurfaceOutline.perimeter(rect), 1e-5f)
        assertEquals(4f, SurfaceOutline.longestEdge(rect), 1e-5f)
        assertEquals(3f, SurfaceOutline.edgeLength(rect, 3), 1e-5f)               // wraps to the first vertex
        assertEquals(0f, SurfaceOutline.edgeLength(rect, 9), 0f)
        assertEquals(6f, SurfaceOutline.area(lShape), 1e-5f)
    }

    @Test fun fewerThanThreeVerticesHaveNoArea() {
        assertEquals(0f, SurfaceOutline.area(floatArrayOf(0f, 0f, 1f, 1f)), 0f)
        assertEquals(0f, SurfaceOutline.area(floatArrayOf()), 0f)
    }

    @Test fun containsHandlesConcaveShapesAndTheBoundary() {
        assertTrue(SurfaceOutline.contains(rect, 2f, 1.5f))
        assertFalse(SurfaceOutline.contains(rect, 5f, 1.5f))
        assertTrue(SurfaceOutline.contains(rect, 4f, 1.5f))
        assertTrue(SurfaceOutline.contains(lShape, 0.5f, 2f))                      // the upright arm
        assertFalse(SurfaceOutline.contains(lShape, 2.5f, 2f))                     // the notch
        assertFalse(SurfaceOutline.contains(rect, Float.NaN, 1f))
        assertFalse(SurfaceOutline.contains(floatArrayOf(0f, 0f, 1f, 1f), 0.5f, 0.5f))
    }

    @Test fun validateAcceptsSimpleShapesAndRefusesTheRest() {
        assertEquals(Validity.OK, SurfaceOutline.validate(rect))
        assertEquals(Validity.OK, SurfaceOutline.validate(lShape))
        assertEquals(Validity.TOO_FEW, SurfaceOutline.validate(floatArrayOf(0f, 0f, 1f, 1f)))
        assertEquals(Validity.SELF_INTERSECTING, SurfaceOutline.validate(bowtie))
        assertEquals(Validity.NON_FINITE, SurfaceOutline.validate(floatArrayOf(0f, 0f, 1f, 0f, Float.NaN, 1f)))
        assertEquals(Validity.AREA_OUT_OF_RANGE, SurfaceOutline.validate(floatArrayOf(0f, 0f, 0.01f, 0f, 0.01f, 0.01f)))
        assertEquals(Validity.AREA_OUT_OF_RANGE, SurfaceOutline.validate(floatArrayOf(0f, 0f, 500f, 0f, 500f, 500f)))
        // A vertex dropped on another edge touches it: not a simple polygon.
        assertEquals(Validity.SELF_INTERSECTING,
            SurfaceOutline.validate(floatArrayOf(0f, 0f, 4f, 0f, 4f, 3f, 2f, 0f, 0f, 3f)))
    }

    @Test fun nearestVertexRespectsTheReach() {
        assertEquals(2, SurfaceOutline.nearestVertex(rect, 3.9f, 2.9f, 0.3f))
        assertNull(SurfaceOutline.nearestVertex(rect, 2f, 1.5f, 0.3f))
        assertNull(SurfaceOutline.nearestVertex(floatArrayOf(), 0f, 0f, 1f))
    }

    @Test fun closesOnlyNearTheFirstVertexWithEnoughCorners() {
        assertTrue(SurfaceOutline.closesAt(rect, 0.1f, 0.1f, 0.3f))
        assertFalse(SurfaceOutline.closesAt(rect, 2f, 2f, 0.3f))
        assertFalse("two corners cannot close", SurfaceOutline.closesAt(floatArrayOf(0f, 0f, 4f, 0f), 0.1f, 0.1f, 0.3f))
    }

    @Test fun canExtendRefusesAnEdgeThatCrossesAnEarlierOne() {
        val open = floatArrayOf(0f, 0f, 4f, 0f, 4f, 3f)
        assertTrue(SurfaceOutline.canExtend(open, 0f, 3f))
        assertFalse("crosses the first edge", SurfaceOutline.canExtend(open, 2f, -1f))
        assertTrue(SurfaceOutline.canExtend(floatArrayOf(), 1f, 1f))
        assertTrue(SurfaceOutline.canExtend(floatArrayOf(0f, 0f), 1f, 1f))
        assertFalse(SurfaceOutline.canExtend(open, Float.NaN, 1f))
    }
}
