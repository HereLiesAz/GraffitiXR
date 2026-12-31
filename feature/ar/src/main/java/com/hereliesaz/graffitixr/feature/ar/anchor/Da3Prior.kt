package com.hereliesaz.graffitixr.feature.ar.anchor

import kotlin.math.abs
import kotlin.math.hypot

/** One DA3 run over [reference, current]: depth (view 0 then 1, [width]×[height]) and 3×4 row-major camera poses. */
class Da3Pair(
    val width: Int,
    val height: Int,
    /** Network pixels per reference photo pixel. */
    val referenceScale: Float,
    val depth: FloatArray,
    val extrinsics: FloatArray,
)

/**
 * Turns a [Da3Pair] into a guess at camera-from-Doodle. DA3's unit is arbitrary; the Doodle's own metric
 * points fix it. The guess is only that: native confirms it against the wall's features or discards it.
 */
object Da3Prior {
    private const val AGREE_PX = 8f
    private const val MIN_POINTS = 12
    private const val MAX_SPREAD = 0.25f

    /**
     * Column-major camera-from-Doodle (OpenCV axes) for the current view, or null when there is not enough
     * to scale it by. [keypoints] are u,v per point in the reference photo, [points3d] x,y,z per point,
     * [intrinsics] the photo's fx,fy,cx,cy. Only points that reproject onto their keypoint are used, which
     * also refuses a Doodle whose frame is not the photo's camera.
     */
    fun camFromDoodle(pair: Da3Pair, keypoints: FloatArray, points3d: FloatArray, intrinsics: FloatArray): FloatArray? {
        if (intrinsics.size < 4 || pair.extrinsics.size < 24) return null
        val count = minOf(keypoints.size / 2, points3d.size / 3)
        val ratios = ArrayList<Float>(count)
        for (i in 0 until count) {
            val x = points3d[3 * i]
            val y = points3d[3 * i + 1]
            val z = points3d[3 * i + 2]
            if (!(z > 0.05f)) continue
            val u = keypoints[2 * i]
            val v = keypoints[2 * i + 1]
            if (hypot(intrinsics[0] * x / z + intrinsics[2] - u, intrinsics[1] * y / z + intrinsics[3] - v) > AGREE_PX) continue
            val du = (u * pair.referenceScale).toInt()
            val dv = (v * pair.referenceScale).toInt()
            if (du !in 0 until pair.width || dv !in 0 until pair.height) continue
            val d = pair.depth[dv * pair.width + du]
            if (d > 1e-6f && d.isFinite()) ratios.add(z / d)
        }
        if (ratios.size < MIN_POINTS) return null
        ratios.sort()
        val scale = ratios[ratios.size / 2]
        val deviations = ratios.map { abs(it - scale) }.sorted()
        if (deviations[deviations.size / 2] > MAX_SPREAD * scale) return null

        // current-from-reference = E1 · E0⁻¹ (both world-to-camera).
        val e = pair.extrinsics
        val out = FloatArray(16)
        for (r in 0..2) {
            for (c in 0..2) {
                var sum = 0f
                for (k in 0..2) sum += e[12 + 4 * r + k] * e[4 * c + k]
                out[4 * c + r] = sum
            }
        }
        for (r in 0..2) {
            var t = e[12 + 4 * r + 3]
            for (k in 0..2) t -= out[4 * k + r] * e[4 * k + 3]
            out[12 + r] = scale * t
        }
        out[15] = 1f
        return out.takeIf { m -> m.all { it.isFinite() } }
    }
}
