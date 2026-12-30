package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.ArUiState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoodleArrowPolicyTest {
    @Test
    fun `the arrow points only while ARCore tracks an anchored wall`() {
        assertTrue(showsDoodleArrow(ArUiState(isAnchorEstablished = true, isScanning = true)))
        // Lost: the anchor's direction is old news and would argue with the search card.
        assertFalse(showsDoodleArrow(ArUiState(isAnchorEstablished = true, isScanning = false)))
        assertFalse(showsDoodleArrow(ArUiState(isAnchorEstablished = false, isScanning = true)))
    }
}
