package com.hereliesaz.graffitixr.core.collaboration

import java.nio.ByteBuffer

/**
 * One camera frame from the hand phone, as it crosses the wire (protocol v12, GUEST_VIEW): the upright
 * image's size, its intrinsics in pixels, then the JPEG. No pose: the host solves that itself against its
 * own wall, so nothing the peer says about where it is can reach the host's map.
 *
 * Every field is the peer's claim; [decode] refuses anything outside what this app sends.
 */
class GuestView(
    val jpeg: ByteArray,
    val width: Int,
    val height: Int,
    val fx: Float,
    val fy: Float,
    val cx: Float,
    val cy: Float,
) {
    fun intrinsics(): FloatArray = floatArrayOf(fx, fy, cx, cy)

    fun encode(): ByteArray = ByteBuffer.allocate(HEADER_BYTES + jpeg.size)
        .putInt(width).putInt(height).putFloat(fx).putFloat(fy).putFloat(cx).putFloat(cy).put(jpeg).array()

    /** Whether the fields are ones a camera frame of this app's could have. */
    fun isValid(): Boolean {
        if (width !in MIN_EDGE_PX..MAX_EDGE_PX || height !in MIN_EDGE_PX..MAX_EDGE_PX) return false
        if (jpeg.size !in 4..MAX_JPEG_BYTES) return false
        if (jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return false
        val edge = maxOf(width, height).toFloat()
        if (!(fx >= edge * MIN_FOCAL && fx <= edge * MAX_FOCAL)) return false
        if (!(fy >= edge * MIN_FOCAL && fy <= edge * MAX_FOCAL)) return false
        return cx >= 0f && cx <= width && cy >= 0f && cy <= height
    }

    companion object {
        const val MAX_EDGE_PX = 960
        const val MIN_EDGE_PX = 160
        const val MAX_JPEG_BYTES = 256 * 1024
        private const val HEADER_BYTES = 24
        private const val MIN_FOCAL = 0.3f
        private const val MAX_FOCAL = 5f

        /** Null for anything malformed or out of bounds. */
        fun decode(payload: ByteArray): GuestView? {
            if (payload.size !in (HEADER_BYTES + 4)..(HEADER_BYTES + MAX_JPEG_BYTES)) return null
            val b = ByteBuffer.wrap(payload)
            val width = b.int
            val height = b.int
            val view = GuestView(
                payload.copyOfRange(HEADER_BYTES, payload.size), width, height, b.float, b.float, b.float, b.float,
            )
            return view.takeIf { it.isValid() }
        }
    }
}
