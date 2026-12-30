package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap

/**
 * Which sheets are drawn: the one being viewed alone ([only], shown even if its switch is off), or,
 * when [only] is null or out of range, every visible sheet. Saved visibility is never changed.
 */
fun List<StencilSheetSource>.sheetsToShow(only: Int?): List<StencilSheetSource> =
    only?.let { getOrNull(it) }?.let { listOf(it) } ?: filter { it.visible }

/**
 * [design] as it is drawn on screen: the current step's highlight while Learning shows it, else the selected
 * sheet alone when one is chosen. Display only: the design itself is never changed.
 *
 * The highlight keeps the design's placement, transform and opacity. Its own colour adjustments are reset,
 * because they are already in the mask (which pixels belong to the step) and would recolour the highlight.
 */
fun EditorUiState.shown(design: Layer, steps: Boolean = true): Layer =
    stepLayer?.takeIf { steps }?.let {
        design.copy(
            bitmap = it, isInverted = false, brightness = 0f, contrast = 1f, saturation = 1f,
            colorBalanceR = 1f, colorBalanceG = 1f, colorBalanceB = 1f,
        )
    } ?: soloSheetBitmap?.takeIf { selectedStencilSheet != null }?.let { design.copy(bitmap = it) }
        ?: fullResBitmap(design)?.let { design.copy(bitmap = it) }
        ?: design

/** The full-resolution rendering of the very pixels [design] holds, if there is one; never a stale one. */
fun EditorUiState.fullResBitmap(design: Layer): Bitmap? =
    detailBitmap?.takeIf { design.bitmap != null && detailOf === design.bitmap }
