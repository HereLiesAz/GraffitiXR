package com.hereliesaz.graffitixr.core.collaboration.wire

/**
 * Co-op wire protocol version, carried in the QR payload and the HELLO handshake. Peers whose
 * versions differ are rejected with [HelloRejectedPayload.RejectReason.VersionMismatch].
 *
 * v2 introduced the token-derived AES-256-GCM transport (SessionCrypto) and the nonce/proof
 * handshake, so a v1 (plaintext) peer can never establish a session with a v2 peer.
 *
 * v3 makes spatial alignment explicit: HELLO identifies the guest pose backend and BULK_BEGIN
 * carries the host wall-frame bridge/scale contract. A v2 peer is deliberately incompatible
 * because it can only assume peer doodle coordinates are interchangeable.
 *
 * v4 makes co-op bidirectional: a guest sends its own edits as GUEST_OP frames and the host acks
 * them with GUEST_OP_ACK. A v3 host would silently ignore GUEST_OP (its inbound loop drops unknown
 * frame types), so the guest's edits would vanish with no signal — hence a hard version break.
 *
 * v5 adds [com.hereliesaz.graffitixr.common.model.Op.WallWidth] (Measure results, sent by host and
 * guest alike). A v4 peer cannot decode that sealed-class variant, so the width would be lost
 * mid-session — hence another hard version break.
 *
 * v6 adds the shared [com.hereliesaz.graffitixr.common.model.Layer] fields `isStencil`, `stencilView`
 * and `stencilDark`. A v5 peer's decoder drops them and rebuilds the untouched source image while the
 * host shows the stencil, so the two would silently display different artwork — hence another hard
 * version break.
 *
 * v7 adds the tripod stream: VIDEO and VIDEO_WANT frames. A v6 peer's loops ignore unknown frame
 * types, so a display guest would wait on a stream that never comes — hence another hard version break.
 *
 * v8 writes [com.hereliesaz.graffitixr.common.model.WallFeatureMap]'s per-point arrays in project.json
 * as Base64 strings. A v7 peer expects number lists and would fail decoding the bulk transfer only
 * after the handshake — hence another hard version break.
 *
 * v9 adds [com.hereliesaz.graffitixr.common.model.Op.SurfaceOutline]. A v8 peer cannot decode that
 * sealed-class variant, so the outline would be lost mid-session — hence another hard version break.
 *
 * v10 derives a separate HMAC key for each handshake proof (under v9's shared key a sniffed HELLO_OK
 * could be replayed as a valid HELLO), splits large DELTAs into DELTA_CHUNK frames, and has the host
 * send PINGs while it builds a bulk snapshot. None of these is readable by a v9 peer.
 *
 * v11 adds [com.hereliesaz.graffitixr.common.model.Op.DesignCleared], which a v10 peer cannot
 * decode, and lets the QR's `h` list several host addresses, which a v10 guest would dial as one name.
 *
 * v12 adds GUEST_VIEW and GUEST_VIEW_RESULT: the hand phone's camera contributes on the host. A v11
 * host ignores unknown frame types, so the guest would send frames nothing uses or answers.
 *
 * v13 added Op.StepPlanChange (a saved StepPlan, file names included).
 *
 * v14 replaces it with [com.hereliesaz.graffitixr.common.model.Op.StepShare] (Learning on both phones): the
 * plan with a picture fingerprint instead of file names. A v13 peer cannot decode it.
 *
 * v15 adds Op.StepLines (Learning's strokes) and the stroke fields of Op.StepShare, which a v14 peer
 * cannot decode.
 */
internal object ProtocolVersion {
    const val CURRENT: Int = 15
}
