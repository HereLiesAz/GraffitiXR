package com.hereliesaz.graffitixr.nativebridge

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The picture ARCore's image tracking should look for, as `MobileGS::exportImageTarget` packs it (see
 * docs/TELEOLOGICAL_SLAM.md, "The ARCore image target").
 *
 * @property revision changes whenever the pictures do.
 * @property doodleGeneration the Doodle the pictures were made for ([SlamManager.getDoodleGeneration]).
 * @property widthMeters physical width of the pictured wall rectangle.
 * @property fpFromImage column-major 4x4, Doodle frame <- ARCore AugmentedImage frame.
 * @property original the capture photo flattened onto the wall, RGBA, [width] x [height].
 * @property latest [original] with the painted cells refreshed, or null while nothing is painted.
 */
class ImageTargetPayload(
    val revision: Int,
    val width: Int,
    val height: Int,
    val doodleGeneration: Long,
    val widthMeters: Float,
    val fpFromImage: FloatArray,
    val original: ByteArray,
    val latest: ByteArray?,
) {
    companion object {
        private const val HEADER_BYTES = 4 * 4 + 8 + 4 + 16 * 4

        /** Null for a truncated or inconsistent blob. */
        fun parse(blob: ByteArray): ImageTargetPayload? {
            if (blob.size < HEADER_BYTES) return null
            val buf = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
            val revision = buf.int
            val width = buf.int
            val height = buf.int
            val hasLatest = buf.int
            val generation = buf.long
            val widthMeters = buf.float
            val fpFromImage = FloatArray(16) { buf.float }
            if (width <= 0 || height <= 0 || hasLatest !in 0..1 || !(widthMeters > 0f)) return null
            val pixels = width.toLong() * height * 4
            if (blob.size.toLong() != HEADER_BYTES + pixels * (1 + hasLatest)) return null
            val original = ByteArray(pixels.toInt()).also { buf.get(it) }
            val latest = if (hasLatest == 1) ByteArray(pixels.toInt()).also { buf.get(it) } else null
            return ImageTargetPayload(
                revision, width, height, generation, widthMeters, fpFromImage, original, latest,
            )
        }
    }
}
