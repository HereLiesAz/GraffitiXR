package com.hereliesaz.graffitixr.common.util

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageMetadataTest {
    private val picture = BufferedImage(40, 24, BufferedImage.TYPE_INT_RGB).apply {
        for (x in 0 until width) for (y in 0 until height) setRGB(x, y, x * 6 shl 16 or (y * 10 shl 8))
    }

    private fun encoded(format: String) = ByteArrayOutputStream().also { ImageIO.write(picture, format, it) }.toByteArray()

    private fun pixels(bytes: ByteArray): IntArray =
        ImageIO.read(ByteArrayInputStream(bytes)).run { getRGB(0, 0, width, height, null, 0, width) }

    private fun segment(marker: Int, data: ByteArray) = byteArrayOf(
        0xFF.toByte(), marker.toByte(), ((data.size + 2) shr 8).toByte(), (data.size + 2).toByte(),
    ) + data

    /** Little-endian Exif with an orientation and a tag holding [secret]. */
    private fun exif(orientation: Int, secret: String) = "Exif\u0000\u0000".toByteArray() + byteArrayOf(
        'I'.code.toByte(), 'I'.code.toByte(), 42, 0, 8, 0, 0, 0, 1, 0,
        0x12, 0x01, 3, 0, 1, 0, 0, 0, orientation.toByte(), 0, 0, 0, 0, 0, 0, 0,
    ) + secret.toByteArray()

    private fun contains(bytes: ByteArray, text: String) = String(bytes, Charsets.ISO_8859_1).contains(text)

    @Test
    fun `a jpeg loses its metadata and trailing data, and keeps its pixels and orientation`() {
        val plain = encoded("jpg")
        val camera = plain.copyOf(2) + segment(0xE1, exif(6, "SECRET-GPS")) +
            segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000SECRET-XMP".toByteArray()) +
            segment(0xFE, "SECRET-COMMENT".toByteArray()) + plain.copyOfRange(2, plain.size) +
            "SECRET-TRAILER".toByteArray()

        val clean = ImageMetadata.strip(camera)!!

        assertFalse(contains(clean, "SECRET"))
        assertTrue(contains(clean, "Exif"))
        assertArrayEquals(pixels(plain), pixels(clean))
        // Cleaning again finds the orientation that was written and keeps it.
        assertArrayEquals(clean, ImageMetadata.strip(clean))
        assertEquals(6, clean[clean.indexOfFirst { it == 'M'.code.toByte() } + 19].toInt())
    }

    @Test
    fun `a jpeg's colour profile stays`() {
        val plain = encoded("jpg")
        val withProfile = plain.copyOf(2) + segment(0xE2, "ICC_PROFILE\u0000\u0001\u0001abc".toByteArray()) +
            plain.copyOfRange(2, plain.size)

        assertTrue(contains(ImageMetadata.strip(withProfile)!!, "ICC_PROFILE"))
    }

    @Test
    fun `a png loses its text and exif chunks`() {
        val plain = encoded("png")
        fun chunk(type: String, data: String) = byteArrayOf(0, 0, 0, data.length.toByte()) +
            type.toByteArray() + data.toByteArray() + ByteArray(4)
        val end = plain.size - 12
        val tagged = plain.copyOf(end) + chunk("tEXt", "SECRET-A") + chunk("eXIf", "SECRET-B") +
            plain.copyOfRange(end, plain.size) + "SECRET-C".toByteArray()

        val clean = ImageMetadata.strip(tagged)!!

        assertArrayEquals(plain, clean)
    }

    @Test
    fun `what it cannot clean is refused`() {
        assertNull(ImageMetadata.strip("RIFF....WEBP".toByteArray()))
        assertNull(ImageMetadata.strip(ByteArray(0)))
        assertNull(ImageMetadata.strip(encoded("jpg").copyOf(60)))
        assertNull(ImageMetadata.strip(encoded("png").copyOf(40)))
    }
}
