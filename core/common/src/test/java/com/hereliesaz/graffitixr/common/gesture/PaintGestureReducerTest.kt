package com.hereliesaz.graffitixr.common.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintGestureReducerTest {
    // 1 px = 1 dp keeps the arithmetic readable. Screen 1000 x 2000.
    private val cfg = PaintGestureConfig(pxPerDp = 1f)
    private val w = 1000f
    private val h = 2000f

    private fun PaintGestureState.send(vararg inputs: PaintGestureInput): Pair<PaintGestureState, List<PaintGestureResult>> {
        var s = this
        val out = ArrayList<PaintGestureResult>()
        for (i in inputs) {
            val r = PaintGestureReducer.reduce(s, i, cfg)
            s = r.state
            out += r
        }
        return s to out
    }

    private fun down(x: Float, y: Float) = PaintGestureInput.Down(x, y, w, h)
    private fun move(x: Float, y: Float) = PaintGestureInput.Move(x, y)

    @Test fun `vertical drag up raises opacity by the documented constant`() {
        val start = PaintGestureState(opacity = 0.5f)
        val (s, _) = start.send(down(500f, 1000f), move(500f, 1000f - 100f), move(500f, 1000f - 150f))
        // Anchor is the lock point (y=900), 50dp further up = +50/300.
        assertEquals(0.5f + 50f / PaintGestureConfig.OPACITY_RANGE_DP, s.opacity, 1e-4f)
    }

    @Test fun `full range sweep is OPACITY_RANGE_DP`() {
        val start = PaintGestureState(opacity = 0f)
        val y0 = 1500f
        val (s, _) = start.send(down(500f, y0), move(500f, y0 - 20f), move(500f, y0 - 20f - PaintGestureConfig.OPACITY_RANGE_DP))
        assertEquals(1f, s.opacity, 1e-4f)
    }

    @Test fun `vertical drag down lowers opacity and clamps at zero`() {
        val start = PaintGestureState(opacity = 0.2f)
        val (s, _) = start.send(down(500f, 500f), move(500f, 520f), move(500f, 1500f))
        assertEquals(0f, s.opacity, 0f)
    }

    @Test fun `opacity clamps at one`() {
        val (s, _) = PaintGestureState(opacity = 0.9f).send(down(500f, 1900f), move(500f, 1850f), move(500f, 0f))
        assertEquals(1f, s.opacity, 0f)
    }

    @Test fun `density scales the opacity range`() {
        val dense = PaintGestureConfig(pxPerDp = 2f)
        var s = PaintGestureState(opacity = 0f)
        val inputs = listOf(down(500f, 1900f), move(500f, 1800f), move(500f, 1800f - 300f))
        for (i in inputs) s = PaintGestureReducer.reduce(s, i, dense).state
        // 300 px at 2 px/dp is 150 dp = half the range.
        assertEquals(0.5f, s.opacity, 1e-4f)
    }

    @Test fun `opacity result is reported only when it changes`() {
        val (_, rs) = PaintGestureState(opacity = 0.5f).send(down(500f, 1000f), move(500f, 990f), move(500f, 900f))
        assertNull(rs[0].opacity)
        assertNull(rs[1].opacity) // the locking move is the anchor, so no change yet
        assertTrue(rs[2].opacity != null)
    }

    @Test fun `movement inside slop does nothing and keeps the press`() {
        val (s, rs) = PaintGestureState().send(down(500f, 1000f), move(505f, 1004f))
        assertEquals(GesturePhase.PRESSED, s.phase)
        assertEquals(GestureAxis.NONE, s.axis)
        assertNull(rs[1].opacity)
        assertNull(rs[1].curtain)
    }

    @Test fun `edge start pulls a curtain under the finger`() {
        val (s, rs) = PaintGestureState().send(down(5f, 1000f), move(60f, 1002f), move(400f, 1002f))
        assertEquals(Curtain(CurtainEdge.LEFT, 0.4f), s.curtain)
        assertEquals(Curtain(CurtainEdge.LEFT, 0.4f), rs[2].curtain)
        assertEquals(GestureAxis.HORIZONTAL, s.axis)
    }

    @Test fun `right edge pulls from the right`() {
        val (s, _) = PaintGestureState().send(down(995f, 1000f), move(940f, 1000f), move(700f, 1000f))
        assertEquals(Curtain(CurtainEdge.RIGHT, 0.3f), s.curtain)
    }

    @Test fun `horizontal drag from mid screen does nothing`() {
        val (s, rs) = PaintGestureState(opacity = 0.7f).send(down(500f, 1000f), move(600f, 1000f), move(800f, 1000f))
        assertTrue(s.curtain.isNone)
        assertEquals(0.7f, s.opacity, 0f)
        assertEquals(GestureAxis.HORIZONTAL, s.axis)
        assertTrue(rs.all { it.curtain == null && it.opacity == null })
    }

    @Test fun `curtain holds where the finger lifts`() {
        val (s, _) = PaintGestureState().send(down(5f, 1000f), move(60f, 1000f), move(300f, 1000f), PaintGestureInput.Up)
        assertEquals(Curtain(CurtainEdge.LEFT, 0.3f), s.curtain)
        assertEquals(GesturePhase.IDLE, s.phase)
        assertEquals(GestureAxis.NONE, s.axis)
    }

    @Test fun `curtain holds across several lifts and unrelated vertical drags`() {
        var s = PaintGestureState().send(down(5f, 1000f), move(60f, 1000f), move(300f, 1000f), PaintGestureInput.Up).first
        s = s.send(down(600f, 1500f), move(600f, 1450f), move(600f, 1200f), PaintGestureInput.Up).first
        assertEquals(Curtain(CurtainEdge.LEFT, 0.3f), s.curtain)
        assertTrue(s.opacity == 1f) // already at max: a drag up changes nothing, curtain untouched
        s = s.send(down(600f, 1500f), PaintGestureInput.Up).first
        assertEquals(Curtain(CurtainEdge.LEFT, 0.3f), s.curtain)
    }

    @Test fun `grab from the curtain edge continues hiding`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.3f))
        // Edge at x=300; touch 20dp inside the grab zone.
        val (s, _) = held.send(down(320f, 1000f), move(350f, 1000f), move(520f, 1000f))
        // Anchor at lock x=350, finger travels 170 more = +0.17.
        assertEquals(0.3f + 0.17f, s.curtain.fraction, 1e-4f)
    }

    @Test fun `reversed grab reveals`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.5f))
        val (s, _) = held.send(down(505f, 1000f), move(450f, 1000f), move(250f, 1000f))
        assertEquals(0.5f - 0.2f, s.curtain.fraction, 1e-4f)
        assertEquals(CurtainEdge.LEFT, s.curtain.edge)
    }

    @Test fun `grab on a right curtain moves the other way`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.RIGHT, 0.4f)) // edge at x=600
        val (s, _) = held.send(down(590f, 1000f), move(540f, 1000f), move(440f, 1000f))
        assertEquals(0.4f + 0.1f, s.curtain.fraction, 1e-4f)
    }

    @Test fun `grab zone boundary`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.5f)) // edge x=500
        val inside = held.send(down(500f + PaintGestureConfig.GRAB_ZONE_DP, 1000f), move(700f, 1000f), move(800f, 1000f)).first
        assertEquals(0.5f + 0.1f, inside.curtain.fraction, 1e-4f)
        val outside = held.send(down(500f + PaintGestureConfig.GRAB_ZONE_DP + 1f, 1000f), move(700f, 1000f), move(800f, 1000f)).first
        assertEquals(0.5f, outside.curtain.fraction, 0f)
    }

    @Test fun `dragging fully back clears the curtain`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.2f))
        val (s, rs) = held.send(down(200f, 1000f), move(150f, 1000f), move(0f, 1000f))
        assertTrue(s.curtain.isNone)
        assertEquals(Curtain.NONE, s.curtain)
        assertEquals(Curtain.NONE, rs[2].curtain)
    }

    @Test fun `finger back in the origin edge zone clears even with a grab offset`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.5f))
        val (s, _) = held.send(down(520f, 1000f), move(400f, 1000f), move(20f, 1000f))
        assertTrue(s.curtain.isNone)
    }

    @Test fun `curtain clamps at fully hidden`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.9f))
        val (s, _) = held.send(down(900f, 1000f), move(950f, 1000f), move(1000f, 1000f))
        assertEquals(1f, s.curtain.fraction, 0f) // finger in the far edge zone fills it
        val (s2, _) = s.send(PaintGestureInput.Up, down(995f, 1000f), move(1000f, 1000f))
        assertEquals(1f, s2.curtain.fraction, 0f)
    }

    @Test fun `a held curtain blocks a second curtain from the opposite edge`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.3f))
        val (s, _) = held.send(down(995f, 1000f), move(900f, 1000f), move(600f, 1000f))
        assertEquals(Curtain(CurtainEdge.LEFT, 0.3f), s.curtain)
    }

    @Test fun `show whole picture resets to none`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.RIGHT, 0.6f))
        val r = PaintGestureReducer.reduce(held, PaintGestureInput.ShowWhole, cfg)
        assertEquals(Curtain.NONE, r.state.curtain)
        assertEquals(Curtain.NONE, r.curtain)
        // Idempotent: nothing to report the second time.
        assertNull(PaintGestureReducer.reduce(r.state, PaintGestureInput.ShowWhole, cfg).curtain)
    }

    @Test fun `after show whole an edge pull starts again`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.LEFT, 0.6f))
        val cleared = PaintGestureReducer.reduce(held, PaintGestureInput.ShowWhole, cfg).state
        val (s, _) = cleared.send(down(995f, 1000f), move(900f, 1000f), move(800f, 1000f))
        assertEquals(Curtain(CurtainEdge.RIGHT, 0.2f), s.curtain)
    }

    @Test fun `axis lock horizontal ignores later vertical movement`() {
        val (s, _) = PaintGestureState(opacity = 0.4f).send(
            down(5f, 1000f), move(80f, 1010f), move(300f, 400f), move(300f, 100f),
        )
        assertEquals(GestureAxis.HORIZONTAL, s.axis)
        assertEquals(0.4f, s.opacity, 0f)
        assertEquals(0.3f, s.curtain.fraction, 1e-4f)
    }

    @Test fun `axis lock vertical ignores later horizontal movement`() {
        val (s, _) = PaintGestureState(opacity = 0.4f).send(
            down(5f, 1000f), move(10f, 900f), move(700f, 800f),
        )
        assertEquals(GestureAxis.VERTICAL, s.axis)
        assertTrue(s.curtain.isNone)
        assertTrue(s.opacity > 0.4f)
    }

    @Test fun `diagonal goes to the larger delta and a tie goes vertical`() {
        val a = PaintGestureState().send(down(500f, 1000f), move(530f, 1020f)).first
        assertEquals(GestureAxis.HORIZONTAL, a.axis)
        val b = PaintGestureState().send(down(500f, 1000f), move(520f, 1030f)).first
        assertEquals(GestureAxis.VERTICAL, b.axis)
        val tie = PaintGestureState().send(down(500f, 1000f), move(520f, 980f)).first
        assertEquals(GestureAxis.VERTICAL, tie.axis)
    }

    @Test fun `vertical drag that starts at the edge changes opacity not the curtain`() {
        val (s, _) = PaintGestureState(opacity = 0.2f).send(down(4f, 1500f), move(6f, 1450f), move(8f, 1200f))
        assertTrue(s.curtain.isNone)
        assertTrue(s.opacity > 0.2f)
    }

    @Test fun `axis resets on the next touch`() {
        val s = PaintGestureState().send(down(500f, 1000f), move(500f, 900f), PaintGestureInput.Up).first
        assertEquals(GestureAxis.NONE, s.axis)
        val t = s.send(down(5f, 1000f), move(90f, 1000f), move(200f, 1000f)).first
        assertEquals(GestureAxis.HORIZONTAL, t.axis)
        assertEquals(0.2f, t.curtain.fraction, 1e-4f)
    }

    @Test fun `hold without movement opens the tray exactly once`() {
        val (s, rs) = PaintGestureState().send(down(500f, 1000f), PaintGestureInput.HoldElapsed, PaintGestureInput.HoldElapsed)
        assertTrue(rs[1].openTray)
        assertFalse(rs[2].openTray)
        assertEquals(GesturePhase.HOLD_FIRED, s.phase)
    }

    @Test fun `hold survives movement inside slop`() {
        val (_, rs) = PaintGestureState().send(down(500f, 1000f), move(504f, 1003f), PaintGestureInput.HoldElapsed)
        assertTrue(rs[2].openTray)
    }

    @Test fun `hold is cancelled by movement past slop`() {
        val (s, rs) = PaintGestureState().send(down(500f, 1000f), move(500f, 960f), PaintGestureInput.HoldElapsed)
        assertFalse(rs[2].openTray)
        assertEquals(GesturePhase.DRAGGING, s.phase)
    }

    @Test fun `hold fired ignores further movement and a late release is not a tap`() {
        val (s, rs) = PaintGestureState(opacity = 0.5f).send(
            down(5f, 1000f), PaintGestureInput.HoldElapsed, move(400f, 1000f), move(400f, 300f), PaintGestureInput.Up,
        )
        assertTrue(s.curtain.isNone)
        assertEquals(0.5f, s.opacity, 0f)
        assertFalse(rs[4].tap)
    }

    @Test fun `hold after up does nothing`() {
        val (_, rs) = PaintGestureState().send(down(500f, 1000f), PaintGestureInput.Up, PaintGestureInput.HoldElapsed)
        assertFalse(rs[2].openTray)
    }

    @Test fun `a quick release without moving is a tap`() {
        val (_, rs) = PaintGestureState().send(down(500f, 1000f), PaintGestureInput.Up)
        assertTrue(rs[1].tap)
    }

    @Test fun `a drag release is not a tap`() {
        val (_, rs) = PaintGestureState().send(down(500f, 1000f), move(500f, 900f), PaintGestureInput.Up)
        assertFalse(rs[2].tap)
    }

    @Test fun `moves with no touch are ignored`() {
        val r = PaintGestureReducer.reduce(PaintGestureState(), move(100f, 100f), cfg)
        assertEquals(PaintGestureState(), r.state)
    }

    @Test fun `curtainEdgeX per edge`() {
        assertEquals(250f, PaintGestureReducer.curtainEdgeX(Curtain(CurtainEdge.LEFT, 0.25f), 1000f), 0f)
        assertEquals(750f, PaintGestureReducer.curtainEdgeX(Curtain(CurtainEdge.RIGHT, 0.25f), 1000f), 0f)
    }

    @Test fun `top edge pulls a curtain down under the finger`() {
        val (s, _) = PaintGestureState().send(down(500f, 5f), move(500f, 60f), move(500f, 800f))
        assertEquals(Curtain(CurtainEdge.TOP, 0.4f), s.curtain)
        assertEquals(GestureAxis.VERTICAL, s.axis)
    }

    @Test fun `bottom edge pulls a curtain up under the finger`() {
        val (s, _) = PaintGestureState(opacity = 0.5f).send(down(500f, 1995f), move(500f, 1940f), move(500f, 1400f))
        assertEquals(Curtain(CurtainEdge.BOTTOM, 0.3f), s.curtain)
        assertEquals(0.5f, s.opacity, 0f)
    }

    @Test fun `vertical drag away from the edges is still opacity`() {
        val (s, _) = PaintGestureState(opacity = 0.5f).send(down(500f, 1000f), move(500f, 900f), move(500f, 850f))
        assertTrue(s.curtain.isNone)
        assertTrue(s.opacity > 0.5f)
    }

    @Test fun `a held top curtain is continued by a vertical drag from its edge`() {
        val held = PaintGestureState(curtain = Curtain(CurtainEdge.TOP, 0.25f)) // edge y=500
        val (s, _) = held.send(down(500f, 500f), move(500f, 560f), move(500f, 700f))
        assertEquals(CurtainEdge.TOP, s.curtain.edge)
        assertTrue(s.curtain.fraction > 0.25f)
    }

    @Test fun `curtainEdgeY per edge`() {
        assertEquals(500f, PaintGestureReducer.curtainEdgeY(Curtain(CurtainEdge.TOP, 0.25f), 2000f), 0f)
        assertEquals(1500f, PaintGestureReducer.curtainEdgeY(Curtain(CurtainEdge.BOTTOM, 0.25f), 2000f), 0f)
    }
}
