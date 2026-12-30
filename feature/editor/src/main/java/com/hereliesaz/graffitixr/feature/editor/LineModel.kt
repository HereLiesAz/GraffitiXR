package com.hereliesaz.graffitixr.feature.editor

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The line-drawing network's file: not bundled, fetched once on the artist's say-so, and used only
 * if its SHA-256 is the pinned one. Provenance and licence: `docs/MODELS.md`.
 */
class LineModel(
    private val file: File,
    private val url: String = URL_PINNED,
    private val bytes: Long = BYTES_PINNED,
    private val sha256: String = SHA256_PINNED,
    private val open: (String) -> InputStream = ::openHttps,
) {
    /** Set once the file on disk has hashed correctly in this process. */
    @Volatile private var verified = false

    /** Cheap enough for the UI thread: the hash is checked by [verifiedFile] before any load. */
    val isPresent: Boolean get() = file.length() == bytes

    /** The model, or null when it is missing or not the pinned file (which is then deleted). */
    @Synchronized
    fun verifiedFile(): File? {
        if (!isPresent) return null
        if (!verified) {
            if (file.inputStream().use { digest(it, null) } != sha256) {
                file.delete()
                return null
            }
            verified = true
        }
        return file
    }

    /** Fetches and checks the model. Blocking; throws [IOException] and leaves nothing behind. */
    @Synchronized
    fun download() {
        if (verifiedFile() != null) return
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        try {
            val hash = open(url).use { input -> part.outputStream().use { digest(input, it) } }
            if (part.length() != bytes || hash != sha256) throw IOException("line model failed its check")
            file.delete()
            if (!part.renameTo(file)) throw IOException("line model could not be saved")
            verified = true
        } finally {
            part.delete()
        }
    }

    private fun digest(input: InputStream, copy: java.io.OutputStream?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > bytes) throw IOException("line model is larger than expected")
            digest.update(buffer, 0, n)
            copy?.write(buffer, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    companion object {
        // ── PINNED MODEL ────────────────────────────────────────────────────────────────────────
        // A third-party ONNX export of the authors' `opensketch_style` weights (the authors publish only
        // PyTorch, on Google Drive). Its output matches theirs to 3e-6; see docs/MODELS.md. The
        // revision is fixed and the hash checked, so a changed file is refused, not run.
        const val URL_PINNED = "https://huggingface.co/backnotprop/informative-drawings-image-to-opensketch-onnx/" +
            "resolve/b18595c10a34b8aa5f9a699029a6016602a1be0e/model.onnx"
        const val SHA256_PINNED = "4ed7a5c28aadf8655fbbafe0ed5340be2beab9ad1baa84894bbabeb5d5c9bb4b"
        const val BYTES_PINNED = 17_198_443L
        // ────────────────────────────────────────────────────────────────────────────────────────

        /** The size the consent prompt shows. */
        const val MEGABYTES = (BYTES_PINNED / 1_000_000L).toInt()

        private fun openHttps(url: String): InputStream {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            try {
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
                if (connection.url.protocol != "https") throw IOException("insecure redirect")
                return connection.inputStream
            } catch (e: IOException) {
                connection.disconnect()
                throw e
            }
        }
    }
}
