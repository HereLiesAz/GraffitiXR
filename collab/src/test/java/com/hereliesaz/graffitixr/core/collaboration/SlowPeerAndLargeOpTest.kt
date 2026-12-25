package com.hereliesaz.graffitixr.core.collaboration

import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.common.model.Op
import com.hereliesaz.graffitixr.core.collaboration.session.GuestSession
import com.hereliesaz.graffitixr.core.collaboration.session.HostSession
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real-socket tests: peers that are slow to install or snapshot, big ops, and idle strangers. */
class SlowPeerAndLargeOpTest {

    private fun snapshot() = ProjectSnapshot(ByteArray(8), ByteArray(8), testSpatialFrame())

    private fun guest(
        port: Int,
        onBulk: suspend () -> Unit = {},
        onOp: suspend (Op) -> Unit = {},
        readTimeoutMs: Int = 15_000,
    ) = GuestSession(
        host = "127.0.0.1",
        port = port,
        token = "tok",
        protocolVersion = 1,
        localDeviceName = "guest",
        localBackend = CoopTrackingBackend.ARCORE,
        onBulkReceived = { _, _, _ -> onBulk() },
        onOp = onOp,
        reconnectIntervalMs = 100L,
        readTimeoutMs = readTimeoutMs,
    )

    private suspend fun GuestSession.awaitConnected() =
        withTimeout(20_000) { state.first { it is CoopSessionState.Connected } }

    @Test
    fun `an install longer than the host read timeout does not drop the connection`() = runBlocking {
        val host = HostSession(
            token = "tok", protocolVersion = 1, localDeviceName = "host", projectId = "p",
            snapshotProvider = { snapshot() },
            readTimeoutMs = 2_500,
        )
        val port = host.startListening()
        val hostStates = CopyOnWriteArrayList<CoopSessionState>()
        val watcher = CoroutineScope(Dispatchers.Default).apply { launch { host.state.collect { hostStates += it } } }

        val installs = AtomicInteger()
        val installed = AtomicBoolean(false)
        val ops = CopyOnWriteArrayList<Pair<Boolean, Op>>()
        val guest = guest(
            port,
            onBulk = { installs.incrementAndGet(); delay(5_000); installed.set(true) },
            onOp = { ops += installed.get() to it },
        )
        guest.connect()
        withTimeout(5_000) { host.state.first { it is CoopSessionState.Connected } }
        host.enqueueOp(Op.WallWidth(2f))

        guest.awaitConnected()
        withTimeout(5_000) { while (ops.isEmpty()) delay(20) }
        assertEquals(1, installs.get())
        assertEquals("op must apply after the install", listOf(true to Op.WallWidth(2f)), ops.toList())
        assertTrue("host dropped the guest: $hostStates", CoopSessionState.Reconnecting !in hostStates)

        watcher.cancel()
        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }

    @Test
    fun `a snapshot slower than the guest read timeout is kept alive by pings`() = runBlocking {
        val host = HostSession(
            token = "tok", protocolVersion = 1, localDeviceName = "host", projectId = "p",
            snapshotProvider = { Thread.sleep(2_500); snapshot() },
            bulkKeepaliveMs = 200L,
        )
        val port = host.startListening()
        val guest = guest(port, readTimeoutMs = 1_000)
        guest.connect()
        guest.awaitConnected()
        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }

    @Test
    fun `a failed op apply is repaired by a fresh bulk`() = runBlocking {
        val host = HostSession(
            token = "tok", protocolVersion = 1, localDeviceName = "host", projectId = "p",
            snapshotProvider = { snapshot() },
        )
        val port = host.startListening()
        val installs = AtomicInteger()
        val guest = guest(port, onBulk = { installs.incrementAndGet() }, onOp = { error("apply failed") })
        guest.connect()
        guest.awaitConnected()
        host.enqueueOp(Op.WallWidth(2f))
        withTimeout(10_000) { while (installs.get() < 2) delay(20) }
        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }

    @Test
    fun `an op larger than one frame arrives intact in chunks`() = runBlocking {
        val host = HostSession(
            token = "tok", protocolVersion = 1, localDeviceName = "host", projectId = "p",
            snapshotProvider = { snapshot() },
        )
        val port = host.startListening()
        val received = CopyOnWriteArrayList<Op>()
        val guest = guest(port, onOp = { received += it })
        guest.connect()
        guest.awaitConnected()

        // Random bytes encode to nearly two CBOR bytes each: well past the 16 MB frame cap.
        val png = ByteArray(10 * 1024 * 1024).also { java.util.Random(1).nextBytes(it) }
        host.enqueueOp(Op.DesignBitmapReplace(png = png))
        host.enqueueOp(Op.WallWidth(2f))

        withTimeout(30_000) { while (received.size < 2) delay(20) }
        assertArrayEquals(png, (received[0] as Op.DesignBitmapReplace).png)
        assertEquals(Op.WallWidth(2f), received[1])
        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }

    @Test
    fun `an op over the delta limit is reported to the host`() = runBlocking {
        val dropped = CopyOnWriteArrayList<Op>()
        val host = HostSession(
            token = "tok", protocolVersion = 1, localDeviceName = "host", projectId = "p",
            snapshotProvider = { snapshot() },
            onOpDropped = { dropped += it },
            maxDeltaBytes = 1024,
        )
        val port = host.startListening()
        val guest = guest(port)
        guest.connect()
        guest.awaitConnected()

        host.enqueueOp(Op.DesignBitmapReplace(png = ByteArray(4096)))
        assertEquals(1, dropped.size)
        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }

    @Test
    fun `a crowd of silent sockets is capped and leaves disk IO and the guest unaffected`() = runBlocking {
        val host = HostSession(
            token = "tok", protocolVersion = 1, localDeviceName = "host", projectId = "p",
            snapshotProvider = { snapshot() },
        )
        val port = host.startListening()
        val idle = List(80) { Socket("127.0.0.1", port).apply { soTimeout = 3_000 } }
        delay(300)

        // Unrelated work on the shared IO dispatcher is not queued behind the handshakes.
        withTimeout(1_000) { withContext(Dispatchers.IO) { } }
        // The oldest was closed to make room, long before its 5 s read timeout.
        val eof = try { idle.first().getInputStream().read() } catch (_: java.net.SocketException) { -1 }
        assertEquals(-1, eof)

        val guest = guest(port)
        guest.connect()
        withTimeout(3_000) { guest.state.first { it is CoopSessionState.Connected } }

        idle.forEach { it.close() }
        guest.close(CoopSessionState.EndReason.UserLeft)
        host.close(CoopSessionState.EndReason.UserLeft)
    }
}
