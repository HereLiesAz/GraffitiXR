package com.hereliesaz.graffitixr.design.theme

import androidx.compose.ui.graphics.Color

/**
 * The revamp's palette (docs: `tasks/ui-revamp.md`): near-black ink, bone text, one signal accent, and a
 * cyan reserved for AR guides (outline, point cloud). Chosen for a bright wall at arm's length: every text
 * pair below is checked to at least 4.5:1 by `BrandColorsTest`, so a change that breaks legibility fails.
 */
object BrandColors {
    val Ink = Color(0xFF0B0B0D)
    val Panel = Color(0xFF17171A)
    val Raised = Color(0xFF1F1F24)
    val Line = Color(0xFF2A2A30)
    val Bone = Color(0xFFF3EFE7)
    val Mute = Color(0xFFA8A39A)
    val Accent = Color(0xFFFF5B2E)
    val Guide = Color(0xFF5CE1E6)
    val Ok = Color(0xFF6FE3A0)

    /** Scrim under chrome that floats over the camera feed. */
    val Glass = Color(0xC70B0B0D)
}
