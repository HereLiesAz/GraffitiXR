// collab/src/main/java/com/hereliesaz/graffitixr/core/collaboration/session/DeltaBuffer.kt
package com.hereliesaz.graffitixr.core.collaboration.session

import com.hereliesaz.graffitixr.common.model.subsumedBy
import com.hereliesaz.graffitixr.common.model.Op

/**
 * Bounded buffer of pending DELTAs, held so a guest that drops and reconnects can be replayed the
 * ops it missed instead of being re-sent the whole project.
 *
 * ## Why the cap is not simply "end the session"
 *
 * It used to be. [append] refused anything larger than the whole budget and refused once the budget
 * was full, and `HostSession.enqueueOp` treated a refusal as fatal — so a single ordinary edit could
 * kill a healthy session. Two ways, both routine:
 *
 *  * **One big op.** `Op.DesignBitmapReplace` carries a full-canvas PNG. One undo of a bitmap
 *    edit is megabytes, and a 5 MB ceiling made an ordinary edit a disconnect.
 *  * **No guest yet.** The buffer is only trimmed by a guest's DELTA_ACK. While the host is sitting
 *    in `WaitingForGuest` nothing acks, so an artist who starts sharing and keeps working fills the
 *    budget and tears down their own session before anyone has joined — and the replay history was
 *    worthless anyway, because a first-time guest is sent a bulk snapshot, not a replay.
 *
 * So the buffer now degrades instead of failing. Two mechanisms:
 *
 *  * [supersede] drops the entries a newer op makes redundant — see there for which subsumes
 *    which. This bounds the common heavy case: repeated bitmap replacements, and repeated slider
 *    drags, coalesce to the latest instead of accumulating.
 *  * When even that is not enough, [append] evicts the oldest entries and records that the history
 *    now has a hole ([hasGap]). A gapped buffer cannot answer a replay, and [opsAfter] says so by
 *    returning null — which the caller turns into a full bulk re-sync, the same path a first-time
 *    guest takes. Losing the shortcut is not losing the session.
 *
 * Not thread-safe by construction: `append` runs on the host's outbound path while `trimUpTo` runs
 * on its inbound loop, both on Dispatchers.IO, so every method is `@Synchronized`.
 */
