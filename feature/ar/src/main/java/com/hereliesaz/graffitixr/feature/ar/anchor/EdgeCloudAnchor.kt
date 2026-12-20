package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.sphereslam.math.RigidMath

/**
 * Pure decisions for hosting and resolving the ARCore Cloud Anchor that stands for the edges' frame `E`
 * (the overlay base frame the saved outline is drawn in). The compass guess in the edges relock
 * ([EdgeFrame], `MobileGS::runEdgesOnlyPass`) is the fallback; a resolved cloud anchor gives `E`'s world
 * pose directly. Nothing here touches ARCore, the project or a thread: `ArRenderer` owns the session calls
 * and feeds these classes the clock, the tracking state and ARCore's answers.
 *
 * A cloud anchor describes ONE outline's frame: the record is written with the outline and cleared with it
 * (see `SurfaceOutlinePersistence`). Keyless ARCore auth allows 1-day anchors only; an API key lifts that to
 * 365 days ([ttlDays]).
 */
object EdgeCloudAnchor {
    const val KEYLESS_TTL_DAYS = 1
    const val KEYED_TTL_DAYS = 365
    const val MS_PER_DAY = 86_400_000L

    /** A resolve that has not answered by then is abandoned and the compass fallback stands. */
    const val RESOLVE_TIMEOUT_MS = 15_000L

    /** Gap between feature-map quality checks while waiting for the artist to look from more angles. */
    const val QUALITY_CHECK_INTERVAL_MS = 2_000L

    /** Quality checks before hosting is given up for this session (about a minute). */
    const val MAX_QUALITY_CHECKS = 30

    /** The "look at the wall from more angles" hint shows on the first insufficient check and every this many after. */
    const val HINT_EVERY_CHECKS = 10

    /** Host attempts that failed (network, auth, service) before hosting is given up for this session. */
    const val MAX_HOST_FAILURES = 3

    /** Pause after a failed host before the next attempt. */
    const val HOST_RETRY_DELAY_MS = 10_000L

    /** ARCore's `Session.FeatureMapQuality`, mirrored so this file needs no ARCore classes. */
    enum class Quality { INSUFFICIENT, SUFFICIENT, GOOD }

    fun qualityOf(name: String?): Quality = when (name) {
        "GOOD" -> Quality.GOOD
        "SUFFICIENT" -> Quality.SUFFICIENT
        else -> Quality.INSUFFICIENT
    }

    /** At least SUFFICIENT is required to host. */
    fun qualityOk(q: Quality): Boolean = q != Quality.INSUFFICIENT

    /** The stored anchor: ARCore's id, when it was hosted (epoch ms) and the lifetime it was hosted with. */
    data class Record(val id: String, val hostedAtMillis: Long, val ttlDays: Int)

    /** A record from the three project fields, or null when any is unusable (blank id, no time, no ttl). */
    fun recordOf(id: String?, hostedAtMillis: Long, ttlDays: Int): Record? =
        if (!id.isNullOrBlank() && hostedAtMillis > 0L && ttlDays > 0) Record(id, hostedAtMillis, ttlDays) else null

    /** 1 day without an API key, 365 with one. */
    fun ttlDays(keyed: Boolean): Int = if (keyed) KEYED_TTL_DAYS else KEYLESS_TTL_DAYS

    fun expiresAtMillis(r: Record): Long = r.hostedAtMillis + r.ttlDays * MS_PER_DAY

    /** True once the anchor's lifetime has run out. A clock set back before the hosting time never expires it. */
    fun isExpired(r: Record, nowMillis: Long): Boolean = nowMillis >= expiresAtMillis(r)

    /** The window before expiry in which an established frame re-hosts: a tenth of the lifetime (2.4 h of 1 day). */
    fun rehostMarginMillis(ttlDays: Int): Long = ttlDays * MS_PER_DAY / 10

    /** A stored, non-expired anchor is worth a resolve. */
    fun shouldResolve(r: Record?, nowMillis: Long): Boolean = r != null && !isExpired(r, nowMillis)

    /**
     * Whether the edges want a (new) cloud anchor: none stored, one ARCore reported gone ([knownGone], a
     * resolve that came back CLOUD_ID_NOT_FOUND), or the stored one is within [rehostMarginMillis] of expiry.
     * Whether it may be hosted NOW is [HostPlan]'s and the renderer's call (tracking, no Doodle capture).
     */
    fun shouldHost(r: Record?, nowMillis: Long, knownGone: Boolean = false): Boolean =
        r == null || knownGone || nowMillis >= expiresAtMillis(r) - rehostMarginMillis(r.ttlDays)

