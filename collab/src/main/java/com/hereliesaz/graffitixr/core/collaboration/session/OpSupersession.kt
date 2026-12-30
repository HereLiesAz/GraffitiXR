package com.hereliesaz.graffitixr.core.collaboration.session

import com.hereliesaz.graffitixr.common.model.Op

/**
 * Which earlier ops [incoming] makes redundant, or null when it subsumes nothing.
 *
 * Shared by the host's replay buffer ([DeltaBuffer]) and the guest's unacknowledged-edit queue
 * ([GuestOutbox]) so both coalesce by the same rules — see [DeltaBuffer]'s supersede doc for why
 * each rule is what it is (absolute-state ops keep only the newest; ModeTransform per mode;
 * DesignReplace never subsumes ModeTransform
 * WallWidth, SurfaceOutline or StepShare, which are project state rather than design state; strokes are
 * incremental).
 */
internal fun subsumedBy(incoming: Op): ((Op) -> Boolean)? = when (incoming) {
    is Op.DesignReplace, is Op.DesignCleared ->
        { op ->
            op !is Op.ModeTransform && op !is Op.WallWidth && op !is Op.SurfaceOutline && op !is Op.StepShare &&
                op !is Op.StepLines
        }
    is Op.DesignBitmapReplace -> { op -> op is Op.DesignBitmapReplace || op is Op.StrokeComplete }
    is Op.DesignTransform -> { op -> op is Op.DesignTransform }
    is Op.DesignProps -> { op -> op is Op.DesignProps }
    is Op.WallWidth -> { op -> op is Op.WallWidth }
    is Op.SurfaceOutline -> { op -> op is Op.SurfaceOutline }
    is Op.StepShare -> { op -> op is Op.StepShare }
    is Op.StepLines -> { op -> op is Op.StepLines }
    is Op.ModeTransform -> { op -> op is Op.ModeTransform && op.mode == incoming.mode }
    is Op.StrokeComplete, is Op.TextContentChange -> null
}
