package com.hereliesaz.graffitixr.core.collaboration.session

import com.hereliesaz.graffitixr.common.model.StepLink
import com.hereliesaz.graffitixr.common.model.StepSource
import com.hereliesaz.graffitixr.common.model.BrushStroke
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend.ARCORE
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend.SPHERESLAM
import com.hereliesaz.graffitixr.common.model.LayerProps
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.common.model.Op
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestOpPolicyTest {
    @Test
    fun `AR placement crosses only between peers on the same backend`() {
        val ar = Op.ModeTransform("AR", ModeAdjustment(scale = 2f))
        assertTrue(GuestOpPolicy.allows(ar, ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(ar, ARCORE, SPHERESLAM))
        assertFalse(GuestOpPolicy.allows(ar, SPHERESLAM, ARCORE))
        assertFalse(GuestOpPolicy.allows(ar, null, ARCORE)) // host backend not known yet
    }

    @Test
    fun `screen-space modes and design state cross freely`() {
        assertTrue(GuestOpPolicy.allows(Op.ModeTransform("TRACE", ModeAdjustment()), ARCORE, SPHERESLAM))
        assertTrue(GuestOpPolicy.allows(Op.DesignProps(LayerProps(opacity = 0.5f)), ARCORE, SPHERESLAM))
        assertTrue(GuestOpPolicy.allows(Op.DesignTransform(List(16) { 0f }), ARCORE, ARCORE))
    }

    @Test
    fun `a guest's rendered pixels are not sent (the host persists source plus effect flags)`() {
        assertFalse(GuestOpPolicy.allows(Op.DesignBitmapReplace(byteArrayOf(1)), ARCORE, ARCORE))
    }

    @Test
    fun `a guest cannot replace the design`() {
        val layer = com.hereliesaz.graffitixr.common.model.Layer(id = "x", name = "x", uri = null)
        assertFalse(GuestOpPolicy.allows(Op.DesignReplace(layer), ARCORE, ARCORE))
    }

    @Test
    fun `a measured wall width crosses between any backends, if plausible`() {
        assertTrue(GuestOpPolicy.allows(Op.WallWidth(6.5f), ARCORE, SPHERESLAM))
        assertTrue(GuestOpPolicy.allows(Op.WallWidth(6.5f), SPHERESLAM, ARCORE))
        assertTrue(GuestOpPolicy.allows(Op.WallWidth(6.5f), null, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.WallWidth(0f), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.WallWidth(-1f), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.WallWidth(Float.NaN), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.WallWidth(Float.POSITIVE_INFINITY), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.WallWidth(GuestOpPolicy.MAX_WALL_WIDTH_M + 1f), ARCORE, ARCORE))
    }

    @Test
    fun `a surface outline crosses between any backends if it is empty or a plausible polygon`() {
        val ok = listOf(0f, 0f, 4f, 0f, 4f, 3f)
        assertTrue(GuestOpPolicy.allows(Op.SurfaceOutline(ok), ARCORE, SPHERESLAM))
        assertTrue(GuestOpPolicy.allows(Op.SurfaceOutline(ok), null, ARCORE))
        assertTrue("clearing is allowed", GuestOpPolicy.allows(Op.SurfaceOutline(emptyList()), ARCORE, ARCORE))
        assertFalse("two corners", GuestOpPolicy.allows(Op.SurfaceOutline(listOf(0f, 0f, 1f, 1f)), ARCORE, ARCORE))
        assertFalse("odd length", GuestOpPolicy.allows(Op.SurfaceOutline(ok + 1f), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.SurfaceOutline(listOf(0f, 0f, 4f, 0f, Float.NaN, 3f)), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(
            Op.SurfaceOutline(listOf(0f, 0f, 4f, 0f, GuestOpPolicy.MAX_OUTLINE_COORD_M + 1f, 3f)), ARCORE, ARCORE))
        val tooMany = List(2 * (GuestOpPolicy.MAX_OUTLINE_VERTICES + 1)) { it.toFloat() }
        assertFalse(GuestOpPolicy.allows(Op.SurfaceOutline(tooMany), ARCORE, ARCORE))
    }

    @Test
    fun `authoring ops this app ignores are not sent`() {
        assertFalse(GuestOpPolicy.allows(Op.StrokeComplete(BrushStroke(points = listOf(1f))), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(Op.TextContentChange("x"), ARCORE, ARCORE))
    }

    @Test
    fun `a guest may move the Learning plan but not say what was seen covered`() {
        val share = Op.StepShare(StepSource.TONES, 4, 1, listOf(0), true, true, emptyList(), List(64) { 10 }, 1f)
        assertTrue(GuestOpPolicy.allows(share, ARCORE, SPHERESLAM))
        assertTrue(GuestOpPolicy.allows(share, null, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(current = StepLink.MAX_COATS + 1), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(done = listOf(StepLink.MAX_COATS)), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(tones = 99), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(sheets = List(StepLink.MAX_COATS + 1) { 0L }), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(current = 4096), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(signature = emptyList()), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(covered = 0), ARCORE, ARCORE))
        assertTrue(GuestOpPolicy.allows(share.copy(line = 11, lineDone = listOf(10)), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(line = -1), ARCORE, ARCORE))
        assertFalse(GuestOpPolicy.allows(share.copy(lineDone = listOf(1_000_000)), ARCORE, ARCORE))
    }

    @Test
    fun `only the camera phone sends the strokes`() {
        val lines = Op.StepLines("1.a", listOf(0), listOf(listOf(0, 0, 10, 10)))
        assertFalse(GuestOpPolicy.allows(lines, ARCORE, ARCORE))
    }
}
