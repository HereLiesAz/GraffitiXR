package com.hereliesaz.graffitixr.feature.editor.export

import android.graphics.Bitmap
import android.graphics.Color
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ExportManagerTest {

    private fun red() = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }

    private fun design(visible: Boolean = true) =
        Layer(id = "d", name = "d", uri = null, bitmap = red(), isVisible = visible)

    @Test
    fun `the design is drawn over the background, toned by the mode`() {
        val exporter = ExportManager()
        val plain = exporter.composite(design(), 10, 10, backgroundColor = Color.BLUE)
        assertEquals(Color.RED, plain.getPixel(5, 5))
        val inverted = exporter.composite(design(), 10, 10, modeAdj = ModeAdjustment(isInverted = true))
        assertEquals(Color.CYAN, inverted.getPixel(5, 5))
    }

    @Test
    fun `a hidden design leaves only the background`() {
        val out = ExportManager().composite(design(visible = false), 10, 10, backgroundColor = Color.BLUE)
        assertEquals(Color.BLUE, out.getPixel(5, 5))
    }
}
