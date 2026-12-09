package com.hereliesaz.graffitixr.design.convey

import kotlin.math.roundToInt

/**
 * Pure mapping between the Paint tray's scrub fields and the app's tone values. No Compose and no convey
 * imports, so it is unit-testable on the JVM.
 *
 * The tray speaks in whole numbers: Opacity 0..100, Light/Contrast/Color -100..100 (0 = unchanged). The app
 * stores (see `ModeAdjustment` and the adjustment knobs): opacity 0..1, brightness -1..1 (centre 0),
 * contrast 0..2 (centre 1), saturation 0..2 (centre 1).
 */
object PaintMapping {
    const val OPACITY_MIN = 0
    const val OPACITY_MAX = 100
    const val BIPOLAR_MIN = -100
    const val BIPOLAR_MAX = 100

    val OpacityRange: ClosedFloatingPointRange<Float> = OPACITY_MIN.toFloat()..OPACITY_MAX.toFloat()
    val BipolarRange: ClosedFloatingPointRange<Float> = BIPOLAR_MIN.toFloat()..BIPOLAR_MAX.toFloat()

    private fun Float.finiteOr(fallback: Float) = if (isFinite()) this else fallback

    /** Opacity 0..1 to 0..100. */
    fun opacityToUi(opacity: Float): Int =
        (opacity.finiteOr(1f).coerceIn(0f, 1f) * 100f).roundToInt()

    fun opacityFromUi(ui: Float): Float =
        ui.finiteOr(OPACITY_MAX.toFloat()).coerceIn(OpacityRange.start, OpacityRange.endInclusive) / 100f

    /** Brightness -1..1 to Light -100..100. */
    fun lightToUi(brightness: Float): Int =
        (brightness.finiteOr(0f).coerceIn(-1f, 1f) * 100f).roundToInt()

    fun lightFromUi(ui: Float): Float =
        ui.finiteOr(0f).coerceIn(BipolarRange.start, BipolarRange.endInclusive) / 100f

    /** Contrast 0..2 (centre 1) to -100..100 (centre 0). */
    fun contrastToUi(contrast: Float): Int =
        ((contrast.finiteOr(1f).coerceIn(0f, 2f) - 1f) * 100f).roundToInt()

    fun contrastFromUi(ui: Float): Float =
        1f + ui.finiteOr(0f).coerceIn(BipolarRange.start, BipolarRange.endInclusive) / 100f

    /** Saturation 0..2 (centre 1) to Color -100..100 (centre 0). */
    fun colorToUi(saturation: Float): Int =
        ((saturation.finiteOr(1f).coerceIn(0f, 2f) - 1f) * 100f).roundToInt()

    fun colorFromUi(ui: Float): Float =
        1f + ui.finiteOr(0f).coerceIn(BipolarRange.start, BipolarRange.endInclusive) / 100f
}
