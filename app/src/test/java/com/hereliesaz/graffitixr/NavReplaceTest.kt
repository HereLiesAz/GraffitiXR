package com.hereliesaz.graffitixr

import androidx.navigation.NavController
import androidx.navigation.NavOptionsBuilder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavReplaceTest {
    @Test
    fun `navigating replaces the current destination`() {
        val controller = mockk<NavController>()
        val options = slot<NavOptionsBuilder.() -> Unit>()
        every { controller.currentDestination?.route } returns "library"
        every { controller.navigate("editor", capture(options)) } just runs

        controller.replaceWith("editor")

        val built = NavOptionsBuilder().apply(options.captured)
        assertEquals("library", built.popUpToRoute)
        assertTrue(built.launchSingleTop)
    }
}
