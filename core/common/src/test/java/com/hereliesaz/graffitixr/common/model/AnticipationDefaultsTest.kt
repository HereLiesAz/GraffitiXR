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
}
