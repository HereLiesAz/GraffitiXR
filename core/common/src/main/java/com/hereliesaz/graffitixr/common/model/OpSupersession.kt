package com.hereliesaz.graffitixr.common.model

/**
 * Which earlier ops [incoming] makes redundant, or null when it subsumes nothing.
 *
 * Shared by the host's replay buffer, the guest's unacknowledged-edit queue and the editor's Freeze queue
 * so all coalesce by the same rules: absolute-state ops keep only the newest (ModeTransform per mode);
 * DesignReplace never subsumes ModeTransform, WallWidth, SurfaceOutline or StepShare, which are project
 * state rather than design state; strokes are incremental.
 */
fun subsumedBy(incoming: Op): ((Op) -> Boolean)? = when (incoming) {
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
