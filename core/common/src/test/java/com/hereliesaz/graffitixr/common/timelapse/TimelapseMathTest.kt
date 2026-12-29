package com.hereliesaz.graffitixr.common.timelapse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelapseMathTest {

    @Test
    fun `frames are capped at 1080p in either orientation and never enlarged`() {
        assertEquals(TimelapseSize(1920, 1080), TimelapseMath.fit(2400, 1350))
        assertEquals(TimelapseSize(864, 1920), TimelapseMath.fit(1080, 2400))
        assertEquals(TimelapseSize(640, 480), TimelapseMath.fit(640, 480))
    }

    @Test
    fun `sides follow the alignment`() {
        val size = TimelapseMath.fit(1081, 2401, widthAlignment = 16, heightAlignment = 16)
        assertEquals(0, size.width % 16)
        assertEquals(0, size.height % 16)
    }

    @Test
    fun `a smaller size is chosen when the encoder refuses 1080p, with even sides`() {
        val size = TimelapseMath.choose(1080, 2400, 1, 1) { it.height <= 1280 }!!
        assertEquals(TimelapseSize(576, 1280), size)
        assertNull(TimelapseMath.choose(1080, 2400) { false })
    }

    @Test
    fun `a rotated frame is letterboxed into the fixed video size`() {
        assertEquals(TimelapseRect(0f, 0f, 1080f, 1920f), TimelapseMath.letterbox(1080, 1920, 1080, 1920))
        val turned = TimelapseMath.letterbox(1920, 1080, 1080, 1920)
        assertEquals(0f, turned.left, 0.01f)
        assertEquals(1080f, turned.right, 0.01f)
        assertEquals(656.25f, turned.top, 0.01f)
        assertEquals(1263.75f, turned.bottom, 0.01f)
    }

    @Test
    fun `thirty captured frames make one second`() {
        assertEquals(0L, TimelapseMath.presentationTimeUs(0))
        assertEquals(1_000_000L, TimelapseMath.presentationTimeUs(30))
    }

    @Test
    fun `black all over is covered, a lit point in the dark is not`() {
        val black = IntArray(256) { 0xFF020202.toInt() }
        assertTrue(TimelapseMath.isCameraCovered(black))
        val lamp = black.copyOf().also { it[7] = 0xFFFFFFFF.toInt() }
        assertFalse(TimelapseMath.isCameraCovered(lamp))
        assertFalse(TimelapseMath.isCameraCovered(IntArray(256) { 0xFF303030.toInt() }))
    }
}
