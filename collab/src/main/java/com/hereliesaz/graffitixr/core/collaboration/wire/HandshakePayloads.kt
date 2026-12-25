package com.hereliesaz.graffitixr.core.collaboration.wire

import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopSpatialFrame
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.common.model.Op
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Guest→host handshake — the only guest-authored plaintext frame. The token is never transmitted;
 * [proof] (see [SessionCrypto.helloProof]) proves knowledge of it, and [guestNonce]
 * seeds the per-connection key schedule. [lastAppliedSeq] is the last DELTA the guest has accepted
 * (applied, or queued to apply), 0 for a fresh join. Every frame after this is encrypted (FrameType.ENC).
 */
@Serializable
internal data class HelloPayload(
    val guestNonce: ByteArray,
    val proof: ByteArray,
    val clientVersion: Int,
    val deviceName: String,
    val localBackend: CoopTrackingBackend,
    val lastAppliedSeq: Long = 0L,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HelloPayload) return false
        return guestNonce.contentEquals(other.guestNonce) && proof.contentEquals(other.proof) &&
            clientVersion == other.clientVersion && deviceName == other.deviceName &&
            localBackend == other.localBackend && lastAppliedSeq == other.lastAppliedSeq
    }

    override fun hashCode(): Int {
        var result = guestNonce.contentHashCode()
        result = 31 * result + proof.contentHashCode()
        result = 31 * result + clientVersion
        result = 31 * result + deviceName.hashCode()
        result = 31 * result + localBackend.hashCode()
        result = 31 * result + lastAppliedSeq.hashCode()
        return result
    }
}

/**
 * Host→guest handshake reply. [hostNonce] completes the key schedule and [hostProof]
 * (see [SessionCrypto.helloOkProof]) lets the guest authenticate the host
 * before trusting any bulk data.
 */
@Serializable
internal data class HelloOkPayload(
    val sessionId: String,
    val protocolVersion: Int,
    val hostNonce: ByteArray,
    val hostProof: ByteArray,
    /**
     * The host's device name, so the guest's "viewing <peer>" banner can name who it is watching.
     *
     * The guest already sends its name in [HelloPayload] and the host displays it; the reverse
     * direction had no field, so `HostSession.localDeviceName` was accepted, stored and never used
     * and the guest hard-coded the string "host". Defaulted so an older host that omits it decodes
     * cleanly into the same fallback rather than failing the handshake.
     */
    val hostName: String = "",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HelloOkPayload) return false
        return sessionId == other.sessionId && protocolVersion == other.protocolVersion &&
            hostNonce.contentEquals(other.hostNonce) && hostProof.contentEquals(other.hostProof) &&
            hostName == other.hostName
    }

    override fun hashCode(): Int {
        var result = sessionId.hashCode()
        result = 31 * result + protocolVersion
        result = 31 * result + hostNonce.contentHashCode()
        result = 31 * result + hostProof.contentHashCode()
        result = 31 * result + hostName.hashCode()
        return result
    }
}

@Serializable
internal data class HelloRejectedPayload(val reason: RejectReason) {
    @Serializable
    enum class RejectReason { BadToken, VersionMismatch, AlreadyHosting, SpatialIncompatible }
}

@Serializable
internal data class BulkBeginPayload(
    val projectId: String,
    /**
     * Left from when a project had several layers; a project has one design. Nothing reads it; it is
     * always sent as [ONE_DESIGN].
     */
    val layerCount: Int,
    @SerialName("fingerprintBytes")
    val doodleBytes: Int,
    val projectBytes: Int,
    val spatialFrame: CoopSpatialFrame,
) {
    companion object {
        const val ONE_DESIGN = 1
    }
}

@Serializable
internal data class DeltaPayload(val seq: Long, val op: Op)

@Serializable
internal data class DeltaAckPayload(val lastSeq: Long)

/**
 * A guest's edit (v4). [guestSeq] is the guest's own monotonic counter within [guestInstance] (one
 * random id per GuestSession), so the host can drop a resend it already applied after a reconnect.
 * The host applies the op, then emits it in its own DELTA sequence at apply time: that single host
 * order is what both peers converge on when host and guest edit the same thing concurrently.
 */
@Serializable
internal data class GuestOpPayload(val guestInstance: String, val guestSeq: Long, val op: Op)

/** Host → guest: every guest op with guestSeq <= [lastGuestSeq] has been handled (applied or refused). */
@Serializable
internal data class GuestOpAckPayload(val lastGuestSeq: Long)

/** Guest → host (v7): start ([wanted] true) or stop the host's VIDEO stream. Off on every new connection. */
@Serializable
internal data class VideoWantPayload(val wanted: Boolean)

@Serializable
internal data class BulkAckPayload(val lastSeq: Long)

@Serializable
internal data class PingPayload(val ts: Long)

@Serializable
internal data class ByePayload(val reason: CoopSessionState.EndReason)
