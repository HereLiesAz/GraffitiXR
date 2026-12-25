package com.hereliesaz.graffitixr.feature.ar.anchor

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The surface edges as a tracking target when the project has no Doodle ("edges-only").
 *
 * Saved corners are x/y in the overlay base frame `E` of the session they were drawn in: origin at the
 * anchor, +Z the wall normal (toward the camera), +Y the world-up direction projected onto the wall,
 * +X = Y x Z (see ArRenderer's overlay base frame). `E` is a function of two things only, the anchor
 * point and the wall normal, so a later session can rebuild it once it knows where `E` is in its world.
 *
 * What survives a reopen is what the Doodle already keeps in `doodleEarthFrame`, in `E` instead of the
 * Doodle frame: the rotation earth (East-North-Up) <- E and the camera centre in `E`, written when the
 * edges are saved ([earthFrameRecord]). With the phone's compass attitude that gives a sensor guess of the
 * camera pose in `E`; native snaps it onto the corners seen in the image (`refinePriorFromOutline`) and
 * publishes it as an ordinary relocalization result whose frame is `E` (the native "Doodle frame" for an
 * edges-only project). Everything downstream that expresses a Doodle-frame pose then works unchanged:
 * the return-visit anchor, PoseFusion, the design placement, and the paint grid.
 *
 * All matrices are column-major 4x4 unless a name says row-major. Pure; nothing here touches the project.
 */
object EdgeFrame {
    /** Length of an earth-frame record: earth <- E rotation (9, row-major) then the camera centre in E (3). */
    const val EARTH_FRAME_SIZE = 12

    /**
     * `captureAnchorCam` for an edges-only project: the fixed rotation taking the anchor's local axes to
     * `E`'s. A return-visit anchor is built as `A = worldFromE * Q` so that its local +Y is the wall
     * normal, which is the convention every anchor in this app has (a plane pose's +Y is its normal).
     * Columns: A.x = E.x, A.y = E.z, A.z = -E.y (a proper rotation).
     */
    fun anchorCam(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, -1f, 0f, 0f,
        0f, 0f, 0f, 1f,
    )

    /** True when the project has saved edges and no Doodle: the edges are then the tracking target. */
    fun isEdgesOnly(hasDoodle: Boolean, outline: List<Float>): Boolean =
        !hasDoodle && outline.size >= 6 && outline.size % 2 == 0 && outline.all { it.isFinite() }

    /**
     * True when the project has a Doodle AND saved edges: the two cooperate ([EdgeDoodleCoop]). The exact
     * complement of [isEdgesOnly] among projects with edges.
     */
    fun isCooperating(hasDoodle: Boolean, outline: List<Float>): Boolean = hasDoodle && isEdgesOnly(false, outline)

    /** The outline's corners as flat (x, y, 0) in `E`, which is the frame native keeps an edges-only outline in. */
    fun cornersXyz(outline: FloatArray): FloatArray {
        val n = outline.size / 2
        val out = FloatArray(n * 3)
        for (i in 0 until n) {
            out[3 * i] = outline[2 * i]
            out[3 * i + 1] = outline[2 * i + 1]
            out[3 * i + 2] = 0f
        }
        return out
    }

    /**
     * The earth-frame record for `E`, or null when anything is missing or not finite.
     *
     * @param worldFromE the overlay base frame in the ARCore world (a model matrix).
     * @param viewGl the camera's GL view matrix (world -> camera) at the same moment.
     * @param earthFromCvCamera row-major earth (ENU) <- OpenCV camera rotation from the compass attitude
     *   for that frame (`RelocAttitude.earthFromCvCamera`).
     *
     * `camFromE_cv = diag(1,-1,-1) * view * worldFromE`, the pose native's PnP would report for `E`.
     * With R, t its rotation and translation: earth <- E = (earth <- cam) * R, camera centre = -R^T t.
     */
    fun earthFrameRecord(worldFromE: FloatArray, viewGl: FloatArray, earthFromCvCamera: FloatArray): FloatArray? {
        if (worldFromE.size != 16 || viewGl.size != 16 || earthFromCvCamera.size != 9) return null
        val camFromE = camFromFrameCv(viewGl, worldFromE)
        // Row-major R from the column-major block.
        val r = DoubleArray(9) { i -> camFromE[(i % 3) * 4 + i / 3].toDouble() }
        val t = doubleArrayOf(camFromE[12].toDouble(), camFromE[13].toDouble(), camFromE[14].toDouble())
        val out = FloatArray(EARTH_FRAME_SIZE)
        for (i in 0 until 3) for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += earthFromCvCamera[i * 3 + k].toDouble() * r[k * 3 + j]
            out[i * 3 + j] = s.toFloat()
        }
        for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += r[k * 3 + j] * t[k]   // (R^T t)_j
            out[9 + j] = (-s).toFloat()
        }
        return out.takeIf { rec -> rec.all { it.isFinite() } && isRotation(rec) }
    }

    /** `camFromE` in the OpenCV camera convention, column-major: `diag(1,-1,-1,1) * viewGl * worldFromE`. */
    fun camFromFrameCv(viewGl: FloatArray, worldFromE: FloatArray): FloatArray {
        val m = multiply(viewGl, worldFromE)
        // Negate rows 1 and 2 (GL camera -> CV camera).
        for (c in 0 until 4) { m[c * 4 + 1] = -m[c * 4 + 1]; m[c * 4 + 2] = -m[c * 4 + 2] }
        return m
    }

    /** The wall normal in East-North-Up from an earth-frame record (E's +Z), or null. */
    fun normalEnu(record: FloatArray?): FloatArray? {
        if (record == null || record.size != EARTH_FRAME_SIZE) return null
        val n = floatArrayOf(record[2], record[5], record[8])
        val len = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])
        return if (len > 1e-4f && len.isFinite()) floatArrayOf(n[0] / len, n[1] / len, n[2] / len) else null
    }

    /**
     * Validity of a saved record: 12 finite floats whose first nine are a rotation. Mirrors the check
     * native's `setEarthFrame` makes, so a record this accepts is one native will not silently drop.
     */
    fun isUsableRecord(record: List<Float>): Boolean =
        record.size == EARTH_FRAME_SIZE && record.all { it.isFinite() } && isRotation(record.toFloatArray())

    /**
     * `Q` for a live anchor `A` against its overlay base `E`: `Q = inverse(E) * A` (rotation only, the two
     * share a translation). This is what fusion must compose with so a relock fix, which is a pose of `E`,
     * lands on the anchor in the anchor's own convention. For a return-visit anchor it equals [anchorCam].
     * Null when either matrix is the wrong size or the rotation part is not a rotation.
     */
    fun liveAnchorCam(overlayBase: FloatArray, anchor: FloatArray): FloatArray? {
        if (overlayBase.size != 16 || anchor.size != 16) return null
        // inverse(E) rotation = E^T on the 3x3 block; the translations cancel.
        val q = FloatArray(16)
        for (c in 0 until 3) for (r in 0 until 3) {
            var s = 0f
            for (k in 0 until 3) s += overlayBase[r * 4 + k] * anchor[c * 4 + k]   // (E^T)[r][k] * A[k][c]
            q[c * 4 + r] = s
        }
        q[15] = 1f
        if (q.any { !it.isFinite() }) return null
        val rot = floatArrayOf(q[0], q[4], q[8], q[1], q[5], q[9], q[2], q[6], q[10])
        return if (isRotation(rot)) q else null
    }

    private fun isRotation(rec: FloatArray): Boolean {
        // Rows of the 3x3 (row-major, first nine) orthonormal with determinant +1, to 1e-2 like native.
        for (i in 0 until 3) for (j in 0 until 3) {
            var d = 0f
            for (k in 0 until 3) d += rec[i * 3 + k] * rec[j * 3 + k]
            if (abs(d - (if (i == j) 1f else 0f)) > 1e-2f) return false
        }
        val det = rec[0] * (rec[4] * rec[8] - rec[5] * rec[7]) -
            rec[1] * (rec[3] * rec[8] - rec[5] * rec[6]) +
            rec[2] * (rec[3] * rec[7] - rec[4] * rec[6])
        return abs(det - 1f) <= 1e-2f
    }

    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]
            out[c * 4 + r] = s
        }
        return out
    }
}
