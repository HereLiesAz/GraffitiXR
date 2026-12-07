package com.hereliesaz.graffitixr

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AR HUD must surface the low-light warning (device session 2026-12-07). */
class LowLightWarningWiringSourceTest {
    @Test fun `MainActivity shows the policy-driven too-dark pill`() {
        val src = File("src/main/java/com/hereliesaz/graffitixr/MainActivity.kt").readText()
        assertTrue(src.contains("LowLightWarningPolicy.next("))
        assertTrue(src.contains("strings.ar.scanHintTooDark"))
    }
}
