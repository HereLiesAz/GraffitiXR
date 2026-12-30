package com.hereliesaz.graffitixr.feature.editor

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.common.model.Op
import com.hereliesaz.graffitixr.common.model.StepLink
import com.hereliesaz.graffitixr.common.model.stepPictureKey

/**
 * This stored project with a co-op guest's [op] written into it, for an edit that cannot be shown yet
 * (Freeze). The same fields the live path saves; an op a guest cannot send changes nothing.
 * [standalone] picks the AR slot, as in [EditorViewModel.applyGuestOp].
 */
internal fun GraffitiProject.withGuestEdit(op: Op, standalone: Boolean): GraffitiProject = when (op) {
    is Op.ModeTransform -> when {
        op.mode == EditorMode.AR.name && standalone -> copy(
            sphereSlamModeAdjustment = op.adjustment,
            sphereSlamPlacementAnchorGeneration =
                if (sphereSlamReferenceUri != null) sphereSlamAnchorGeneration
                else sphereSlamPlacementAnchorGeneration,
        )
        else -> copy(modeAdjustments = modeAdjustments + (op.mode to op.adjustment))
    }
    is Op.DesignTransform ->
        if (op.matrix.size < 6) this
        else copy(design = design?.toLayer()?.copy(
            scale = op.matrix[0],
            offset = androidx.compose.ui.geometry.Offset(op.matrix[1], op.matrix[2]),
            rotationX = op.matrix[3], rotationY = op.matrix[4], rotationZ = op.matrix[5],
        )?.toOverlayLayer())
    is Op.DesignProps -> copy(design = design?.toLayer()?.let {
        val p = op.props
        it.copy(
            isVisible = p.isVisible, opacity = p.opacity, brightness = p.brightness,
            contrast = p.contrast, saturation = p.saturation, colorBalanceR = p.colorBalanceR,
            colorBalanceG = p.colorBalanceG, colorBalanceB = p.colorBalanceB,
            isImageLocked = p.isImageLocked, isInverted = p.isInverted, blendMode = p.blendMode,
        )
    }?.toOverlayLayer())
    is Op.WallWidth -> copy(wallWidthMeters = op.meters)
    is Op.SurfaceOutline -> copy(
        surfaceOutline = op.points,
        surfaceOutlineEarthFrame = emptyList(),
        surfaceOutlineCloudAnchorId = null,
        surfaceOutlineCloudHostedAtMillis = 0L,
        surfaceOutlineCloudTtlDays = 0,
    )
    is Op.StepShare ->
        if (!StepLink.plausible(op)) this
        else copy(stepPlan = StepLink.plan(op, design?.toLayer()?.let(::stepPictureKey) ?: stepPlan?.picture.orEmpty()))
    else -> this
}
