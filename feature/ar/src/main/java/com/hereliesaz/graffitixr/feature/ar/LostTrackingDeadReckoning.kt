package com.hereliesaz.graffitixr.feature.ar

/**
 * Rotation-only dead reckoning for the drawn overlay while ARCore has LOST tracking (a pocket, screen-off).
 *
 * ARCore's camera pose freezes when it loses tracking, so a world-anchored overlay sits glued to the
 * screen however the phone turns. The phone's north-referenced attitude (the same one the relocalizer
 * turns a lost frame by) still says how the camera has turned since the loss. The world does not move,
 * so a point seen at camera coordinates `p` under the frozen view is, after a pure camera rotation `D`
 * (new camera <- reference camera), at `D·p`: `view_now = D · view_ref`. Translation is not measured, so
 * the camera centre is held where it was: exact for turning in place, a guess once the phone has been
 * carried. It is only ever a stand-in until a relock replaces it.
 *
 * Matrices are column-major 4x4 (GL / ARCore view matrices); attitudes are row-major 3x3 earth <- OpenCV
 * camera ([RelocAttitude.earthFromCvCamera]).
 */
internal object LostTrackingDeadReckoning {

    /**
     * The rotation, as a column-major 4x4 in the GL camera frame, taking reference-camera coordinates
     * to current-camera coordinates: `D_cv = Eₙᵀ·Eᵣ`, conjugated by `diag(1,-1,-1)` (OpenCV <-> GL).
     */
    fun rotationDeltaGl(earthFromCvRef: FloatArray, earthFromCvNow: FloatArray): FloatArray {
        require(earthFromCvRef.size == 9 && earthFromCvNow.size == 9)
        val dCv = DoubleArray(9)
        for (r in 0..2) for (c in 0..2) {
            var sum = 0.0
            for (k in 0..2) sum += earthFromCvNow[k * 3 + r].toDouble() * earthFromCvRef[k * 3 + c]
            dCv[r * 3 + c] = sum
        }
        val sign = doubleArrayOf(1.0, -1.0, -1.0)
        val out = FloatArray(16)
        for (r in 0..2) for (c in 0..2) out[c * 4 + r] = (sign[r] * dCv[r * 3 + c] * sign[c]).toFloat()
        out[15] = 1f
        return out
    }

    /** `view_now = D · view_ref`, written into [out] (column-major; [out] must not alias [viewRef]). */
    fun apply(viewRef: FloatArray, earthFromCvRef: FloatArray, earthFromCvNow: FloatArray, out: FloatArray) {
        require(viewRef.size == 16 && out.size == 16)
        val d = rotationDeltaGl(earthFromCvRef, earthFromCvNow)
        for (c in 0..3) for (r in 0..3) {
            var sum = 0f
            for (k in 0..3) sum += d[k * 4 + r] * viewRef[c * 4 + k]
            out[c * 4 + r] = sum
        }
    }
}
