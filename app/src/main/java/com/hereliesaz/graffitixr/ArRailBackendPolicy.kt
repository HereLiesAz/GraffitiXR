package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.ArUiState

internal data class ArRailBackendPolicy(
    val backendResolved: Boolean,
    val standalone: Boolean,
    val doodleRailEnabled: Boolean,
    val coopCalibrationAvailable: Boolean,
    /** False leaves AR-mode Export out of the Tools menu. */
    val modePreviewExportAvailable: Boolean,
)

/**
 * Capability policy for AR-only rail tools.
 *
 * Target uses the shared capture flow (MainViewModel / DoodleCreationUi) on both backends; standalone
 * enables it once its runtime is ready — without it, a stale or wrong target had no way out (the
 * current target keeps tracking until the replacement is saved). A standalone co-op guest gets no
 * Target (MainActivity), since it must keep the session's frame. Co-op uses the
 * protocol-v3 explicit host wall-frame descriptor, so standalone Host/Join are available once the
 * backend itself is resolved; incompatible metric/normalized pairings are rejected at handshake.
 */
internal fun arRailBackendPolicy(
    arCoreAvailabilityResolved: Boolean,
    arCoreAvailable: Boolean,
    sphereSlamAvailabilityResolved: Boolean,
    sphereSlamAvailable: Boolean,
): ArRailBackendPolicy {
    if (!arCoreAvailabilityResolved) {
        return ArRailBackendPolicy(
            backendResolved = false,
            standalone = false,
            doodleRailEnabled = false,
            coopCalibrationAvailable = false,
            modePreviewExportAvailable = false,
        )
    }
    if (arCoreAvailable) {
        return ArRailBackendPolicy(
            backendResolved = true,
            standalone = false,
            doodleRailEnabled = true,
            coopCalibrationAvailable = true,
            modePreviewExportAvailable = true,
        )
    }
    val standaloneRuntimeReady =
        sphereSlamAvailabilityResolved && sphereSlamAvailable
    return ArRailBackendPolicy(
        backendResolved = true,
        standalone = true,
        doodleRailEnabled = standaloneRuntimeReady,
        coopCalibrationAvailable = standaloneRuntimeReady,
        modePreviewExportAvailable = false,
    )
}

internal fun coopHostReady(
    policy: ArRailBackendPolicy,
    arCoreAnchorEstablished: Boolean,
    arCorePointCount: Int,
    standaloneReferenceRegistered: Boolean,
): Boolean =
    if (policy.standalone) {
        policy.coopCalibrationAvailable && standaloneReferenceRegistered
    } else {
        policy.coopCalibrationAvailable && arCoreAnchorEstablished && arCorePointCount > 0
    }

/**
 * Whether the backend that owns AR on this device already has a saved Doodle in the open project.
 * Null while the backend or the project is not known yet, or no backend can run.
 */
internal fun backendHasDoodle(
    arUiState: ArUiState,
    hasArCoreDoodle: Boolean?,
    hasSphereSlamTarget: Boolean?,
): Boolean? = when {
    !arUiState.isArCoreAvailabilityResolved -> null
    arUiState.isArCoreAvailable -> hasArCoreDoodle
    !arUiState.isSphereSlamAvailabilityResolved -> null
    arUiState.isSphereSlamAvailable -> hasSphereSlamTarget
    else -> null
}

/**
 * Whether Edges can be offered. Edges is a capture method of its own, not an add-on to the Doodle: on a project
 * with nothing saved it is offered before any anchor exists, and starting it places one. With something saved the
 * anchor comes from finding that again, so a fresh one must not pre-empt it. Once anchored, a wall frame is needed.
 */
internal fun edgesAvailable(
    anchored: Boolean,
    measureAvailable: Boolean,
    savedDoodle: Boolean?,
    savedEdges: Boolean,
    outlining: Boolean,
    guest: Boolean,
): Boolean = when {
    outlining -> true
    anchored -> measureAvailable
    else -> savedDoodle == false && !savedEdges && !guest
}
