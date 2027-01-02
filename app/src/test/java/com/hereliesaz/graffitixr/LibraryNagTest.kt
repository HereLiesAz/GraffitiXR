package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryNagTest {
    private fun due(
        gift: Boolean = true,
        rate: Boolean = true,
        today: Long = 100,
        giftDay: Long? = null,
        rateDay: Long? = null,
        rated: Boolean = false,
    ) = LibraryNag.due(gift, rate, today, giftDay, rateDay, rated)

    @Test
    fun `the gift comes first and the review ask on a later day`() {
        assertEquals(Nag.GIFT, due())
        assertNull(due(giftDay = 100))
        assertEquals(Nag.RATE, due(giftDay = 99))
    }

    @Test
    fun `each returns after a week`() {
        assertNull(due(giftDay = 95, rateDay = 94))
        assertEquals(Nag.GIFT, due(giftDay = 93, rateDay = 99))
        assertEquals(Nag.GIFT, due(gift = true, rate = false, giftDay = 90))
        assertEquals(Nag.RATE, due(giftDay = 99, rateDay = 93))
    }

    @Test
    fun `a weekly visitor gets each in turn`() {
        assertEquals(Nag.RATE, due(giftDay = 90))
        assertEquals(Nag.GIFT, due(giftDay = 80, rateDay = 90))
        assertEquals(Nag.RATE, due(giftDay = 90, rateDay = 80))
    }

    @Test
    fun `asking never depends on the gift, and stops once they have gone to rate`() {
        assertEquals(Nag.RATE, due(gift = false))
        assertNull(due(gift = false, rated = true))
        assertNull(due(gift = false, rate = false))
    }
}
