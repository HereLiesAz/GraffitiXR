package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InstructionTest {

    private fun due(stage: Stage?, seen: Set<String> = emptySet(), doodle: Boolean = true, busy: Boolean = false) =
        nextInstruction(stage, hasPicture = true, hasDoodle = doodle, busy = busy, completed = seen)

    @Test
    fun `Paint shows its controls first, then the Doodle warning, then nothing`() {
        assertEquals(Instruction.PAINT, due(Stage.PAINT))
        assertEquals(Instruction.COVER_DOODLES, due(Stage.PAINT, setOf(Instruction.PAINT.key)))
        assertNull(due(Stage.PAINT, setOf(Instruction.PAINT.key, Instruction.COVER_DOODLES.key)))
    }

    @Test
    fun `Place has its own, and Paint without a Doodle gets no Doodle warning`() {
        assertEquals(Instruction.PLACE, due(Stage.PLACE))
        assertNull(due(Stage.PAINT, setOf(Instruction.PAINT.key), doodle = false))
    }

    @Test
    fun `Learning says what to do first, and never to Freeze while it shows`() {
        assertEquals(Instruction.STEPS, nextInstruction(null, true, true, false, emptySet(), steps = true))
        assertEquals(Instruction.STEPS, nextInstruction(Stage.PAINT, true, true, false, emptySet(), steps = true))
        // Paint's own tip says to Freeze, which is hidden here.
        assertEquals(
            Instruction.COVER_DOODLES,
            nextInstruction(Stage.PAINT, true, true, false, setOf(Instruction.STEPS.key), steps = true),
        )
    }

    @Test
    fun `nothing while busy, without a picture or outside the stages`() {
        assertNull(due(Stage.PAINT, busy = true))
        assertNull(due(null))
        assertNull(nextInstruction(Stage.PLACE, false, false, false, emptySet()))
    }
}
