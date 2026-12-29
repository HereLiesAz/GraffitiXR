package com.hereliesaz.graffitixr.ui.coop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkViewSwipeTest {
    @Test
    fun `only a swipe starting in the top band counts`() {
        assertTrue(startsInSwipeBand(10f, 2000, 0f))
        assertTrue(startsInSwipeBand(600f, 2000, 120f))
        assertFalse(startsInSwipeBand(100f, 2000, 120f))
        assertFalse(startsInSwipeBand(900f, 2000, 0f))
    }

    @Test
    fun `only a clearly horizontal drag is taken from the design`() {
        assertEquals(SwipeVerdict.UNDECIDED, classifySwipe(3f, 2f, 18f))
        assertEquals(SwipeVerdict.OURS, classifySwipe(-40f, 5f, 18f))
        assertEquals(SwipeVerdict.NOT_OURS, classifySwipe(30f, 25f, 18f))
        assertEquals(SwipeVerdict.NOT_OURS, classifySwipe(2f, 40f, 18f))
    }
}
