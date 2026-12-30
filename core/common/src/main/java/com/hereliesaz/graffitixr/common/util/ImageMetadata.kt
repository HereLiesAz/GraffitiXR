package com.hereliesaz.graffitixr.common.util

import java.io.ByteArrayOutputStream

/**
 * Removes the metadata of a photo kept as imported, without re-encoding its pixels: a camera file
 * carries where and when it was taken, and the project is exported and shared. Colour profiles stay,
 * and so does the JPEG orientation, the only field a decoder needs.
 */
object ImageMetadata {
    /** [bytes] without its metadata; null for a format this cannot clean (the caller re-encodes). */
    fun strip(bytes: ByteArray): ByteArray? = runCatching {
        when {
            bytes.size > 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> jpeg(bytes)
            bytes.size > 8 && bytes.copyOf(8).contentEquals(PNG) -> png(bytes)
            else -> null
        }
    }.getOrNull()

    private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val PNG_DROPPED = setOf("eXIf", "tEXt", "zTXt", "iTXt", "tIME")
    private const val EXIF_HEADER = "Exif\u0000\u0000"
    private const val ICC_HEADER = "ICC_PROFILE\u0000"
    private const val ORIENTATION_TAG = 0x0112

    private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
    private fun ByteArray.u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
    private fun ByteArray.startsAt(i: Int, text: String) =
        i + text.length <= size && text.indices.all { u8(i + it) == text[it].code }

    private fun png(bytes: ByteArray): ByteArray? {
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, 8)
        var at = 8
        while (at + 12 <= bytes.size) {
            val length = (bytes.u16(at) shl 16) or bytes.u16(at + 2)
            val end = at + 12 + length
            if (length < 0 || end > bytes.size || end < at) return null
            val type = String(bytes, at + 4, 4, Charsets.US_ASCII)
            if (type !in PNG_DROPPED) out.write(bytes, at, 12 + length)
            // Anything after the end chunk is not part of the image.
            if (type == "IEND") return out.toByteArray()
            at = end
        }
        return null
    }

    private fun jpeg(bytes: ByteArray): ByteArray? {
        val body = ByteArrayOutputStream(bytes.size)
        var orientation = 1
        var at = 2
        while (at + 1 < bytes.size) {
            if (bytes.u8(at) != 0xFF) return null
            val marker = bytes.u8(at + 1)
            when {
                marker == 0xFF -> at++
                marker == 0xD9 -> {
                    body.write(bytes, at, 2)
                    // What follows the end marker (further images, motion video) is left behind.
                    return byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + orientationSegment(orientation) +
                        body.toByteArray()
                }
                marker == 0x01 || marker in 0xD0..0xD7 -> {
                    body.write(bytes, at, 2)
                    at += 2
                }
                else -> {
                    val length = bytes.u16(at + 2)
                    var end = at + 2 + length
                    if (length < 2 || end > bytes.size) return null
                    val application = marker in 0xE0..0xEF || marker == 0xFE
                    if (marker == 0xE1 && bytes.startsAt(at + 4, EXIF_HEADER)) {
                        orientation = orientationOf(bytes, at + 4 + EXIF_HEADER.length, end) ?: orientation
                    }
                    // Kept: JFIF, the colour profile, and Adobe's colour transform.
                    val keep = !application || marker == 0xE0 || marker == 0xEE ||
                        (marker == 0xE2 && bytes.startsAt(at + 4, ICC_HEADER))
                    if (marker == 0xDA) {
                        // The scan's data runs to the next marker that is not a stuffed byte or restart.
                        while (end + 1 < bytes.size) {
                            val next = bytes.u8(end + 1)
                            if (bytes.u8(end) == 0xFF && next != 0 && next !in 0xD0..0xD7 && next != 0xFF) break
                            end++
                        }
                    }
                    if (keep) body.write(bytes, at, end - at)
                    at = end
                }
            }
        }
        return null
    }

    private fun orientationOf(bytes: ByteArray, tiff: Int, end: Int): Int? {
        if (tiff + 8 > end) return null
        val little = bytes.u8(tiff) == 'I'.code
        fun u16(i: Int) = if (little) bytes.u8(i) or (bytes.u8(i + 1) shl 8) else bytes.u16(i)
        fun u32(i: Int) = if (little) u16(i) or (u16(i + 2) shl 16) else (u16(i) shl 16) or u16(i + 2)
        val directory = tiff + u32(tiff + 4)
        if (directory < tiff || directory + 2 > end) return null
        for (entry in 0 until u16(directory)) {
            val at = directory + 2 + entry * 12
            if (at + 12 > end) return null
            if (u16(at) == ORIENTATION_TAG) return u16(at + 8).takeIf { it in 1..8 }
        }
        return null
    }

    /** An Exif segment holding the orientation and nothing else. */
    private fun orientationSegment(orientation: Int): ByteArray {
        if (orientation == 1) return ByteArray(0)
        val tiff = intArrayOf(
            'M'.code, 'M'.code, 0, 42, 0, 0, 0, 8,
            0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation, 0, 0,
            0, 0, 0, 0,
        )
        val length = 2 + EXIF_HEADER.length + tiff.size
        return byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (length shr 8).toByte(), length.toByte()) +
            EXIF_HEADER.toByteArray(Charsets.US_ASCII) + ByteArray(tiff.size) { tiff[it].toByte() }
    }
}
