package com.hereliesaz.graffitixr.onboarding

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.hereliesaz.graffitixr.common.util.ImageUtils

/** Decode working size, retained to preserve the existing subject-sampling geometry. */
private const val ARTWORK_MAX_PX = 1280

/** Longest edge, in pixels, of the copy used to derive the subject's shape. */
private const val FIT_MAX_PX = 96

/**
 * Reads the picked artwork's subject geometry for the first-run scribble, or null on decode failure.
 * The bitmap is never returned or drawn: only the subject's aspect and silhouette inform the layout
 * over the camera. Both the decode and its downsample are released after extracting their pixels.
 * ImageDecoder applies the picture's rotation from API 28; earlier, a sideways photo stored with an
 * orientation tag may have its sides swapped.
 */
suspend fun loadFirstRunSubject(context: Context, uri: Uri): ScribbleFit.Subject? {
    val bitmap = ImageUtils.loadBitmapAsync(context, uri, ARTWORK_MAX_PX) ?: return null
    return try {
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        val scale = minOf(1f, FIT_MAX_PX.toFloat() / maxOf(bitmap.width, bitmap.height))
        val w = maxOf(1, (bitmap.width * scale).toInt())
        val h = maxOf(1, (bitmap.height * scale).toInt())
        val small = if (w == bitmap.width && h == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
        try {
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            ScribbleFit.subjectOf(pixels, w, h)
        } finally {
            if (small !== bitmap) small.recycle()
        }
    } finally {
        bitmap.recycle()
    }
}
