package com.hereliesaz.graffitixr.core.collaboration.wire

internal enum class FrameType(val code: Byte) {
    HELLO(0x10),
    HELLO_OK(0x11),
    HELLO_REJECTED(0x12),
    BULK_BEGIN(0x20),
    BULK_DOODLE(0x21),
    BULK_PROJECT(0x22),
    BULK_END(0x23),
    BULK_ACK(0x24),
    DELTA(0x30),
    DELTA_ACK(0x31),
    // v4: a guest's own edit, and the host's acknowledgement of it (see GuestOpPayload).
    GUEST_OP(0x32),
    GUEST_OP_ACK(0x33),
    // v7: the tripod stream. VIDEO is host→guest (a JPEG of the host's composited view); VIDEO_WANT is
    // guest→host and switches it on or off (see VideoWantPayload).
    VIDEO(0x34),
    VIDEO_WANT(0x35),
    // v10: host→guest, a leading slice of a DELTA too large for one frame; the DELTA frame that
    // follows carries the last slice.
    DELTA_CHUNK(0x36),
    // v12: guest→host camera frame for the host's tracking and paint detection (see GuestView), and the
    // host's one-byte answer: 1 when the frame verified against its wall.
    GUEST_VIEW(0x37),
    GUEST_VIEW_RESULT(0x38),
    PING(0x40),
    PONG(0x41),
    BYE(0x50),

    // Encrypted envelope. After the handshake, every frame in both directions is an ENC frame
    // whose payload is an AES-256-GCM sealed inner frame (see SessionCrypto). The plaintext
    // handshake frames above (HELLO / HELLO_OK / HELLO_REJECTED) are the only exceptions.
    ENC(0x60);

    companion object {
        private val byCode = entries.associateBy { it.code }
        fun ofCode(code: Byte): FrameType? = byCode[code]
    }
}