internal class DeltaBuffer(
    /**
     * Total retained bytes before eviction starts (48 MB). Sized for whole-canvas PNGs rather
     * than for small ops: at a much smaller cap a single [Op.DesignBitmapReplace] could exceed
     * the entire budget on its own, which is what made one warp fatal.
     */
    private val maxBytes: Long = 48L * 1024 * 1024,
    /** Op-count cap before eviction starts (2000 ops), alongside [maxBytes]. */
    private val maxOps: Int = 2000,
) {
    private data class Entry(val seq: Long, val op: Op, val sizeBytes: Int)

    private val ring = ArrayDeque<Entry>()
    private var totalBytes: Long = 0

    /**
     * True once eviction has discarded an op a reconnecting guest might still need. Sticky until
     * [clear] or until a [trimUpTo] confirms the guest has acked past the hole.
     */
    private var gapped = false

    /** The highest seq evicted while gapped, so an ack past it can clear the gap. */
    private var gapThroughSeq = 0L

    /**
     * Append an op to the replay history. Never refuses: over budget it evicts oldest-first and
     * marks the history [hasGap].
     */
    @Synchronized
    fun append(seq: Long, op: Op, sizeBytes: Int) {
        if (sizeBytes < 0) return
        // A newer op may subsume ones already buffered.
        supersede(op)
        ring.addLast(Entry(seq, op, sizeBytes))
        totalBytes += sizeBytes
        // Evict oldest-first until back within budget. The just-appended entry is never evicted —
        // dropping the op you were asked to retain would leave the newest state unrepresented.
        while (ring.size > 1 && (ring.size > maxOps || totalBytes > maxBytes)) {
            val removed = ring.removeFirst()
            totalBytes -= removed.sizeBytes
            gapped = true
            if (removed.seq > gapThroughSeq) gapThroughSeq = removed.seq
        }
    }

    /**
     * Drop buffered entries that [incoming] makes redundant.
     *
     * There is one design, so every op scoped to it (pixels, transform, tone, strokes, text) is
     * subsumed by a wholesale replacement of that design. [Op.ModeTransform], [Op.WallWidth] and
     * [Op.SurfaceOutline] are the exceptions: they live on the project ([ModeAdjustment], `wallWidthMeters`,
     * `surfaceOutline`), not on the
     * design layer, so they are independent state that a [Op.DesignReplace] does not carry and must
     * not clear. Four kinds of op SUBSUME earlier entries:
     *
     *  * [Op.DesignReplace] replaces the whole design object — pixels, transform and tone — so
     *    nothing design-scoped buffered before it can still matter. It does NOT subsume
     *    [Op.ModeTransform], [Op.WallWidth] or [Op.SurfaceOutline] for the reason above.
     *    Nor [Op.StepShare] (the project's Learning plan). [Op.StepShare] is absolute
     *    too: only the newest is replayed.
     *  * [Op.DesignBitmapReplace] defines the pixels outright, so it subsumes earlier pixel ops
     *    (another bitmap replace, or a completed stroke) but NOT transform or tone, which are
     *    separate state a replacement does not carry.
     *  * [Op.DesignTransform], [Op.DesignProps], [Op.WallWidth], [Op.SurfaceOutline] and [Op.ModeTransform] each carry an ABSOLUTE value
     *    rather than a delta, so the newest one is the only one worth replaying — [Op.ModeTransform]
     *    only supersedes a buffered entry for the SAME mode, since each mode's adjustment is
     *    independent state.
     *
     * This is what bounds the heavy case: repeated warps or repeated slider drags coalesce to the
     * latest instead of accumulating a megabyte apiece.
     */
    private fun supersede(incoming: Op) {
        // A completed stroke is incremental: it builds on what came before and subsumes nothing.
        val subsumes: (Op) -> Boolean = subsumedBy(incoming) ?: return
        val it = ring.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (subsumes(entry.op)) {
                totalBytes -= entry.sizeBytes
                it.remove()
            }
        }
    }

    /** Discard all entries with seq <= upTo. */
    @Synchronized
    fun trimUpTo(upTo: Long) {
        while (ring.isNotEmpty() && ring.first().seq <= upTo) {
            val removed = ring.removeFirst()
            totalBytes -= removed.sizeBytes
        }
        // The guest has acknowledged everything through the hole, so the hole no longer matters.
        if (gapped && upTo >= gapThroughSeq) {
            gapped = false
            gapThroughSeq = 0L
        }
    }

    /**
     * The ops a guest resuming at [lastSeq] still needs, or **null** when the history has a gap
     * covering that point — meaning replay cannot produce a correct canvas and the caller must send
     * a full bulk snapshot instead.
     */
    @Synchronized
    fun opsAfter(lastSeq: Long): List<Pair<Long, Op>>? {
        if (gapped && lastSeq < gapThroughSeq) return null
        return ring.filter { it.seq > lastSeq }.map { it.seq to it.op }
    }

    /**
     * The op buffered at [seq], or null if it is no longer held (acked/trimmed, superseded by a newer
     * op, or evicted under budget). The outbound path uses this to re-encode a delta at send time
     * instead of retaining a second copy of its bytes in the send queue — a null here means the op is
     * either already represented by a newer superseding op (also queued) or covered by a gap resync.
     */
    @Synchronized
    fun opBySeq(seq: Long): Op? = ring.firstOrNull { it.seq == seq }?.op

    /**
     * True when [seq] is not held and lies inside the current evicted range, i.e. eviction may have
     * discarded it rather than a newer op superseding it. The outbound path asks this for a queued op
     * it can no longer find: an op evicted before it was ever sent is missing from the live guest's
     * canvas too, not just from the replay history, so it needs a resync rather than a skip.
     */
    @Synchronized
    fun mayHaveEvicted(seq: Long): Boolean =
        gapped && seq <= gapThroughSeq && ring.none { it.seq == seq }

    /** True when eviction has left a hole that makes [opsAfter] unable to answer a replay. */
    @Synchronized
    fun hasGap(): Boolean = gapped

    @Synchronized
    fun isEmpty(): Boolean = ring.isEmpty()

    @Synchronized
    fun size(): Int = ring.size

    @Synchronized
    fun bytes(): Long = totalBytes

    @Synchronized
    fun clear() {
        ring.clear()
        totalBytes = 0
        gapped = false
        gapThroughSeq = 0L
    }
}
