package com.hereliesaz.graffitixr.design.theme

import androidx.compose.ui.graphics.Color

/**
 * The app's palette, which is the one it always had (docs: `tasks/ui-revamp.md`): black ground, white text,
 * hot pink as the signal colour, cyan for AR guides (outline, point cloud), neon green for "all is well".
 * An earlier revamp pass swapped in an orange accent and off-black surfaces; that was wrong and is gone.
 * Every text pair below is checked to at least 4.5:1 by `BrandColorsTest`, so a change that breaks
 * legibility fails.
 */
object BrandColors {
    val Ink = Color(0xFF000000)
    val Panel = Color(0xFF000000)
    val Raised = Color(0xFF111111)
    val Line = Color(0xFF2C2C2C)
    val Bone = Color(0xFFFFFFFF)
    val Mute = Color(0xFFB3B3B3)
    val Accent = Color(0xFFFF00C8)
    val Guide = Color(0xFF00FFFF)
    val Ok = Color(0xFF39FF14)

    /** Scrim under chrome that floats over the camera feed. */
    val Glass = Color(0xCC000000)
}