    /**
     * The anchor pose the renderer's return-visit path wants from a resolved cloud anchor: the anchor was hosted
     * AT `E`, so its pose in this session is `worldFromE`, and the app's anchor is `A = worldFromE * Q`
     * (`Q` = `captureAnchorCam`, [EdgeFrame.anchorCam] for an edges-only project) exactly as for a relock fix.
     * Null when either matrix is the wrong size or not finite.
     */
    fun anchorFromResolvedFrame(worldFromE: FloatArray, q: FloatArray): FloatArray? {
        if (worldFromE.size != 16 || q.size != 16) return null
        if (worldFromE.any { !it.isFinite() } || q.any { !it.isFinite() }) return null
        return RigidMath.multiply(worldFromE, q)
    }

    /** How a resolve ended, from ARCore's `Anchor.CloudAnchorState`. */
    enum class ResolveOutcome {
        SUCCESS, NOT_FOUND, NO_MATCH, NOT_AUTHORIZED, UNAVAILABLE, SDK_VERSION, TIMEOUT, EXPIRED, SUPERSEDED, OTHER,
    }

    /** ARCore's `CloudAnchorState.name` to an outcome. TASK_IN_PROGRESS / NONE are not outcomes: they map to OTHER. */
    fun outcomeOf(stateName: String?): ResolveOutcome = when (stateName) {
        "SUCCESS" -> ResolveOutcome.SUCCESS
        "ERROR_CLOUD_ID_NOT_FOUND" -> ResolveOutcome.NOT_FOUND
        "ERROR_RESOLVING_LOCALIZATION_NO_MATCH" -> ResolveOutcome.NO_MATCH
        "ERROR_NOT_AUTHORIZED" -> ResolveOutcome.NOT_AUTHORIZED
        "ERROR_SERVICE_UNAVAILABLE", "ERROR_HOSTING_SERVICE_UNAVAILABLE", "ERROR_RESOURCE_EXHAUSTED" -> ResolveOutcome.UNAVAILABLE
        "ERROR_RESOLVING_SDK_VERSION_TOO_OLD", "ERROR_RESOLVING_SDK_VERSION_TOO_NEW" -> ResolveOutcome.SDK_VERSION
        else -> ResolveOutcome.OTHER
    }

    /** The service says the id no longer exists: the edges want a new anchor. */
    fun isGone(o: ResolveOutcome): Boolean = o == ResolveOutcome.NOT_FOUND || o == ResolveOutcome.EXPIRED

    /**
     * A resolved pose may seed the anchor only when nothing already owns the wall: a Doodle capture, an
     * established anchor, a pending one, or a fresh Doodle lock all win (a locked Doodle is never displaced).
     */
    fun mayApplyResolved(
        anchorEstablished: Boolean,
        pendingAnchor: Boolean,
        capturingDoodle: Boolean,
        awaitingNewDoodle: Boolean,
        doodleLockFresh: Boolean,
    ): Boolean = !anchorEstablished && !pendingAnchor && !capturingDoodle && !awaitingNewDoodle && !doodleLockFresh

    /**
     * Hosting state machine. [tick] each frame with the clock; it answers what the renderer should do now.
     * Terminal phases ([Phase.DONE], [Phase.GAVE_UP]) hold until [reset] (the outline changed) so a record
     * that failed to persist cannot loop into more hosts.
     */
    class HostPlan(private val maxQualityChecks: Int = MAX_QUALITY_CHECKS) {
        enum class Phase { IDLE, CHECKING, HOSTING, DONE, GAVE_UP }
        enum class Do { NOTHING, ESTIMATE_QUALITY, HOST_NOW, HINT }

        var phase: Phase = Phase.IDLE
            private set
        private var checks = 0
        private var failures = 0
        private var lastActionMs = Long.MIN_VALUE / 2

        /**
         * [wanted]: the edges want a cloud anchor ([shouldHost]). [ready]: a trusted, tracking frame with no
         * Doodle capture running. Not ready or not wanted pauses the checks (an in-flight host is left alone).
         */
        fun tick(nowMs: Long, wanted: Boolean, ready: Boolean): Do {
            when (phase) {
                Phase.DONE, Phase.GAVE_UP, Phase.HOSTING -> return Do.NOTHING
                Phase.IDLE, Phase.CHECKING -> Unit
            }
            if (!wanted || !ready) return Do.NOTHING
            val gap = if (failures > 0 && phase == Phase.IDLE) HOST_RETRY_DELAY_MS else QUALITY_CHECK_INTERVAL_MS
            if (nowMs - lastActionMs < gap) return Do.NOTHING
            lastActionMs = nowMs
            phase = Phase.CHECKING
            return Do.ESTIMATE_QUALITY
        }

