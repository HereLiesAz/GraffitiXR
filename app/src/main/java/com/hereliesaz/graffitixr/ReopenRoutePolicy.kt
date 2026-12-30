package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.GraffitiProject

/**
 * The editor route an opened project starts in. A project left locked to the wall is being painted: it goes
 * straight to Paint (AR with the placement still locked), not back through Picture and Place. Everything else
 * starts at Picture.
 *
 * [standaloneAr] is true on a device known to have no ARCore, whose AR placement is stored apart; a lock
 * measured against a wall capture that has since been replaced does not count (the editor drops it too).
 */
internal fun openingRoute(project: GraffitiProject?, standaloneAr: Boolean): String {
    if (project?.design == null) return EditorMode.DESIGN.name
    val adjustment = if (standaloneAr) {
        val stale = project.sphereSlamReferenceUri != null &&
            project.sphereSlamPlacementAnchorGeneration != project.sphereSlamAnchorGeneration
        if (stale) null else project.sphereSlamModeAdjustment ?: project.modeAdjustments[EditorMode.AR.name]
    } else {
        project.modeAdjustments[EditorMode.AR.name]
    }
    return if (adjustment?.isTransformLocked == true) EditorMode.AR.name else EditorMode.DESIGN.name
}
