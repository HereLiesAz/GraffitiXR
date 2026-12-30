package com.hereliesaz.graffitixr.core.collaboration.session

import com.hereliesaz.graffitixr.common.model.subsumedBy
import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopSpatialFrame
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.common.model.Op
import com.hereliesaz.graffitixr.core.collaboration.GuestView
import com.hereliesaz.graffitixr.core.collaboration.wire.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

internal class GuestSession(
    private val host: String,
    private val port: Int,
    private val token: String,
    private val protocolVersion: Int,
    private val localDeviceName: String,
    private val localBackend: CoopTrackingBackend,
    private val onBulkReceived: suspend (
        doodle: ByteArray,
        project: ByteArray,
        spatialFrame: CoopSpatialFrame,
    ) -> Unit,
    private val onOp: suspend (Op) -> Unit,
    // How long (and how often) to retry reconnecting before giving up. Injectable so tests can
    // use a short, deterministic window instead of waiting the full production 30s.
    private val reconnectWindowMs: Long = 30_000L,
    private val reconnectIntervalMs: Long = 2_000L,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
) : Session() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var sessionId: String? = null
    // The highest DELTA seq accepted into the apply queue: what is acked and resumed from.
    @Volatile private var lastQueuedSeq: Long = 0L

    // ── Applying what the host sends ─────────────────────────────────────────────────────────
    // [onBulkReceived] and [onOp] run on one applier coroutine, in wire order, never on the read
    // loop: a bulk install can take far longer than either peer's read timeout, and the connection
    // has to keep answering meanwhile.
    private sealed interface Inbound {
        class Snapshot(
            val doodle: ByteArray,
            val project: ByteArray,
            val spatialFrame: CoopSpatialFrame,
        ) : Inbound
        class Delta(val op: Op, val encodedBytes: Int) : Inbound
        /** A replay-only reconnect: report Connected once everything queued before it is applied. */
        object Resumed : Inbound
    }
    private val applyLock = Any()
    private val applyQueue = ArrayDeque<Inbound>()
    private var pendingDeltaBytes = 0L
    private val applySignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    // Bumped whenever everything queued or in progress is superseded (a newer snapshot, a failed
    // apply, a new host session).
    @Volatile private var epoch = 0
    // Set after a failed apply: the local project is unknown, so the next connect must get a bulk.
    @Volatile private var needsBulk = false
    private var installedOnce = false
    private var applyFailures = 0
    @Volatile private var hostName = "host"
    // Read from severGuest()-style test helpers and closed from close()/attemptReconnect() on
    // whichever coroutine is running, while connectLoop() (a different IO thread each attempt)
    // assigns it. Without @Volatile a writer's assignment is not guaranteed visible to a reader
    // on another thread, unlike its neighbours sessionId/lastQueuedSeq above.
    @Volatile private var socket: Socket? = null

    /** The live socket, for tests that break one side of it. */
    @androidx.annotation.VisibleForTesting
    internal val socketForTest: Socket? get() = socket
    // The crypto for the current live connection, so close() can seal a BYE on it. Cleared on
    // every reconnect attempt (mirrors HostSession.activeCrypto) so close() never seals a BYE
    // with keys bound to an already-dead connection.
    @Volatile private var activeCrypto: SessionCrypto? = null

    // ── Protocol v4: this guest's own edits ──────────────────────────────────────────────────
    private val outbox = GuestOutbox()
    // Identifies this GuestSession to the host's dedupe; a new instance restarts guestSeq at 1.
    private val guestInstance: String = java.util.UUID.randomUUID().toString()
    // The live connection's stream/crypto for flushing the outbox; null outside the live phase.
    @Volatile private var liveOutput: OutputStream? = null
    @Volatile private var liveCrypto: SessionCrypto? = null
    // From BULK_BEGIN; GuestOpPolicy needs it. Kept across a replay-only reconnect (same host).
    @Volatile private var hostBackend: CoopTrackingBackend? = null
    // Highest guestSeq written on the CURRENT connection, and highest the host has acknowledged.
    // A new connection rewinds the first to the second, so unacknowledged edits are resent.
    @Volatile private var lastSentGuestSeq: Long = 0L
    @Volatile private var lastAckedGuestSeq: Long = 0L
    private val flushMutex = Mutex()

    // ── Protocol v7: the tripod stream ───────────────────────────────────────────────────────
    // Whether this guest wants the host's VIDEO frames. Re-sent on every (re)connection, because the
    // host forgets the request with the connection that made it.
    @Volatile private var wantVideo = false
    private val _video = kotlinx.coroutines.flow.MutableStateFlow<ByteArray?>(null)

    /** The latest JPEG the host streamed, or null before the first (and after the stream is switched off). */
    val video: kotlinx.coroutines.flow.StateFlow<ByteArray?> get() = _video

    /** Ask the host to start or stop streaming its view. Takes effect immediately if live, else on connect. */
    fun setVideoWanted(wanted: Boolean) {
        wantVideo = wanted
        if (!wanted) _video.value = null
        scope.launch { sendVideoWant() }
    }

    private suspend fun sendVideoWant() {
        val output = liveOutput ?: return
        val crypto = liveCrypto ?: return
        if (phase != Phase.Live) return
        try {
            writeSecure(output, crypto, FrameType.VIDEO_WANT, OpCodec.encode(VideoWantPayload(wantVideo)))
        } catch (e: Exception) {
            if (e is CancellationException) throw e // the read loop notices the dead socket and reconnects
        }
    }
    // ── Protocol v12: this phone's camera, offered to the host ───────────────────────────────
    private val _guestViewResults = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)

    /** One per frame the host answered: true when it verified against the host's wall and was used. */
    val guestViewResults: SharedFlow<Boolean> get() = _guestViewResults

    /** Send one camera frame. Dropped unless the connection is live with the snapshot installed. */
    fun sendGuestView(view: GuestView) {
        if (phase != Phase.Live || !snapshotInstalled || needsBulk || !view.isValid()) return
        scope.launch {
            val output = liveOutput ?: return@launch
            val crypto = liveCrypto ?: return@launch
            try {
                writeSecure(output, crypto, FrameType.GUEST_VIEW, view.encode())
            } catch (e: Exception) {
                if (e is CancellationException) throw e // the read loop notices the dead socket and reconnects
            }
        }
    }

    // True once a host snapshot is installed locally; false again while a newer one installs. Until then the local project is
    // whatever the guest had open before joining — or, after a host restart, a baseline about to be
    // replaced — so an edit made against it must not be queued for the host.
    @Volatile private var snapshotInstalled = false
    // Set when this guest replaced its design locally (a refused DesignReplace). Its later design
    // ops — the paired DesignBitmapReplace, transforms, props, placements — describe THAT local
    // design, not the host's, so they are refused too until the host's design is back (a bulk
    // snapshot or the host's own DesignReplace).
    @Volatile private var designDiverged = false

    /**
     * Send one of this guest's own edits to the host. Returns false — and sends nothing — when the
     * host would refuse it ([GuestOpPolicy]) or it cannot fit a single sealed frame; the caller
     * reports that the edit stays local. Otherwise the edit is queued until acknowledged, surviving
     * a reconnect, and the host's re-broadcast of it arrives back as an ordinary DELTA.
     */
    fun sendOp(op: Op): Boolean {
        if (phase == Phase.Ended || !snapshotInstalled || needsBulk) return false
        if (op is Op.DesignReplace) designDiverged = true
        // A wall width or outline is project state, not design state, so a locally replaced design doesn't hold it back.
        if (designDiverged && op !is Op.WallWidth && op !is Op.SurfaceOutline) return false
        if (!GuestOpPolicy.allows(op, hostBackend, localBackend)) return false
        val maxPlaintext = Frame.MAX_PAYLOAD_BYTES - SessionCrypto.SEAL_OVERHEAD_BYTES
        if (OpCodec.encode(GuestOpPayload(guestInstance, Long.MAX_VALUE, op)).size > maxPlaintext) return false
        outbox.add(op)
        scope.launch { flushOutbox() }
        return true
    }

    /** Write every queued edit not yet sent on this connection. A write failure leaves them queued. */
    private suspend fun flushOutbox() {
        flushMutex.withLock {
            val output = liveOutput ?: return
            val crypto = liveCrypto ?: return
            if (phase != Phase.Live) return
            for ((seq, op) in outbox.pendingAfter(lastSentGuestSeq)) {
                try {
                    writeSecure(output, crypto, FrameType.GUEST_OP, OpCodec.encode(GuestOpPayload(guestInstance, seq, op)))
                    lastSentGuestSeq = seq
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    return // the read loop notices the dead socket and reconnects; the op stays queued
                }
            }
        }
    }

    private fun randomNonce(): ByteArray = ByteArray(SessionCrypto.NONCE_BYTES).also { java.security.SecureRandom().nextBytes(it) }
    // Guards the check-then-set phase transition in attemptReconnect(): the inbound loop and a
    // failed PONG write can race into it, and without the lock each would run its own full
    // reconnect loop against the same host.
    private val phaseLock = Any()

    // Serializes writes to the host: the inbound loop (PONG) and the periodic DELTA_ACK loop
    // both write to the same OutputStream, so without this lock their frames interleave.
    private val writeMutex = Mutex()

    // Seal-then-write every post-handshake frame under the write lock (also serializes crypto's
    // send counter across the inbound-PONG and DELTA_ACK loops).
    private suspend fun writeSecure(output: OutputStream, crypto: SessionCrypto, type: FrameType, payload: ByteArray) {
        writeMutex.withLock {
            val sealed = crypto.seal(type, payload)
            // java.net.Socket has no write-side timeout; without this, a host that stops reading parks
            // this blocking write (and the write lock) until the read loop's own timeout fires. Mirror
            // the host's writeFrameTimed: a watchdog force-closes the stream after WRITE_TIMEOUT_MS,
            // unblocking the write as an IOException the caller treats as a dropped connection.
            val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
            val watchdog = scope.launch {
                delay(WRITE_TIMEOUT_MS)
                timedOut.set(true)
                try { output.close() } catch (_: Exception) {}
            }
            try {
                withContext(Dispatchers.IO) {
                    Frame.write(output, FrameType.ENC, sealed)
                    output.flush()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (timedOut.get()) throw java.io.IOException("write timed out after ${WRITE_TIMEOUT_MS}ms", e)
                throw e
            } finally {
                watchdog.cancel()
            }
        }
    }

    // Read one post-handshake frame: it must be an ENC envelope; open it to the inner frame.
    private fun readSecure(input: InputStream, crypto: SessionCrypto): Frame.FrameRead? {
        val frame = Frame.read(input) ?: return null
        if (frame.type != FrameType.ENC) throw java.io.IOException("expected ENC frame, got ${frame.type}")
        return crypto.open(frame.payload)
    }

    suspend fun connect() {
        scope.launch { applyLoop() }
        scope.launch {
            // connectLoop never throws; it returns false on a transient failure. On the very
            // first attempt there is nothing to reconnect to, so a failure ends the session.
            if (!connectLoop(isReconnect = false) && phase != Phase.Ended) {
                close(CoopSessionState.EndReason.NetworkLost)
            }
        }
    }

    /**
     * Attempts one connect+handshake. Returns true once the live phase has started, false on a
     * transient failure (so the reconnect loop can retry). Terminal handshake rejections close
     * the session themselves and return false; callers must check [phase] before re-closing.
     *
     * [inReconnectLoop] is true when called from [attemptReconnect] (whatever [isReconnect] says
     * about resuming), and makes an AlreadyHosting rejection retryable instead of terminal.
     */
    /**
     * Opens a socket to the first of the host's addresses that answers (the QR lists each network
     * the host is on, comma-separated), trying the one that worked last first. Throws when none do.
     */
    private fun dial(): Socket {
        val addresses = host.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_HOST_ADDRESSES)
        val ordered = listOfNotNull(lastAddress) + (addresses - setOfNotNull(lastAddress))
        val timeoutMs = if (ordered.size > 1) MULTI_CONNECT_TIMEOUT_MS else CONNECT_TIMEOUT_MS
        var failure: Exception? = null
        for (address in ordered) {
            val s = Socket()
            // Published before connecting so a connect() failure (timeout / refused / unreachable)
            // still has its descriptor closed, and close() can abort it.
            socket = s
            try {
                s.connect(java.net.InetSocketAddress(address, port), timeoutMs)
                lastAddress = address
                return s
            } catch (e: Exception) {
                failure = e
                try { s.close() } catch (_: Exception) {}
                if (phase == Phase.Ended) break
            }
        }
        throw failure ?: java.io.IOException("no host address")
    }

    @Volatile private var lastAddress: String? = null

    private suspend fun connectLoop(isReconnect: Boolean, inReconnectLoop: Boolean = false): Boolean {
        return try {
            val s = dial()
            // Bound every read (handshake, bulk, live). The host sends PING every 5s, so 15s of
            // silence means a dead/half-open host — without this, Frame.read blocks forever and
            // the reconnect path never triggers.
            s.soTimeout = readTimeoutMs
            val input = s.getInputStream()
            val output = s.getOutputStream()

            // Send HELLO. The token is never transmitted; prove knowledge of it with an HMAC over
            // a fresh nonce that also seeds the per-connection key schedule.
            val prk = SessionCrypto.prk(token)
            val guestNonce = randomNonce()
            val proof = SessionCrypto.helloProof(prk, guestNonce)
            Frame.write(
                output,
                FrameType.HELLO,
                OpCodec.encode(
                    HelloPayload(
                        guestNonce = guestNonce,
                        proof = proof,
                        clientVersion = protocolVersion,
                        deviceName = localDeviceName,
                        localBackend = localBackend,
                        lastAppliedSeq = if (isReconnect) lastQueuedSeq else 0L,
                    )
                ),
            )
            output.flush()

            val response = Frame.read(input, Limits.HANDSHAKE_MAX_PAYLOAD_BYTES)
                ?: error("peer closed before HELLO_OK")
            when (response.type) {
                FrameType.HELLO_OK -> {
                    val helloOk = OpCodec.decode<HelloOkPayload>(response.payload)
                    // Authenticate the host before trusting any bulk data: it must prove token
                    // knowledge bound to both nonces.
                    val expectedHostProof = SessionCrypto.helloOkProof(prk, helloOk.hostNonce, guestNonce)
                    if (helloOk.hostNonce.size != SessionCrypto.NONCE_BYTES ||
                        !java.security.MessageDigest.isEqual(helloOk.hostProof, expectedHostProof)
                    ) {
                        try { s.close() } catch (_: Exception) {}
                        socket = null
                        close(CoopSessionState.EndReason.BadToken)
                        return false
                    }
                    if (isReconnect && sessionId != null && helloOk.sessionId != sessionId) {
                        // The host restarted with a fresh session (new seq space and empty
                        // DeltaBuffer): resuming with our lastQueuedSeq would make the host
                        // replay nothing and leave this guest silently desynced. Reset local
                        // resume state and fail this attempt — the reconnect loop retries as a
                        // fresh join (lastQueuedSeq == 0), which triggers a full bulk re-sync.
                        sessionId = null
                        lastQueuedSeq = 0L
                        newEpoch()
                        // Edits queued for the old host session may or may not have been applied
                        // there; replaying them onto a new host session's freshly bulk-synced project
                        // could overwrite newer host edits. The fresh bulk is the new baseline.
                        outbox.clear()
                        snapshotInstalled = false
                        lastAckedGuestSeq = 0L
                        lastSentGuestSeq = 0L
                        try { s.close() } catch (_: Exception) {}
                        socket = null
                        return false
                    }
                    sessionId = helloOk.sessionId
                    val crypto = SessionCrypto.forGuest(token, helloOk.sessionId, guestNonce, helloOk.hostNonce)
                    activeCrypto = crypto
                    // The first post-handshake frame tells us which path the host took. A fresh
                    // join (isReconnect == false) always gets a full bulk snapshot. A reconnect
                    // gets EITHER a replay (plain DELTA/PING frames, handled below exactly like any
                    // other live frame) OR — when the host's DeltaBuffer can no longer answer the
                    // replay (a gap) — the same bulk snapshot a fresh join gets. Previously only the
                    // !isReconnect branch ever called receiveBulk(), so a reconnecting guest that hit
                    // a gap received BULK_* frames it had no handler for: they fell into livePhase's
                    // `else -> {}` and were silently discarded, leaving the guest desynced forever.
                    var first = readSecure(input, crypto) ?: error("peer closed before first live frame")
                    // A fresh join can only start with a bulk; PINGs ahead of it are the host's
                    // keepalive while it builds the snapshot.
                    while (!isReconnect && first.type == FrameType.PING) {
                        first = readSecure(input, crypto) ?: error("peer closed before BULK_BEGIN")
                    }
                    val snapshot = if (first.type == FrameType.BULK_BEGIN) {
                        receiveBulk(first, input, output, crypto)
                    } else {
                        // Only a reconnect may skip the bulk snapshot; a fresh join must always
                        // start with one.
                        require(isReconnect) { "expected BULK_BEGIN for a fresh join, got ${first.type}" }
                        null
                    }
                    // The host's own name, now that HELLO_OK carries it.
                    hostName = helloOk.hostName.ifBlank { "host" }
                    synchronized(phaseLock) { if (phase != Phase.Ended) phase = Phase.Live }
                    // Connected is published by the applier, after the snapshot is installed.
                    if (snapshot != null) queueSnapshot(snapshot) else enqueue(Inbound.Resumed)
                    livePhase(input, output, crypto, firstFrame = if (snapshot != null) null else first)
                    true
                }
                FrameType.HELLO_REJECTED -> {
                    val rej = OpCodec.decode<HelloRejectedPayload>(response.payload)
                    // Inside the reconnect loop, AlreadyHosting means the host still holds our OLD
                    // connection (it hasn't noticed the drop yet) — not that someone else took the
                    // slot. Current hosts replace the old connection instead of refusing, but an
                    // older host (or a race with its own teardown) can still answer this way; ending
                    // the session as HostClosed here threw away the very session the reconnect
                    // window exists to save. Treat it as transient and let the loop retry.
                    if (inReconnectLoop && rej.reason == HelloRejectedPayload.RejectReason.AlreadyHosting) {
                        try { s.close() } catch (_: Exception) {}
                        socket = null
                        return false
                    }
                    val reason = when (rej.reason) {
                        HelloRejectedPayload.RejectReason.BadToken -> CoopSessionState.EndReason.BadToken
                        HelloRejectedPayload.RejectReason.VersionMismatch -> CoopSessionState.EndReason.VersionMismatch
                        HelloRejectedPayload.RejectReason.SpatialIncompatible -> CoopSessionState.EndReason.SpatialIncompatible
                        HelloRejectedPayload.RejectReason.AlreadyHosting -> CoopSessionState.EndReason.HostClosed
                    }
                    close(reason)
                    false
                }
                else -> {
                    close(CoopSessionState.EndReason.ProtocolError)
                    false
                }
            }
        } catch (_: Exception) {
            // Transient: let the caller decide whether to retry (reconnect) or end the session.
            // Close the half-open socket now so a failed attempt doesn't leak an FD — the reconnect
            // loop reassigns the field on the next try and would otherwise orphan this one.
            try { socket?.close() } catch (_: Exception) {}
            socket = null
            false
        }
    }

    private suspend fun receiveBulk(
        begin: Frame.FrameRead,
        input: InputStream,
        output: OutputStream,
        crypto: SessionCrypto,
    ): Inbound.Snapshot {
        require(begin.type == FrameType.BULK_BEGIN)
        val beginPayload = OpCodec.decode<BulkBeginPayload>(begin.payload)
        require(beginPayload.spatialFrame.supportsGuest(localBackend)) {
            "host spatial frame is incompatible with $localBackend"
        }
        hostBackend = beginPayload.spatialFrame.hostBackend

        val doodle = receiveChunked(input, crypto, FrameType.BULK_DOODLE, beginPayload.doodleBytes)
        val project = receiveChunked(input, crypto, FrameType.BULK_PROJECT, beginPayload.projectBytes)

        val end = readSecure(input, crypto) ?: error("EOF before BULK_END")
        require(end.type == FrameType.BULK_END)

        // The snapshot is the new baseline, so the seq this guest had applied before it no longer
        // describes its state. BULK_* carries no base seq; the host treats a bulk receiver like a
        // fresh join (it drops queued deltas the snapshot covers and expects the guest to take every
        // DELTA after it). Keeping an old, possibly higher lastQueuedSeq would make the `seq >
        // lastQueuedSeq` filter silently drop those. Any delta at or below the snapshot that still
        // arrives is absolute state, so re-applying it converges.
        lastQueuedSeq = 0L
        needsBulk = false

        writeSecure(output, crypto, FrameType.BULK_ACK, OpCodec.encode(BulkAckPayload(0L)))

        return Inbound.Snapshot(doodle, project, beginPayload.spatialFrame)
    }

    /** A new snapshot supersedes everything still queued; edits are refused until it is installed. */
    private fun queueSnapshot(snapshot: Inbound.Snapshot) {
        synchronized(applyLock) {
            snapshotInstalled = false
            applyQueue.clear()
            pendingDeltaBytes = 0L
            epoch++
            applyQueue.addLast(snapshot)
        }
        applySignal.trySend(Unit)
    }

    private fun newEpoch() = synchronized(applyLock) {
        applyQueue.clear()
        pendingDeltaBytes = 0L
        epoch++
    }

    private fun enqueue(item: Inbound) {
        var overflowed = false
        synchronized(applyLock) {
            // Coalesce a backlog built up behind a slow install, by the host replay buffer's rules.
            if (item is Inbound.Delta) {
                subsumedBy(item.op)?.let { subsumes ->
                    val removedBytes = applyQueue.filterIsInstance<Inbound.Delta>()
                        .filter { subsumes(it.op) }
                        .sumOf { it.encodedBytes.toLong() }
                    applyQueue.removeAll { it is Inbound.Delta && subsumes(it.op) }
                    pendingDeltaBytes = (pendingDeltaBytes - removedBytes).coerceAtLeast(0L)
                }
                val pendingOps = applyQueue.count { it is Inbound.Delta }
                if (
                    pendingOps >= MAX_PENDING_INBOUND_DELTAS ||
                    pendingDeltaBytes + item.encodedBytes > MAX_PENDING_INBOUND_BYTES
                ) {
                    // Do not let a slow applier turn an authenticated peer's delta stream into an
                    // unbounded heap queue. The host's snapshot is authoritative, so discard the
                    // backlog and reconnect for a fresh bulk instead of silently dropping a delta.
                    applyQueue.clear()
                    pendingDeltaBytes = 0L
                    epoch++
                    needsBulk = true
                    snapshotInstalled = false
                    overflowed = true
                } else {
                    applyQueue.addLast(item)
                    pendingDeltaBytes += item.encodedBytes
                }
            } else {
                applyQueue.addLast(item)
            }
        }
        if (overflowed) {
            try { socket?.close() } catch (_: Exception) {}
            return
        }
        applySignal.trySend(Unit)
    }

    private suspend fun applyLoop() {
        for (signal in applySignal) {
            while (true) {
                var at = 0
                val item = synchronized(applyLock) {
                    at = epoch
                    applyQueue.removeFirstOrNull().also { item ->
                        if (item is Inbound.Delta) {
                            pendingDeltaBytes = (pendingDeltaBytes - item.encodedBytes).coerceAtLeast(0L)
                        }
                    }
                } ?: break
                try {
                    apply(item, at)
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    onApplyFailed(at)
                } catch (_: Exception) {
                    onApplyFailed(at)
                }
            }
        }
    }

    private suspend fun apply(item: Inbound, at: Int) {
        when (item) {
            is Inbound.Snapshot -> {
                // A snapshot replaces whatever design this guest had diverged to.
                designDiverged = false
                onBulkReceived(item.doodle, item.project, item.spatialFrame)
                val current = synchronized(applyLock) {
                    if (at != epoch || needsBulk) false
                    else {
                        installedOnce = true
                        applyFailures = 0
                        true
                    }
                }
                if (current) publishInstalled(at)
            }
            is Inbound.Delta -> {
                // The host's design replaces this guest's local one: shared again.
                if (item.op is Op.DesignReplace) designDiverged = false
                onOp(item.op)
            }
            Inbound.Resumed -> if (installedOnce) publishInstalled(at)
        }
    }

    private fun publishInstalled(at: Int) {
        // Check the epoch and needsBulk under the same lock used by overflow/reset, so a stale
        // replay marker cannot publish Connected after a newer failure requested a fresh snapshot.
        val installed = synchronized(applyLock) {
            if (at != epoch || needsBulk) false
            else {
                snapshotInstalled = true
                true
            }
        }
        if (!installed) return
        synchronized(phaseLock) {
            if (phase == Phase.Live) _state.value = CoopSessionState.Connected(peerName = hostName)
        }
    }

    /**
     * The install or an op threw. A join that never installed anything ends; otherwise reconnect for
     * a fresh bulk, giving up after [MAX_APPLY_FAILURES] installs in a row have failed.
     */
    private suspend fun onApplyFailed(at: Int) {
        if (at != epoch) return
        if (!installedOnce || ++applyFailures >= MAX_APPLY_FAILURES) {
            close(CoopSessionState.EndReason.NetworkLost)
            return
        }
        synchronized(applyLock) {
            needsBulk = true
            snapshotInstalled = false
            applyQueue.clear()
            pendingDeltaBytes = 0L
            epoch++
        }
        try { socket?.close() } catch (_: Exception) {} // the read loop reconnects
    }

    private fun receiveChunked(input: InputStream, crypto: SessionCrypto, expectedType: FrameType, totalBytes: Int): ByteArray {
        // totalBytes is peer-declared: reject negative/absurd sizes before doing anything
        // (NegativeArraySize / OOM).
        require(totalBytes in 0..Limits.MAX_BULK_BYTES) { "invalid bulk size $totalBytes" }
        // Do NOT allocate the full declared size up front: a hostile host could declare MAX_BULK_BYTES
        // (256 MB) and send nothing, forcing a 256 MB allocation before a single byte is validated as
        // present. Grow the buffer toward totalBytes only as real chunks arrive (doubling, capped at
        // totalBytes), so declared-but-unsent size costs nothing.
        var buffer = ByteArray(minOf(totalBytes, INITIAL_BULK_ALLOC_BYTES))
        var offset = 0
        while (offset < totalBytes) {
            val frame = readSecure(input, crypto) ?: error("EOF mid-bulk")
            require(frame.type == expectedType) { "expected $expectedType, got ${frame.type}" }
            // A chunk running past the declared size means the stream is misaligned with the
            // BULK_BEGIN header; silently truncating (the old minOf clamp) would desync every
            // subsequent frame boundary. Fail the transfer instead.
            if (frame.payload.size > totalBytes - offset) {
                throw java.io.IOException(
                    "bulk chunk overruns declared size: ${frame.payload.size} > ${totalBytes - offset} remaining",
                )
            }
            val needed = offset + frame.payload.size
            if (needed > buffer.size) {
                var newCap = buffer.size
                while (newCap < needed) newCap = minOf(totalBytes, maxOf(newCap * 2, needed))
                buffer = buffer.copyOf(newCap)
            }
            System.arraycopy(frame.payload, 0, buffer, offset, frame.payload.size)
            offset = needed
        }
        // The grown buffer is exactly totalBytes once complete (the loop fills every byte), so no final
        // copy is needed in the common case; guard anyway for a zero-byte transfer.
        return if (buffer.size == totalBytes) buffer else buffer.copyOf(totalBytes)
    }

    private suspend fun livePhase(
        input: InputStream,
        output: OutputStream,
        crypto: SessionCrypto,
        // A frame already read by connectLoop while it was deciding whether the host sent a bulk
        // snapshot or a replay (see the BULK_BEGIN check there). When present, it is handled as
        // this loop's first iteration instead of being re-read (and lost) from the socket.
        firstFrame: Frame.FrameRead? = null,
    ) {
        // A new connection: resend every edit the host has not acknowledged. The rewind happens
        // under flushMutex so a flush still finishing on the previous connection can't advance
        // lastSentGuestSeq past it afterwards.
        scope.launch {
            flushMutex.withLock {
                liveOutput = output
                liveCrypto = crypto
                lastSentGuestSeq = lastAckedGuestSeq
            }
            flushOutbox()
            if (wantVideo) sendVideoWant()
        }
        scope.launch {
            var pending = firstFrame
            val deltaParts = java.io.ByteArrayOutputStream() // DELTA_CHUNKs awaiting their DELTA
            while (scope.isActive) {
                val frame = pending ?: try {
                    readSecure(input, crypto) ?: run {
                        attemptReconnect(); return@launch
                    }
                } catch (_: Exception) {
                    attemptReconnect(); return@launch
                }
                pending = null
                try {
                    when (frame.type) {
                        FrameType.DELTA_CHUNK -> {
                            require(frame.payload.size <= Limits.MAX_DELTA_BYTES - deltaParts.size()) {
                                "chunked delta exceeds ${Limits.MAX_DELTA_BYTES}B"
                            }
                            deltaParts.write(frame.payload)
                        }
                        FrameType.DELTA -> {
                            val bytes = if (deltaParts.size() == 0) {
                                frame.payload
                            } else {
                                deltaParts.write(frame.payload)
                                deltaParts.toByteArray().also { deltaParts.reset() }
                            }
                            val delta = OpCodec.decode<DeltaPayload>(bytes)
                            if (!needsBulk && delta.seq > lastQueuedSeq) {
                                lastQueuedSeq = delta.seq
                                enqueue(Inbound.Delta(delta.op, bytes.size))
                            }
                        }
                        FrameType.PING -> {
                            val ping = OpCodec.decode<PingPayload>(frame.payload)
                            try {
                                writeSecure(output, crypto, FrameType.PONG, OpCodec.encode(ping))
                            } catch (_: Exception) {
                                attemptReconnect(); return@launch
                            }
                        }
                        FrameType.BYE -> {
                            val bye = OpCodec.decode<ByePayload>(frame.payload)
                            close(bye.reason); return@launch
                        }
                        FrameType.GUEST_OP_ACK -> {
                            val ack = OpCodec.decode<GuestOpAckPayload>(frame.payload)
                            if (ack.lastGuestSeq > lastAckedGuestSeq) {
                                lastAckedGuestSeq = ack.lastGuestSeq
                                outbox.ackUpTo(ack.lastGuestSeq)
                            }
                        }
                        FrameType.VIDEO -> if (wantVideo) _video.value = frame.payload
                        FrameType.GUEST_VIEW_RESULT ->
                            _guestViewResults.tryEmit(frame.payload.size == 1 && frame.payload[0] == 1.toByte())
                        // A reconnect's replay can fail partway, and the host then falls back to a
                        // bulk snapshot on the same connection (HostSession.adopt). The snapshot
                        // supersedes the partial replay; receiveBulk resets lastQueuedSeq.
                        FrameType.BULK_BEGIN -> {
                            deltaParts.reset()
                            queueSnapshot(receiveBulk(frame, input, output, crypto))
                        }
                        else -> { /* ignore */ }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Authenticated != trusted: a token-holding peer can still send a frame whose inner
                    // payload is not valid CBOR for its declared type. Decoding threw — drop the
                    // connection and reconnect instead of letting it escape this coroutine (no
                    // CoroutineExceptionHandler on the SupervisorJob) and crash the process.
                    attemptReconnect(); return@launch
                }
            }
        }
        val connection = socket
        scope.launch {
            // Periodic DELTA_ACK. Terminate on write failure so a stale ack loop from a prior
            // connection doesn't linger and double up after a reconnect.
            while (scope.isActive) {
                delay(1_000)
                try {
                    writeSecure(output, crypto, FrameType.DELTA_ACK, OpCodec.encode(DeltaAckPayload(lastQueuedSeq)))
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // A failed write means the connection is dead: reconnect now rather than wait up
                    // to READ_TIMEOUT_MS (15 s) for the read loop to notice. Only if this is still the
                    // current connection, though — a stale loop from a connection already replaced
                    // must not tear down its successor.
                    if (socket === connection) attemptReconnect()
                    return@launch
                }
            }
        }
    }

    private suspend fun attemptReconnect() {
        // Atomic check-then-set: the inbound loop and a failed PONG write can both land here;
        // only the first caller may run the reconnect loop.
        synchronized(phaseLock) {
            if (phase == Phase.Reconnecting || phase == Phase.Ended) return
            phase = Phase.Reconnecting
            _state.value = CoopSessionState.Reconnecting
        }
        liveOutput = null
        liveCrypto = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        activeCrypto = null
        val deadline = System.currentTimeMillis() + reconnectWindowMs
        while (System.currentTimeMillis() < deadline && phase != Phase.Ended) {
            delay(reconnectIntervalMs)
            // connectLoop returns true only once the live phase is running again. (It no longer
            // throws, so the previous single-shot try/return bug — which gave up after one
            // attempt — is gone.) isReconnect follows lastQueuedSeq so that a sessionId-mismatch
            // reset (see connectLoop) downgrades the next attempt to a fresh full join.
            if (connectLoop(isReconnect = lastQueuedSeq > 0L && !needsBulk, inReconnectLoop = true)) return
            // A terminal rejection during reconnect already closed the session.
            if (phase == Phase.Ended) return
        }
        if (phase != Phase.Ended) close(CoopSessionState.EndReason.NetworkLost)
    }

    override suspend fun close(reason: CoopSessionState.EndReason) {
        synchronized(phaseLock) {
            phase = Phase.Ended
            _state.value = CoopSessionState.Ended(reason)
        }
        // Best-effort BYE so the host learns this is a voluntary departure instead of reading it
        // as silence: without this, the host's read loop only notices up to READ_TIMEOUT_MS later
        // and reports Reconnecting/NetworkLost for a guest that in fact left cleanly. Skipped when
        // no live crypto exists yet (still mid-handshake): the host only accepts ENC frames once
        // its own handshake reply has gone out, so an earlier plaintext BYE would just be rejected.
        val sock = socket
        val crypto = activeCrypto
        if (sock != null && crypto != null && !sock.isClosed) {
            // A write that blocks (peer stopped reading) must not delay teardown. Socket exposes
            // no write-side timeout and, unlike NIO channels, a plain java.net.Socket stream does
            // not respond to coroutine cancellation / Thread.interrupt() while blocked in a
            // native write — only closing the stream unblocks it (Socket.getOutputStream's
            // documented contract; see HostSession.writeFrameTimed for the long version of why a
            // withTimeoutOrNull{withContext(IO){...}} alone would not bound this). A daemon timer
            // — not a coroutine on `scope`, which this function cancels right below and so cannot
            // be relied on to still be running when a stuck write would need it — force-closes
            // the socket if the write hasn't finished within BYE_TIMEOUT_MS; the resulting
            // IOException is swallowed since the socket is being closed either way.
            //
            // The seal+write happens under writeMutex, like every other sealed frame: outside it, the
            // BYE raced the PONG/DELTA_ACK/GUEST_OP writers for crypto's send counter (GCM nonce reuse)
            // and could interleave its bytes into a frame mid-write. The lock wait is bounded too — if
            // a wedged write holds it, the BYE is skipped rather than delaying teardown.
            val locked = withTimeoutOrNull(BYE_TIMEOUT_MS) { writeMutex.lock(); true } ?: false
            if (locked) {
                val watchdog = java.util.Timer(true).apply {
                    schedule(
                        object : java.util.TimerTask() {
                            override fun run() { try { sock.close() } catch (_: Exception) {} }
                        },
                        BYE_TIMEOUT_MS,
                    )
                }
                try {
                    withContext(Dispatchers.IO) {
                        val output = sock.getOutputStream()
                        Frame.write(output, FrameType.ENC, crypto.seal(FrameType.BYE, OpCodec.encode(ByePayload(reason))))
                        output.flush()
                    }
                } catch (_: Exception) { /* best-effort */ } finally {
                    watchdog.cancel()
                    writeMutex.unlock()
                }
            }
        }
        try { socket?.close() } catch (_: Exception) {}
        scope.cancel()
    }

    private companion object {
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val MULTI_CONNECT_TIMEOUT_MS = 2_500
        private const val MAX_HOST_ADDRESSES = 6
        // The host sends PING every 5s (plus deltas), so 15s of read silence means a dead or
        // half-open host. Mirrors HostSession.READ_TIMEOUT_MS.
        const val READ_TIMEOUT_MS = 15_000

        // Bound on the best-effort BYE write in close(). Short and separate from READ_TIMEOUT_MS:
        // this is teardown, not live traffic, and nothing should wait long on it before the
        // socket closes regardless.
        const val BYE_TIMEOUT_MS = 1_000L

        // Initial bulk-receive allocation. The buffer grows toward the declared size as chunks arrive,
        // so a declared-but-unsent size never forces a large up-front allocation. 64 KiB matches the
        // host's bulk chunk size.
        const val INITIAL_BULK_ALLOC_BYTES = 64 * 1024

        // Write-side bound (java.net.Socket has none). Mirrors HostSession.WRITE_TIMEOUT_MS: a host that
        // stops reading for this long is treated as gone rather than left to park a blocked write.
        const val WRITE_TIMEOUT_MS = 15_000L

        const val MAX_APPLY_FAILURES = 3

        // A slow project applier must not let an authenticated peer grow an unbounded delta queue.
        private const val MAX_PENDING_INBOUND_DELTAS = 256
        private const val MAX_PENDING_INBOUND_BYTES = 32L * 1024 * 1024
    }
}
