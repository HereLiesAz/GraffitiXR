package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepOrderTest {
    private val begun = StepPlan(current = 2, done = setOf(0, 1), picture = "p")

    @Test
    fun `changing colour or order starts the coats again`() {
        for (next in listOf(begun.withColours(true), begun.withKeepDoodle(true))) {
            assertEquals(0, next.current)
            assertTrue(next.done.isEmpty())
        }
        assertEquals(begun, begun.withColours(false))
        assertEquals(begun, begun.withKeepDoodle(false))
    }

    @Test
    fun `keeping the Doodle rules out cover under without forgetting it`() {
        assertTrue(StepPlan().paintsUnder)
        assertFalse(StepPlan(keepDoodle = true).paintsUnder)
        assertTrue(StepPlan(keepDoodle = true).coverUnder)
    }
}
