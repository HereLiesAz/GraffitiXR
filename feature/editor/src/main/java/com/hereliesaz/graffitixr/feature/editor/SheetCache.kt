package com.hereliesaz.graffitixr.feature.editor

import android.graphics.Bitmap

/**
 * Decoded stencil sheets by URI, bounded in bytes. When full, a new sheet is simply not kept (and is
 * decoded again next time): evicting would make a composite larger than the budget redecode every
 * sheet on every slider step.
 */
internal class SheetCache(private val maxBytes: Long) {
    private val entries = HashMap<String, Bitmap>()

    @Synchronized
    operator fun get(uri: String): Bitmap? = entries[uri]

    @Synchronized
    fun put(uri: String, bitmap: Bitmap) {
        entries.remove(uri)
        if (bytes() + sizeOf(bitmap) <= maxBytes) entries[uri] = bitmap
    }

    /** Drops every sheet that is not one of [uris]. */
    @Synchronized
    fun retainOnly(uris: Collection<String>) {
        entries.keys.retainAll(uris.toSet())
    }

    @Synchronized
    fun clear() = entries.clear()

    private fun bytes(): Long = entries.values.sumOf { sizeOf(it) }

    private fun sizeOf(bitmap: Bitmap): Long = bitmap.width.toLong() * bitmap.height * 4
}
