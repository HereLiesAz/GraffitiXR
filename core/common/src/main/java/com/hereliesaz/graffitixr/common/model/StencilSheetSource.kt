package com.hereliesaz.graffitixr.common.model

import kotlinx.serialization.Serializable

/**
 * One authored stencil sheet (a layer of a Graffux `.fux`). [uri] points at a project-owned PNG artifact, not at
 * another application's temporary share URI. No generated masks are needed on reload.
 */
@Serializable
data class StencilSheetSource(
    val name: String,
    val uri: String,
    val color: Long,
    val visible: Boolean = true,
    // This sheet's own adjustments, applied when the sheets are composited. The defaults change nothing, so
    // stencils saved before they existed load unchanged. Moving, scaling and rotating are never per sheet:
    // they belong to the whole design, so every sheet moves together.
    val opacity: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val colorBalanceR: Float = 1f,
    val colorBalanceG: Float = 1f,
    val colorBalanceB: Float = 1f,
    val inverted: Boolean = false,
)
