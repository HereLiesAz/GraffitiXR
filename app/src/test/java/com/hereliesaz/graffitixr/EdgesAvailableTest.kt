package com.hereliesaz.graffitixr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgesAvailableTest {
    private fun available(
        anchored: Boolean = false,
        measure: Boolean = false,
        savedDoodle: Boolean? = false,
        savedEdges: Boolean = false,
        outlining: Boolean = false,
        guest: Boolean = false,
    ) = edgesAvailable(anchored, measure, savedDoodle, savedEdges, outlining, guest)

    @Test
    fun `edges is a first capture method, with no doodle and no anchor`() {
        assertTrue(available())
        assertTrue(available(outlining = true))
    }

    @Test
    fun `a saved target is found again, not pre-empted by a fresh anchor`() {
        assertFalse(available(savedDoodle = true))
        assertFalse(available(savedDoodle = null))
        assertFalse(available(savedEdges = true))
        assertFalse(available(guest = true))
    }

    @Test
    fun `once anchored it needs a wall frame`() {
        assertTrue(available(anchored = true, measure = true, savedDoodle = true))
        assertFalse(available(anchored = true, measure = false))
    }
}
