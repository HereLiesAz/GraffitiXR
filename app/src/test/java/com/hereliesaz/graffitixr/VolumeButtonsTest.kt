package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeButtonsTest {

    private val buttons = VolumeButtons()
    private var now = 10_000L

    private fun press(up: Boolean, locked: Boolean = true, layers: Boolean = true, after: Long = 200L): VolumeButtons.Press {
        now += after
        return buttons.press(up, now, locked, layers)
    }

    @Test
    fun `the unlock beat unlocks without stepping a layer`() {
        val presses = listOf(press(true), press(false), press(true), press(false))
        assertTrue(presses.last().unlock)
        assertTrue(presses.all { it.consumed && it.buzz })
        assertFalse(presses.any { it.nextLayer })
    }

    @Test
    fun `Down on its own steps a layer, frozen or not`() {
        assertTrue(press(false).nextLayer)
        assertTrue(press(false).nextLayer)
        val open = press(false, locked = false)
        assertTrue(open.nextLayer && open.consumed)
    }

    @Test
    fun `Down right after Up does not step, but long after it does`() {
        press(true, locked = false)
        val down = press(false, locked = false)
        assertFalse(down.nextLayer)
        assertFalse(down.consumed)
        press(true)
        assertTrue(press(false, after = VOLUME_UNLOCK_WINDOW_MS + 1).nextLayer)
    }

    @Test
    fun `a stray Down does not spoil the unlock that follows`() {
        press(false)
        press(true)
        press(false)
        press(true)
        assertTrue(press(false).unlock)
    }

    @Test
    fun `a slow beat does not unlock`() {
        val presses = listOf(true, false, true, false).map { press(it, after = 2_000L) }
        assertFalse(presses.any { it.unlock })
    }

    @Test
    fun `without layers the buttons behave as before`() {
        assertFalse(press(false, locked = false, layers = false).consumed)
        assertFalse(press(true, locked = false).consumed)
        val frozen = press(false, layers = false)
        assertTrue(frozen.consumed)
        assertFalse(frozen.nextLayer)
    }

    @Test
    fun `layers go All, 1, 2 and round again`() {
        assertEquals(0, nextLayer(null, 2))
        assertEquals(1, nextLayer(0, 2))
        assertNull(nextLayer(1, 2))
        assertNull(nextLayer(null, 0))
    }

    @Test
    fun `only painting and tracing screens step layers`() {
        assertTrue(paintsFromLayers(EditorMode.AR, Stage.PAINT))
        assertTrue(paintsFromLayers(EditorMode.TRACE, null))
        assertTrue(paintsFromLayers(EditorMode.OVERLAY, null))
        assertFalse(paintsFromLayers(EditorMode.AR, Stage.PLACE))
        assertFalse(paintsFromLayers(EditorMode.DESIGN, Stage.PICTURE))
        assertFalse(paintsFromLayers(EditorMode.MOCKUP, null))
    }
}
