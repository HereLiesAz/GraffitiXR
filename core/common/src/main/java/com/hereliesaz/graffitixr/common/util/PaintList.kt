package com.hereliesaz.graffitixr.common.util

import java.util.Locale
import kotlin.math.ceil

/**
 * Learning's paint list: how much paint a coat takes on a picture of a known size, for one layer. The
 * coverage is an assumption shown with the list; rough walls and thin paint take more. Amounts round up.
 */
object PaintList {
    const val SQUARE_METRES_PER_LITRE = 10.0
    const val SQUARE_FEET_PER_GALLON = 400.0
    private const val SQUARE_FEET_PER_SQUARE_METRE = 10.7639104
    private const val FLUID_OUNCES_PER_GALLON = 128.0
    private const val FLUID_OUNCES_PER_QUART = 32.0

    /** Litres, or US gallons when [imperial], for [share] of a [widthMeters] x [heightMeters] picture. */
    fun volume(share: Float, widthMeters: Float, heightMeters: Float, imperial: Boolean): Double {
        val area = share.toDouble() * widthMeters * heightMeters
        return if (imperial) area * SQUARE_FEET_PER_SQUARE_METRE / SQUARE_FEET_PER_GALLON
        else area / SQUARE_METRES_PER_LITRE
    }

    /** A [volume] to shop by: mL or L; fl oz, qt or gal. */
    fun format(volume: Double, imperial: Boolean, locale: Locale = Locale.getDefault()): String {
        // The slack keeps a float's noise from rounding a whole amount up a step.
        fun up(v: Double, step: Double) = ceil(v / step - 1e-4) * step
        if (imperial) {
            val ounces = volume * FLUID_OUNCES_PER_GALLON
            return when {
                ounces <= FLUID_OUNCES_PER_QUART -> "%.0f fl oz".format(locale, up(ounces, 1.0))
                volume <= 1.0 -> "%.1f qt".format(locale, up(ounces / FLUID_OUNCES_PER_QUART, 0.1))
                else -> "%.1f gal".format(locale, up(volume, 0.1))
            }
        }
        val millilitres = up(volume * 1000, 10.0)
        return if (millilitres < 1000) "%.0f mL".format(locale, millilitres)
        else "%.1f L".format(locale, up(volume, 0.1))
    }
}
