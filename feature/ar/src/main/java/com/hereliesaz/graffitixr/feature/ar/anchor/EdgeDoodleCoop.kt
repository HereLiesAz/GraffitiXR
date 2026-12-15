package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.feature.ar.EarthFrameRecord
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * A project with BOTH a Doodle and saved surface edges: the two methods cooperate. Pure; nothing here
 * touches native, the renderer or the project.
 *
 * 1. FALLBACK. While the Doodle relock has not found the wall, an edge fix (native, compass guess snapped
 *    onto the corners) may stand in as a rough return-visit anchor ([arbitrate]). The Doodle wins the
 *    moment it locks, and nothing about an edge fix is ever composed into an anchor after that.
 * 2. CROSS-CHECK. With both, the pose of the shared frame `E` the Doodle's fused anchor gives and the one the
 *    edge fix gives are compared in the same world frame ([poseDisagreement]). The answer is a log line and a
 *    diagnostic flag; there is deliberately no pose in a [CrossCheck], so it cannot move a Doodle lock.
 * 3. HEAL. At a good Doodle lock the edge frame's durable record (the `doodleEarthFrame` format) is rewritten
 *    from the Doodle's own record and E's pose relative to the Doodle frame ([healRecord]), instead of from a
 *    single compass sample taken while the edges were drawn. [shouldPersistHeal] keeps it from spamming saves.
 *
 * Matrices are column-major 4x4; a "CV" pose is camera-from-frame in the OpenCV camera convention (what
 * [EdgeFrame.camFromFrameCv] and native's PnP report).
 */
object EdgeDoodleCoop {
    /** Edge and Doodle poses of `E` further apart than this (metres) are flagged. Unmeasured; a first guess. */
    const val DISAGREE_DIST_M = 0.25f

    /** ... or rotated further apart than this (degrees). A few degrees of compass error is expected. */
    const val DISAGREE_ANGLE_DEG = 10f

    /** The edge fix may stand in only after the Doodle has failed to lock for this long (ms) since the search began. */
    const val FALLBACK_GRACE_MS = 3000L

    /** A Doodle lock this recent (ms) still counts as "the Doodle has the wall". */
    const val DOODLE_LOCK_FRESH_MS = 2000L

    /** Healing needs a stronger Doodle lock than the cold snap does: a record is written for weeks. */
    const val HEAL_MIN_INLIERS = 30f
    const val HEAL_MIN_RATIO = 0.7f

    enum class Source { DOODLE, EDGE, NONE }

    /**
     * Who may supply the return-visit anchor now. The Doodle always wins: a lock (or a fresh one) means DOODLE
     * whatever the edges say, and an edge fix is used only when the Doodle has not locked and has had
     * [FALLBACK_GRACE_MS] to try.
     */
    fun arbitrate(doodleLocked: Boolean, edgeFixAvailable: Boolean, searchMs: Long): Source = when {
        doodleLocked -> Source.DOODLE
        edgeFixAvailable && searchMs >= FALLBACK_GRACE_MS -> Source.EDGE
        else -> Source.NONE
    }

    /** True when the Doodle locked within [DOODLE_LOCK_FRESH_MS] of [nowNs] (both nanoseconds; 0 = never). */
    fun isDoodleLockFresh(lastLockNs: Long, nowNs: Long): Boolean =
        lastLockNs > 0L && nowNs >= lastLockNs && (nowNs - lastLockNs) / 1_000_000L <= DOODLE_LOCK_FRESH_MS

    /** The cold-snap bar (PoseFusion's own gates) for treating a Doodle reloc result as a lock. */
    fun isDoodleLock(inliers: Float, matches: Float): Boolean =
        matches > 0f && inliers / matches >= PoseFusion.COLD_SNAP_INLIER_RATIO && inliers >= PoseFusion.COLD_SNAP_MIN_INLIERS

    /** The stricter bar for rewriting the durable record. */
    fun isHealQuality(inliers: Float, matches: Float): Boolean =
        matches > 0f && inliers / matches >= HEAL_MIN_RATIO && inliers >= HEAL_MIN_INLIERS

    /** How far apart two poses of the same frame are. */
    data class Disagreement(val distM: Float, val angleDeg: Float) {
        val exceeds: Boolean get() = distM > DISAGREE_DIST_M || angleDeg > DISAGREE_ANGLE_DEG
    }

    /**
     * What the cross-check concluded. Carries no pose on purpose: nothing in it can be applied to an anchor.
     * [disagreement] is null when the two could not be compared.
     */
    data class CrossCheck(val disagreement: Disagreement?) {
        val flagged: Boolean get() = disagreement?.exceeds == true
        fun summary(): String = disagreement?.let {
            "dist=%.3fm angle=%.1fdeg %s".format(it.distM, it.angleDeg, if (it.exceeds) "DISAGREE" else "agree")
        } ?: "not comparable"
    }

    /** Compare the Doodle-derived and edge-derived world poses of `E`. Neither input is changed or returned. */
    fun crossCheck(doodleWorldFromE: FloatArray?, edgeWorldFromE: FloatArray?): CrossCheck =
        CrossCheck(if (doodleWorldFromE == null || edgeWorldFromE == null) null else poseDisagreement(doodleWorldFromE, edgeWorldFromE))

    /**
     * Translation gap and rotation angle between two rigid poses, or null when either is the wrong size,
     * not finite, or not a rotation (so garbage is "not comparable" rather than a huge disagreement).
     */
    fun poseDisagreement(a: FloatArray, b: FloatArray): Disagreement? {
        if (a.size != 16 || b.size != 16 || a.any { !it.isFinite() } || b.any { !it.isFinite() }) return null
        if (!isRotationBlock(a) || !isRotationBlock(b)) return null
        val dx = a[12] - b[12]; val dy = a[13] - b[13]; val dz = a[14] - b[14]
        // trace(Ra^T Rb) = sum of elementwise products of the two 3x3 blocks.
        var trace = 0.0
        for (c in 0 until 3) for (r in 0 until 3) trace += a[c * 4 + r].toDouble() * b[c * 4 + r].toDouble()
        val angle = Math.toDegrees(acos(((trace - 1.0) / 2.0).coerceIn(-1.0, 1.0)))
        return Disagreement(sqrt(dx * dx + dy * dy + dz * dz), angle.toFloat())
    }

    /**
     * The earth-frame record of `E` from the Doodle's: `earth<-E = (earth<-D) * R_DE`, camera centre in E
     * `= R_DE^T (centre_D - t_DE)`, where `D<-E = inverse(camFromD) * camFromE` is E's pose in the Doodle
     * frame, read off one pair of camera-relative poses of the two frames taken at the same instant. The
     * result does not depend on which frame that instant was, only on the Doodle's record being a record
     * of the camera at its own lock. Null when anything is the wrong size, not finite, or the result is
     * not a rotation.
     *
     * @param doodleRecord the Doodle's record ([com.hereliesaz.graffitixr.nativebridge.SlamManager.getEarthFrame]).
     * @param camFromDoodleCv the Doodle's PnP pose (what native publishes).
     * @param camFromEdgeCv [EdgeFrame.camFromFrameCv] of `E` at the same camera.
     */
    fun healRecord(doodleRecord: FloatArray, camFromDoodleCv: FloatArray, camFromEdgeCv: FloatArray): FloatArray? {
        if (doodleRecord.size != EdgeFrame.EARTH_FRAME_SIZE || camFromDoodleCv.size != 16 || camFromEdgeCv.size != 16) return null
        if ((doodleRecord.asList() + camFromDoodleCv.asList() + camFromEdgeCv.asList()).any { !it.isFinite() }) return null
        if (!isRotationBlock(camFromDoodleCv) || !isRotationBlock(camFromEdgeCv)) return null
        // Row-major R = camera<-frame rotations, and translations.
        fun r(m: FloatArray, i: Int, j: Int) = m[j * 4 + i].toDouble()
        val rde = DoubleArray(9)   // Rd^T Re, row-major
        for (i in 0 until 3) for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += r(camFromDoodleCv, k, i) * r(camFromEdgeCv, k, j)
            rde[i * 3 + j] = s
        }
        val dt = DoubleArray(3) { camFromEdgeCv[12 + it].toDouble() - camFromDoodleCv[12 + it].toDouble() }
        val tde = DoubleArray(3) { i ->   // Rd^T (te - td)
            var s = 0.0
            for (k in 0 until 3) s += r(camFromDoodleCv, k, i) * dt[k]
            s
        }
        val out = FloatArray(EdgeFrame.EARTH_FRAME_SIZE)
        for (i in 0 until 3) for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += doodleRecord[i * 3 + k].toDouble() * rde[k * 3 + j]
            out[i * 3 + j] = s.toFloat()
        }
        for (j in 0 until 3) {
            var s = 0.0
            for (k in 0 until 3) s += rde[k * 3 + j] * (doodleRecord[9 + k].toDouble() - tde[k])
            out[9 + j] = s.toFloat()
        }
        return out.takeIf { rec -> rec.all { it.isFinite() } && EdgeFrame.isUsableRecord(rec.toList()) }
    }

    /**
     * Whether a healed record is worth writing: only once per Doodle lock ([lockSeq] not already persisted), and
     * only when it is new or differs from the saved one by more than [EarthFrameRecord]'s thresholds
     * (about 2 degrees, 0.25 m), the same rule the Doodle's own record is saved under.
     */
    fun shouldPersistHeal(saved: List<Float>, fresh: FloatArray, lockSeq: Float, lastPersistedSeq: Float): Boolean =
        lockSeq > 0f && lockSeq != lastPersistedSeq && EarthFrameRecord.worthSaving(saved, fresh)

    /** Same difference test, for refreshing native's prior in memory (no write). */
    fun differsMeaningfully(previous: List<Float>, fresh: FloatArray): Boolean = EarthFrameRecord.worthSaving(previous, fresh)

    /**
     * The overlay base frame `E` for a live anchor, by the rule the renderer draws with: the anchor's
     * translation, and the anchor's rotation with the one-time world-space [rotationCorrection] composed on
     * the left (`E.rot = correction.rot * anchor.rot`). Fed the anchor a Doodle lock implies
     * ([PoseFusion.composeCorrected]), it is `E` as the Doodle places it, which is what the heal and the
     * cross-check need. Null when either matrix is the wrong size, not finite or not a rotation.
     */
    fun overlayBaseFromAnchor(anchor: FloatArray, rotationCorrection: FloatArray): FloatArray? {
        if (anchor.size != 16 || rotationCorrection.size != 16) return null
        if (anchor.any { !it.isFinite() } || rotationCorrection.any { !it.isFinite() }) return null
        if (!isRotationBlock(anchor) || !isRotationBlock(rotationCorrection)) return null
        val out = anchor.copyOf()
        for (c in 0 until 3) for (r in 0 until 3) {
            var s = 0f
            for (k in 0 until 3) s += rotationCorrection[k * 4 + r] * anchor[c * 4 + k]
            out[c * 4 + r] = s
        }
        return out
    }

    /**
     * The world pose of a frame from a camera-relative one: `inverse(viewGl) * diag(1,-1,-1) * camFromFrameCv`,
     * the inverse of [EdgeFrame.camFromFrameCv]. [viewGl] is the GL view of the frame the pose was solved on.
     * Null when either is the wrong size or not finite.
     */
    fun worldFromFrameCv(viewGl: FloatArray, camFromFrameCv: FloatArray): FloatArray? {
        if (viewGl.size != 16 || camFromFrameCv.size != 16) return null
        if (viewGl.any { !it.isFinite() } || camFromFrameCv.any { !it.isFinite() }) return null
        val gl = camFromFrameCv.copyOf()
        for (c in 0 until 4) { gl[c * 4 + 1] = -gl[c * 4 + 1]; gl[c * 4 + 2] = -gl[c * 4 + 2] }
        return com.hereliesaz.sphereslam.math.RigidMath.multiply(com.hereliesaz.sphereslam.math.RigidMath.rigidInverse(viewGl), gl)
    }

    private fun isRotationBlock(m: FloatArray): Boolean {
        for (i in 0 until 3) for (j in 0 until 3) {
            var d = 0f
            for (k in 0 until 3) d += m[i * 4 + k] * m[j * 4 + k]   // column i . column j
            if (abs(d - (if (i == j) 1f else 0f)) > 1e-2f) return false
        }
        return true
    }
}
