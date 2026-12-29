package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.design.help.HelpTopic
/**
 * One action the editor offers outside the three stages: a mode, a project command, a design toggle.
 * Replaces the rail's item registry. [hostId] groups a sub-item under its host; [route] makes a host a
 * mode switch; [active] is what the rail drew as a highlight; [alert] marks something that needs a look.
 */
data class ToolEntry(
    val id: String,
    val text: String,
    val help: HelpTopic,
    val hostId: String? = null,
    val route: String? = null,
    val disabled: Boolean = false,
    val active: Boolean = false,
    val alert: Boolean = false,
    val options: List<String> = emptyList(),
    val selectedOption: String? = null,
    val onClick: (() -> Unit)? = null,
)

/**
 * Collects [ToolEntry]s. The function names are the rail DSL's, kept so every action's wiring (and the
 * source-level wiring test that reads it) survives the removal of the rail. Presentation arguments the
 * rail needed (colour, shape, classifiers, expansion) are gone; the sheet owns presentation.
 */
class ToolsScope {
    private val collected = LinkedHashMap<String, ToolEntry>()

    val entries: List<ToolEntry> get() = collected.values.toList()

    fun azRailHostItem(
        id: String,
        text: String,
        help: HelpTopic,
        route: String? = null,
        disabled: Boolean = false,
        /** A top-level entry that is an action, not a folder or a route (Settings). */
        onClick: (() -> Unit)? = null,
    ) = put(ToolEntry(id, text, help, route = route, disabled = disabled, onClick = onClick))

    fun azRailSubHostItem(id: String, hostId: String, text: String, help: HelpTopic, disabled: Boolean = false) =
        put(ToolEntry(id, text, help, hostId = hostId, disabled = disabled))

    fun azRailSubItem(
        id: String,
        hostId: String,
        text: String,
        help: HelpTopic,
        disabled: Boolean = false,
        onClick: () -> Unit,
    ) = put(ToolEntry(id, text, help, hostId = hostId, disabled = disabled, onClick = onClick))

    fun azRailSubCycler(
        id: String,
        hostId: String,
        options: List<String>,
        selectedOption: String,
        help: HelpTopic,
        disabled: Boolean = false,
        onClick: () -> Unit,
    ) = put(
        ToolEntry(id, selectedOption, help, hostId = hostId, disabled = disabled,
            options = options, selectedOption = selectedOption, onClick = onClick)
    )

    /** What the rail drew as a highlight. */
    fun azHighlight(id: String, active: Boolean = true) = update(id) { it.copy(active = active) }

    /** What the rail drew as a notice or warning badge. */
    fun azItemState(id: String, alert: Boolean) = update(id) { it.copy(alert = alert) }

    private fun put(e: ToolEntry) { collected[e.id] = e }
    private fun update(id: String, f: (ToolEntry) -> ToolEntry) { collected[id]?.let { collected[id] = f(it) } }
}

/** Runs [block] against a fresh scope and returns what it registered. */
fun buildTools(block: ToolsScope.() -> Unit): List<ToolEntry> = ToolsScope().apply(block).entries
