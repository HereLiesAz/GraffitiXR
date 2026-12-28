package com.hereliesaz.graffitixr.common.model

/**
 * Which sheets are drawn: the one being viewed alone ([only], shown even if its switch is off), or,
 * when [only] is null or out of range, every visible sheet. Saved visibility is never changed.
 */
fun List<StencilSheetSource>.sheetsToShow(only: Int?): List<StencilSheetSource> =
    only?.let { getOrNull(it) }?.let { listOf(it) } ?: filter { it.visible }

/** [design] as it is drawn on screen: the selected sheet alone when one is chosen. */
fun EditorUiState.shown(design: Layer): Layer =
    soloSheetBitmap?.takeIf { selectedStencilSheet != null }?.let { design.copy(bitmap = it) } ?: design
