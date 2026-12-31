package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Guards against a duplicate tool id. [ToolsScope] keys entries by id, so a second registration
 * silently replaces the first and a tool disappears from the Tools menu.
 */
class RailIdUniquenessTest {

    @Test
    fun `no rail id is registered twice in any editor mode`() {
        for (mode in EditorMode.entries) {
            val registrations = enumerateRailItemIdRegistrations(mode)
            val duplicates = registrations.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
            assertEquals(
                "Duplicate tool ids in mode $mode would overwrite each other: $duplicates",
                emptySet<String>(),
                duplicates,
            )
        }
    }

    @Test
    fun `every mode registers the always-on entries exactly once`() {
        // The navigation spine: Open, the four top-level mode entries, the project host
        //. A mode-gated tool leaking into the always-on set would show up here as a
        // registration in a mode that should not have it.
        val alwaysOn = setOf(
            "item.open", "mode.ar", "mode.overlay", "mode.mockup", "mode.trace",
            "host.project", "proj.new", "proj.save", "proj.export", "proj.share", "proj.load", "settings",
        )
        for (mode in EditorMode.entries) {
            val registrations = enumerateRailItemIdRegistrations(mode)
            assertFalse("Trace Freeze must be reachable through the bottom lock icon, not Tools", registrations.contains("mode.trace.freeze"))
            assertEquals(
                "mode $mode is missing always-on rail entries",
                emptySet<String>(),
                alwaysOn - registrations.toSet(),
            )
        }
    }
}
