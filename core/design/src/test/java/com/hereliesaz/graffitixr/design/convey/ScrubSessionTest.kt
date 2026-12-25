package com.hereliesaz.graffitixr.design.convey

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrubSessionTest {

    @Test
    fun `one start before the first change and one finish per scrub`() {
        val events = mutableListOf<String>()
        val session = ScrubSession()
        repeat(2) {
            session.change { events += "start" }
            session.change { events += "start" }
            session.finish { events += "finish" }
        }
        assertEquals(listOf("start", "finish", "start", "finish"), events)
    }

    @Test
    fun `a finish with nothing changed commits nothing`() {
        var finished = 0
        ScrubSession().finish { finished++ }
        assertEquals(0, finished)
    }
}
