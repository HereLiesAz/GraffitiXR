package com.hereliesaz.graffitixr.feature.ar.eval

import com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion

/**
 * The world anchor pose a mark-PnP result implies — the eval harness's truth. [reloc] is
 * `SlamManager.getRelocResultInto`'s buffer; [fallbackView] is used for a result that carries no solve
 * view. Null without the capture pose, which is needed to express the result as an anchor pose.
 */
internal fun markTruthPose(reloc: FloatArray, captureAnchorCam: FloatArray?, fallbackView: FloatArray): FloatArray? {
    if (captureAnchorCam == null) return null
    val view = PoseFusion.solveViewOf(reloc) ?: fallbackView
    return PoseFusion.composeCorrected(view, reloc.copyOf(16), captureAnchorCam)
}
