package com.hereliesaz.graffitixr.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class LineModelTest {
    @get:Rule val folder = TemporaryFolder()

    private val payload = "not really a network".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }

    private fun model(file: File, served: ByteArray) =
        LineModel(file, "https://example.invalid/m", payload.size.toLong(), hash) { served.inputStream() }

    @Test
    fun `the pinned file is kept and then needs no network`() {
        val file = File(folder.root, "models/m.onnx")
        model(file, payload).download()
        val offline = LineModel(file, "https://example.invalid/m", payload.size.toLong(), hash) { throw IOException() }
        assertTrue(offline.isPresent)
        assertNotNull(offline.verifiedFile())
        offline.download()
    }

    @Test
    fun `a wrong, long or short download leaves nothing`() {
        val wrong = payload.copyOf().also { it[0] = 0 }
        for (served in listOf(wrong, payload + payload, payload.copyOf(4))) {
            val file = File(folder.root, "m.onnx")
            val result = runCatching { model(file, served).download() }
            assertTrue(result.exceptionOrNull() is IOException)
            assertFalse(file.exists())
            assertFalse(File(file.path + ".part").exists())
        }
    }

    @Test
    fun `a file changed on disk is deleted, not loaded`() {
        val file = folder.newFile("m.onnx")
        file.writeBytes(payload.copyOf().also { it[0] = 0 })
        assertNull(model(file, payload).verifiedFile())
        assertFalse(file.exists())
    }

    @Test
    fun `the pinned url is https at a fixed revision`() {
        assertTrue(LineModel.URL_PINNED.startsWith("https://"))
        assertFalse("/resolve/main/" in LineModel.URL_PINNED)
        assertEquals(64, LineModel.SHA256_PINNED.length)
    }

    @Test
    fun `the map is the picture's shape, sides multiples of 8`() {
        assertEquals(512 to 344, LineArtExtractor.mapSize(600, 400, 512))
        assertEquals(344 to 512, LineArtExtractor.mapSize(400, 600, 512))
        assertEquals(512 to 16, LineArtExtractor.mapSize(4000, 10, 512))
    }
}
