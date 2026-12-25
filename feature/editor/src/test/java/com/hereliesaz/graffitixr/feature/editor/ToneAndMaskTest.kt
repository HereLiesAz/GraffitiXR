package com.hereliesaz.graffitixr.feature.editor

import android.graphics.Bitmap
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.EditorUiState
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.feature.editor.ui.isGestureLocked
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneAndMaskTest {

    /** What the matrix makes of one opaque grey level, on the red channel. */
    private fun red(grey: Float, brightness: Float, inverted: Boolean): Float {
        val m = createColorMatrix(1f, 1f, brightness, 1f, 1f, 1f, inverted).values
        return m[0] * grey + m[1] * grey + m[2] * grey + m[3] * 255f + m[4]
    }

    @Test
    fun `raising light brightens an inverted picture`() {
        assertEquals(155f, red(100f, 0f, inverted = true), 0.01f)
        assertTrue(red(100f, 0.2f, inverted = true) > red(100f, 0f, inverted = true))
    }

    @Test
    fun `masking never makes a transparent pixel opaque`() {
        val pixels = intArrayOf(0x00000000, 0x80FF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt())
        SubjectIsolator.maskPixels(pixels, floatArrayOf(1f, 1f, 1f, 0f), SubjectIsolator.THRESHOLD, 0.1f)
        assertArrayEquals(intArrayOf(0x00000000, 0x80FF0000.toInt(), 0xFF00FF00.toInt(), 0x000000FF), pixels)
    }

    @Test
    fun `the sheet cache stays inside its byte budget and drops other designs' sheets`() {
        fun bitmap() = mockk<Bitmap> {
            every { width } returns 10
            every { height } returns 10
        }
        val cache = SheetCache(maxBytes = 800)
        cache.put("a", bitmap())
        cache.put("b", bitmap())
        cache.put("c", bitmap())
        assertNotNull(cache["a"])
        assertNotNull(cache["b"])
        assertNull(cache["c"])
        cache.retainOnly(listOf("b"))
        assertNull(cache["a"])
        cache.clear()
        assertNull(cache["b"])
    }

    @Test
    fun `the axis chip follows the lock that gates the gesture`() {
        val pinned = EditorUiState(
            editorMode = EditorMode.OVERLAY,
            modeAdjustments = mapOf(EditorMode.OVERLAY to ModeAdjustment(isTransformLocked = true)),
        )
        assertTrue(isGestureLocked(pinned))
        assertTrue(!isGestureLocked(pinned.copy(editorMode = EditorMode.TRACE)))
    }
}
