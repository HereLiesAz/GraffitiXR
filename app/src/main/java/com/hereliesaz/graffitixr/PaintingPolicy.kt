package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.ArUiState
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.FusionState
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.common.model.RelocReject
import com.hereliesaz.graffitixr.common.model.Stage

/** The decisions about the screen and the controls while someone is painting at a wall. */

/** Covered for this long (pocket, jacket) before the screen is dimmed. */
internal const val POCKET_DIM_DELAY_MS = 3000L

/** Screen brightness while covered. Not 0, which some devices treat as "off". */
internal const val POCKET_BRIGHTNESS = 0.01f

/** How long a second Back press, or a second Place tap, counts as confirming the first. */
internal const val CONFIRM_WINDOW_MS = 2500L

/**
 * Whether the screen must not time out. The Library never holds it (the editor's mode stays set after
 * leaving for it). [markingFirstWall] is the first-run drawing step, a live camera over the Library route.
 */
internal fun keepScreenAwake(
    mode: EditorMode,
    onLibrary: Boolean,
    touchLocked: Boolean,
    markingFirstWall: Boolean,
): Boolean = touchLocked || markingFirstWall || (
    !onLibrary && (mode == EditorMode.AR || mode == EditorMode.OVERLAY || mode == EditorMode.TRACE)
    )

/** Window brightness override, or null to leave the system's. */
internal fun screenBrightnessOverride(
    mode: EditorMode,
    onLibrary: Boolean,
    touchLocked: Boolean,
    pocketDimmed: Boolean,
    sunlight: Boolean,
    batteryTier: Int,
): Float? {
    if (pocketDimmed) return POCKET_BRIGHTNESS
    val capped = if (batteryTier >= 2) 0.85f else 1f
    return when {
        // Frozen Trace is the tracing moment: full brightness regardless of battery.
        mode == EditorMode.TRACE && touchLocked -> 1f
        mode == EditorMode.TRACE -> capped
        sunlight && !onLibrary && (mode == EditorMode.AR || mode == EditorMode.OVERLAY) -> capped
        else -> null
    }
}

/** Where an edge drag pulls the curtain: those screens keep the system Back swipe off and confirm Back. */
internal fun hasCurtainGesture(mode: EditorMode, stage: Stage?): Boolean =
    stage == Stage.PAINT || mode == EditorMode.OVERLAY

/** Whether going [from] one stage [to] another ends a running capture: a change to Picture or Paint. */
internal fun movedOffPlace(from: Stage?, to: Stage?): Boolean =
    from != to && (to == Stage.PICTURE || to == Stage.PAINT)

/** True when [now] falls inside the window opened at [askedAt] (0 = never asked). */
internal fun confirmsSecondPress(askedAt: Long, now: Long): Boolean =
    askedAt > 0L && now - askedAt <= CONFIRM_WINDOW_MS

/**
 * The overlay is on the wall: relocalization has matched the saved target, or a standing correction holds
 * while ARCore tracks. Painting progress is not a lock signal (0 on an unpainted wall, and it stays up
 * after a loss).
 */
internal fun isWallLocked(state: ArUiState): Boolean =
    state.relocDiagnostics.reject == RelocReject.OK ||
        (state.isScanning && state.fusionDiagnostics.state in setOf(
            FusionState.COLD_SNAP, FusionState.BLENDING, FusionState.HOLDING
        ))

/** Whether [adjustment] has been moved, sized or turned away from the default placement. */
internal fun ModeAdjustment.isPlaced(): Boolean = !samePlacement(ModeAdjustment())

/** Position, size and angle only: tone and the lock are not the placement. */
internal fun ModeAdjustment.samePlacement(other: ModeAdjustment): Boolean =
    offsetX == other.offsetX && offsetY == other.offsetY && scale == other.scale &&
        rotation == other.rotation && rotationX == other.rotationX && rotationY == other.rotationY

private const val FEET_PER_METER = 3.28084f

/** The scale change that makes a design [currentMeters] wide [typed] wide, or null for unusable input. */
internal fun widthScaleFactor(typed: String, currentMeters: Float, imperial: Boolean): Float? {
    val value = typed.trim().replace(',', '.').toFloatOrNull() ?: return null
    val meters = if (imperial) value / FEET_PER_METER else value
    if (!meters.isFinite() || meters <= 0f || !currentMeters.isFinite() || currentMeters <= 0f) return null
    return (meters / currentMeters).takeIf { it.isFinite() && it > 0f }
}

/** [meters] in the chosen units, as a bare number. */
internal fun inChosenUnits(meters: Float, imperial: Boolean): Float =
    if (imperial) meters * FEET_PER_METER else meters
