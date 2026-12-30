package com.hereliesaz.graffitixr.feature.editor

import android.graphics.Bitmap
import android.graphics.Color
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.model.StencilSheetSource
import com.hereliesaz.graffitixr.common.model.StepPlan
import com.hereliesaz.graffitixr.common.model.StepSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepRendererTest {

    /** Black on the left, white on the right. */
    private val picture = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 32) for (x in 0 until 64) setPixel(x, y, if (x < 32) Color.BLACK else Color.WHITE)
    }
    private val design = Layer(id = "d", name = "d", bitmap = picture)
    private val renderer = StepRenderer { _, _ -> null }

    private fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also {
        bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    }

    @Test
    fun `the highlight is a new bitmap the size of the picture, which is left as it was`() = runTest {
        val before = pixels(picture)
        val render = renderer.render(design, StepPlan(tones = 2, coverUnder = false), null)!!
        val layer = render.layer!!
        assertNotSame(picture, layer)
        assertEquals(64, layer.width)
        assertEquals(32, layer.height)
        assertEquals(listOf(0xFF000000L, 0xFFFFFFFFL), render.swatches)
        assertEquals(STEP_HIGHLIGHT, layer.getPixel(8, 16))
        assertEquals(0, Color.alpha(layer.getPixel(56, 16)))
        assertArrayEquals(before, pixels(picture))
    }

    @Test
    fun `cover under fills the base coat and the last step draws the picture itself`() = runTest {
        val base = renderer.render(design, StepPlan(tones = 2), null)!!.layer!!
        assertEquals(STEP_HIGHLIGHT, base.getPixel(56, 16))
        assertNull(renderer.render(design, StepPlan(tones = 2, current = 2), null)!!.layer)
    }

    @Test
    fun `the camera judges only where the coat's colour is the final one, whatever is highlighted`() = runTest {
        for (coverUnder in listOf(true, false)) {
            val judge = renderer.render(design, StepPlan(tones = 2, coverUnder = coverUnder), null)!!.judge!!
            assertEquals(255, Color.alpha(judge.getPixel(8, 16)))
            assertEquals(0, Color.alpha(judge.getPixel(56, 16)))
        }
    }

    @Test
    fun `a later sheet is cut out of what an earlier one is judged on`() = runTest {
        // The first sheet covers everything, the second paints over its right half.
        fun sheet(from: Int) = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until 32) for (x in from until 64) setPixel(x, y, Color.BLACK)
        }
        val sheets = StepRenderer { source, _ -> sheet(if (source.name == "under") 0 else 32) }
        val stencil = design.copy(
            stencilSheets = listOf(
                StencilSheetSource(name = "under", uri = "a", color = 0xFF000000L),
                StencilSheetSource(name = "over", uri = "b", color = 0xFFFFFFFFL),
            )
        )
        for (coverUnder in listOf(true, false)) {
            val plan = StepPlan(source = StepSource.SHEETS, coverUnder = coverUnder)
            val judge = sheets.render(stencil, plan, null)!!.judge!!
            assertEquals(255, Color.alpha(judge.getPixel(8, 16)))
            assertEquals(0, Color.alpha(judge.getPixel(56, 16)))
        }
    }
}
