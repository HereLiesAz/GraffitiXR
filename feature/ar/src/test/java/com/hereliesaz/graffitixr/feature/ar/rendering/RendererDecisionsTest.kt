package com.hereliesaz.graffitixr.feature.ar.rendering

import com.google.ar.core.TrackingState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RendererDecisionsTest {

    @Test fun `a tracked frame records the reference and a lost anchored one dead-reckons`() {
        assertEquals(DeadReckonStep.RECORD_REFERENCE, deadReckonStep(true, false, true, false))
        assertEquals(DeadReckonStep.DEAD_RECKON, deadReckonStep(false, true, true, true))
    }

    @Test fun `no dead reckoning without an anchor, an attitude or a reference`() {
        assertEquals(DeadReckonStep.NOTHING, deadReckonStep(false, false, true, true))
        assertEquals(DeadReckonStep.NOTHING, deadReckonStep(false, true, false, true))
        assertEquals(DeadReckonStep.NOTHING, deadReckonStep(false, true, true, false))
        assertEquals(DeadReckonStep.NOTHING, deadReckonStep(true, true, false, true))
    }

    @Test fun `the mapping view gets the same camera-frame turn as the display view`() {
        // Column-major: 90 degrees about +Z, and a translation.
        val turn = floatArrayOf(0f, 1f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        val refView = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 2f, 3f, 1f)
        val refMapping = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 4f, 5f, 6f, 1f)
        assertArrayEquals(refMapping, deadReckonedMappingView(refMapping, refView, refView), 1e-5f)
        // view = refView * turn (world side), so mapping = refMapping * turn.
        val view = com.hereliesaz.sphereslam.math.RigidMath.multiply(refView, turn)
        val expected = com.hereliesaz.sphereslam.math.RigidMath.multiply(refMapping, turn)
        assertArrayEquals(expected, deadReckonedMappingView(refMapping, refView, view), 1e-5f)
    }

    @Test fun `a plane hit outside its polygon is never chosen`() {
        assertNull(chooseAnchorHit(listOf(AnchorHitKind.OTHER)) { it })
        val hits = listOf(AnchorHitKind.OTHER, AnchorHitKind.DEPTH_OR_POINT, AnchorHitKind.PLANE_IN_POLYGON)
        assertEquals(AnchorHitKind.PLANE_IN_POLYGON, chooseAnchorHit(hits) { it })
        assertEquals(AnchorHitKind.DEPTH_OR_POINT, chooseAnchorHit(hits.dropLast(1)) { it })
        val outdoors = listOf(AnchorHitKind.BUILDING, AnchorHitKind.DEPTH_OR_POINT)
        assertEquals(AnchorHitKind.DEPTH_OR_POINT, chooseAnchorHit(outdoors) { it })
        assertEquals(AnchorHitKind.BUILDING, chooseAnchorHit(outdoors.take(1)) { it })
    }

    @Test fun `an anchor request waits for tracking and expires`() {
        assertEquals(AnchorRequestAction.WAIT, anchorRequestAction(false, 0))
        assertEquals(AnchorRequestAction.ESTABLISH, anchorRequestAction(true, 500))
        assertEquals(AnchorRequestAction.DROP, anchorRequestAction(true, ANCHOR_REQUEST_TTL_MS + 1))
    }

    @Test fun `a paused anchor is not dead`() {
        assertFalse(isAnchorDead(TrackingState.PAUSED))
        assertFalse(isAnchorDead(TrackingState.TRACKING))
        assertTrue(isAnchorDead(TrackingState.STOPPED))
    }

    @Test fun `perception is composited only when a layer may be drawn`() {
        assertTrue(perceptionVisible(hidden = false, tracking = true, anchorEstablished = false, anyLayerOn = true))
        assertFalse(perceptionVisible(hidden = true, tracking = true, anchorEstablished = false, anyLayerOn = true))
        assertFalse(perceptionVisible(hidden = false, tracking = false, anchorEstablished = false, anyLayerOn = true))
        assertFalse(perceptionVisible(hidden = false, tracking = true, anchorEstablished = true, anyLayerOn = true))
        assertFalse(perceptionVisible(hidden = false, tracking = true, anchorEstablished = false, anyLayerOn = false))
    }
}
