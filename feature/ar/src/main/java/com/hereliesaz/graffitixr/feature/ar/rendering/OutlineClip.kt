package com.hereliesaz.graffitixr.feature.ar.rendering

/** The CPU twin of the overlay shader's outline clip: even-odd point-in-polygon over x/y pairs. */
object OutlineClip {
    /** The shader's uniform array size; larger outlines draw unclipped. */
    const val MAX_VERTICES = 64

    fun contains(poly: FloatArray, x: Float, y: Float): Boolean {
        val n = poly.size / 2
        if (n < 3) return true
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val ax = poly[2 * i]; val ay = poly[2 * i + 1]
            val bx = poly[2 * j]; val by = poly[2 * j + 1]
            if ((ay > y) != (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside
            j = i
        }
        return inside
    }
}
