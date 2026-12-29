package com.hereliesaz.graffitixr.core.collaboration

import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.core.collaboration.session.GuestSession
import com.hereliesaz.graffitixr.core.collaboration.session.HostSession
import com.hereliesaz.graffitixr.core.collaboration.wire.ProtocolVersion
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Protocol v12: the guest's camera frames reach the host bounds-checked, and are answered. */
class GuestViewTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2)

    private fun view(
        jpeg: ByteArray = this.jpeg, width: Int = 640, height: Int = 480,
        fx: Float = 500f, fy: Float = 500f, cx: Float = 320f, cy: Float = 240f,
    ) = GuestView(jpeg, width, height, fx, fy, cx, cy)

    @Test
    fun `a frame survives encoding`() {
        val got = GuestView.decode(view().encode())
        assertNotNull(got)
        assertArrayEquals(jpeg, got!!.jpeg)
        assertEquals(640, got.width)
        assertArrayEquals(floatArrayOf(500f, 500f, 320f, 240f), got.intrinsics(), 0f)
    }

    @Test
    fun `every out of bounds field is refused`() {
        val bad = listOf(
            view(width = 100000), view(height = 10), view(width = -1),
            view(fx = Float.NaN), view(fx = 0f), view(fy = Float.POSITIVE_INFINITY), view(fx = 1e9f),
            view(cx = -1f), view(cy = 481f), view(cx = Float.NaN),
            view(jpeg = byteArrayOf(1, 2, 3, 4)),
            view(jpeg = ByteArray(GuestView.MAX_JPEG_BYTES + 1).also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }),
        )
        bad.forEach { assertNull(GuestView.decode(it.encode())) }
        assertNull(GuestView.decode(ByteArray(3)))
    }

    @Test
    fun `the host receives a live guest's frame and its answer comes back`() = runBlocking {
        val host = HostSession(
            token = "tok", protocolVersion = ProtocolVersion.CURRENT, localDeviceName = "tripod", projectId = "p",
            snapshotProvider = { ProjectSnapshot(ByteArray(8), ByteArray(8), testSpatialFrame()) },
        )
        var installed = false
        val guest = GuestSession(
            host = "127.0.0.1", port = host.startListening(), token = "tok",
            protocolVersion = ProtocolVersion.CURRENT, localDeviceName = "phone",
            localBackend = CoopTrackingBackend.ARCORE,
            onBulkReceived = { _, _, _ -> installed = true }, onOp = {},
            reconnectWindowMs = 10_000L, reconnectIntervalMs = 200L,
        )
        guest.connect()
        withTimeout(15_000) { guest.state.first { it is CoopSessionState.Connected } }
        withTimeout(15_000) { while (!installed) kotlinx.coroutines.delay(10) }

        val received = async(start = CoroutineStart.UNDISPATCHED) { host.guestViews.first() }
        withTimeout(15_000) {
            while (!received.isCompleted) {
                guest.sendGuestView(view())
                kotlinx.coroutines.delay(600)
            }
        }
        assertArrayEquals(jpeg, received.await().jpeg)
        val answer = async(start = CoroutineStart.UNDISPATCHED) { guest.guestViewResults.first() }
        host.answerGuestView(true)
        assertTrue(withTimeout(15_000) { answer.await() })

        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }
}
