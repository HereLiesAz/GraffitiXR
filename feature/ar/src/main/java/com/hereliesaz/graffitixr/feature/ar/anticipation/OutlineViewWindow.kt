package com.hereliesaz.graffitixr.feature.ar.anticipation

import com.hereliesaz.sphereslam.camera.CameraIntrinsics
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The anticipated-view window from the surface outline (pocket relocalization): when the outline's
 * corners have fixed how far the camera stands from the wall, views rendered from very different
 * distances are not worth searching. Attitude already narrows the direction (SphereSLAM, from the
 * compass); this narrows the distance. It only ever narrows the search for a limited time, and never
 * below [MIN_VIEWS], because searching too little loses a lock and searching too much only costs time.
 */
internal object OutlineViewWindow {
    /** Views whose stand-off is within this factor of the camera's, either way, are kept. */
    const val SPAN = 2.0

    /** A window keeping fewer views than this drops nothing. */
    const val MIN_VIEWS = 8

    /** How far (metres) from a page [pageWidthMeters] wide the camera of [plan] stands off the wall. */
    fun standoffMeters(plan: HalfSphere.Plan, camera: CameraIntrinsics, pageWidthMeters: Double): Double {
        val distance = plan.footprint * camera.fx / camera.width // target widths, along the view's axis
        return distance * -plan.cameraFromPage[8] * pageWidthMeters
    }

    /**
     * The views in [standoffs] (view id to stand-off, metres) to leave out of the search for a camera
     * [standoffM] from the wall. Views only zoom in from the capture, so a camera farther than every
     * view keeps the farthest ones.
     */
    fun <K> outside(standoffs: Map<K, Double>, standoffM: Double): Set<K> {
        if (!standoffM.isFinite() || standoffM <= 0.0) return emptySet()
        val farthest = standoffs.values.maxOrNull() ?: return emptySet()
        val target = minOf(standoffM, farthest)
        val outside = standoffs.filterValues { it < target / SPAN || it > target * SPAN }.keys
        return if (standoffs.size - outside.size < MIN_VIEWS) emptySet() else outside
    }
}

/**
 * Decides when the window applies: while there is a recent stand-off, for at most [MAX_NARROWED_MS] at
 * a stretch, then the whole set again for [REST_MS], so a wrong corner fix cannot keep the right view
 * out of the search.
 */
internal class OutlineWindowGate {
    private var narrowedSinceMs = -1L
    private var restUntilMs = -1L

    /** The stand-off to narrow by now (quantized to quarter octaves), or null to search everything. */
    fun effective(standoffM: Double?, nowMs: Long): Double? {
        if (standoffM == null || !standoffM.isFinite() || standoffM <= 0.0) {
            narrowedSinceMs = -1L
            return null
        }
        if (nowMs < restUntilMs) return null
        if (narrowedSinceMs < 0L) narrowedSinceMs = nowMs
        if (nowMs - narrowedSinceMs >= MAX_NARROWED_MS) {
            restUntilMs = nowMs + REST_MS
            narrowedSinceMs = -1L
            return null
        }
        return 2.0.pow((ln(standoffM) / ln(2.0) * 4.0).roundToInt() / 4.0)
    }

    companion object {
        const val MAX_NARROWED_MS = 10_000L
        const val REST_MS = 10_000L
    }
}
