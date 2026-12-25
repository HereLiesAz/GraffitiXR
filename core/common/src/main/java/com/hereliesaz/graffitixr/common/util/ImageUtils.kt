package com.hereliesaz.graffitixr.common.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import timber.log.Timber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Consolidated utility class for [Bitmap] operations.
 *
 * Provides methods for:
 * - Loading bitmaps from URIs
 * - Decoding image dimensions without full memory allocation
 * - Transforming bitmaps (rotation)
 * - Format conversion
 *
 * Handles API level differences (ImageDecoder vs MediaStore/BitmapFactory).
 */
object ImageUtils {

    // ==================== Async Operations (Recommended) ====================

    /**
     * Loads a [Bitmap] from the specified URI asynchronously.
     *
     * Handles API level differences: uses ImageDecoder on Android P+,
     * falls back to MediaStore on older versions.
     *
     * @param context Application context.
     * @param uri The URI of the image to load. Null means there is no image to load.
     * @return The loaded [Bitmap], or null if no URI was supplied or loading failed.
     */
    suspend fun loadBitmapAsync(context: Context, uri: Uri?, maxDimension: Int? = null): Bitmap? {
        if (uri == null) return null
        return withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                        // Downsample huge camera photos (often 12MP+) so we don't decode/copy/encode
                        // a ~48MB bitmap and then feed a giant texture to the GPU every frame — that's
                        // what made the first layer take seconds to appear and the canvas lag.
                        if (maxDimension != null) {
                            val longest = maxOf(info.size.width, info.size.height)
                            if (longest > maxDimension) {
                                // ImageDecoder scales precisely during decode (no full-res bitmap held),
                                // so target the exact max dimension rather than power-of-two subsampling.
                                val ratio = maxDimension.toFloat() / longest
                                val targetW = (info.size.width * ratio).toInt().coerceAtLeast(1)
                                val targetH = (info.size.height * ratio).toInt().coerceAtLeast(1)
                                decoder.setTargetSize(targetW, targetH)
                            }
                        }
                    }
                } else if (maxDimension != null) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, bounds)
                    }
                    var sample = 1
                    val longest = maxOf(bounds.outWidth, bounds.outHeight)
                    while (longest > 0 && longest / sample > maxDimension && sample < (1 shl 30)) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    MediaStore.Images.Media.getBitmap(context.contentResolver, uri)
                }
            } catch (e: Exception) {
                Timber.e(e, "ImageUtils: loadBitmapAsync failed")
                null
            }
        }
    }

    /**
     * Retrieves the width and height of an image without loading the full bitmap.
     *
     * @param context Application context.
     * @param uri The URI of the image.
     * @return A [Pair] containing (width, height), or (0, 0) if failed.
     */
    suspend fun getBitmapDimensions(context: Context, uri: Uri): Pair<Int, Int> {
        return withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    var width = 0
                    var height = 0
                    // The header gives the (EXIF-oriented) size; decode into 1x1 and discard it.
                    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                        width = info.size.width
                        height = info.size.height
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
                        decoder.setTargetSize(1, 1)
                    }.recycle()
                    Pair(width, height)
                } else {
                    val options = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    context.contentResolver.openInputStream(uri)?.use { inputStream ->
                        BitmapFactory.decodeStream(inputStream, null, options)
                    }
                    Pair(options.outWidth, options.outHeight)
                }
            } catch (e: Exception) {
                Timber.e(e, "ImageUtils: getBitmapDimensions failed")
                Pair(0, 0)
            }
        }
    }

    // ==================== Bitmap Transformations ====================

    /**
     * Rotates a bitmap by the specified degrees.
     *
     * @param bitmap The source bitmap.
     * @param degrees The angle to rotate (e.g., 90f, -90f).
     * @return A new [Bitmap] instance with the rotation applied.
     */
    fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix()
        matrix.postRotate(degrees)
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    // ==================== Serialization ====================

    /**
     * Converts a [Bitmap] to a [ByteArray] in the specified format.
     *
     * @param bitmap The source bitmap.
     * @param format The compression format (default: PNG).
     * @param quality The compression quality 0-100 (default: 100).
     * @return The [ByteArray] representation of the bitmap.
     */
    fun bitmapToByteArray(
        bitmap: Bitmap,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG,
        quality: Int = 100
    ): ByteArray {
        val stream = ByteArrayOutputStream()
        bitmap.compress(format, quality, stream)
        return stream.toByteArray()
    }
}
