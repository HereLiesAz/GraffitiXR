package com.hereliesaz.graffitixr.core.collaboration

import com.hereliesaz.graffitixr.common.model.BrushStroke
import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.model.Op
import com.hereliesaz.graffitixr.core.collaboration.session.GuestSession
import com.hereliesaz.graffitixr.core.collaboration.session.HostSession
import com.hereliesaz.graffitixr.core.collaboration.wire.BulkBeginPayload
import com.hereliesaz.graffitixr.core.collaboration.wire.DeltaPayload
import com.hereliesaz.graffitixr.core.collaboration.wire.Frame
import com.hereliesaz.graffitixr.core.collaboration.wire.FrameType
import com.hereliesaz.graffitixr.core.collaboration.wire.HelloOkPayload
import com.hereliesaz.graffitixr.core.collaboration.wire.HelloPayload
import com.hereliesaz.graffitixr.core.collaboration.wire.OpCodec
import com.hereliesaz.graffitixr.core.collaboration.wire.SessionCrypto
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real-socket regression tests for the collab robustness fixes. */
class SessionRobustnessTest {

    private fun newHost(
        doodle: ByteArray = ByteArray(128) { it.toByte() },
        project: ByteArray = ByteArray(256) { (it * 3).toByte() },
    ) = HostSession(
        token = "tok",
        protocolVersion = 1,
        localDeviceName = "host",
        projectId = "p1",
        snapshotProvider = { ProjectSnapshot(
            doodleBytes = doodle,
            projectBytes = project,
            spatialFrame = testSpatialFrame(),
        ) },
    )

    @Test
    fun `host keeps accepting after a garbage handshake`() = runBlocking {
        val host = newHost()
        val port = host.startListening()

        // A hostile/broken client: valid length prefix, valid HELLO type, garbage payload —
        // OpCodec.decode throws inside handleConnection. Before the accept-loop guard this
        // exception killed the accept coroutine and hosting was permanently dead.
        Socket("127.0.0.1", port).use { s ->
            val out = java.io.DataOutputStream(s.getOutputStream())
            out.writeInt(1 + 4)          // length = type byte + 4 payload bytes
            out.writeByte(0x10)          // FrameType.HELLO
            out.write(byteArrayOf(0x7F, 0x00, 0x42, 0x13)) // not a HelloPayload
            out.flush()
        }
        // And one that vanishes mid-handshake (clean EOF path).
        Socket("127.0.0.1", port).close()

        // A real guest must still be able to join.
        var bulkOk = false
        val guest = GuestSession(
            host = "127.0.0.1",
            port = port,
            token = "tok",
            protocolVersion = 1,
            localDeviceName = "guest",
            localBackend = CoopTrackingBackend.ARCORE,
            onBulkReceived = { _, _, _ -> bulkOk = true },
            onOp = { },
        )
        guest.connect()
        withTimeout(10_000) { while (!bulkOk) delay(50) }

        host.close(CoopSessionState.EndReason.UserLeft)
        guest.close(CoopSessionState.EndReason.UserLeft)
    }

    /** A stroke tagged with [i], so replay order is checkable. Strokes subsume nothing. */
    private fun stroke(i: Int) = Op.StrokeComplete(BrushStroke(points = listOf(i.toFloat())))

    private fun strokeIndex(op: Op) = (op as Op.StrokeComplete).stroke.points.first().toInt()

    /** Severs the guest's socket out from under it, without telling it. */
    private fun severGuest(guest: GuestSession) {
        val socketField = GuestSession::class.java.getDeclaredField("socket")
        socketField.isAccessible = true
        (socketField.get(guest) as? Socket)?.close()
    }

    private fun newGuest(
        port: Int,
        onBulk: () -> Unit,
        onOp: (Op) -> Unit,
    ) = GuestSession(
        host = "127.0.0.1",
        port = port,
        token = "tok",
        protocolVersion = 1,
        localDeviceName = "guest",
        localBackend = CoopTrackingBackend.ARCORE,
        onBulkReceived = { _, _, _ -> onBulk() },
        onOp = onOp,
        reconnectWindowMs = 15_000L,
        reconnectIntervalMs = 300L,
    )

