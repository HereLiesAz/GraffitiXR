package com.hereliesaz.graffitixr.feature.ar.rendering

import com.google.ar.core.TrackingState
import com.hereliesaz.sphereslam.math.RigidMath

/** Decisions [ArRenderer] makes on the GL thread, pure so they can be unit-tested. */

/** What a frame does for dead reckoning (see `LostTrackingDeadReckoning`). */
internal enum class DeadReckonStep { RECORD_REFERENCE, DEAD_RECKON, NOTHING }

/**
 * While tracked, the last tracked view and attitude are the reference. While lost, the view is carried
 * round by the attitude only when there is an anchor to keep in place and both attitudes are known.
 */
internal fun deadReckonStep(
    tracking: Boolean,
    anchorEstablished: Boolean,
    hasAttitude: Boolean,
    hasReference: Boolean,
): DeadReckonStep = when {
    !hasAttitude -> DeadReckonStep.NOTHING
    tracking -> DeadReckonStep.RECORD_REFERENCE
    anchorEstablished && hasReference -> DeadReckonStep.DEAD_RECKON
    else -> DeadReckonStep.NOTHING
}

/**
 * The raw-camera ("mapping") view of a dead-reckoned frame: the same camera-frame turn applied to the
 * reference mapping view, `refMapping · refView⁻¹ · view`. All column-major rigid views.
 */
internal fun deadReckonedMappingView(refMappingView: FloatArray, refView: FloatArray, view: FloatArray): FloatArray =
    RigidMath.multiply(refMappingView, RigidMath.multiply(RigidMath.rigidInverse(refView), view))

/** How good a centre hit is as a place to anchor the artwork. */
internal enum class AnchorHitKind { PLANE_IN_POLYGON, DEPTH_OR_POINT, BUILDING, OTHER }

/**
 * The first in-polygon plane hit, else the first depth/feature point, else the first building surface
 * (Streetscape Geometry, a coarser model than what the camera measures), else nothing. A plane hit
 * outside its detected polygon is the plane's extension (a floor seen "through" a blank wall), not a
 * surface, so it is never chosen.
 */
internal fun <T> chooseAnchorHit(hits: List<T>, kind: (T) -> AnchorHitKind): T? =
    hits.firstOrNull { kind(it) == AnchorHitKind.PLANE_IN_POLYGON }
        ?: hits.firstOrNull { kind(it) == AnchorHitKind.DEPTH_OR_POINT }
        ?: hits.firstOrNull { kind(it) == AnchorHitKind.BUILDING }

/** What to do with a pending anchor request this frame. */
internal enum class AnchorRequestAction { ESTABLISH, WAIT, DROP }

/** How long a request waits for tracking: the builder's own anchor wait (`SlamManager.awaitAnchorTransform`). */
internal const val ANCHOR_REQUEST_TTL_MS = 2_000L

/**
 * `createAnchor` throws while the camera is not tracking, so the request waits for tracking instead
 * of being consumed; past [ANCHOR_REQUEST_TTL_MS] nothing is waiting for it any more.
 */
internal fun anchorRequestAction(tracking: Boolean, waitedMs: Long): AnchorRequestAction = when {
    waitedMs > ANCHOR_REQUEST_TTL_MS -> AnchorRequestAction.DROP
    tracking -> AnchorRequestAction.ESTABLISH
    else -> AnchorRequestAction.WAIT
}

/** Only STOPPED is permanent; a PAUSED anchor resumes. */
internal fun isAnchorDead(state: TrackingState): Boolean = state == TrackingState.STOPPED

/** Whether the world-locked perception layers have anything to show over this frame. */
internal fun perceptionVisible(
    hidden: Boolean,
    tracking: Boolean,
    anchorEstablished: Boolean,
    anyLayerOn: Boolean,
): Boolean = !hidden && tracking && !anchorEstablished && anyLayerOn
