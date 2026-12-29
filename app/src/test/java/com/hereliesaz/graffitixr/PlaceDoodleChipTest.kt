package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceDoodleChipTest {
    @Test
    fun `edges replaces the doodle chip once a doodle exists`() {
        assertTrue(showDoodleChip(available = true, existingDoodle = false, edgesUsable = false))
        assertTrue(showDoodleChip(available = true, existingDoodle = true, edgesUsable = false))
        assertFalse(showDoodleChip(available = true, existingDoodle = true, edgesUsable = true))
        assertFalse(showDoodleChip(available = false, existingDoodle = false, edgesUsable = false))
    }

    @Test
    fun `the doodle stays reachable through tools when its chip is gone`() {
        assertFalse("doodle.create" in ownedTools(redoDoodle = true))
        assertEquals(CHROME_OWNED_TOOLS, ownedTools(redoDoodle = false))
    }
}
