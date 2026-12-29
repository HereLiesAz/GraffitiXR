package com.hereliesaz.graffitixr.common.timelapse

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class Yuv420Test {

    private fun ByteBuffer.at(i: Int) = get(i).toInt() and 0xFF

    @Test
    fun `white and black are limited range with neutral chroma`() {
        for ((argb, luma) in listOf(0xFFFFFFFF.toInt() to 235, 0xFF000000.toInt() to 16)) {
            val y = ByteBuffer.allocate(4)
            val u = ByteBuffer.allocate(1)
            val v = ByteBuffer.allocate(1)
            Yuv420.fromArgb(IntArray(4) { argb }, 2, 2, YuvPlane(y, 2, 1), YuvPlane(u, 1, 1), YuvPlane(v, 1, 1))
            assertEquals(luma, y.at(0))
            assertEquals(luma, y.at(3))
            assertEquals(128, u.at(0))
            assertEquals(128, v.at(0))
        }
    }

    @Test
    fun `row padding and interleaved chroma are respected`() {
        val width = 4
        val height = 2
        val y = ByteBuffer.allocate(8 * height)
        // Semi-planar: V starts one byte after U in the same buffer.
        val uv = ByteBuffer.allocate(8)
        val vView = uv.duplicate().also { it.position(1) }
        val red = 0xFFFF0000.toInt()
        Yuv420.fromArgb(
            IntArray(width * height) { red }, width, height,
            YuvPlane(y, 8, 1), YuvPlane(uv, 4, 2), YuvPlane(vView, 4, 2),
        )
        assertEquals(82, y.at(8 + 3))
        assertEquals(0, y.at(4))
        assertEquals(90, uv.at(0))
        assertEquals(240, uv.at(1))
        assertEquals(90, uv.at(2))
        assertEquals(240, uv.at(3))
    }
}
