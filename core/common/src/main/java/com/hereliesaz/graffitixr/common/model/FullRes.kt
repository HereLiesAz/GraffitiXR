package com.hereliesaz.graffitixr.common.model

import kotlin.math.sqrt

/**
 * Whether the phone is being held still enough to count as mounted (a tripod, a desk, a stand), from
 * how fast it turns and how much its acceleration changes. Handheld it shows the reduced copy of a
 * design; steady it shows the original.
 *
 * It takes [QUIET_NANOS] of quiet to become steady, and [LOUD_NANOS] of clear movement to stop being
 * so, so a tap on the screen or one gust does not switch the picture back and forth. Between the two
 * thresholds nothing changes. Plain Kotlin; fed from the sensor thread.
 */
class SteadyDetector {
    var steady = false
        private set
    private var quietSince = NONE
    private var loudSince = NONE
    private var lastLoud = NONE

    /** A sample at [nanos]: [turn] in rad/s, [shake] in m/s² of change from the recent average. */
    fun sample(nanos: Long, turn: Float, shake: Float): Boolean {
        if (turn > QUIET_TURN || shake > QUIET_SHAKE) quietSince = NONE
        else if (quietSince == NONE) quietSince = nanos
        if (turn > LOUD_TURN || shake > LOUD_SHAKE) {
            if (loudSince == NONE || nanos - lastLoud > LOUD_GAP_NANOS) loudSince = nanos
            lastLoud = nanos
        } else if (loudSince != NONE && nanos - lastLoud > LOUD_GAP_NANOS) {
            loudSince = NONE
        }
        if (!steady && quietSince != NONE && nanos - quietSince >= QUIET_NANOS) steady = true
        if (steady && loudSince != NONE && lastLoud - loudSince >= LOUD_NANOS) steady = false
        return steady
    }

    fun reset() {
        steady = false
        quietSince = NONE
        loudSince = NONE
        lastLoud = NONE
    }

    companion object {
        private const val NONE = Long.MIN_VALUE
        const val QUIET_TURN = 0.025f
        const val QUIET_SHAKE = 0.12f
        const val LOUD_TURN = 0.12f
        const val LOUD_SHAKE = 0.6f
        const val QUIET_NANOS = 4_000_000_000L
        const val LOUD_NANOS = 400_000_000L
        const val LOUD_GAP_NANOS = 200_000_000L
    }
}

/** How large the full-resolution copy of a design may be decoded. */
object FullRes {
    /** Below Android's 100 MB limit for a bitmap drawn on screen. */
    const val MAX_BYTES = 90L * 1024 * 1024

    /** The share of the free memory one full-resolution copy may take; drawing it needs more again. */
    private const val MEMORY_SHARE = 4

    /**
     * The longest side to decode a [width]×[height] original at, within [maxTexture] and [freeBytes]
     * of memory; null when that would be no better than the [reducedSide] copy already on screen.
     */
    fun maxSide(width: Int, height: Int, reducedSide: Int, maxTexture: Int, freeBytes: Long): Int? {
        if (width <= 0 || height <= 0) return null
        val longest = maxOf(width, height)
        val budget = minOf(MAX_BYTES, freeBytes / MEMORY_SHARE).coerceAtLeast(0L)
        val affordable = sqrt(budget / 4.0 * longest / minOf(width, height)).toInt()
        val side = minOf(longest, maxTexture, affordable)
        return side.takeIf { it > reducedSide }
    }
}
