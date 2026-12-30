package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.sphereslam.math.RigidMath
import kotlin.math.asin
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Eases anchor corrections into the drawn pose over display frames instead of showing them as a step.
 *
 * It works on the **anchor-local** correction (`backbone⁻¹ ∘ fused`), never on a world pose, so an
 * ARCore world-frame rebase is carried by the live backbone at once and is not eased. It changes only
 * what is drawn: fusion, its gates and the arbiter keep the true target.
 *
 * - The drawn correction approaches the target exponentially on a time basis ([TIME_CONSTANT_NS], 95%
 *   in about 250 ms), whatever the frame rate.
 * - At rest, a target within the deadband ([DEADBAND_M], [DEADBAND_DEG]) does not move the drawing.
 *   Once it does move it settles on the target, so no offset larger than the deadband can remain.
 * - A real relock is drawn at once: the first pose, a changed [update] `snapKey` (new anchor, hard
 *   snap, a switch the user threw), lost tracking and the first frame after it, or a gap of the size
 *   [PoseFusion.diverged] calls a relock.
 *
 * The artist's own pan, rotation and scale are applied on top of the pose and never pass through here.
 */
class CorrectionEaser {
    private var drawn: FloatArray? = null
    private var easing = false
    private var lastNs = 0L
    private var lastKey: Any? = null
    private var wasLost = false

    fun reset() {
        drawn = null
        easing = false
        wasLost = false
        lastKey = null
    }

    /**
     * @param target the true anchor-local correction for this frame (rigid, column-major 4x4)
     * @param nowNs a monotonic clock
     * @param snapKey any value whose change means the target is a relock, not a refinement
     * @param lost tracking is not good this frame
     * @param backboneStep `new⁻¹ ∘ old` if the backbone itself jumped since the last frame
     *   ([AnchorOrchestrator.takeMembershipStep]), so the jump is eased too
     * @return the correction to draw this frame
     */
    fun update(
        target: FloatArray,
        nowNs: Long,
        snapKey: Any,
        lost: Boolean,
        backboneStep: FloatArray? = null,
    ): FloatArray {
        val previous = drawn
        val elapsedNs = (nowNs - lastNs).coerceAtLeast(0L)
        val snap = previous == null || lost || wasLost || snapKey != lastKey
        lastNs = nowNs
        lastKey = snapKey
        wasLost = lost
        if (snap || previous == null) return snapTo(target)

        // Keep the drawing where it was in the world under the backbone's new pose.
        var current = if (backboneStep == null) previous else RigidMath.multiply(backboneStep, previous)
        if (PoseFusion.diverged(current, target)) return snapTo(target)

        if (easing || !within(current, target, DEADBAND_M, DEADBAND_DEG)) {
            easing = true
            val alpha = (1.0 - exp(-elapsedNs.toDouble() / TIME_CONSTANT_NS)).toFloat()
            current = PoseFusion.blend(current, target, alpha)
            if (within(current, target, SETTLED_M, SETTLED_DEG)) return snapTo(target)
        }
        drawn = current
        return current.copyOf()
    }

    private fun snapTo(target: FloatArray): FloatArray {
        drawn = target.copyOf()
        easing = false
        return target.copyOf()
    }

    companion object {
        /** A third of the roughly 250 ms an ease takes to be 95% done. */
        const val TIME_CONSTANT_NS = 83_000_000.0
        const val DEADBAND_M = 0.003f
        const val DEADBAND_DEG = 0.2f
        private const val SETTLED_M = 0.0003f
        private const val SETTLED_DEG = 0.02f

        /** True if two rigid poses are no further apart than [meters] and [degrees]. */
        fun within(a: FloatArray, b: FloatArray, meters: Float, degrees: Float): Boolean =
            translationGapM(a, b) <= meters && rotationGapDeg(a, b) <= degrees

        fun translationGapM(a: FloatArray, b: FloatArray): Float {
            val dx = a[12] - b[12]; val dy = a[13] - b[13]; val dz = a[14] - b[14]
            return sqrt(dx * dx + dy * dy + dz * dz)
        }

        /** From the chord between the rotation blocks, which stays exact near zero unlike an acos. */
        fun rotationGapDeg(a: FloatArray, b: FloatArray): Float {
            var sum = 0.0
            for (column in 0 until 3) for (row in 0 until 3) {
                val d = (a[column * 4 + row] - b[column * 4 + row]).toDouble()
                sum += d * d
            }
            val halfSine = (sqrt(sum) / (2.0 * sqrt(2.0))).coerceAtMost(1.0)
            return Math.toDegrees(2.0 * asin(halfSine)).toFloat()
        }
    }
}
