package com.hereliesaz.graffitixr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A project needs a doodle, an outline, or both. Neither alone is the failure the overlay names. */
class HasTrackingTargetTest {
    private val triangle = listOf(0f, 0f, 1f, 0f, 0f, 1f)

    @Test fun `neither is not enough`() = assertFalse(hasTrackingTarget(0, emptyList()))
    @Test fun `a doodle alone is enough`() = assertTrue(hasTrackingTarget(12, emptyList()))
    @Test fun `an outline alone is enough`() = assertTrue(hasTrackingTarget(0, triangle))
    @Test fun `both is enough`() = assertTrue(hasTrackingTarget(12, triangle))
    @Test fun `two corners are not a shape`() = assertFalse(hasTrackingTarget(0, listOf(0f, 0f, 1f, 1f)))
}
