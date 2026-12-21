package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class StencilArtistLinkTest {
    @Test fun `installed from Play points at the Play listing, store app first`() {
        assertEquals(
            listOf(
                "market://details?id=com.hereliesaz.stencil_artist",
                "https://play.google.com/store/apps/details?id=com.hereliesaz.stencil_artist",
            ),
            StencilArtistLink.uris("com.android.vending"),
        )
    }

    @Test fun `sideloaded or unknown installer points at the project page`() {
        assertEquals(listOf(StencilArtistLink.GITHUB_URL), StencilArtistLink.uris(null))
        assertEquals(listOf(StencilArtistLink.GITHUB_URL), StencilArtistLink.uris("com.google.android.packageinstaller"))
    }
}
