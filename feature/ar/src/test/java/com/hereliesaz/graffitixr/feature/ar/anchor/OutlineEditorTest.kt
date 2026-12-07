package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.feature.ar.anchor.OutlineEditor.Outcome
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineEditorTest {
    private fun drawnRect(): OutlineEditor = OutlineEditor().apply {
        assertEquals(Outcome.ADDED, place(0f, 0f))
        assertEquals(Outcome.ADDED, place(4f, 0f))
        assertEquals(Outcome.ADDED, place(4f, 3f))
        assertEquals(Outcome.ADDED, place(0f, 3f))
    }

    @Test fun drawsThenClosesNearTheFirstCorner() {
        val e = drawnRect()
        assertFalse(e.isClosed)
        assertFalse(e.canSave)
        assertEquals(Outcome.CLOSED, e.place(0.05f, 0.05f))
        assertTrue(e.isClosed)
        assertTrue(e.canSave)
        assertEquals(12f, e.areaM2, 1e-5f)
        assertEquals(4, e.vertexCount)
    }

    @Test fun twoCornersCannotCloseAndANearPressJustAddsOne() {
        val e = OutlineEditor()
        e.place(0f, 0f); e.place(4f, 0f)
        assertEquals(Outcome.ADDED, e.place(0.05f, 0.05f))
        assertEquals(3, e.vertexCount)
    }

    @Test fun anEdgeThatCrossesAnEarlierOneIsRefused() {
        val e = OutlineEditor()
        e.place(0f, 0f); e.place(4f, 0f); e.place(4f, 3f)
        assertEquals(Outcome.REFUSED_CROSSES, e.place(2f, -1f))
        assertEquals(3, e.vertexCount)
    }

    @Test fun nonFinitePressesAreIgnored() {
        assertEquals(Outcome.BAD_INPUT, OutlineEditor().place(Float.NaN, 0f))
    }

    @Test fun undoRemovesTheLastCornerAndReopensAClosedShape() {
        val e = drawnRect()
        assertTrue(e.undo())
        assertEquals(3, e.vertexCount)
        e.place(0f, 3f); e.place(0f, 0f)
        assertTrue(e.isClosed)
        assertTrue(e.undo())
        assertFalse(e.isClosed)
        assertEquals(4, e.vertexCount)
        assertFalse(OutlineEditor().undo())
    }

    @Test fun aClosedShapeIgnoresAPressNearNoCorner() {
        val e = drawnRect().apply { place(0f, 0f) }
        assertEquals(Outcome.NOTHING_NEAR, e.place(2f, 1.5f))
        assertEquals(4, e.vertexCount)
        assertNull(e.grabbed)
    }

    @Test fun grabbingThenPressingMovesACorner() {
        val e = drawnRect().apply { place(0f, 0f) }
        assertEquals(Outcome.GRABBED, e.place(4.05f, 3.05f))
        assertEquals(2, e.grabbed)
        assertEquals(Outcome.MOVED, e.place(5f, 3f))
        assertNull(e.grabbed)
        assertArrayEquals(floatArrayOf(0f, 0f, 4f, 0f, 5f, 3f, 0f, 3f), e.points, 1e-6f)
        assertTrue(e.canSave)
    }

    @Test fun aMoveThatMakesTheShapeCrossItselfIsRefusedAndKeepsTheGrab() {
        val e = drawnRect().apply { place(0f, 0f) }
        e.place(4f, 3f)                                         // grab the corner at (4, 3)
        assertEquals(Outcome.REFUSED_CROSSES, e.place(-2f, 1.5f)) // the edge to it would cross the left side
        assertEquals(2, e.grabbed)
        assertArrayEquals(floatArrayOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f), e.points, 1e-6f)
        e.release()
        assertNull(e.grabbed)
    }

    @Test fun removeGrabbedKeepsAtLeastThreeCorners() {
        val e = drawnRect().apply { place(0f, 0f) }
        e.place(4f, 3f)
        assertEquals(Outcome.REMOVED, e.removeGrabbed())
        assertEquals(3, e.vertexCount)
        assertEquals(Outcome.GRABBED, e.place(4f, 0f))
        assertEquals(Outcome.REFUSED_INVALID, e.removeGrabbed())
        assertEquals(3, e.vertexCount)
        assertEquals(Outcome.NOTHING_NEAR, OutlineEditor().removeGrabbed())
    }

    @Test fun clearStartsOver() {
        val e = drawnRect().apply { place(0f, 0f); clear() }
        assertEquals(0, e.vertexCount)
        assertFalse(e.isClosed)
    }

    @Test fun resumesFromASavedOutlineAndRefusesABadOne() {
        val saved = floatArrayOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f)
        assertTrue(OutlineEditor(saved, closed = true).isClosed)
        val bowtie = floatArrayOf(0f, 0f, 4f, 3f, 4f, 0f, 0f, 3f)
        assertFalse(OutlineEditor(bowtie, closed = true).isClosed)
    }

    @Test fun edgeLengthsWhileDrawingAndOnceClosed() {
        val e = OutlineEditor()
        e.place(0f, 0f); e.place(4f, 0f); e.place(4f, 3f)
        assertArrayEquals(floatArrayOf(4f, 3f), e.edgeLengths(), 1e-5f)
        e.place(0f, 3f); e.place(0f, 0f)
        assertArrayEquals(floatArrayOf(4f, 3f, 4f, 3f), e.edgeLengths(), 1e-5f)
    }
}
