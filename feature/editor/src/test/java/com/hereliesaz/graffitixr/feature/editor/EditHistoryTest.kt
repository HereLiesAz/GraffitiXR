package com.hereliesaz.graffitixr.feature.editor

import com.hereliesaz.graffitixr.common.model.Layer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryTest {

    private fun design(id: String) = Layer(id = id, name = id)

    /** The counterpart entry a real caller would record; content is irrelevant to stack mechanics. */
    private fun counter(current: Layer?): (EditCommand) -> EditCommand = { EditCommand(current) }

    @Test
    fun `starts empty`() {
        val h = EditHistory()
        assertEquals(0, h.undoCount)
        assertEquals(0, h.redoCount)
    }

    @Test
    fun `pushProperty records a snapshot`() {
        val h = EditHistory()
        assertTrue(h.pushProperty(design("a")))
        assertEquals(1, h.undoCount)
    }

    @Test
    fun `pushProperty deduplicates an identical consecutive snapshot`() {
        val h = EditHistory()
        assertTrue(h.pushProperty(design("a")))
        assertFalse(h.pushProperty(design("a")))
        assertEquals(1, h.undoCount)
    }

    @Test
    fun `pushProperty clears the redo stack`() {
        val h = EditHistory()
        h.pushProperty(design("a"))
        h.popUndo(counter(design("b")))
        assertEquals(1, h.redoCount)

        h.pushProperty(design("c"))
        assertEquals(0, h.redoCount)
    }

    @Test
    fun `popUndo moves the command onto the redo stack`() {
        val h = EditHistory()
        h.pushProperty(design("a"))

        val popped = h.popUndo(counter(design("b")))
        assertEquals(design("a"), popped?.oldDesign)
        assertEquals(0, h.undoCount)
        assertEquals(1, h.redoCount)
    }

    @Test
    fun `popRedo moves the command back onto the undo stack`() {
        val h = EditHistory()
        h.pushProperty(design("a"))
        h.popUndo(counter(design("b")))

        val redone = h.popRedo(counter(design("a")))
        assertEquals(design("b"), redone?.oldDesign)
        assertEquals(1, h.undoCount)
        assertEquals(0, h.redoCount)
    }

    @Test
    fun `popping an empty stack returns null and records nothing`() {
        val h = EditHistory()
        assertNull(h.popUndo(counter(design("a"))))
        assertNull(h.popRedo(counter(design("a"))))
        assertEquals(0, h.undoCount)
        assertEquals(0, h.redoCount)
    }

    @Test
    fun `undo stack is capped at the configured size`() {
        val h = EditHistory(maxStackSize = 3)
        repeat(6) { h.pushProperty(design("design-$it")) }
        assertEquals(3, h.undoCount)
        // The oldest entries were dropped, so the deepest remaining is the 4th push.
        repeat(2) { h.popUndo(counter(null)) }
        assertEquals(design("design-3"), h.popUndo(counter(null))?.oldDesign)
    }

    @Test
    fun `clear empties both stacks`() {
        val h = EditHistory()
        h.pushProperty(design("a"))
        h.popUndo(counter(design("b")))
        h.clear()
        assertEquals(0, h.undoCount)
        assertEquals(0, h.redoCount)
    }

    @Test
    fun `referencesDesign sees entries on both stacks`() {
        val h = EditHistory()
        h.pushProperty(design("a"))
        h.pushProperty(design("b"))
        h.popUndo(counter(design("c")))
        // "a" remains on undo; "b" was popped and its counterpart "c" sits on redo.
        assertTrue(h.referencesDesign { it.id == "a" })
        assertTrue(h.referencesDesign { it.id == "c" })
        assertFalse(h.referencesDesign { it.id == "z" })
        h.clear()
        assertFalse(h.referencesDesign { it.id == "a" })
    }

    @Test
    fun `rewrite drops the entries that would no longer change anything`() {
        val history = EditHistory()
        val ar = com.hereliesaz.graffitixr.common.model.EditorMode.AR
        history.pushProperty(null, ar, com.hereliesaz.graffitixr.common.model.ModeAdjustment(scale = 2f))

        history.rewrite(null, emptyMap()) { it.copy(oldMode = null, oldModeAdjustment = null) }

        assertEquals(0, history.undoCount)
    }

    @org.junit.Test
    fun `an entry that would change nothing is taken back with the redo it discarded`() {
        val history = EditHistory()
        val mode = com.hereliesaz.graffitixr.common.model.EditorMode.TRACE
        val before = com.hereliesaz.graffitixr.common.model.ModeAdjustment(scale = 1f)
        val after = com.hereliesaz.graffitixr.common.model.ModeAdjustment(scale = 2f)
        history.pushProperty(null, mode, before)
        history.popUndo { com.hereliesaz.graffitixr.feature.editor.EditCommand(null, mode, after) }
        org.junit.Assert.assertEquals(1, history.redoCount)

        // A gesture begins (entry pushed, redo dropped) and ends having moved nothing.
        history.pushProperty(null, mode, before)
        history.dropIfUnchanged(null, mapOf(mode to before))

        org.junit.Assert.assertEquals(0, history.undoCount)
        org.junit.Assert.assertEquals(1, history.redoCount)
    }

    @org.junit.Test
    fun `an entry that changed something stays`() {
        val history = EditHistory()
        val mode = com.hereliesaz.graffitixr.common.model.EditorMode.TRACE
        history.pushProperty(null, mode, com.hereliesaz.graffitixr.common.model.ModeAdjustment(scale = 1f))
        history.dropIfUnchanged(null, mapOf(mode to com.hereliesaz.graffitixr.common.model.ModeAdjustment(scale = 2f)))
        org.junit.Assert.assertEquals(1, history.undoCount)
    }
}
