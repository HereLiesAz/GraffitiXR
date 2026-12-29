package com.hereliesaz.graffitixr.nativebridge

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The layout `MobileGS::exportImageTarget` writes. */
class ImageTargetPayloadTest {
    private fun blob(hasLatest: Int, images: Int = 1 + hasLatest): ByteArray {
        val w = 3
        val h = 2
        val buf = ByteBuffer.allocate(16 + 8 + 4 + 64 + images * w * h * 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(7).putInt(w).putInt(h).putInt(hasLatest).putLong(42L).putFloat(1.5f)
        repeat(16) { buf.putFloat(it.toFloat()) }
        repeat(images) { image -> repeat(w * h * 4) { buf.put((image + 1).toByte()) } }
        return buf.array()
    }

    @Test
    fun `reads both pictures and where they lie`() {
        val p = ImageTargetPayload.parse(blob(hasLatest = 1))!!
        assertEquals(7, p.revision)
        assertEquals(3, p.width)
        assertEquals(2, p.height)
        assertEquals(42L, p.doodleGeneration)
        assertEquals(1.5f, p.widthMeters, 0f)
        assertArrayEquals(FloatArray(16) { it.toFloat() }, p.fpFromImage, 0f)
        assertArrayEquals(ByteArray(24) { 1 }, p.original)
        assertArrayEquals(ByteArray(24) { 2 }, p.latest)
    }

    @Test
    fun `an unpainted target has no second picture and a short blob is refused`() {
        assertNull(ImageTargetPayload.parse(blob(hasLatest = 0))!!.latest)
        assertNull(ImageTargetPayload.parse(blob(hasLatest = 1, images = 1)))
        assertNull(ImageTargetPayload.parse(ByteArray(10)))
    }
}
