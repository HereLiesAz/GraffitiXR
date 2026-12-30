package com.hereliesaz.graffitixr.feature.ar

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The builder needs native and OpenCV, so the wiring is pinned in source. */
class DoodleUsableEarlySourceTest {
    private fun source(path: String) =
        File("src/main/java/com/hereliesaz/graffitixr/feature/ar/$path").readText()

    @Test
    fun `the first run counts the Doodle as built once the early install succeeds`() {
        assertTrue(source("ArViewModel.kt").contains("onUsable = { doodleBuilt = true }"))
        assertTrue(source("anchor/MetricDoodleBuilder.kt").contains("onUsable()"))
    }
}
