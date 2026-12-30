package com.hereliesaz.graffitixr.feature.ar.anchor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.hereliesaz.graffitixr.feature.ar.anchor.StandaloneFingerprintBuilder.DetectedFeatures
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The capture photo as the camera would see the wall from off to the sides and from above and below.
 * The wall is flat, so each such view is a homography of the photo: the camera is swung about the
 * point where it looked at the marks, keeping its distance. Features found in a view go back through
 * the inverse homography to the photo's pixels, and from there onto the wall like any close-up's.
 */
internal object TiltedViews {

    /** (yaw, pitch) of each view, degrees. */
    val ANGLES = listOf(-30f to 0f, 30f to 0f, 0f to -30f, 0f to 30f, -45f to 0f, 45f to 0f)

    /** At most this many features per view ([perViewBudget]): about 0.9 MB of SuperPoint rows in all. */
    const val MAX_PER_VIEW = 150

    /** A source pixel this near the photo's edge is left out: the black beyond it makes its own corners. */
    const val BORDER_PX = 8f

    /** A view that would look at the wall more obliquely than this is not made. */
    private const val MAX_OBLIQUITY_DEG = 70.0

    /** [toView] is the row-major 3x3 homography from photo pixels to the view's, [width] x [height]. */
    class Tilt(val toView: FloatArray, val width: Int, val height: Int)

    fun perViewBudget(baseRows: Int): Int = (baseRows / ANGLES.size).coerceIn(CloseUpFeatures.MIN_PER_VIEW, MAX_PER_VIEW)

    /**
     * The views of a [photoWidth] x [photoHeight] capture, framed on the photo's own features
     * ([positions], `[u0, v0, ...]`). [cvView] is the capture's column-major world-to-camera view,
     * [planePoint] and [planeNormal] the wall in that world, [intr] `[fx, fy, cx, cy]`. Empty when
     * there is nothing to frame or the geometry is degenerate.
     */
    fun plan(
        photoWidth: Int, photoHeight: Int, positions: FloatArray,
        cvView: FloatArray, intr: FloatArray, planePoint: FloatArray, planeNormal: FloatArray,
        maxSide: Int,
    ): List<Tilt> {
        if (photoWidth <= 0 || photoHeight <= 0 || positions.size < 2) return emptyList()
        if (cvView.size < 16 || intr.size < 4 || planePoint.size < 3 || planeNormal.size < 3) return emptyList()
        val fx = intr[0].toDouble(); val fy = intr[1].toDouble()
        val cx = intr[2].toDouble(); val cy = intr[3].toDouble()
        if (fx <= 0.0 || fy <= 0.0) return emptyList()

        // The wall in the camera's frame: n·X = d.
        fun rotate(v: FloatArray, row: Int) =
            (cvView[row] * v[0] + cvView[4 + row] * v[1] + cvView[8 + row] * v[2]).toDouble()
        var n = DoubleArray(3) { rotate(planeNormal, it) }
        val len = sqrt(dot(n, n))
        if (len < 1e-9) return emptyList()
        n = DoubleArray(3) { n[it] / len }
        val p = DoubleArray(3) { rotate(planePoint, it) + cvView[12 + it] }
        val d = dot(n, p)
        if (abs(d) < 1e-6) return emptyList()

        // Frame the marks, with a little wall around them.
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (k in 0 until positions.size / 2) {
            x0 = min(x0, positions[2 * k]); x1 = max(x1, positions[2 * k])
            y0 = min(y0, positions[2 * k + 1]); y1 = max(y1, positions[2 * k + 1])
        }
        val padX = max(16f, (x1 - x0) * 0.1f); val padY = max(16f, (y1 - y0) * 0.1f)
        val left = max(0f, x0 - padX).toDouble(); val right = min(photoWidth.toFloat(), x1 + padX).toDouble()
        val top = max(0f, y0 - padY).toDouble(); val bottom = min(photoHeight.toFloat(), y1 + padY).toDouble()
        if (right - left < 1.0 || bottom - top < 1.0) return emptyList()

        // The point of the wall the views swing about.
        val ray = doubleArrayOf(((left + right) / 2 - cx) / fx, ((top + bottom) / 2 - cy) / fy, 1.0)
        val facing = dot(n, ray)
        if (abs(facing) < 1e-9) return emptyList()
        val distance = d / facing
        if (distance <= 0.0) return emptyList()
        val pivot = DoubleArray(3) { distance * ray[it] }

        val k = doubleArrayOf(fx, 0.0, cx, 0.0, fy, cy, 0.0, 0.0, 1.0)
        val kInv = doubleArrayOf(1 / fx, 0.0, -cx / fx, 0.0, 1 / fy, -cy / fy, 0.0, 0.0, 1.0)
        val side = min(maxSide, max(photoWidth, photoHeight)).toDouble()
        val minCos = cos(Math.toRadians(MAX_OBLIQUITY_DEG))

        return ANGLES.mapNotNull { (yaw, pitch) ->
            val r = rotation(Math.toRadians(yaw.toDouble()), Math.toRadians(pitch.toDouble()))
            // The swung camera sits at pivot - R·pivot with axes R, so X' = Rᵀ X - Rᵀ pivot + pivot.
            val rT = doubleArrayOf(r[0], r[3], r[6], r[1], r[4], r[7], r[2], r[5], r[8])
            val t = DoubleArray(3) { pivot[it] - (rT[3 * it] * pivot[0] + rT[3 * it + 1] * pivot[1] + rT[3 * it + 2] * pivot[2]) }
            val camera = DoubleArray(3) { pivot[it] - (r[3 * it] * pivot[0] + r[3 * it + 1] * pivot[1] + r[3 * it + 2] * pivot[2]) }
            val toPivot = DoubleArray(3) { camera[it] - pivot[it] }
            val cosine = abs(dot(toPivot, n)) / sqrt(dot(toPivot, toPivot))
            // Too oblique, or swung round behind the wall (the real camera, at 0, is on the -d side).
            if (!(cosine >= minCos) || (dot(n, camera) - d) * -d <= 0.0) return@mapNotNull null

            val plane = DoubleArray(9) { rT[it] + t[it / 3] * n[it % 3] / d }
            val h = times(times(k, plane), kInv)
            var vx0 = Double.MAX_VALUE; var vy0 = Double.MAX_VALUE; var vx1 = -Double.MAX_VALUE; var vy1 = -Double.MAX_VALUE
            for (u in doubleArrayOf(left, right)) for (v in doubleArrayOf(top, bottom)) {
                val w = h[6] * u + h[7] * v + h[8]
                if (w <= 1e-6) return@mapNotNull null
                val x = (h[0] * u + h[1] * v + h[2]) / w
                val y = (h[3] * u + h[4] * v + h[5]) / w
                vx0 = min(vx0, x); vx1 = max(vx1, x); vy0 = min(vy0, y); vy1 = max(vy1, y)
            }
            val extent = max(vx1 - vx0, vy1 - vy0)
            if (!(extent >= 1.0)) return@mapNotNull null
            val s = side / extent
            val width = ((vx1 - vx0) * s).roundToInt()
            val height = ((vy1 - vy0) * s).roundToInt()
            if (width < 32 || height < 32) return@mapNotNull null
            val fit = doubleArrayOf(s, 0.0, -s * vx0, 0.0, s, -s * vy0, 0.0, 0.0, 1.0)
            val out = times(fit, h)
            Tilt(FloatArray(9) { (out[it] / out[8]).toFloat() }, width, height)
        }
    }

