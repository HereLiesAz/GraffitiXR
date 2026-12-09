package com.hereliesaz.graffitixr.design.convey

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.ConveyStyle
import compose.conveyance.ConveySystem
import compose.conveyance.ConveyTone
import compose.conveyance.foundation.ConveyScrubColors

/**
 * Wraps [content] in convey's [ConveySystem] with the brand accent as the tone.
 *
 * ConveySystem is a contract (grammar, style, registries), not a theme: it does not recolour chips,
 * switches or scrub fields that were given their own colours. Pass [GxrConvey.scrubColors],
 * [GxrConvey.chipColors] and [GxrConvey.switchColors] to those components explicitly.
 */
@Composable
fun GxrConveyTheme(content: @Composable () -> Unit) {
    ConveySystem(style = GxrConvey.Style, content = content)
}

/** Colours for `ConveyChip` (its four colour parameters). */
data class GxrChipColors(
    val selected: Color,
    val onSelected: Color,
    val unselected: Color,
    val onUnselected: Color,
)

/** Colours for `ConveySwitch` (its four colour parameters). */
data class GxrSwitchColors(
    val checkedTrack: Color,
    val checkedThumb: Color,
    val uncheckedTrack: Color,
    val uncheckedThumb: Color,
)

object GxrConvey {
    val Style: ConveyStyle = ConveyStyle(tone = ConveyTone.Accent(BrandColors.Accent, BrandColors.Ink))

    /** Bone number on a raised ink disc, accent outline, dot and line. */
    fun scrubColors(): ConveyScrubColors = ConveyScrubColors(
        text = BrandColors.Bone,
        fill = BrandColors.Raised,
        outline = BrandColors.Accent,
        showFill = true,
        showOutline = true,
    )

    val chipColors = GxrChipColors(
        selected = BrandColors.Accent,
        onSelected = BrandColors.Ink,
        unselected = BrandColors.Raised,
        onUnselected = BrandColors.Bone,
    )

    val switchColors = GxrSwitchColors(
        checkedTrack = BrandColors.Accent,
        checkedThumb = BrandColors.Ink,
        uncheckedTrack = BrandColors.Line,
        uncheckedThumb = BrandColors.Mute,
    )
}