        /** ARCore's answer to [Do.ESTIMATE_QUALITY]. HOST_NOW, HINT (ask for more angles) or NOTHING (keep waiting). */
        fun onQuality(q: Quality?): Do {
            if (phase != Phase.CHECKING) return Do.NOTHING
            if (q != null && qualityOk(q)) {
                phase = Phase.HOSTING
                return Do.HOST_NOW
            }
            checks++
            if (checks >= maxQualityChecks) {
                phase = Phase.GAVE_UP
                return Do.NOTHING
            }
            return if (q != null && (checks == 1 || checks % HINT_EVERY_CHECKS == 1)) Do.HINT else Do.NOTHING
        }

        /** ARCore's answer to the host. A failure retries after [HOST_RETRY_DELAY_MS], [MAX_HOST_FAILURES] times. */
        fun onHosted(success: Boolean, nowMs: Long) {
            if (phase != Phase.HOSTING) return
            if (success) { phase = Phase.DONE; return }
            failures++
            lastActionMs = nowMs
            phase = if (failures >= MAX_HOST_FAILURES) Phase.GAVE_UP else Phase.IDLE
        }

        /** The quality estimate itself threw (cloud mode off, session lost): count it as a failed check. */
        fun onQualityUnavailable() {
            if (phase == Phase.CHECKING) phase = Phase.GAVE_UP
        }

        fun reset() {
            phase = Phase.IDLE; checks = 0; failures = 0; lastActionMs = Long.MIN_VALUE / 2
        }
    }

    /**
     * Resolving state machine for one project open. Starts only on a TRACKING frame with a stored,
     * non-expired record; ends in [Phase.APPLIED] (the pose seeded the anchor) or [Phase.FALLBACK] (the compass
     * edges pass carries on, [reason] says why).
     */
    class ResolvePlan {
        enum class Phase { IDLE, RESOLVING, APPLIED, FALLBACK }
        enum class Do { NOTHING, START, TIMED_OUT }

        var phase: Phase = Phase.IDLE
            private set
        var reason: ResolveOutcome? = null
            private set
        private var startedMs = 0L

        /** Per frame. [wallNowMs] is the epoch clock (expiry), [monoNowMs] a monotonic one (timeout). */
        fun tick(record: Record?, wallNowMs: Long, monoNowMs: Long, tracking: Boolean): Do {
            when (phase) {
                Phase.APPLIED, Phase.FALLBACK -> return Do.NOTHING
                Phase.RESOLVING -> {
                    if (monoNowMs - startedMs >= RESOLVE_TIMEOUT_MS) {
                        phase = Phase.FALLBACK; reason = ResolveOutcome.TIMEOUT
                        return Do.TIMED_OUT
                    }
                    return Do.NOTHING
                }
                Phase.IDLE -> Unit
            }
            if (record == null) return Do.NOTHING
            if (!shouldResolve(record, wallNowMs)) {
                phase = Phase.FALLBACK; reason = ResolveOutcome.EXPIRED
                return Do.NOTHING
            }
            if (!tracking) return Do.NOTHING
            phase = Phase.RESOLVING
            startedMs = monoNowMs
            return Do.START
        }

        /**
         * ARCore's answer. SUCCESS the caller can apply is [Phase.APPLIED] via [onApplied]; this records only
         * failures, and ignores an answer that arrives after the timeout (already FALLBACK).
         */
        fun onResult(outcome: ResolveOutcome): Phase {
            if (phase != Phase.RESOLVING) return phase
            if (outcome != ResolveOutcome.SUCCESS) { phase = Phase.FALLBACK; reason = outcome }
            return phase
        }

        /** A SUCCESS answer was turned into the anchor. */
        fun onApplied() { if (phase == Phase.RESOLVING) phase = Phase.APPLIED }

        /** A SUCCESS answer arrived but something else owns the wall ([mayApplyResolved] false), or the pose was unusable. */
        fun onNotApplied() { if (phase == Phase.RESOLVING) { phase = Phase.FALLBACK; reason = ResolveOutcome.SUPERSEDED } }

        /** Something else already owns the wall (an anchor exists, or this session just hosted one): no resolve is wanted. */
        fun supersede() { if (phase == Phase.IDLE) { phase = Phase.FALLBACK; reason = ResolveOutcome.SUPERSEDED } }

        fun reset() { phase = Phase.IDLE; reason = null; startedMs = 0L }
    }
}
