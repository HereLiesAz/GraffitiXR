package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryNagTest {
    private fun due(
        gift: Boolean = true,
        rate: Boolean = true,
        today: Long = 100,
        shownDay: Long? = null,
        rated: Boolean = false,
    ) = LibraryNag.due(gift, rate, today, shownDay, rated)

    @Test
    fun `the sheet holds both, and neither needs the other`() {
        assertEquals(setOf(Nag.GIFT, Nag.RATE), due())
        assertEquals(setOf(Nag.GIFT), due(rate = false))
        assertEquals(setOf(Nag.GIFT), due(rated = true))
        assertEquals(setOf(Nag.RATE), due(gift = false))
        assertEquals(emptySet<Nag>(), due(gift = false, rated = true))
    }

    @Test
    fun `it returns after a week`() {
        assertEquals(emptySet<Nag>(), due(shownDay = 100))
        assertEquals(emptySet<Nag>(), due(shownDay = 94))
        assertEquals(setOf(Nag.GIFT, Nag.RATE), due(shownDay = 93))
    }
}
