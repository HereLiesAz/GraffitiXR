package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AnticipationDefaultsTest {
    /** Latitude, longitude and roll all start at 2. */
    @Test
    fun `latitude longitude and roll default to two`() {
        val d = AnticipationSettings.DEFAULT
        assertEquals(2, d.latitude)
        assertEquals(2, d.longitude)
        assertEquals(2, d.roll)
    }

    /** None of the three goes past 5, however it is set. */
    @Test
    fun `latitude longitude and roll cap at five`() {
        val s = AnticipationSettings(latitude = 24, longitude = 6, roll = 12).sanitized()
        assertEquals(5, s.latitude)
        assertEquals(5, s.longitude)
        assertEquals(5, s.roll)
    }
}
