package com.hereliesaz.graffitixr.feature.ar.anchor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoAnchorTest {

    private val anchor = GeoAnchor(29.95, -90.07, -20.5, floatArrayOf(0f, 0.5f, 0f, 0.5f), 42)

    @Test
    fun `a record reads back for its own doodle only`() {
        val back = GeoAnchor.of(anchor.toList(), 42)!!
        assertEquals(anchor.latitude, back.latitude, 0.0)
        assertEquals(0.5f, back.quaternion[1], 0f)
        assertNull(GeoAnchor.of(anchor.toList(), 43))
        assertNull(GeoAnchor.of(anchor.toList().dropLast(1), 42))
    }

    @Test
    fun `only a street view grade fix counts`() {
        assertTrue(GeoAnchor.accurate(1.2, 3.0))
        assertFalse(GeoAnchor.accurate(8.0, 3.0))
        assertFalse(GeoAnchor.accurate(1.2, 25.0))
    }
}
