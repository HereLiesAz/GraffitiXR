package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkIntroTest {
    @Test
    fun `setup, then the tripod phone, then the hand phone before and after it locks`() {
        assertEquals(
            listOf("SETUP", "TRIPOD", "HAND_SEARCHING", "HAND_LOCKED"),
            LinkScene.entries.map { it.name },
        )
        assertEquals(listOf(0f, -1.2f, 1.2f, 1.2f), LinkScene.entries.map { it.focus })
        assertEquals(1f, LinkScene.SETUP.zoom)
    }
}
