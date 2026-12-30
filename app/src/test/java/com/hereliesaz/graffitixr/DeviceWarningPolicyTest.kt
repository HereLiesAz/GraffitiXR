package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceWarningPolicyTest {

    @Test
    fun `nothing wrong shows nothing`() {
        assertEquals(emptyList<DeviceWarning>(), deviceWarnings(null, hot = false, frameRateLow = false, inAr = true))
    }

    @Test
    fun `battery and heat are both said, and heat covers the slow frame rate`() {
        assertEquals(
            listOf(DeviceWarning.BATTERY, DeviceWarning.HOT),
            deviceWarnings(9, hot = true, frameRateLow = true, inAr = true),
        )
    }

    @Test
    fun `a slow frame rate is only an AR matter`() {
        assertEquals(listOf(DeviceWarning.SLOW), deviceWarnings(null, hot = false, frameRateLow = true, inAr = true))
        assertEquals(emptyList<DeviceWarning>(), deviceWarnings(null, hot = false, frameRateLow = true, inAr = false))
    }
}
