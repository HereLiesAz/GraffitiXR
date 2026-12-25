package com.hereliesaz.graffitixr.feature.ar

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** A host must be told when one of their edits was too large to reach the guest. */
class HostEditDroppedWiringTest {
    @Test fun `hosting collects dropped host edits and says so`() {
        val src = File("src/main/java/com/hereliesaz/graffitixr/feature/ar/ArViewModel.kt").readText()
        val hosting = src.substringAfter("fun startHosting()").substringBefore("invokeOnCompletion")
        assertTrue(hosting.contains("observeDroppedHostEdits()"))
        val collector = src.substringAfter("private fun observeDroppedHostEdits()").take(600)
        assertTrue(collector.contains("collaborationManager.hostEditDropped.collect"))
        assertTrue(collector.contains("R.string.ar_feedback_host_edit_too_large"))
    }
}
