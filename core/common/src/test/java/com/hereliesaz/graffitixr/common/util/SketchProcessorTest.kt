package com.hereliesaz.graffitixr.common.util

import org.junit.Assert.assertArrayEquals
import org.junit.Test

/** The OpenCV dodge blend needs the native library; the tinting step after it does not. */
class SketchProcessorTest {

    @Test
    fun `dark sketch pixels are opaque pen colour and white ones transparent`() {
        val gray = byteArrayOf(0, 255.toByte(), 100)

        val argb = SketchProcessor.tintByDarkness(gray, 0x80112233.toInt())

        assertArrayEquals(intArrayOf(0xFF112233.toInt(), 0x00112233, 0x9B112233.toInt()), argb)
    }
}
