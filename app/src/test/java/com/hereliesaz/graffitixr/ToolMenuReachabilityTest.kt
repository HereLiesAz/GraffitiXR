package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.common.model.EditorMode
import compose.conveyance.foundation.ConveyMenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the real Tools menu builder over the registry's shape (the enumerator's ids, their hosts from
 * [RAIL_ITEM_HOST_ID]): every tool must be reachable through the menu, or be one the stage chrome
 * offers itself. Co-op was silently unreachable because its host is itself a sub-item.
 */
class ToolMenuReachabilityTest {

    private val modeRoutes = mapOf(
        "mode.ar" to "AR", "mode.overlay" to "OVERLAY", "mode.mockup" to "MOCKUP", "mode.trace" to "TRACE",
    )

    private fun registry(mode: EditorMode): List<ToolEntry> {
        val ids = enumerateRailItemIds(mode)
        val hosts = RAIL_ITEM_HOST_ID.values.toSet()
        return buildTools {
            for (id in ids) {
                val host = RAIL_ITEM_HOST_ID[id]
                when {
                    host == null && (id in hosts || id in modeRoutes) ->
                        azRailHostItem(id = id, help = HelpTopic.MORE, text = id, route = modeRoutes[id])
                    host == null -> azRailHostItem(id = id, help = HelpTopic.MORE, text = id, onClick = {})
                    id in hosts -> azRailSubHostItem(id = id, help = HelpTopic.MORE, hostId = host, text = id)
                    else -> azRailSubItem(id = id, help = HelpTopic.MORE, hostId = host, text = id) {}
                }
            }
        }
    }

    private fun keys(items: List<ConveyMenuItem>): List<Any?> =
        items.flatMap { listOf<Any?>(it.key) + keys(it.children) }

    @Test
    fun `every tool is reachable through the Tools menu or the stage chrome`() {
        for (mode in EditorMode.entries) {
            val tools = registry(mode)
            val menu = toolMenu(tools, mode.name, {})
            val reachable = keys(menu.items).toSet()
            val hosts = RAIL_ITEM_HOST_ID.values.toSet()
            val leaves = tools.map { it.id }.filter { it !in hosts && it !in modeRoutes }
            val lost = leaves.filter { it !in reachable && it !in CHROME_OWNED_TOOLS }
            assertEquals("unreachable in $mode", emptyList<String>(), lost)
            assertTrue("a listed tool has no action", menu.actions.keys.all { it in reachable })
        }
    }

    @Test
    fun `a mode's tools stand in the list, not in a folder for the mode`() {
        var joined = 0
        val tools = buildTools {
            azRailHostItem(id = "mode.ar", help = HelpTopic.MORE, text = "AR", route = "AR")
            azRailSubHostItem(id = "coop", help = HelpTopic.MORE, hostId = "mode.ar", text = "Co-op")
            azRailSubItem(id = "coop.join", help = HelpTopic.MORE, hostId = "coop", text = "Join") { joined++ }
            azRailHostItem(id = "mode.overlay", help = HelpTopic.MORE, text = "Overlay", route = "OVERLAY")
            azRailSubItem(id = "mode.overlay.gyro", help = HelpTopic.MORE, hostId = "mode.overlay", text = "Gyro") {}
        }
        val menu = toolMenu(tools, "DESIGN", {})
        // The menu opens upward, so it lists from the bottom.
        assertEquals(listOf("coop", "mode.overlay", "mode.overlay.gyro"), menu.items.map { it.key }.asReversed())
        menu.actions.getValue("coop.join").invoke()
        assertEquals(1, joined)
    }

    @Test
    fun `a disabled tool and a folder left empty are not listed`() {
        val tools = buildTools {
            azRailHostItem(id = "host.design", help = HelpTopic.MORE, text = "Edit")
            azRailSubItem(id = "design.balance", help = HelpTopic.MORE, hostId = "host.design", text = "Balance", disabled = true) {}
        }
        assertTrue(toolMenu(tools, "DESIGN", {}).items.isEmpty())
    }
}
