package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoverageGlowSettingsTest {

    @Test
    fun `defaults are a hot pink 14 percent wash`() {
        val d = CoverageGlowAppearance.DEFAULT
        assertEquals(CoverageGlowColor.HOT_PINK.argb, d.colorArgb)
        assertEquals(0.14f, d.intensity, 0f)
        assertEquals(CoverageGlowStyle.WASH, d.style)
        assertEquals("COMPLEMENT", d.style.rendererFillMode)
        assertEquals(CoverageGlowGeometry.CURRENT_TILES, d.style.geometry)
    }

    @Test
    fun `missing-tiles style fills the regions needing update`() {
        assertEquals("TRIANGLES", CoverageGlowStyle.MISSING_TILES.rendererFillMode)
        assertEquals(CoverageGlowGeometry.TILES_NEEDING_UPDATE, CoverageGlowStyle.MISSING_TILES.geometry)
    }

    @Test
    fun `outline styles cut from the current tiles`() {
        assertEquals("OUTLINE", CoverageGlowStyle.OUTLINE.rendererFillMode)
        assertEquals(CoverageGlowGeometry.CURRENT_TILES, CoverageGlowStyle.OUTLINE.geometry)
        assertEquals("outline", CoverageGlowStyle.OUTLINE.storageKey)
        assertEquals("COMPLEMENT_OUTLINED", CoverageGlowStyle.WASH_OUTLINED.rendererFillMode)
        assertEquals(CoverageGlowGeometry.CURRENT_TILES, CoverageGlowStyle.WASH_OUTLINED.geometry)
        assertEquals("wash_outlined", CoverageGlowStyle.WASH_OUTLINED.storageKey)
    }

    @Test
    fun `persisted keys of the original styles never change`() {
        assertEquals("wash", CoverageGlowStyle.WASH.storageKey)
        assertEquals("missing_tiles", CoverageGlowStyle.MISSING_TILES.storageKey)
    }

    @Test
    fun `style storage keys round-trip and unknown keys fall back to the default`() {
        CoverageGlowStyle.entries.forEach {
            assertEquals(it, CoverageGlowStyle.fromStorageKey(it.storageKey))
        }
        assertEquals(CoverageGlowStyle.WASH, CoverageGlowStyle.fromStorageKey(null))
        assertEquals(CoverageGlowStyle.WASH, CoverageGlowStyle.fromStorageKey("hatching_from_the_future"))
    }

    @Test
    fun `style storage keys are unique`() {
        val keys = CoverageGlowStyle.entries.map { it.storageKey }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `next cycles through every style and wraps`() {
        var s = CoverageGlowStyle.DEFAULT
        val seen = mutableSetOf<CoverageGlowStyle>()
        repeat(CoverageGlowStyle.entries.size) {
            seen += s
            s = CoverageGlowStyle.next(s)
        }
        assertEquals(CoverageGlowStyle.entries.toSet(), seen)
        assertEquals(CoverageGlowStyle.DEFAULT, s)
    }

    @Test
    fun `palette is bright neon from the icon, defaults to hot pink, is opaque and unique`() {
        assertEquals(CoverageGlowColor.LIME, CoverageGlowColor.entries.first())
        // Very bright and vivid: every swatch has HSV value >= 0.89 (violet, as sampled) and saturation >= 0.55.
        CoverageGlowColor.entries.forEach {
            val r = ((it.argb shr 16) and 0xFF) / 255f
            val g = ((it.argb shr 8) and 0xFF) / 255f
            val b = (it.argb and 0xFF) / 255f
            val v = maxOf(r, g, b)
            val sat = if (v == 0f) 0f else (v - minOf(r, g, b)) / v
            assert(v >= 0.89f) { "${it.name} value $v" }
            assert(sat >= 0.55f) { "${it.name} saturation $sat" }
        }
        assertEquals(CoverageGlowColor.HOT_PINK, CoverageGlowColor.DEFAULT)
        CoverageGlowColor.entries.forEach { assertEquals(0xFF, (it.argb ushr 24) and 0xFF) }
        assertEquals(CoverageGlowColor.entries.size, CoverageGlowColor.entries.map { it.argb }.toSet().size)
    }

    @Test
    fun `fromArgb ignores alpha and returns null off-palette`() {
        assertEquals(CoverageGlowColor.LIME, CoverageGlowColor.fromArgb(0x00A3F33F))
        assertEquals(CoverageGlowColor.CYAN, CoverageGlowColor.fromArgb(0xFF03D3FA.toInt()))
        // The older palette's two accents still select their successors.
        assertEquals(CoverageGlowColor.HOT_PINK, CoverageGlowColor.fromArgb(0xFFFF69B4.toInt()))
        assertEquals(CoverageGlowColor.CYAN, CoverageGlowColor.fromArgb(0xFF00E5FF.toInt()))
        assertNull(CoverageGlowColor.fromArgb(0xFF123456.toInt()))
    }

    @Test
    fun `intensity is clamped to the slider range and non-finite falls back to default`() {
        assertEquals(0f, CoverageGlowIntensity.sanitize(-0.5f), 0f)
        assertEquals(0.6f, CoverageGlowIntensity.sanitize(0.9f), 0f)
        assertEquals(0.3f, CoverageGlowIntensity.sanitize(0.3f), 0f)
        assertEquals(0.14f, CoverageGlowIntensity.sanitize(Float.NaN), 0f)
        assertEquals(0.14f, CoverageGlowIntensity.sanitize(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0.6f, CoverageGlowAppearance(intensity = 2f).safeIntensity, 0f)
    }

    @Test
    fun `rgb converts ARGB to unit floats`() {
        assertArrayEquals(
            floatArrayOf(1f, 1f, 1f),
            CoverageGlowAppearance(colorArgb = 0xFFFFFFFF.toInt()).rgb(),
            0f,
        )
        assertArrayEquals(
            floatArrayOf(0xFB / 255f, 0x27 / 255f, 0x99 / 255f),
            CoverageGlowAppearance().rgb(),
            1e-6f,
        )
        assertArrayEquals(
            floatArrayOf(0f, 0f, 0f),
            CoverageGlowAppearance(colorArgb = 0xFF000000.toInt()).rgb(),
            0f,
        )
    }
}
