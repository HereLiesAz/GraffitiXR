package com.hereliesaz.graffitixr.design.components

import org.junit.Assert.assertEquals
import org.junit.Test

class UiTurnTest {

    @Test
    fun `only a button with equal sides turns`() {
        assertEquals(true, isSquare(48, 48))
        assertEquals(true, isSquare(126, 127))
        assertEquals(false, isSquare(56, 48))
    }

    @Test
    fun `controls turn against the phone`() {
        assertEquals(0, uiTurn(2, 0, 90))
        assertEquals(270, uiTurn(92, 0, 0))
        assertEquals(90, uiTurn(268, 0, 0))
    }

    @Test
    fun `a window the system already turned is not turned twice`() {
        assertEquals(0, uiTurn(270, 1, 90))
        assertEquals(0, uiTurn(90, 3, 270))
    }

    @Test
    fun `diagonals, upside down and flat keep the last turn`() {
        assertEquals(90, uiTurn(45, 0, 90))
        assertEquals(270, uiTurn(180, 0, 270))
        assertEquals(90, uiTurn(-1, 0, 90))
    }
}
