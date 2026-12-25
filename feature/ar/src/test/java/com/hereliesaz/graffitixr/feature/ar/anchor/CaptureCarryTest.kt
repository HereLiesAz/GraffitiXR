package com.hereliesaz.graffitixr.feature.ar.anchor

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureCarryTest {
    @Test fun `the old doodle's marks are carried once per capture, however many stages install`() {
        val carried = ArrayList<FloatArray?>()
        val carry = CaptureCarry { carried += it }
        val view = FloatArray(16)
        repeat(3) { carry.once(view) }
        assertEquals(1, carried.size)
    }
}
