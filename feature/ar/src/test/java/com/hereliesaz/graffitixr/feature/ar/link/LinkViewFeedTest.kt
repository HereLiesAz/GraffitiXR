package com.hereliesaz.graffitixr.feature.ar.link

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class LinkViewFeedTest {

    private var now = 10_000L
    private var mode = true
    private var connected = true
    private var sent = 0
    private val session = LinkFeedSession({ mode }, { connected }, { sent++ }, { now })
    private fun frame() = Nv21Frame(ByteArray(6), 2, 2, floatArrayOf(1f, 1f, 1f, 1f))

    @Test
    fun `contributes only in the default mode, connected, tracking and locked`() {
        assertTrue(handPhoneContributes(true, true, true, true))
        assertFalse(handPhoneContributes(false, true, true, true))
        assertFalse(handPhoneContributes(true, false, true, true))
        assertFalse(handPhoneContributes(true, true, false, true))
        assertFalse(handPhoneContributes(true, true, true, false))
    }

    @Test
    fun `an unlocked phone sends nothing and packs nothing`() {
        var packed = 0
        session.offer(tracking = true, locked = false) { packed++; frame() }
        assertEquals(0, packed)
        assertEquals(0, sent)
    }

    @Test
    fun `one frame waits for the host's answer, then the interval, and a lock goes stale`() {
        session.offer(true, true, ::frame)
        now += 2_000
        session.offer(true, false, ::frame) // unanswered
        assertEquals(1, sent)
        session.answered()
        session.offer(true, false, ::frame) // lock still fresh
        assertEquals(2, sent)
        session.answered()
        now += 100
        session.offer(true, true, ::frame) // too soon
        assertEquals(2, sent)
        now += LinkFeedSession.LOCK_FRESH_MS + 1
        session.offer(true, false, ::frame)
        assertEquals(2, sent)
    }

    @Test
    fun `view only mode sends nothing`() {
        mode = false
        session.offer(true, true, ::frame)
        assertEquals(0, sent)
    }

    @Test
    fun `a reloc result counts only when new, strong and not left over from before`() {
        val r = FloatArray(35)
        r[16] = 40f; r[17] = 50f; r[18] = 3f
        assertFalse(session.isNewRelocLock(r))
        assertFalse(session.isNewRelocLock(r))
        r[18] = 4f
        assertTrue(session.isNewRelocLock(r))
        r[18] = 5f; r[16] = 2f
        assertFalse(session.isNewRelocLock(r))
    }

    @Test
    fun `packing turns the image upright and scales the intrinsics`() {
        // 4x2 luma, numbered; one chroma pair per 2x2.
        val y = ByteBuffer.wrap(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7))
        val u = ByteBuffer.wrap(byteArrayOf(10, 11))
        val v = ByteBuffer.wrap(byteArrayOf(20, 21))
        val out = packNv21(y, u, v, 4, 2, 4, 2, 1, 90, floatArrayOf(8f, 8f, 1f, 2f), 960)!!
        assertEquals(2, out.width)
        assertEquals(4, out.height)
        assertArrayEquals(byteArrayOf(4, 0, 5, 1, 6, 2, 7, 3, 20, 10, 21, 11), out.bytes)
        val half = packNv21(ByteBuffer.allocate(64), ByteBuffer.allocate(16), ByteBuffer.allocate(16), 8, 8, 8, 4, 1, 0, floatArrayOf(8f, 8f, 4f, 4f), 4)!!
        assertEquals(4, half.width)
        assertArrayEquals(floatArrayOf(4f, 4f, 2f, 2f), half.intrinsics, 0f)
    }
}
