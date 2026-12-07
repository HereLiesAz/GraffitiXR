package com.hereliesaz.graffitixr.feature.ar

/**
 * When the HUD should tell the painter the scene is too dark to track well.
 *
 * Input is the normalized light level already plumbed to `UiState.lightLevel` (ARCore pixel
 * intensity, or mean luma / 255 on the standalone backend). Trips at [ON_BELOW], the same floor the
 * scan hint uses, and clears only at [OFF_ABOVE], so a level hovering at the edge (auto-exposure
 * hunting, a hand passing over the lens) doesn't strobe the pill.
 */
object LowLightWarningPolicy {
    const val ON_BELOW = 0.3f
    const val OFF_ABOVE = 0.4f

    fun next(showing: Boolean, lightLevel: Float): Boolean = when {
        lightLevel < ON_BELOW -> true
        lightLevel >= OFF_ABOVE -> false
        else -> showing
    }
}
