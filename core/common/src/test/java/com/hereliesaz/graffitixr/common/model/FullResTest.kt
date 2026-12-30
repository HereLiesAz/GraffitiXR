package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullResTest {
    private var now = 0L

    private fun SteadyDetector.feed(millis: Int, turn: Float = 0f, shake: Float = 0f): Boolean {
        repeat(millis / 50) {
            now += 50_000_000L
            sample(now, turn, shake)
        }
        return steady
    }

    @Test
    fun `quiet for long enough is steady`() {
        val detector = SteadyDetector()
        assertFalse(detector.feed(3_000))
        assertTrue(detector.feed(1_500))
    }

    @Test
    fun `a hand's tremor never becomes steady`() {
        assertFalse(SteadyDetector().feed(30_000, turn = 0.06f, shake = 0.3f))
    }

    @Test
    fun `a tap and a slight wobble do not switch back, picking it up does`() {
        val detector = SteadyDetector().apply { feed(5_000) }
        assertTrue(detector.feed(150, shake = 1.5f))
        assertTrue(detector.feed(1_000))
        assertTrue(detector.feed(5_000, turn = 0.06f))
        assertFalse(detector.feed(800, turn = 0.8f))
    }

    @Test
    fun `separate taps do not add up`() {
        val detector = SteadyDetector().apply { feed(5_000) }
        repeat(10) {
            detector.feed(100, shake = 1.5f)
            assertTrue(detector.feed(600))
        }
    }

    @Test
    fun `after being moved it waits again`() {
        val detector = SteadyDetector().apply { feed(5_000) }
        detector.feed(1_000, turn = 1f)
        assertFalse(detector.feed(2_000))
        assertTrue(detector.feed(2_500))
    }

    @Test
    fun `the side is capped by the texture and the memory`() {
        val plenty = 4L * 1024 * 1024 * 1024
        assertEquals(4000, FullRes.maxSide(4000, 3000, 2048, 8192, plenty))
        assertEquals(4096, FullRes.maxSide(8000, 6000, 2048, 4096, plenty))
        val side = FullRes.maxSide(12000, 9000, 2048, 16384, plenty)!!
        assertTrue(side.toLong() * (side * 3 / 4) * 4 <= FullRes.MAX_BYTES)
        val tight = FullRes.maxSide(8000, 6000, 2048, 16384, 160L * 1024 * 1024)!!
        assertTrue(tight.toLong() * (tight * 3 / 4) * 4 <= 40L * 1024 * 1024)
    }

    @Test
    fun `nothing better than the reduced copy is nothing`() {
        assertNull(FullRes.maxSide(4000, 3000, 2048, 2048, 1L shl 32))
        assertNull(FullRes.maxSide(4000, 3000, 2048, 8192, 16L * 1024 * 1024))
        assertNull(FullRes.maxSide(1000, 800, 2048, 8192, 1L shl 32))
        assertNull(FullRes.maxSide(0, 0, 2048, 8192, 1L shl 32))
        assertNull(FullRes.maxSide(4000, 3000, 2048, 8192, -5L))
    }
}
