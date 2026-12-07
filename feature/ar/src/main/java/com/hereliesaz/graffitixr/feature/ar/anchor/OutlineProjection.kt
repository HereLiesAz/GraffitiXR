package com.hereliesaz.graffitixr.feature.ar.anchor

/**
 * Projects surface-outline corners to the screen. Pure; matrices are column-major OpenGL.
 * The inverse of [WallMeasure.screenRay] followed by a plane intersection.
 */
object OutlineProjection {
    /**
     * [points] are flat frame-local (x, y) with z = 0; [frame] is the 4x4 frame they live in;
     * [view]/[proj] are the render camera's. Returns flat normalised screen (nx, ny), y down, one
     * pair per corner; NaN for a corner behind the camera or non-finite.
     */
    fun toScreen(points: FloatArray, frame: FloatArray, view: FloatArray, proj: FloatArray): FloatArray {
        val n = points.size / 2
        val out = FloatArray(n * 2) { Float.NaN }
        if (frame.size != 16 || view.size != 16 || proj.size != 16) return out
        for (i in 0 until n) {
            val x = points[2 * i]; val y = points[2 * i + 1]
            if (!x.isFinite() || !y.isFinite()) continue
            val wx = frame[0] * x + frame[4] * y + frame[12]
            val wy = frame[1] * x + frame[5] * y + frame[13]
            val wz = frame[2] * x + frame[6] * y + frame[14]
            val ex = view[0] * wx + view[4] * wy + view[8] * wz + view[12]
            val ey = view[1] * wx + view[5] * wy + view[9] * wz + view[13]
            val ez = view[2] * wx + view[6] * wy + view[10] * wz + view[14]
            val cx = proj[0] * ex + proj[4] * ey + proj[8] * ez + proj[12]
            val cy = proj[1] * ex + proj[5] * ey + proj[9] * ez + proj[13]
            val cw = proj[3] * ex + proj[7] * ey + proj[11] * ez + proj[15]
            if (!cw.isFinite() || cw <= 1e-4f) continue
            val nx = (cx / cw + 1f) / 2f
            val ny = (1f - cy / cw) / 2f
            if (nx.isFinite() && ny.isFinite()) { out[2 * i] = nx; out[2 * i + 1] = ny }
        }
        return out
    }

    /**
     * Outline corners as flat (x, y, z) in the frame of [into]: [points] are frame-local x/y (z = 0)
     * in [frame]; the result is `inverse(into) * frame * (x, y, 0, 1)`. Used to hand the outline to
     * the native map in the doodle (anchor) frame. Null when any matrix is the wrong size or the
     * result is non-finite. Carries the rotation residual of the overlay base frame vs the anchor
     * (see ArRenderer's footprint note); the native mask has a 5 cm margin for it.
     */
    fun toFrameXyz(points: FloatArray, frame: FloatArray, into: FloatArray): FloatArray? {
        if (frame.size != 16 || into.size != 16 || points.size % 2 != 0) return null
        val m = com.hereliesaz.sphereslam.math.RigidMath.multiply(
            com.hereliesaz.sphereslam.math.RigidMath.rigidInverse(into), frame,
        )
        val n = points.size / 2
        val out = FloatArray(n * 3)
        for (i in 0 until n) {
            val x = points[2 * i]; val y = points[2 * i + 1]
            for (r in 0 until 3) out[3 * i + r] = m[r] * x + m[4 + r] * y + m[12 + r]
        }
        return out.takeIf { o -> o.all { it.isFinite() } }
    }
}
