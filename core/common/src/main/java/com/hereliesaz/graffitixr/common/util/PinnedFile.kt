package com.hereliesaz.graffitixr.common.util

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * A model file that is not bundled: fetched once on the artist's say-so from a fixed revision, and used only
 * if its SHA-256 is the pinned one. Provenance and licences: `docs/MODELS.md`.
 */
open class PinnedFile(
    private val file: File,
    private val url: String,
    val bytes: Long,
    private val sha256: String,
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
            if (part.length() != bytes || hash != sha256) throw IOException("model failed its check")
            file.delete()
            if (!part.renameTo(file)) throw IOException("model could not be saved")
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
            if (total > bytes) throw IOException("model is larger than expected")
            digest.update(buffer, 0, n)
            copy?.write(buffer, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    companion object {
        fun openHttps(url: String): InputStream {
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
