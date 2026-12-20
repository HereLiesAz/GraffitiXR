package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor.HostPlan
import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor.Quality
import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor.Record
import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor.ResolveOutcome
import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor.ResolvePlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeCloudAnchorTest {
    private val day = EdgeCloudAnchor.MS_PER_DAY
    private val hosted = 1_000_000_000_000L
    private val rec = Record("ua-1", hosted, 1)

    // --- ttl / expiry / re-host decision --------------------------------------------------------------

    @Test fun `ttl is 1 day keyless and 365 with a key`() {
        assertEquals(1, EdgeCloudAnchor.ttlDays(false))
        assertEquals(365, EdgeCloudAnchor.ttlDays(true))
    }

    @Test fun `a record needs an id, a time and a ttl`() {
        assertNotNull(EdgeCloudAnchor.recordOf("a", 5L, 1))
        assertNull(EdgeCloudAnchor.recordOf(null, 5L, 1))
        assertNull(EdgeCloudAnchor.recordOf("  ", 5L, 1))
        assertNull(EdgeCloudAnchor.recordOf("a", 0L, 1))
        assertNull(EdgeCloudAnchor.recordOf("a", 5L, 0))
    }

    @Test fun `expiry is hosted time plus ttl days`() {
        assertEquals(hosted + day, EdgeCloudAnchor.expiresAtMillis(rec))
        assertFalse(EdgeCloudAnchor.isExpired(rec, hosted + day - 1))
        assertTrue(EdgeCloudAnchor.isExpired(rec, hosted + day))
        assertTrue(EdgeCloudAnchor.isExpired(Record("k", hosted, 365), hosted + 365 * day))
        assertFalse(EdgeCloudAnchor.isExpired(Record("k", hosted, 365), hosted + 364 * day))
    }

    @Test fun `a clock set back before hosting never expires it`() {
        assertFalse(EdgeCloudAnchor.isExpired(rec, hosted - 10 * day))
    }

    @Test fun `resolve only a stored non-expired anchor`() {
        assertFalse(EdgeCloudAnchor.shouldResolve(null, hosted))
        assertTrue(EdgeCloudAnchor.shouldResolve(rec, hosted + day / 2))
        assertFalse(EdgeCloudAnchor.shouldResolve(rec, hosted + day + 1))
    }

    @Test fun `re-host margin is a tenth of the lifetime`() {
        assertEquals(day / 10, EdgeCloudAnchor.rehostMarginMillis(1))
        assertEquals(365 * day / 10, EdgeCloudAnchor.rehostMarginMillis(365))
    }

    @Test fun `host when none, when known gone, or inside the margin before expiry`() {
        assertTrue(EdgeCloudAnchor.shouldHost(null, hosted))
        assertFalse(EdgeCloudAnchor.shouldHost(rec, hosted + 1))
        assertTrue(EdgeCloudAnchor.shouldHost(rec, hosted + 1, knownGone = true))
        val edge = EdgeCloudAnchor.expiresAtMillis(rec) - EdgeCloudAnchor.rehostMarginMillis(1)
        assertFalse(EdgeCloudAnchor.shouldHost(rec, edge - 1))
        assertTrue(EdgeCloudAnchor.shouldHost(rec, edge))
        assertTrue(EdgeCloudAnchor.shouldHost(rec, hosted + 2 * day))
    }

    // --- outcomes / arbitration ---------------------------------------------------------------------

    @Test fun `ARCore states map to outcomes`() {
        assertEquals(ResolveOutcome.SUCCESS, EdgeCloudAnchor.outcomeOf("SUCCESS"))
        assertEquals(ResolveOutcome.NOT_FOUND, EdgeCloudAnchor.outcomeOf("ERROR_CLOUD_ID_NOT_FOUND"))
        assertEquals(ResolveOutcome.NO_MATCH, EdgeCloudAnchor.outcomeOf("ERROR_RESOLVING_LOCALIZATION_NO_MATCH"))
        assertEquals(ResolveOutcome.NOT_AUTHORIZED, EdgeCloudAnchor.outcomeOf("ERROR_NOT_AUTHORIZED"))
        assertEquals(ResolveOutcome.UNAVAILABLE, EdgeCloudAnchor.outcomeOf("ERROR_SERVICE_UNAVAILABLE"))
        assertEquals(ResolveOutcome.SDK_VERSION, EdgeCloudAnchor.outcomeOf("ERROR_RESOLVING_SDK_VERSION_TOO_OLD"))
        assertEquals(ResolveOutcome.OTHER, EdgeCloudAnchor.outcomeOf("TASK_IN_PROGRESS"))
        assertEquals(ResolveOutcome.OTHER, EdgeCloudAnchor.outcomeOf(null))
        assertTrue(EdgeCloudAnchor.isGone(ResolveOutcome.NOT_FOUND))
        assertFalse(EdgeCloudAnchor.isGone(ResolveOutcome.UNAVAILABLE))
    }

    @Test fun `a resolve never displaces an established anchor, a capture or a fresh Doodle lock`() {
        assertTrue(EdgeCloudAnchor.mayApplyResolved(false, false, false, false, false))
        assertFalse(EdgeCloudAnchor.mayApplyResolved(true, false, false, false, false))
        assertFalse(EdgeCloudAnchor.mayApplyResolved(false, true, false, false, false))
        assertFalse(EdgeCloudAnchor.mayApplyResolved(false, false, true, false, false))
        assertFalse(EdgeCloudAnchor.mayApplyResolved(false, false, false, true, false))
        assertFalse(EdgeCloudAnchor.mayApplyResolved(false, false, false, false, true))
    }

    @Test fun `the resolved pose becomes the anchor worldFromE times Q`() {
        val worldFromE = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 2f, 3f, -4f, 1f)
        val a = EdgeCloudAnchor.anchorFromResolvedFrame(worldFromE, EdgeFrame.anchorCam())!!
        assertEquals(2f, a[12], 1e-5f); assertEquals(3f, a[13], 1e-5f); assertEquals(-4f, a[14], 1e-5f)
        // Same convention as the compass relock: the anchor's +Y is E's +Z (the wall normal).
        assertEquals(1f, a[6], 1e-5f)
        assertNull(EdgeCloudAnchor.anchorFromResolvedFrame(FloatArray(15), EdgeFrame.anchorCam()))
        assertNull(EdgeCloudAnchor.anchorFromResolvedFrame(worldFromE.copyOf().also { it[12] = Float.NaN }, EdgeFrame.anchorCam()))
    }

    // --- host state machine ----------------------------------------------------------------------

    @Test fun `host waits until wanted and ready`() {
        val p = HostPlan()
        assertEquals(HostPlan.Do.NOTHING, p.tick(0, wanted = false, ready = true))
        assertEquals(HostPlan.Do.NOTHING, p.tick(0, wanted = true, ready = false))
        assertEquals(HostPlan.Do.ESTIMATE_QUALITY, p.tick(0, wanted = true, ready = true))
    }

    @Test fun `sufficient quality hosts, and a success is terminal`() {
        val p = HostPlan()
        p.tick(0, true, true)
        assertEquals(HostPlan.Do.HOST_NOW, p.onQuality(Quality.SUFFICIENT))
        assertEquals(HostPlan.Phase.HOSTING, p.phase)
        assertEquals(HostPlan.Do.NOTHING, p.tick(60_000, true, true))
        p.onHosted(true, 1)
        assertEquals(HostPlan.Phase.DONE, p.phase)
        assertEquals(HostPlan.Do.NOTHING, p.tick(120_000, true, true))
    }

    @Test fun `insufficient quality asks for more angles then retries on the interval`() {
        val p = HostPlan()
        p.tick(0, true, true)
        assertEquals(HostPlan.Do.HINT, p.onQuality(Quality.INSUFFICIENT))
        assertEquals(HostPlan.Do.NOTHING, p.tick(500, true, true))   // inside the interval
        assertEquals(HostPlan.Do.ESTIMATE_QUALITY, p.tick(EdgeCloudAnchor.QUALITY_CHECK_INTERVAL_MS, true, true))
        assertEquals(HostPlan.Do.NOTHING, p.onQuality(Quality.INSUFFICIENT))   // hint not repeated at once
        p.tick(2 * EdgeCloudAnchor.QUALITY_CHECK_INTERVAL_MS, true, true)
        assertEquals(HostPlan.Do.HOST_NOW, p.onQuality(Quality.GOOD))
    }

    @Test fun `quality retries are bounded`() {
        val p = HostPlan(maxQualityChecks = 3)
        var t = 0L
        repeat(3) {
            assertEquals(HostPlan.Do.ESTIMATE_QUALITY, p.tick(t, true, true))
            p.onQuality(Quality.INSUFFICIENT)
            t += EdgeCloudAnchor.QUALITY_CHECK_INTERVAL_MS
        }
        assertEquals(HostPlan.Phase.GAVE_UP, p.phase)
        assertEquals(HostPlan.Do.NOTHING, p.tick(t + 1_000_000, true, true))
    }

    @Test fun `a failed host retries after a pause and gives up after three`() {
        val p = HostPlan()
        var t = 0L
        repeat(EdgeCloudAnchor.MAX_HOST_FAILURES) { i ->
            assertEquals(HostPlan.Do.ESTIMATE_QUALITY, p.tick(t, true, true))
            assertEquals(HostPlan.Do.HOST_NOW, p.onQuality(Quality.GOOD))
            p.onHosted(false, t)
            if (i < EdgeCloudAnchor.MAX_HOST_FAILURES - 1) {
                assertEquals(HostPlan.Phase.IDLE, p.phase)
                assertEquals(HostPlan.Do.NOTHING, p.tick(t + 1_000, true, true))
                t += EdgeCloudAnchor.HOST_RETRY_DELAY_MS
            }
        }
        assertEquals(HostPlan.Phase.GAVE_UP, p.phase)
    }

    @Test fun `an unavailable estimate gives up and reset re-arms`() {
        val p = HostPlan()
        p.tick(0, true, true)
        p.onQualityUnavailable()
        assertEquals(HostPlan.Phase.GAVE_UP, p.phase)
        p.reset()
        assertEquals(HostPlan.Do.ESTIMATE_QUALITY, p.tick(0, true, true))
    }

    @Test fun `a quality answer outside a check is ignored`() {
        assertEquals(HostPlan.Do.NOTHING, HostPlan().onQuality(Quality.GOOD))
    }

    // --- resolve state machine --------------------------------------------------------------------

    @Test fun `resolve starts on a tracking frame with a live record`() {
        val p = ResolvePlan()
        assertEquals(ResolvePlan.Do.NOTHING, p.tick(null, hosted, 0, true))
        assertEquals(ResolvePlan.Do.NOTHING, p.tick(rec, hosted + 1, 0, tracking = false))
        assertEquals(ResolvePlan.Do.START, p.tick(rec, hosted + 1, 0, true))
        assertEquals(ResolvePlan.Phase.RESOLVING, p.phase)
        assertEquals(ResolvePlan.Do.NOTHING, p.tick(rec, hosted + 1, 1, true))   // once
    }

    @Test fun `an expired record goes straight to the compass fallback`() {
        val p = ResolvePlan()
        assertEquals(ResolvePlan.Do.NOTHING, p.tick(rec, hosted + 2 * day, 0, true))
        assertEquals(ResolvePlan.Phase.FALLBACK, p.phase)
        assertEquals(ResolveOutcome.EXPIRED, p.reason)
    }

    @Test fun `a resolve times out at 15 seconds`() {
        val p = ResolvePlan()
        p.tick(rec, hosted + 1, 1_000, true)
        assertEquals(ResolvePlan.Do.NOTHING, p.tick(rec, hosted + 1, 1_000 + EdgeCloudAnchor.RESOLVE_TIMEOUT_MS - 1, true))
        assertEquals(ResolvePlan.Do.TIMED_OUT, p.tick(rec, hosted + 1, 1_000 + EdgeCloudAnchor.RESOLVE_TIMEOUT_MS, true))
        assertEquals(ResolvePlan.Phase.FALLBACK, p.phase)
        assertEquals(ResolveOutcome.TIMEOUT, p.reason)
        // A late answer changes nothing.
        assertEquals(ResolvePlan.Phase.FALLBACK, p.onResult(ResolveOutcome.SUCCESS))
        assertEquals(ResolveOutcome.TIMEOUT, p.reason)
    }

    @Test fun `a failed answer falls back with its reason`() {
        val p = ResolvePlan()
        p.tick(rec, hosted + 1, 0, true)
        assertEquals(ResolvePlan.Phase.FALLBACK, p.onResult(ResolveOutcome.NO_MATCH))
        assertEquals(ResolveOutcome.NO_MATCH, p.reason)
    }

    @Test fun `a success applied ends in APPLIED, one not applied falls back as superseded`() {
        val a = ResolvePlan()
        a.tick(rec, hosted + 1, 0, true)
        assertEquals(ResolvePlan.Phase.RESOLVING, a.onResult(ResolveOutcome.SUCCESS))
        a.onApplied()
        assertEquals(ResolvePlan.Phase.APPLIED, a.phase)
        assertEquals(ResolvePlan.Do.NOTHING, a.tick(rec, hosted + 1, 99_999, true))

        val b = ResolvePlan()
        b.tick(rec, hosted + 1, 0, true)
        b.onNotApplied()
        assertEquals(ResolvePlan.Phase.FALLBACK, b.phase)
        assertEquals(ResolveOutcome.SUPERSEDED, b.reason)
    }

    @Test fun `an anchor that already exists supersedes an idle resolve, and reset re-arms`() {
        val p = ResolvePlan()
        p.supersede()
        assertEquals(ResolvePlan.Do.NOTHING, p.tick(rec, hosted + 1, 0, true))
        p.reset()
        assertEquals(ResolvePlan.Do.START, p.tick(rec, hosted + 1, 0, true))
        p.supersede()   // already resolving: leaves it
        assertEquals(ResolvePlan.Phase.RESOLVING, p.phase)
    }
}