    @Test
    fun `incremental ops enqueued during a reconnect window all arrive after reconnect`() = runBlocking {
        val host = newHost()
        val port = host.startListening()

        val received = mutableListOf<Op>()
        var bulkOk = false
        val guest = newGuest(port, onBulk = { bulkOk = true }) { op ->
            synchronized(received) { received.add(op) }
        }
        guest.connect()
        withTimeout(10_000) { while (!bulkOk) delay(50) }

        repeat(5) { i -> host.enqueueOp(stroke(i)) }
        withTimeout(10_000) { while (synchronized(received) { received.size } < 5) delay(50) }

        severGuest(guest)

        // Keep painting during the outage. Before seq-at-enqueue these overflowed the bounded
        // outbound channel (DROP_OLDEST) without ever reaching the DeltaBuffer and were lost.
        //
        // Strokes because they are incremental — each builds on the last — so nothing here is
        // eligible for DeltaBuffer coalescing and the assertion is unambiguous. (Coalescing is a
        // property of the REPLAY path, opsAfter(); ops queued during an outage sit in outQueue and
        // ship verbatim when the next connection drains it. See DeltaBufferTest for that half.)
        repeat(20) { i -> host.enqueueOp(stroke(5 + i)) }

        withTimeout(20_000) { while (synchronized(received) { received.size } < 25) delay(100) }

        val indices = synchronized(received) { received.map(::strokeIndex) }
        assertEquals((0 until 25).toList(), indices)

        host.close(CoopSessionState.EndReason.UserLeft)
        guest.close(CoopSessionState.EndReason.UserLeft)
    }

    @Test
    fun `large bitmap ops do not end the session`() = runBlocking {
        val host = newHost()
        host.startListening()

        // Whole-canvas LayerBitmapReplace ops — one Liquify warp or one undo of a paint stroke
        // each. These used to blow the 5 MB DeltaBuffer cap, and the cap being exceeded ended the
        // session: an ordinary edit disconnected a healthy co-op. The buffer now evicts and records
        // a gap (a reconnect in the gap gets a fresh bulk), so the session survives.
        repeat(8) { i ->
            host.enqueueOp(Op.DesignBitmapReplace(png = ByteArray(8 * 1024 * 1024)))
        }

        delay(500)
        assertTrue(
            "large edits must not tear the session down, was ${host.state.value}",
            host.state.value is CoopSessionState.WaitingForGuest,
        )
    }

    @Test
    fun `a long solo editing stretch before a guest joins does not end the session`() = runBlocking {
        val host = newHost()
        host.startListening()

        // Nothing acks while the host is still WaitingForGuest, so the replay buffer only grows.
        // Past its op cap that used to end the session — an artist who started sharing and kept
        // working disconnected themselves before anyone had joined, and the replay history was
        // worthless anyway (a first-time guest is sent bulk, not a replay).
        repeat(5_000) { i -> host.enqueueOp(Op.DesignReplace(Layer(id = "L$i", name = "n$i"))) }

        delay(500)
        assertTrue(
            "editing while waiting for a guest must not tear the session down, was ${host.state.value}",
            host.state.value is CoopSessionState.WaitingForGuest,
        )
    }

