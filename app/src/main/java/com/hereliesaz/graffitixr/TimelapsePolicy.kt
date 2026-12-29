package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.timelapse.TimelapseResult
import com.hereliesaz.graffitixr.common.timelapse.TimelapseStop
import com.hereliesaz.graffitixr.design.R as DesignR

/** Where a time-lapse may run, when it must end, and what the artist is told. */
internal object TimelapsePolicy {

    /**
     * Whether the Tools menu lists Time-lapse. AR needs the ARCore renderer, whose frame holds camera
     * and design together; the standalone path draws them on separate surfaces. A co-op tripod view
     * covers the screen with the host's picture, so it is not offered there either.
     */
    fun isOffered(
        mode: EditorMode,
        encoderAvailable: Boolean,
        cameraPermission: Boolean,
        arCoreAvailabilityResolved: Boolean,
        arCoreAvailable: Boolean,
        tripodView: Boolean,
    ): Boolean = encoderAvailable && cameraPermission && !tripodView && when (mode) {
        EditorMode.AR -> arCoreAvailabilityResolved && arCoreAvailable
        EditorMode.OVERLAY -> true
        else -> false
    }

    /** A session belongs to the mode it started in; [recordingMode] is null when none is running. */
    fun shouldStop(recordingMode: String?, mode: EditorMode, offered: Boolean): Boolean =
        recordingMode != null && (recordingMode != mode.name || !offered)

    /** The message for a finished session, or null when there is nothing worth saying. */
    fun message(result: TimelapseResult): Int? = when (result) {
        is TimelapseResult.Saved ->
            if (result.stop == TimelapseStop.LOW_STORAGE) {
                DesignR.string.timelapse_saved_low_storage
            } else {
                DesignR.string.timelapse_saved
            }
        is TimelapseResult.Empty ->
            if (result.stop == TimelapseStop.USER) DesignR.string.timelapse_empty else null
        TimelapseResult.NoSpace -> DesignR.string.timelapse_no_space
        TimelapseResult.Failed -> DesignR.string.timelapse_failed
    }
}
