package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryNagTest {
    @Test
    fun `the sheet holds both, and neither needs the other`() {
        assertEquals(setOf(Nag.GIFT, Nag.RATE), LibraryNag.due(true, true, rated = false))
        assertEquals(setOf(Nag.GIFT), LibraryNag.due(true, false, rated = false))
        assertEquals(setOf(Nag.GIFT), LibraryNag.due(true, true, rated = true))
        assertEquals(setOf(Nag.RATE), LibraryNag.due(false, true, rated = false))
        assertEquals(emptySet<Nag>(), LibraryNag.due(false, true, rated = true))
    }
}
