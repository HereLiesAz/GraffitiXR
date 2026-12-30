package com.hereliesaz.graffitixr.feature.editor

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.model.ModeAdjustment

/**
 * A single undoable step: a snapshot of the design with its bitmap stripped, plus — if the edit was
 * made outside DESIGN mode — the whole-design [ModeAdjustment] for the mode it was made in.
 *
 * Since this app no longer edits pixels — the companion design app owns authoring — every undoable
 * change is a property change (transform, tone, visibility), so one snapshot type covers the whole
 * history. [oldDesign] is nullable because "no design yet" is a state the user can undo back to.
 *
 * [oldMode]/[oldModeAdjustment] exist because outside DESIGN mode, every gesture and tone control
 * writes to [ModeAdjustment], not to the design layer — a history entry that captured only the
 * design would restore an unchanged design on Undo (a visible no-op) and, worse, would leave the
 * real placement nowhere to come back from once Reset had already flattened it to identity. Both
 * null together means the snapshot was taken in DESIGN mode, where there is no mode adjustment to
 * restore.
 */
internal data class EditCommand(
    val oldDesign: Layer?,
    val oldMode: EditorMode? = null,
    val oldModeAdjustment: ModeAdjustment? = null,
)

/**
 * Owns the undo/redo stacks for the editor. Pure logic — no Android or Compose dependencies — so
 * it is fully unit-testable in isolation.
 *
 * The *application* of a command (restoring layer props) stays in the ViewModel; this class only
 * manages the stacks. When popping, the caller supplies the counterpart entry to record on the
 * opposite stack, because that entry depends on the ViewModel's current state.
 */
internal class EditHistory(private val maxStackSize: Int = 20) {
    private val undoStack = ArrayDeque<EditCommand>()
    private val redoStack = ArrayDeque<EditCommand>()

    /** What the latest push took off the redo stack, for [dropIfUnchanged]. */
    private var clearedByPush: List<EditCommand> = emptyList()

    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size

    /**
     * Records a design-property snapshot, and — outside DESIGN mode — the mode adjustment snapshot
     * alongside it. Deduplicated: a snapshot identical to the most recent one (design AND mode
     * adjustment both unchanged) is ignored (returns false). Pushing clears the redo stack.
     */
    fun pushProperty(
        designWithoutBitmap: Layer?,
        mode: EditorMode? = null,
        modeAdjustment: ModeAdjustment? = null,
    ): Boolean {
        val command = EditCommand(designWithoutBitmap, mode, modeAdjustment)
        clearedByPush = emptyList()
        if (undoStack.isNotEmpty() && undoStack.last() == command) return false
        undoStack.addLast(command)
        trim()
        clearedByPush = redoStack.toList()
        redoStack.clear()
        return true
    }

    /**
     * Takes back the newest entry when undoing it would change nothing: a gesture was recorded as it began
     * and then moved nothing. The redo entries that push discarded come back. [design] has no bitmap.
     */
    fun dropIfUnchanged(design: Layer?, adjustments: Map<EditorMode, ModeAdjustment>) {
        val command = undoStack.lastOrNull() ?: return
        val mode = command.oldMode
        val unchanged = command.oldDesign == design &&
            (mode == null || command.oldModeAdjustment == (adjustments[mode] ?: ModeAdjustment()))
        if (!unchanged) return
        undoStack.removeLast()
        if (redoStack.isEmpty()) redoStack.addAll(clearedByPush)
        clearedByPush = emptyList()
    }

    /**
     * Pops the most recent undoable command, recording [counterEntry] of it on the redo stack.
     * Returns null (and records nothing) when there is nothing to undo. A null counter entry drops the
     * command without recording one.
     */
    fun popUndo(counterEntry: (EditCommand) -> EditCommand?): EditCommand? {
        val command = undoStack.removeLastOrNull() ?: return null
        counterEntry(command)?.let { redoStack.addLast(it) }
        return command
    }

    /** Symmetric to [popUndo]: pops the most recent redoable command onto the undo stack. */
    fun popRedo(counterEntry: (EditCommand) -> EditCommand?): EditCommand? {
        val command = redoStack.removeLastOrNull() ?: return null
        counterEntry(command)?.let { undoStack.addLast(it) }
        return command
    }

    /** True if any undo or redo entry holds a design matching [predicate]. */
    fun referencesDesign(predicate: (Layer) -> Boolean): Boolean =
        undoStack.any { it.oldDesign?.let(predicate) == true } ||
            redoStack.any { it.oldDesign?.let(predicate) == true }

    /**
     * Rewrites every entry on both stacks with [transform], then drops those that would no longer
     * change anything, walking outwards from the present state ([design] without its bitmap, and
     * [adjustments] per mode). Used when something other than this device's undo moved that state:
     * an entry must not revert another peer's edit, or restore a frame that no longer exists.
     */
    fun rewrite(
        design: Layer?,
        adjustments: Map<EditorMode, ModeAdjustment>,
        transform: (EditCommand) -> EditCommand,
    ) {
        listOf(undoStack, redoStack).forEach { stack ->
            var presentDesign = design
            val present = adjustments.toMutableMap()
            val kept = ArrayDeque<EditCommand>()
            // Newest first: each entry is judged against the state it would be applied to.
            stack.asReversed().forEach { original ->
                val command = transform(original)
                val mode = command.oldMode
                val changes = command.oldDesign != presentDesign ||
                    (mode != null && command.oldModeAdjustment != (present[mode] ?: ModeAdjustment()))
                if (changes) {
                    kept.addFirst(command)
                    presentDesign = command.oldDesign
                    if (mode != null) command.oldModeAdjustment?.let { present[mode] = it }
                }
            }
            stack.clear()
            stack.addAll(kept)
        }
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }

    private fun trim() {
        if (undoStack.size > maxStackSize) undoStack.removeFirst()
    }
}
