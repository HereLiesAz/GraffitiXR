package com.hereliesaz.graffitixr.feature.ar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LowLightWarningPolicyTest {
    @Test fun `bright scene never warns`() = assertFalse(LowLightWarningPolicy.next(false, 1.0f))

    @Test fun `trips below the floor`() = assertTrue(LowLightWarningPolicy.next(false, 0.29f))

    @Test fun `holds inside the hysteresis band`() {
        assertTrue(LowLightWarningPolicy.next(true, 0.35f))
        assertFalse(LowLightWarningPolicy.next(false, 0.35f))
    }

    @Test fun `clears once light recovers`() = assertFalse(LowLightWarningPolicy.next(true, 0.4f))
}
