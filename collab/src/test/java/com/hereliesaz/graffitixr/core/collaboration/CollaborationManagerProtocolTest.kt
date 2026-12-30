package com.hereliesaz.graffitixr.core.collaboration

import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.core.collaboration.wire.ProtocolVersion
import com.hereliesaz.graffitixr.core.collaboration.wire.QrPayload
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CollaborationManagerProtocolTest {
    @Test
    fun `wall width ops are a v5 protocol feature`() {
        // Op.WallWidth is undecodable by a v4 peer, so the version must exclude v4 sessions.
        assertTrue(ProtocolVersion.CURRENT >= 5)
    }

    @Test
    fun `surface outline ops are a v9 protocol feature`() {
        // Op.SurfaceOutline is undecodable by a v8 peer, so the version must exclude v8 sessions.
        assertTrue(ProtocolVersion.CURRENT >= 9)
    }

    @Test
    fun `handshake key separation and chunked deltas are a v10 protocol feature`() {
        assertTrue(ProtocolVersion.CURRENT >= 10)
    }

    @Test
    fun `Learning plan sync is a v14 protocol feature`() {
        // Op.StepShare must not be sent to a v13 peer, which has Op.StepPlanChange in its place.
        assertTrue(ProtocolVersion.CURRENT >= 14)
    }

    @Test
    fun `Learning strokes are a v15 protocol feature`() {
        assertTrue(ProtocolVersion.CURRENT >= 15)
    }

    @Test
    fun `the manager is a singleton so the editor and AR share one session`() {
        assertTrue(CollaborationManager::class.java.isAnnotationPresent(javax.inject.Singleton::class.java))
        assertTrue(!NoLanAddressException::class.java.isAnnotationPresent(javax.inject.Singleton::class.java))
    }

    @Test
    fun `old QR is rejected locally as version mismatch before socket connect`() = runBlocking {
        val manager = CollaborationManager()
        val qr = QrPayload(
            host = "127.0.0.1",
            port = 9,
            token = "deadbeef",
            protocolVersion = ProtocolVersion.CURRENT - 1,
        ).encode()

        var rejected = false
        try {
            manager.joinFromQr(
                qr = qr,
                localDeviceName = "test",
                localBackend = CoopTrackingBackend.SPHERESLAM,
                onBulkReceived = { _, _, _ -> error("must not receive bulk") },
                onOp = {},
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        }

        assertTrue(rejected)
        assertEquals(
            CoopSessionState.Ended(CoopSessionState.EndReason.VersionMismatch),
            manager.state.value,
        )
    }
}