    /** The photo seen as [tilt]. The caller recycles it. */
    fun render(photo: Bitmap, tilt: Tilt): Bitmap {
        val out = Bitmap.createBitmap(tilt.width, tilt.height, Bitmap.Config.ARGB_8888)
        val matrix = Matrix().apply { setValues(tilt.toView) }
        Canvas(out).drawBitmap(photo, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /**
     * [detected] (in [tilt]'s pixels) back in the photo's pixels, without what came from outside the
     * photo or its very edge, at most [limit] of them (detectors list the strongest first).
     */
    fun mapBack(detected: DetectedFeatures, tilt: Tilt, photoWidth: Int, photoHeight: Int, limit: Int): DetectedFeatures? {
        val h = DoubleArray(9) { tilt.toView[it].toDouble() }
        val inv = inverse(h) ?: return null
        if (detected.rows == 0) return null
        val rowBytes = detected.descriptorsData.size / detected.rows
        val keep = ArrayList<Int>(min(limit, detected.rows))
        val positions = FloatArray(min(limit, detected.rows) * 2)
        for (row in 0 until detected.rows) {
            if (keep.size >= limit) break
            val x = detected.positions[2 * row].toDouble()
            val y = detected.positions[2 * row + 1].toDouble()
            val w = inv[6] * x + inv[7] * y + inv[8]
            if (abs(w) < 1e-12) continue
            val u = ((inv[0] * x + inv[1] * y + inv[2]) / w).toFloat()
            val v = ((inv[3] * x + inv[4] * y + inv[5]) / w).toFloat()
            if (!(u >= BORDER_PX && v >= BORDER_PX && u <= photoWidth - BORDER_PX && v <= photoHeight - BORDER_PX)) continue
            positions[2 * keep.size] = u
            positions[2 * keep.size + 1] = v
            keep += row
        }
        if (keep.isEmpty()) return null
        val descriptors = ByteArray(keep.size * rowBytes)
        keep.forEachIndexed { dst, src ->
            detected.descriptorsData.copyInto(descriptors, dst * rowBytes, src * rowBytes, (src + 1) * rowBytes)
        }
        return DetectedFeatures(positions.copyOf(keep.size * 2), descriptors, keep.size, detected.cols, detected.type)
    }

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /** Yaw about the camera's down axis, then pitch about its right axis; row-major. */
    private fun rotation(yaw: Double, pitch: Double): DoubleArray = times(
        doubleArrayOf(cos(yaw), 0.0, sin(yaw), 0.0, 1.0, 0.0, -sin(yaw), 0.0, cos(yaw)),
        doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(pitch), -sin(pitch), 0.0, sin(pitch), cos(pitch)),
    )

    /** Row-major 3x3 product. */
    private fun times(a: DoubleArray, b: DoubleArray) = DoubleArray(9) {
        val r = it / 3
        val c = it % 3
        a[3 * r] * b[c] + a[3 * r + 1] * b[3 + c] + a[3 * r + 2] * b[6 + c]
    }

    private fun inverse(m: DoubleArray): DoubleArray? {
        val c0 = m[4] * m[8] - m[5] * m[7]
        val c1 = m[5] * m[6] - m[3] * m[8]
        val c2 = m[3] * m[7] - m[4] * m[6]
        val det = m[0] * c0 + m[1] * c1 + m[2] * c2
        if (abs(det) < 1e-12 || !det.isFinite()) return null
        return doubleArrayOf(
            c0 / det, (m[2] * m[7] - m[1] * m[8]) / det, (m[1] * m[5] - m[2] * m[4]) / det,
            c1 / det, (m[0] * m[8] - m[2] * m[6]) / det, (m[2] * m[3] - m[0] * m[5]) / det,
            c2 / det, (m[1] * m[6] - m[0] * m[7]) / det, (m[0] * m[4] - m[1] * m[3]) / det,
        )
    }
}
