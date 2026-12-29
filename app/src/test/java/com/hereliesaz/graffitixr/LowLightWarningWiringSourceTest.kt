package com.hereliesaz.graffitixr

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AR HUD must surface the low-light warning (device session 2026-12-07). */
class LowLightWarningWiringSourceTest {
    @Test fun `MainActivity shows the policy-driven too-dark pill`() {
        val src = File("src/main/java/com/hereliesaz/graffitixr/MainActivity.kt").readText()
        assertTrue(src.contains("lowLight = LowLightWarningPolicy.next(lowLight, arUiState.lightLevel)"))
        // The pill's text sits inside the block the policy's result guards.
        val guarded = src.substringAfter("if (inAr && hudVisible && lowLight) {", "")
        val block = guarded.take(closingBrace(guarded))
        assertTrue(block.contains("strings.ar.scanHintTooDark"))
        // With the flashlight on, the pill no longer says to turn it on.
        assertTrue(block.contains("arUiState.isFlashlightOn"))
        assertTrue(block.contains("scan_hint_too_dark_lit"))
    }

    /** Index of the brace closing an already-open block. */
    private fun closingBrace(body: String): Int {
        var depth = 1
        for ((i, c) in body.withIndex()) {
            if (c == '{') depth++
            if (c == '}' && --depth == 0) return i
        }
        return 0
    }
}
