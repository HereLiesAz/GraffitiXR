package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromoClaimTest {
    private val play = StencilArtistLink.PLAY_INSTALLER

    @Test
    fun `offered only to a configured Play install without Stencil Artist`() {
        assertTrue(PromoClaim.offered("https://x", 1L, play, hasOther = false))
        assertFalse(PromoClaim.offered("", 1L, play, hasOther = false))
        assertFalse(PromoClaim.offered("https://x", 0L, play, hasOther = false))
        assertFalse(PromoClaim.offered("https://x", 1L, null, hasOther = false))
        assertFalse(PromoClaim.offered("https://x", 1L, play, hasOther = true))
    }

    @Test
    fun `popup opens once, and only where the offer holds`() {
        assertTrue(PromoClaim.popupDue(offered = true, seen = false))
        assertFalse(PromoClaim.popupDue(offered = true, seen = true))
        assertFalse(PromoClaim.popupDue(offered = false, seen = false))
    }

    /** The server computes the same value from the device id (server/promo-codes/src/index.js). */
    @Test
    fun `request hash is unpadded base64url SHA-256`() {
        assertEquals("q6TFO5fR_a8cwH0_1slL0jRmcOMbckvohtjB6BCSV8U", PromoClaim.requestHash("phone-1"))
    }
}
