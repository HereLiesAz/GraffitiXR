package com.hereliesaz.graffitixr.core.collaboration.wire

import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal object OpCodec {

    private val cbor = Cbor

    inline fun <reified T> encode(value: T): ByteArray = cbor.encodeToByteArray(value)
    inline fun <reified T> decode(bytes: ByteArray): T {
        checkBounds(bytes)
        return cbor.decodeFromByteArray(bytes)
    }

    private const val MAX_DEPTH = 64
    private const val BREAK = 0xFF.toByte()

    /**
     * The CBOR decoder allocates an array or string from its DECLARED length, so a few hostile bytes
     * could demand gigabytes (an OutOfMemoryError, which no `catch (Exception)` stops). Walk the
     * structure first: every declared length must fit in the bytes actually present, and nesting is
     * bounded. Throws [IllegalArgumentException].
     */
    fun checkBounds(bytes: ByteArray) {
        skip(bytes, 0, 0)
    }

    /** Validate the item starting at [start]; returns the position after it. */
    private fun skip(b: ByteArray, start: Int, depth: Int): Int {
        require(depth <= MAX_DEPTH) { "CBOR nested too deeply" }
        require(start < b.size) { "truncated CBOR" }
        val major = (b[start].toInt() and 0xFF) ushr 5
        val info = b[start].toInt() and 0x1F
        var pos = start + 1
        var arg = info.toLong()
        if (info in 24..27) {
            val width = 1 shl (info - 24)
            require(width <= b.size - pos) { "truncated CBOR" }
            arg = 0L
            repeat(width) { arg = (arg shl 8) or (b[pos++].toLong() and 0xFF) }
        }
        require(info !in 28..30) { "malformed CBOR" }
        if (info == 31) {
            require(major in 2..5) { "malformed CBOR" }
            while (pos < b.size && b[pos] != BREAK) pos = skip(b, pos, depth + 1)
            require(pos < b.size) { "truncated CBOR" }
            return pos + 1
        }
        return when (major) {
            2, 3 -> {
                require(arg >= 0 && arg <= b.size - pos) { "CBOR string length exceeds payload" }
                pos + arg.toInt()
            }
            4, 5 -> {
                require(arg >= 0 && arg <= b.size - pos) { "CBOR item count exceeds payload" }
                repeat(arg.toInt() * (if (major == 5) 2 else 1)) { pos = skip(b, pos, depth + 1) }
                pos
            }
            6 -> skip(b, pos, depth + 1)
            else -> pos
        }
    }
}
