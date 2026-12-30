package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StepLinkTest {
    private fun picture(w: Int = 64, h: Int = 64, argb: (Int, Int) -> Int = { x, _ -> grey(x * 255 / w) }): Bitmap =
        mockk {
            every { width } returns w
            every { height } returns h
            every { getPixel(any(), any()) } answers { argb(firstArg(), secondArg()) }
        }

    private fun grey(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    private val design = Layer(id = "d", name = "d", bitmap = picture())
    private val plan = StepPlan(current = 2, done = setOf(0, 1), coverUnder = false, on = true, picture = "mine")

    @Test
    fun `a plan crosses with everything but this phone's file name`() {
        val op = StepLink.share(plan, design)!!
        assertTrue(StepLink.plausible(op))
        assertTrue(StepLink.matches(op, design))
        assertEquals(plan.copy(picture = "theirs"), StepLink.plan(op, "theirs"))
        assertNull(StepLink.share(plan, design.copy(bitmap = null)))
    }

    @Test
    fun `the same picture at another size matches, another picture or other sheets do not`() {
        val op = StepLink.share(plan, design)!!
        assertTrue(StepLink.matches(op, design.copy(bitmap = picture(128, 128))))
        assertFalse(StepLink.matches(op, design.copy(bitmap = picture { _, y -> grey(y * 255 / 64) })))
        assertFalse(StepLink.matches(op, design.copy(bitmap = picture(64, 32))))
        val sheets = design.copy(stencilSheets = listOf(StencilSheetSource(name = "a", uri = "a", color = 0xFF0000FF)))
        assertFalse(StepLink.matches(op, sheets))
        // A phone without the sheets the other is painting from.
        val sheetOp = StepLink.share(plan.copy(source = StepSource.SHEETS), sheets)!!
        assertFalse(StepLink.matches(sheetOp, design))
    }

    @Test
    fun `values out of range are refused`() {
        val op = StepLink.share(plan, design)!!
        assertFalse(StepLink.plausible(op.copy(tones = 99)))
        assertFalse(StepLink.plausible(op.copy(current = -1)))
        assertFalse(StepLink.plausible(op.copy(done = listOf(1000))))
        assertFalse(StepLink.plausible(op.copy(signature = emptyList())))
        assertFalse(StepLink.plausible(op.copy(aspect = Float.NaN)))
        assertFalse(StepLink.plausible(op.copy(covered = -2)))
    }
}
