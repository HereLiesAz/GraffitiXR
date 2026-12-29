package com.hereliesaz.graffitixr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedProjectPolicyTest {
    @Test
    fun `a shared project waits while frozen`() {
        assertFalse(SharedProjectPolicy.shouldImport(pending = true, frozen = true))
        assertTrue(SharedProjectPolicy.shouldImport(pending = true, frozen = false))
        assertFalse(SharedProjectPolicy.shouldImport(pending = false, frozen = false))
    }

    @Test
    fun `a shared project never replaces an open one`() {
        assertFalse(SharedProjectPolicy.openAfterImport("open-project"))
        assertTrue(SharedProjectPolicy.openAfterImport(null))
    }
}
