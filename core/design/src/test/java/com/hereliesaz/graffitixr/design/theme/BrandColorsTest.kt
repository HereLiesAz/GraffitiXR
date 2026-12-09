package com.hereliesaz.graffitixr.design.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class BrandColorsTest {

    private fun lin(c: Float) = if (c <= 0.03928f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    private fun luminance(c: Color) = 0.2126f * lin(c.red) + 0.7152f * lin(c.green) + 0.0722f * lin(c.blue)
    private fun ratio(a: Color, b: Color): Float {
        val (hi, lo) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }
    private fun assertText(fg: Color, bg: Color, name: String) =
        assertTrue("$name is ${ratio(fg, bg)}:1, needs 4.5:1", ratio(fg, bg) >= 4.5f)

    @Test fun boneReadsOnEverySurface() {
        for ((n, bg) in listOf("Ink" to BrandColors.Ink, "Panel" to BrandColors.Panel, "Raised" to BrandColors.Raised)) {
            assertText(BrandColors.Bone, bg, "Bone on $n")
        }
    }

    @Test fun muteReadsOnEverySurface() {
        for ((n, bg) in listOf("Ink" to BrandColors.Ink, "Panel" to BrandColors.Panel, "Raised" to BrandColors.Raised)) {
            assertText(BrandColors.Mute, bg, "Mute on $n")
        }
    }

    @Test fun inkReadsOnTheAccentButton() = assertText(BrandColors.Ink, BrandColors.Accent, "Ink on Accent")

    @Test fun accentGuideAndOkReadOnInk() {
        assertText(BrandColors.Accent, BrandColors.Ink, "Accent on Ink")
        assertText(BrandColors.Guide, BrandColors.Ink, "Guide on Ink")
        assertText(BrandColors.Ok, BrandColors.Ink, "Ok on Ink")
    }
}
