package com.hereliesaz.graffitixr.onboarding

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression: DRAW must never mount the editor's artwork renderer beneath the physical wall guide. */
class ScribbleCameraOnlySourceTest {
    private val root = File("src/main/java/com/hereliesaz/graffitixr")
    private val activity = root.resolve("MainActivity.kt").readText()
    private val drawScreen = root.resolve("onboarding/ScribbleDrawScreen.kt").readText()

    @Test fun `DRAW background is exclusively the camera preview`() {
        val branch = "if (firstRunStage == FirstRunStage.DRAW) {"
        val start = activity.indexOf(branch)
        assertTrue("Missing DRAW background branch", start >= 0)
        val otherwise = activity.indexOf("} else {", start)
        assertTrue("Missing exclusive editor branch", otherwise > start)
        val drawBackground = activity.substring(start, otherwise)
        assertTrue(drawBackground.contains("CameraPreview("))
        assertFalse(drawBackground.contains("MainScreen("))
        assertTrue(activity.substring(otherwise).trimStart().startsWith("} else {"))
        assertTrue(activity.substring(otherwise).substringBefore("onscreen@{").contains("MainScreen("))
    }

    @Test fun `DRAW owns onscreen even while loading or without camera permission`() {
        val drawUi = activity.substringAfter("onscreen@{").substringBefore("val anyModalActive")
        assertTrue(drawUi.contains("if (firstRunStage == FirstRunStage.DRAW) {"))
        assertTrue(drawUi.contains("scribble = if (hasCameraPermission) firstRunDraw else null"))
        assertTrue(drawUi.contains("return@onscreen"))
        assertTrue(drawScreen.contains("if (scribble != null)"))
        assertTrue(drawScreen.contains("ScribbleView("))
        assertFalse(drawScreen.contains("Image("))
        assertFalse(drawScreen.contains("Bitmap"))
        assertFalse(root.resolve("onboarding/ScribbleOverArtwork.kt").exists())
    }
}
