package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compose.conveyance.ConveyShapeSet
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
    /**
 * convey offers no rectangle: its shape sets are Pill, Soft and Organic. Soft is the squarest, so that is
 * what the app uses, with a hot-pink outline (see [gxrOutline]) to carry the old outlined-button look.
 */
    val Style: ConveyStyle = ConveyStyle(
        tone = ConveyTone.Accent(BrandColors.Accent, BrandColors.Ink),
        shape = ConveyShapeSet.Soft,
    )

    /** The outline every chip and card wears: the former UI's rectangle-with-an-outline, in the accent. */
    val OutlineWidth = 1.5.dp
    val ControlShape = ConveyShapeSet.Soft.control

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
        unselected = BrandColors.Ink,
        onUnselected = BrandColors.Bone,
    )

    val switchColors = GxrSwitchColors(
        checkedTrack = BrandColors.Accent,
        checkedThumb = BrandColors.Ink,
        uncheckedTrack = BrandColors.Line,
        uncheckedThumb = BrandColors.Mute,
    )
}

/** Outlines a convey chip or card in the accent, in the same shape convey draws it. */
fun Modifier.gxrOutline(): Modifier =
    border(GxrConvey.OutlineWidth, BrandColors.Accent, GxrConvey.ControlShape)
