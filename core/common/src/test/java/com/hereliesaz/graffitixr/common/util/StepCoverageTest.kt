package com.hereliesaz.graffitixr.common.util

import com.hereliesaz.graffitixr.common.model.StepPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StepCoverageTest {
    @Test
    fun `coverage is ignored until the mask matches the active plan`() {
        val active = StepPlan(current = 2, coverUnder = true, picture = "same-picture", on = true)
        assertEquals(true, StepCoverage.isRenderedForActivePlan(active, active.copy()))
        assertEquals(false, StepCoverage.isRenderedForActivePlan(active, active.copy(current = 1)))
        assertEquals(false, StepCoverage.isRenderedForActivePlan(active, null))
        assertEquals(false, StepCoverage.isRenderedForActivePlan(null, active))
    }

    @Test
    fun `Done suggestion starts at 85 percent and rejects missing or invalid readings`() {
        assertEquals(false, StepCoverage.shouldSuggestDone(null))
        assertEquals(false, StepCoverage.shouldSuggestDone(0.8499f))
        assertEquals(true, StepCoverage.shouldSuggestDone(0.85f))
        assertEquals(true, StepCoverage.shouldSuggestDone(1f))
        assertEquals(false, StepCoverage.shouldSuggestDone(Float.NaN))
    }

    @Test
    fun `coverage is the share of opaque step cells already painted`() {
        // 2x2 mask: all cells belong to the step; two of four are painted.
        val mask = ByteArray(16) { 0xFF.toByte() }
        val grid = intArrayOf(2, 2, 1, 0, 1, 0)
        assertEquals(0.5f, StepCoverage.fraction(mask, 4, 4, grid)!!, 0f)
    }

    @Test
    fun `transparent mask cells are excluded from the denominator`() {
        val mask = byteArrayOf(0xFF.toByte(), 0, 0, 0xFF.toByte())
        val grid = intArrayOf(2, 2, 1, 0, 0, 0)
        assertEquals(0.5f, StepCoverage.fraction(mask, 2, 2, grid)!!, 0f)
    }

    @Test
    fun `paper cells do not count as unpainted work`() {
        val mask = ByteArray(16) { 0xFF.toByte() }
        // One painted, one paper, two still requiring paint: 1 / 3.
        val grid = intArrayOf(2, 2, 1, 2, 0, 0)
        assertEquals(1f / 3f, StepCoverage.fraction(mask, 4, 4, grid)!!, 0.0001f)
    }

    @Test
    fun `empty or malformed grid has no coverage hint`() {
        val mask = ByteArray(16) { 0xFF.toByte() }
        assertNull(StepCoverage.fraction(mask, 4, 4, intArrayOf(0, 0)))
        assertNull(StepCoverage.fraction(mask, 4, 4, intArrayOf(2, 2, 1)))
        assertNull(StepCoverage.fraction(ByteArray(3), 4, 4, intArrayOf(1, 1, 1)))
        assertNull(StepCoverage.fraction(ByteArray(4), 2, 2, intArrayOf(1, 1, 0)))
    }

    @Test
    fun `a step with no opaque cells has no coverage hint`() {
        assertNull(StepCoverage.fraction(ByteArray(16), 4, 4, intArrayOf(2, 2, 1, 1, 1, 1)))
    }
}
