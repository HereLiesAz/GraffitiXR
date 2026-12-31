package com.hereliesaz.graffitixr.feature.ar.rendering

/** The geometry behind ArRenderer.publishTransientMask. */
internal object TransientMask {
    const val COLS = 64
    const val ROWS = 48

    /** Nearer than the wall by this much counts as standing in front of it; depth noise stays under it. */
    private const val MARGIN_M = 0.25f

    /**
     * Depth along the ray (x, y in normalised image coordinates, y down) to the wall through [point] with
     * [normal], both in OpenGL camera space; 0 when the ray never meets it.
     */
    fun wallDepth(point: FloatArray, normal: FloatArray, x: Float, y: Float): Float {
        val facing = x * normal[0] - y * normal[1] - normal[2]
        if (kotlin.math.abs(facing) < 1e-4f) return 0f
        val depth = (point[0] * normal[0] + point[1] * normal[1] + point[2] * normal[2]) / facing
        return if (depth > 0f) depth else 0f
    }

    fun inFront(depthMeters: Float, wallMeters: Float): Boolean =
        depthMeters > 0f && wallMeters > 0f && depthMeters < wallMeters - MARGIN_M

    /** [mask] turned clockwise by 0, 90, 180 or 270 degrees, with its new width. */
    fun turned(mask: ByteArray, cols: Int, rows: Int, degrees: Int): Pair<ByteArray, Int> {
        if (degrees == 0) return mask to cols
        val width = if (degrees == 180) cols else rows
        val out = ByteArray(mask.size)
        for (y in 0 until rows) for (x in 0 until cols) {
            val (nx, ny) = when (degrees) {
                90 -> (rows - 1 - y) to x
                180 -> (cols - 1 - x) to (rows - 1 - y)
                else -> y to (cols - 1 - x)
            }
            out[ny * width + nx] = mask[y * cols + x]
        }
        return out to width
    }
}
