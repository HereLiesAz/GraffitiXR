package com.hereliesaz.graffitixr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Freeze starts from the lock icon in the bottom row, never from a pill floating over other controls. */
class FreezeButtonSourceTest {
    private val source = File("src/main/java/com/hereliesaz/graffitixr/StageChrome.kt").readText()

    @Test
    fun `no floating Freeze pill`() {
        assertFalse(source.contains("Pill(stringResource(DesignR.string.freeze_button)"))
    }

    @Test
    fun `lock icon starts the freeze`() {
        assertTrue(source.contains("onClick = onFreeze,"))
        assertTrue(source.contains("help = HelpTopic.FREEZE,"))
    }
}
