package com.hereliesaz.graffitixr.common.timelapse

import java.nio.ByteBuffer

/** A destination plane of a 4:2:0 encoder input image: planar and semi-planar both fit. */
class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/** ARGB pixels to limited-range BT.601 4:2:0, written through each plane's own strides. */
object Yuv420 {

    /** [argb] holds [width] x [height] pixels, row by row; both sides must be even. Alpha is ignored. */
    fun fromArgb(argb: IntArray, width: Int, height: Int, y: YuvPlane, u: YuvPlane, v: YuvPlane) {
        require(width % 2 == 0 && height % 2 == 0) { "4:2:0 needs even sides: ${width}x$height" }
        require(argb.size >= width * height)
        val yBase = y.buffer.position()
        val uBase = u.buffer.position()
        val vBase = v.buffer.position()
        val row = ByteArray(width)
        for (j in 0 until height) {
            for (i in 0 until width) {
                val p = argb[j * width + i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                row[i] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            }
            if (y.pixelStride == 1) {
                y.buffer.position(yBase + j * y.rowStride)
                y.buffer.put(row)
            } else {
                for (i in 0 until width) y.buffer.put(yBase + j * y.rowStride + i * y.pixelStride, row[i])
            }
        }
        for (j in 0 until height / 2) {
            for (i in 0 until width / 2) {
                // Mean of the 2x2 block.
                var r = 0
                var g = 0
                var b = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = argb[(j * 2 + dy) * width + i * 2 + dx]
                    r += (p shr 16) and 0xFF
                    g += (p shr 8) and 0xFF
                    b += p and 0xFF
                }
                r = (r + 2) shr 2
                g = (g + 2) shr 2
                b = (b + 2) shr 2
                u.buffer.put(
                    uBase + j * u.rowStride + i * u.pixelStride,
                    (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte(),
                )
                v.buffer.put(
                    vBase + j * v.rowStride + i * v.pixelStride,
                    (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte(),
                )
            }
        }
    }
}