    @Test
    fun `guest re-syncs with a fresh bulk when the host sessionId changes across a reconnect`() = runBlocking {
        val server = ServerSocket(0)
        val port = server.localPort
        val helloSeqs = mutableListOf<Long>()
        var bulkCount = 0

        val token = "tok"

        // Hand-rolled wire-speaking host: same port across "restarts", new sessionId after the
        // first connection — the shape of a host app relaunch reusing a QR. Speaks the full v2
        // handshake (nonce/proof) and encrypts post-handshake frames, like a real host.
        fun serveOnce(sessionId: String, sendDeltaAndDie: Boolean) {
            val sock = server.accept()
            sock.soTimeout = 10_000
            val input = sock.getInputStream()
            val output = sock.getOutputStream()

            val hello = Frame.read(input) ?: error("no HELLO")
            assertEquals(FrameType.HELLO, hello.type)
            val payload = OpCodec.decode<HelloPayload>(hello.payload)
            synchronized(helloSeqs) { helloSeqs.add(payload.lastAppliedSeq) }

            val prk = SessionCrypto.prk(token)
            val hostNonce = ByteArray(16) { it.toByte() }
            val hostProof = SessionCrypto.helloOkProof(prk, hostNonce, payload.guestNonce)
            Frame.write(
                output,
                FrameType.HELLO_OK,
                OpCodec.encode(HelloOkPayload(sessionId, 1, hostNonce, hostProof)),
            )
            output.flush()
            val crypto = SessionCrypto.forHost(token, sessionId, payload.guestNonce, hostNonce)

            fun writeEnc(type: FrameType, p: ByteArray) {
                Frame.write(output, FrameType.ENC, crypto.seal(type, p)); output.flush()
            }
            fun readEnc(): Frame.FrameRead = crypto.open((Frame.read(input) ?: error("EOF")).payload)

            if (payload.lastAppliedSeq == 0L) {
                writeEnc(FrameType.BULK_BEGIN, OpCodec.encode(BulkBeginPayload("p1", 0, 0, 0, testSpatialFrame())))
                writeEnc(FrameType.BULK_END, ByteArray(0))
                val ack = readEnc()
                assertEquals(FrameType.BULK_ACK, ack.type)
            }

            if (sendDeltaAndDie) {
                // Give the guest a nonzero lastAppliedSeq so its next attempt is a resume.
                writeEnc(
                    FrameType.DELTA,
                    OpCodec.encode(DeltaPayload(1L, Op.DesignReplace(Layer(id = "X", name = "x")))),
                )
                Thread.sleep(300)
            }
            sock.close()
        }

        val fakeHost = Thread {
            try {
                serveOnce(sessionId = "session-A", sendDeltaAndDie = true) // fresh join, then dies
                serveOnce(sessionId = "session-B", sendDeltaAndDie = false) // resume attempt -> mismatch
                serveOnce(sessionId = "session-B", sendDeltaAndDie = false) // fresh re-join
            } catch (_: Exception) { /* assertions re-checked on the main thread below */ }
        }
        fakeHost.start()

        val guest = GuestSession(
            host = "127.0.0.1",
            port = port,
            token = "tok",
            protocolVersion = 1,
            localDeviceName = "guest",
            localBackend = CoopTrackingBackend.ARCORE,
            onBulkReceived = { _, _, _ -> bulkCount++ },
            onOp = { },
            reconnectWindowMs = 15_000L,
            reconnectIntervalMs = 200L,
        )
        guest.connect()

        withTimeout(20_000) { while (bulkCount < 2) delay(100) }
        fakeHost.join(10_000)

        // Attempt 1: fresh join (0). Attempt 2: resume with the applied delta (1) — rejected by
        // the sessionId check. Attempt 3: downgraded to a fresh join (0) => full bulk re-sync.
        assertEquals(listOf(0L, 1L, 0L), synchronized(helloSeqs) { helloSeqs.toList() })
        assertEquals(2, bulkCount)

        guest.close(CoopSessionState.EndReason.UserLeft)
        server.close()
    }

