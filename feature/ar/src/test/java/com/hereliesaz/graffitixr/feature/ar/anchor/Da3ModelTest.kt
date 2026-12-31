package com.hereliesaz.graffitixr.feature.ar.anchor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.FloatBuffer

class Da3ModelTest {

    @Test
    fun `the input is whole patches in the reference's shape`() {
        assertEquals(392 to 294, Da3Model.canvasSize(640, 480))
        assertEquals(294 to 392, Da3Model.canvasSize(480, 640))
        assertEquals(392 to 14, Da3Model.canvasSize(4000, 10))
    }

    @Test
    fun `pixels become normalized colour planes`() {
        val into = FloatBuffer.allocate(6)
        Da3Model.normalize(intArrayOf(0xFFFF0000.toInt(), 0xFF000000.toInt()), 2, into)
        assertEquals((1f - 0.485f) / 0.229f, into.get(0), 1e-5f)
        assertEquals(-0.485f / 0.229f, into.get(1), 1e-5f)
        assertEquals(-0.456f / 0.224f, into.get(2), 1e-5f)
        assertEquals(-0.406f / 0.225f, into.get(4), 1e-5f)
    }
}
