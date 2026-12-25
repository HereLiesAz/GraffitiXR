package com.hereliesaz.graffitixr.core.collaboration.wire

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class HandshakeHardeningTest {

    @Test
    fun `a host proof cannot be replayed as a guest proof by choosing the nonce`() {
        val prk = SessionCrypto.prk("tok")
        val hostNonce = ByteArray(16) { 1 }
        val guestNonce = ByteArray(16) { 2 }
        val hostProof = SessionCrypto.helloOkProof(prk, hostNonce, guestNonce)

        // The v9 forgery, and the same without any label remainder.
        val forged = listOf("-ok".toByteArray() + hostNonce + guestNonce, hostNonce + guestNonce)
        forged.forEach { assertFalse(SessionCrypto.helloProof(prk, it).contentEquals(hostProof)) }
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun helloStartingWith(vararg value: Int) =
        bytes(0xBF, 0x6A) + "guestNonce".toByteArray() + bytes(*value)

    @Test
    fun `a declared length larger than the payload is refused before anything is allocated`() {
        // Array and byte string of about 2.1e9 elements, then a 64-bit length.
        listOf(
            helloStartingWith(0x9A, 0x7F, 0xFF, 0xFF, 0xF0),
            helloStartingWith(0x5A, 0x7F, 0xFF, 0xFF, 0xF0),
            helloStartingWith(0x9B, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF),
        ).forEach { payload ->
            assertThrows(IllegalArgumentException::class.java) { OpCodec.decode<HelloPayload>(payload) }
        }
    }

    @Test
    fun `unbounded nesting is refused instead of overflowing the stack`() {
        assertThrows(IllegalArgumentException::class.java) {
            OpCodec.decode<HelloPayload>(ByteArray(Limits.HANDSHAKE_MAX_PAYLOAD_BYTES) { 0x9F.toByte() })
        }
    }
}