    @Test
    fun `a bulk resets the guest's applied seq so the deltas after it are applied`() = runBlocking {
        val server = ServerSocket(0)
        val port = server.localPort
        val token = "tok"
        val sessionId = "same-session"
        val received = mutableListOf<Op>()
        var bulkCount = 0

        // Hand-rolled host, same sessionId throughout. Connection 1: fresh join, then DELTA seq 100
        // (the guest's applied seq is now 100), then dies. Connection 2: the guest resumes at 100 and
        // the host answers with a bulk (e.g. its replay can't serve 100), then numbers deltas from
        // 1 again. Before the reset, the guest's `seq > 100` filter silently dropped seq 1.
        fun serveOnce(afterBulk: (writeEnc: (FrameType, ByteArray) -> Unit) -> Unit) {
            val sock = server.accept()
            sock.soTimeout = 10_000
            val input = sock.getInputStream()
            val output = sock.getOutputStream()
            val hello = OpCodec.decode<HelloPayload>((Frame.read(input) ?: error("no HELLO")).payload)
            val prk = SessionCrypto.prk(token)
            val hostNonce = ByteArray(16) { (it + 7).toByte() }
            Frame.write(
                output,
                FrameType.HELLO_OK,
                OpCodec.encode(
                    HelloOkPayload(sessionId, 1, hostNonce, SessionCrypto.helloOkProof(prk, hostNonce, hello.guestNonce)),
                ),
            )
            output.flush()
            val crypto = SessionCrypto.forHost(token, sessionId, hello.guestNonce, hostNonce)
            val writeEnc: (FrameType, ByteArray) -> Unit = { type, p ->
                Frame.write(output, FrameType.ENC, crypto.seal(type, p)); output.flush()
            }
            writeEnc(FrameType.BULK_BEGIN, OpCodec.encode(BulkBeginPayload("p1", 0, 0, 0, testSpatialFrame())))
            writeEnc(FrameType.BULK_END, ByteArray(0))
            afterBulk(writeEnc)
            Thread.sleep(500)
            sock.close()
        }

        val fakeHost = Thread {
            try {
                serveOnce { w -> w(FrameType.DELTA, OpCodec.encode(DeltaPayload(100L, stroke(100)))) }
                serveOnce { w ->
                    w(FrameType.DELTA, OpCodec.encode(DeltaPayload(1L, stroke(1))))
                    w(FrameType.DELTA, OpCodec.encode(DeltaPayload(2L, stroke(2))))
                }
            } catch (_: Exception) { /* checked on the main thread below */ }
        }
        fakeHost.start()

        val guest = GuestSession(
            host = "127.0.0.1",
            port = port,
            token = token,
            protocolVersion = 1,
            localDeviceName = "guest",
            localBackend = CoopTrackingBackend.ARCORE,
            onBulkReceived = { _, _, _ -> bulkCount++ },
            onOp = { op -> synchronized(received) { received.add(op) } },
            reconnectWindowMs = 15_000L,
            reconnectIntervalMs = 200L,
        )
        guest.connect()

        withTimeout(20_000) { while (synchronized(received) { received.size } < 3) delay(100) }
        fakeHost.join(10_000)

        assertEquals(2, bulkCount)
        assertEquals(listOf(100, 1, 2), synchronized(received) { received.map(::strokeIndex) })

        guest.close(CoopSessionState.EndReason.UserLeft)
        server.close()
    }
    @Test
    fun `slow guest applier resyncs instead of retaining an unbounded delta backlog`() = runBlocking {
        val host = newHost()
        val port = host.startListening()
        val bulkCount = java.util.concurrent.atomic.AtomicInteger()
        val applied = java.util.concurrent.atomic.AtomicInteger()
        val guest = GuestSession(
            host = "127.0.0.1",
            port = port,
            token = "tok",
            protocolVersion = 1,
            localDeviceName = "guest",
            localBackend = CoopTrackingBackend.ARCORE,
            onBulkReceived = { _, _, _ -> bulkCount.incrementAndGet() },
            onOp = { delay(25); applied.incrementAndGet() },
            reconnectWindowMs = 15_000L,
            reconnectIntervalMs = 200L,
        )
        guest.connect()
        try {
            withTimeout(10_000) { while (bulkCount.get() < 1) delay(50) }
            // The wire reader can receive these much faster than the deliberately slow applier.
            repeat(1_500) { host.enqueueOp(stroke(it)) }
            withTimeout(20_000) { while (bulkCount.get() < 2) delay(50) }
            assertTrue("overflow must recover through a fresh authoritative bulk", bulkCount.get() >= 2)
            assertTrue("some deltas should have been applied before resync", applied.get() > 0)
        } finally {
            host.close(CoopSessionState.EndReason.UserLeft)
            guest.close(CoopSessionState.EndReason.UserLeft)
        }
    }

}
