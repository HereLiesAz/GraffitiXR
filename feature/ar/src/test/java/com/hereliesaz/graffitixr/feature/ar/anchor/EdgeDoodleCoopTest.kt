package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.sphereslam.math.RigidMath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * A project with both a Doodle and saved edges: pose disagreement, the heal maths, "the Doodle wins", and the
 * no-save-spam rule. Pure; no device.
 */
class EdgeDoodleCoopTest {
    private fun yawPose(deg: Float, tx: Float, ty: Float, tz: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble())
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        return floatArrayOf(c, 0f, -s, 0f, 0f, 1f, 0f, 0f, s, 0f, c, 0f, tx, ty, tz, 1f)
    }

    private val att = floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)   // a compass yaw

    // ── pose disagreement ─────────────────────────────────────────────────────────────────────

    @Test fun `identical poses do not disagree`() {
        val p = yawPose(20f, 1f, 2f, 3f)
        val d = EdgeDoodleCoop.poseDisagreement(p, p)!!
        assertEquals(0f, d.distM, 1e-6f)
        assertEquals(0f, d.angleDeg, 0.05f)
        assertFalse(d.exceeds)
    }

    @Test fun `distance and angle are measured separately`() {
        val a = yawPose(0f, 0f, 0f, 0f)
        val d = EdgeDoodleCoop.poseDisagreement(a, yawPose(7f, 0.03f, 0.04f, 0f))!!
        assertEquals(0.05f, d.distM, 1e-5f)
        assertEquals(7f, d.angleDeg, 0.05f)
        assertFalse("inside both thresholds", d.exceeds)
    }

    @Test fun `the threshold is on either quantity`() {
        val a = yawPose(0f, 0f, 0f, 0f)
        assertTrue(EdgeDoodleCoop.poseDisagreement(a, yawPose(0f, 0.30f, 0f, 0f))!!.exceeds)
        assertTrue(EdgeDoodleCoop.poseDisagreement(a, yawPose(12f, 0f, 0f, 0f))!!.exceeds)
        assertFalse(EdgeDoodleCoop.poseDisagreement(a, yawPose(9f, 0.2f, 0f, 0f))!!.exceeds)
    }

    @Test fun `the angle is symmetric and wraps through the shortest way`() {
        val a = yawPose(175f, 0f, 0f, 0f)
        val b = yawPose(-175f, 0f, 0f, 0f)
        assertEquals(10f, EdgeDoodleCoop.poseDisagreement(a, b)!!.angleDeg, 0.1f)
        assertEquals(10f, EdgeDoodleCoop.poseDisagreement(b, a)!!.angleDeg, 0.1f)
    }

    @Test fun `garbage is not comparable rather than a huge disagreement`() {
        val p = yawPose(0f, 0f, 0f, 0f)
        assertNull(EdgeDoodleCoop.poseDisagreement(FloatArray(9), p))
        assertNull(EdgeDoodleCoop.poseDisagreement(p, FloatArray(16) { Float.NaN }))
        assertNull(EdgeDoodleCoop.poseDisagreement(p, p.copyOf().also { it[0] = 3f }))
        assertNull(EdgeDoodleCoop.crossCheck(null, p).disagreement)
        assertFalse(EdgeDoodleCoop.crossCheck(p, null).flagged)
    }

    @Test fun `a flagged cross check says so and carries no pose`() {
        val doodle = yawPose(0f, 0f, 0f, 0f)
        val edge = yawPose(30f, 1f, 0f, 0f)
        val check = EdgeDoodleCoop.crossCheck(doodle, edge)
        assertTrue(check.flagged)
        assertTrue(check.summary().contains("DISAGREE"))
        // The inputs are untouched: the cross check cannot move a lock.
        assertArrayEquals(yawPose(0f, 0f, 0f, 0f), doodle, 0f)
        assertFalse(EdgeDoodleCoop.crossCheck(doodle, doodle).flagged)
    }

    // ── the Doodle wins ───────────────────────────────────────────────────────────────────────

    @Test fun `a Doodle lock always wins, whatever the edges or the search time`() {
        for (edge in listOf(true, false)) for (ms in listOf(0L, 100L, 3000L, 60_000L)) {
            assertEquals(EdgeDoodleCoop.Source.DOODLE, EdgeDoodleCoop.arbitrate(true, edge, ms))
        }
    }

    @Test fun `an edge fix stands in only after the Doodle has had its grace period`() {
        assertEquals(EdgeDoodleCoop.Source.NONE, EdgeDoodleCoop.arbitrate(false, true, 0L))
        assertEquals(EdgeDoodleCoop.Source.NONE, EdgeDoodleCoop.arbitrate(false, true, EdgeDoodleCoop.FALLBACK_GRACE_MS - 1))
        assertEquals(EdgeDoodleCoop.Source.EDGE, EdgeDoodleCoop.arbitrate(false, true, EdgeDoodleCoop.FALLBACK_GRACE_MS))
    }

    @Test fun `without an edge fix and without a Doodle lock nobody supplies an anchor`() {
        assertEquals(EdgeDoodleCoop.Source.NONE, EdgeDoodleCoop.arbitrate(false, false, 60_000L))
    }

    @Test fun `the moment the Doodle locks the edge source is gone`() {
        // Same inputs as an edge stand-in, with the Doodle lock flipped on.
        val ms = 10_000L
        assertEquals(EdgeDoodleCoop.Source.EDGE, EdgeDoodleCoop.arbitrate(false, true, ms))
        assertEquals(EdgeDoodleCoop.Source.DOODLE, EdgeDoodleCoop.arbitrate(true, true, ms))
    }

    @Test fun `a Doodle lock is fresh for two seconds and never before it happened`() {
        val s = 1_000_000_000L
        assertFalse(EdgeDoodleCoop.isDoodleLockFresh(0L, 5 * s))
        assertTrue(EdgeDoodleCoop.isDoodleLockFresh(3 * s, 3 * s))
        assertTrue(EdgeDoodleCoop.isDoodleLockFresh(3 * s, 5 * s))
        assertFalse(EdgeDoodleCoop.isDoodleLockFresh(3 * s, 5 * s + 1_000_000L))
        assertFalse("a lock in the future is not a lock", EdgeDoodleCoop.isDoodleLockFresh(9 * s, 5 * s))
    }

    @Test fun `a Doodle lock uses the cold snap gates and a heal needs more`() {
        assertTrue(EdgeDoodleCoop.isDoodleLock(20f, 28f))
        assertFalse(EdgeDoodleCoop.isDoodleLock(19f, 20f))        // too few
        assertFalse(EdgeDoodleCoop.isDoodleLock(20f, 40f))        // ratio 0.5
        assertFalse(EdgeDoodleCoop.isDoodleLock(0f, 0f))
        assertTrue(EdgeDoodleCoop.isHealQuality(30f, 40f))
        assertFalse(EdgeDoodleCoop.isHealQuality(29f, 30f))
        assertFalse(EdgeDoodleCoop.isHealQuality(30f, 60f))
        assertTrue("25 inliers locks but is not heal quality", EdgeDoodleCoop.isDoodleLock(25f, 30f) && !EdgeDoodleCoop.isHealQuality(25f, 30f))
    }

    // ── heal ──────────────────────────────────────────────────────────────────────────────────

    private fun healFixture(viewForHeal: FloatArray, viewForRecord: FloatArray): Pair<FloatArray, FloatArray> {
        val worldFromD = yawPose(33f, 0.5f, 1.0f, -2f)
        val worldFromE = yawPose(-21f, 0.9f, 1.2f, -2.3f)
        val recD = EdgeFrame.earthFrameRecord(worldFromD, viewForRecord, att)!!
        val direct = EdgeFrame.earthFrameRecord(worldFromE, viewForRecord, att)!!
        val healed = EdgeDoodleCoop.healRecord(
            recD,
            EdgeFrame.camFromFrameCv(viewForHeal, worldFromD),
            EdgeFrame.camFromFrameCv(viewForHeal, worldFromE),
        )
        assertNotNull(healed)
        return direct to healed!!
    }

    @Test fun `heal reproduces the edge record from the Doodle record, same camera`() {
        val view = RigidMath.rigidInverse(yawPose(10f, 0.3f, 1.4f, 0.4f))
        val (direct, healed) = healFixture(view, view)
        assertArrayEquals(direct, healed, 1e-4f)
    }

    @Test fun `heal does not depend on which frame the two poses were measured at`() {
        val atRecord = RigidMath.rigidInverse(yawPose(10f, 0.3f, 1.4f, 0.4f))
        val later = RigidMath.rigidInverse(yawPose(-40f, 1.0f, 1.1f, -0.5f))
        val (direct, healed) = healFixture(later, atRecord)
        assertArrayEquals(direct, healed, 1e-4f)
    }

    @Test fun `heal with E equal to the Doodle frame returns the Doodle record`() {
        val view = RigidMath.rigidInverse(yawPose(5f, 0f, 1.5f, 1f))
        val world = yawPose(15f, 0f, 1f, -2f)
        val recD = EdgeFrame.earthFrameRecord(world, view, att)!!
        val cam = EdgeFrame.camFromFrameCv(view, world)
        assertArrayEquals(recD, EdgeDoodleCoop.healRecord(recD, cam, cam)!!, 1e-5f)
    }

    @Test fun `a healed record is a rotation native would accept`() {
        val view = RigidMath.rigidInverse(yawPose(10f, 0.3f, 1.4f, 0.4f))
        val (_, healed) = healFixture(view, view)
        assertTrue(EdgeFrame.isUsableRecord(healed.toList()))
    }

    @Test fun `heal refuses wrong sizes, NaN and non-rotations`() {
        val cam = EdgeFrame.camFromFrameCv(yawPose(0f, 0f, 0f, 0f), yawPose(0f, 0f, 0f, -2f))
        val rec = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f)
        assertNotNull(EdgeDoodleCoop.healRecord(rec, cam, cam))
        assertNull(EdgeDoodleCoop.healRecord(FloatArray(5), cam, cam))
        assertNull(EdgeDoodleCoop.healRecord(rec, FloatArray(9), cam))
        assertNull(EdgeDoodleCoop.healRecord(rec, cam, FloatArray(16) { Float.NaN }))
        assertNull(EdgeDoodleCoop.healRecord(rec, cam, cam.copyOf().also { it[0] = 2f }))
        assertNull(EdgeDoodleCoop.healRecord(rec.copyOf().also { it[0] = 2f }, cam, cam))
    }

    // ── no save spam ──────────────────────────────────────────────────────────────────────────

    private val recA = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f, 2f, 3f)

    @Test fun `a first record is written once`() {
        assertTrue(EdgeDoodleCoop.shouldPersistHeal(emptyList(), recA, 4f, 0f))
    }

    @Test fun `the same lock is never written twice`() {
        assertFalse(EdgeDoodleCoop.shouldPersistHeal(emptyList(), recA, 4f, 4f))
    }

    @Test fun `a record that has not moved is not rewritten on a later lock`() {
        assertFalse(EdgeDoodleCoop.shouldPersistHeal(recA.toList(), recA.copyOf().also { it[9] += 0.05f }, 5f, 4f))
    }

    @Test fun `a record that moved more than the thresholds is rewritten on a later lock`() {
        val a = Math.toRadians(5.0)
        val rotated = floatArrayOf(
            cos(a).toFloat(), -sin(a).toFloat(), 0f, sin(a).toFloat(), cos(a).toFloat(), 0f, 0f, 0f, 1f, 1f, 2f, 3f,
        )
        assertTrue(EdgeDoodleCoop.shouldPersistHeal(recA.toList(), rotated, 5f, 4f))
        assertTrue(EdgeDoodleCoop.shouldPersistHeal(recA.toList(), recA.copyOf().also { it[10] += 0.5f }, 5f, 4f))
    }

    @Test fun `no lock, a NaN or a short record is never written`() {
        assertFalse(EdgeDoodleCoop.shouldPersistHeal(emptyList(), recA, 0f, 0f))
        assertFalse(EdgeDoodleCoop.shouldPersistHeal(emptyList(), recA.copyOf().also { it[3] = Float.NaN }, 4f, 0f))
        assertFalse(EdgeDoodleCoop.shouldPersistHeal(emptyList(), FloatArray(5), 4f, 0f))
    }

    @Test fun `a sequence of locks writes only the ones that earn it`() {
        var saved: List<Float> = emptyList()
        var lastSeq = 0f
        var writes = 0
        val tiny = recA.copyOf()
        for (seq in 1..50) {
            // sub-threshold wobble around recA from the second lock on
            tiny[9] = recA[9] + 0.001f * (seq % 5)
            if (EdgeDoodleCoop.shouldPersistHeal(saved, tiny, seq.toFloat(), lastSeq)) {
                saved = tiny.toList(); lastSeq = seq.toFloat(); writes++
            }
        }
        assertEquals(1, writes)
    }

    // ── world-frame helpers ───────────────────────────────────────────────────────────────────

    private fun close(a: FloatArray, b: FloatArray, eps: Float = 1e-4f) {
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals("element $i", a[i], b[i], eps)
    }

    @Test fun `worldFromFrameCv undoes camFromFrameCv`() {
        val e = yawPose(25f, 0.3f, 1.1f, -2.5f)
        val view = RigidMath.rigidInverse(yawPose(-12f, 0.1f, 1.4f, 0.2f))
        close(e, EdgeDoodleCoop.worldFromFrameCv(view, EdgeFrame.camFromFrameCv(view, e))!!)
        assertNull(EdgeDoodleCoop.worldFromFrameCv(FloatArray(9), e))
        assertNull(EdgeDoodleCoop.worldFromFrameCv(view, FloatArray(16) { Float.NaN }))
    }

    @Test fun `an overlay base from an anchor with no correction is the anchor`() {
        val a = yawPose(40f, 1f, 2f, 3f)
        val identity = yawPose(0f, 0f, 0f, 0f)
        close(a, EdgeDoodleCoop.overlayBaseFromAnchor(a, identity)!!)
    }

    @Test fun `the correction rotates the anchor's axes in the world and leaves its position`() {
        val a = yawPose(40f, 1f, 2f, 3f)
        val corr = yawPose(15f, 9f, 9f, 9f)   // translation of a correction is ignored
        val e = EdgeDoodleCoop.overlayBaseFromAnchor(a, corr)!!
        close(floatArrayOf(1f, 2f, 3f), floatArrayOf(e[12], e[13], e[14]))
        // yaw 40 then 15 in the world is yaw 55
        val want = yawPose(55f, 1f, 2f, 3f)
        close(want, e)
        assertNull(EdgeDoodleCoop.overlayBaseFromAnchor(FloatArray(4), corr))
        assertNull(EdgeDoodleCoop.overlayBaseFromAnchor(a, a.copyOf().also { it[0] = 3f }))
    }

    @Test fun `a Doodle lock implies E, and an edge fix of the same E agrees with it`() {
        // Doodle: anchor A is world<-E<-correction^-1 ... build E, a correction, and the anchor that yields it.
        val corr = yawPose(8f, 0f, 0f, 0f)
        val anchor = yawPose(31f, 0.4f, 1.0f, -2.0f)
        val eFromDoodle = EdgeDoodleCoop.overlayBaseFromAnchor(anchor, corr)!!
        val view = RigidMath.rigidInverse(yawPose(-9f, 0.2f, 1.3f, 0.3f))
        // The edge fix measures the same E from the camera: it round-trips to the same world pose.
        val edgeWorld = EdgeDoodleCoop.worldFromFrameCv(view, EdgeFrame.camFromFrameCv(view, eFromDoodle))!!
        assertFalse(EdgeDoodleCoop.crossCheck(eFromDoodle, edgeWorld).flagged)
        // A compass-sized yaw error in the edge fix is seen, and flagged past the threshold.
        val compass = EdgeDoodleCoop.overlayBaseFromAnchor(eFromDoodle, yawPose(14f, 0f, 0f, 0f))!!
        assertTrue(EdgeDoodleCoop.crossCheck(eFromDoodle, compass).flagged)
        val small = EdgeDoodleCoop.overlayBaseFromAnchor(eFromDoodle, yawPose(4f, 0f, 0f, 0f))!!
        assertFalse(EdgeDoodleCoop.crossCheck(eFromDoodle, small).flagged)
    }

    @Test fun `cooperating means a Doodle and usable edges`() {
        val square = listOf(0f, 0f, 2f, 0f, 2f, 1f, 0f, 1f)
        assertTrue(EdgeFrame.isCooperating(true, square))
        assertFalse(EdgeFrame.isCooperating(false, square))
        assertFalse(EdgeFrame.isCooperating(true, emptyList()))
        assertFalse(EdgeFrame.isCooperating(true, listOf(0f, 0f, 1f, 1f)))
        // Exactly one of the two applies to a project with edges.
        for (doodle in listOf(true, false)) {
            assertTrue(EdgeFrame.isCooperating(doodle, square) != EdgeFrame.isEdgesOnly(doodle, square))
        }
    }
}
