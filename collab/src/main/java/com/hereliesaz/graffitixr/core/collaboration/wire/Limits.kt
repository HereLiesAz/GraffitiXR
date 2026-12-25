package com.hereliesaz.graffitixr.core.collaboration.wire

/**
 * Wire-level size limits shared by both ends of the protocol, so the host never offers a bulk
 * transfer the guest is guaranteed to reject.
 */
internal object Limits {
    /** Generous cap on a full project bulk transfer; rejects malformed/hostile declared sizes. */
    const val MAX_BULK_BYTES: Int = 256 * 1024 * 1024

    /** HELLO, HELLO_OK and HELLO_REJECTED are tiny; anything bigger pre-auth is hostile or broken. */
    const val HANDSHAKE_MAX_PAYLOAD_BYTES: Int = 4 * 1024

    /** One encoded DELTA larger than this is split into DELTA_CHUNK frames of this size. */
    const val DELTA_CHUNK_BYTES: Int = 1024 * 1024

    /** Largest encoded DELTA, however it is chunked. */
    const val MAX_DELTA_BYTES: Int = 64 * 1024 * 1024
}
