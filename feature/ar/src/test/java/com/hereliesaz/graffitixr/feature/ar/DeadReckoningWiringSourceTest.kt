package com.hereliesaz.graffitixr.feature.ar

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** While ARCore is lost the drawn view must be carried round by the phone's attitude (pocket session 2026-12-07). */
class DeadReckoningWiringSourceTest {
    @Test fun `ArRenderer dead-reckons the view only while lost and anchored`() {
        val src = File("src/main/java/com/hereliesaz/graffitixr/feature/ar/rendering/ArRenderer.kt").readText()
        assertTrue(src.contains("LostTrackingDeadReckoning.apply("))
        assertTrue(src.contains("if (!anchorEstablished || earthFromCv == null || refAtt == null) return@run"))
        assertTrue(src.contains("System.arraycopy(viewMatrix, 0, deadReckonRefView, 0, 16)"))
    }
}
