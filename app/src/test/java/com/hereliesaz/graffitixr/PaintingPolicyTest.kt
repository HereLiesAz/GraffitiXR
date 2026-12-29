package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.common.model.Stage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaintingPolicyTest {

    @Test
    fun `the screen stays on wherever the artist works from it, and never in the Library`() {
        for (mode in listOf(EditorMode.AR, EditorMode.OVERLAY, EditorMode.TRACE)) {
            assertTrue(mode.name, keepScreenAwake(mode, onLibrary = false, touchLocked = false, markingFirstWall = false))
            assertFalse(mode.name, keepScreenAwake(mode, onLibrary = true, touchLocked = false, markingFirstWall = false))
        }
        assertFalse(keepScreenAwake(EditorMode.MOCKUP, onLibrary = false, touchLocked = false, markingFirstWall = false))
        assertTrue(keepScreenAwake(EditorMode.MOCKUP, onLibrary = true, touchLocked = false, markingFirstWall = true))
    }

    @Test
    fun `a pocketed screen dims over everything, and sunlight is full brightness at the wall`() {
        fun brightness(mode: EditorMode, pocket: Boolean = false, sun: Boolean = false, locked: Boolean = false, tier: Int = 0) =
            screenBrightnessOverride(
                mode, onLibrary = false, touchLocked = locked, pocketDimmed = pocket, sunlight = sun, batteryTier = tier,
            )
        assertEquals(POCKET_BRIGHTNESS, brightness(EditorMode.TRACE, pocket = true, locked = true)!!, 0f)
        assertEquals(1f, brightness(EditorMode.AR, sun = true)!!, 0f)
        assertEquals(0.85f, brightness(EditorMode.OVERLAY, sun = true, tier = 2)!!, 0f)
        assertEquals(1f, brightness(EditorMode.TRACE, locked = true, tier = 3)!!, 0f)
        assertNull(brightness(EditorMode.AR))
        assertNull(brightness(EditorMode.MOCKUP, sun = true))
    }

    @Test
    fun `curtain screens ask before Back leaves`() {
        assertTrue(hasCurtainGesture(EditorMode.AR, Stage.PAINT))
        assertTrue(hasCurtainGesture(EditorMode.OVERLAY, null))
        assertFalse(hasCurtainGesture(EditorMode.AR, Stage.PLACE))
        assertFalse(confirmsSecondPress(askedAt = 0L, now = 100L))
        assertTrue(confirmsSecondPress(askedAt = 100L, now = 100L + CONFIRM_WINDOW_MS))
        assertFalse(confirmsSecondPress(askedAt = 100L, now = 101L + CONFIRM_WINDOW_MS))
    }

    @Test
    fun `tone and the lock are not the placement`() {
        assertFalse(ModeAdjustment(opacity = 0.3f, isTransformLocked = true).isPlaced())
        assertTrue(ModeAdjustment(rotationY = 5f).isPlaced())
    }

    @Test
    fun `a typed width becomes a scale change`() {
        assertEquals(2f, widthScaleFactor("3", currentMeters = 1.5f, imperial = false)!!, 1e-5f)
        assertEquals(0.5f, widthScaleFactor(" 0,75 ", currentMeters = 1.5f, imperial = false)!!, 1e-5f)
        assertEquals(1f, widthScaleFactor("3.28084", currentMeters = 1f, imperial = true)!!, 1e-5f)
        for (bad in listOf("", "abc", "0", "-2", "NaN", "Infinity")) {
            assertNull(bad, widthScaleFactor(bad, currentMeters = 1f, imperial = false))
        }
        assertNull(widthScaleFactor("1", currentMeters = 0f, imperial = false))
    }

    @Test
    fun `grid cells are square, run edge to edge, and keep the remainder last`() {
        assertEquals(listOf(0f, 100f, 200f, 300f, 400f), gridLines(400, 100f))
        assertEquals(listOf(0f, 100f, 200f, 250f), gridLines(250, 100f))
        assertTrue(gridLines(0, 100f).isEmpty())
    }

    @Test
    fun `a shared archive is handed over once, and Trace's lock lets nothing through`() {
        val activity = File("src/main/java/com/hereliesaz/graffitixr/MainActivity.kt").readText()
        assertTrue(activity.contains("editorViewModel.onShareProjectUriConsumed()"))
        assertTrue(activity.contains("onClick = { editorViewModel.shareProject() }"))
        assertTrue(activity.contains("gestures = editorUiState.editorMode != EditorMode.TRACE"))
    }

    @Test
    fun `only moving off Place ends a capture, so Recapture works from Paint`() {
        val stage = com.hereliesaz.graffitixr.common.model.Stage.entries
        val (picture, place, paint) = stage
        assertTrue(movedOffPlace(place, paint))
        assertTrue(movedOffPlace(place, picture))
        assertFalse(movedOffPlace(paint, paint))
        assertFalse(movedOffPlace(paint, place))
    }
}
