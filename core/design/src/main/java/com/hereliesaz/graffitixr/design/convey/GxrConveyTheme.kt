package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compose.conveyance.ConveyPalette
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
     * The app's own colours for every convey surface (convey 0.8.9's `ConveyPalette`): black ground, white text,
     * hot pink accent and danger, cyan for working, neon green for ok. Without it convey draws its Material
     * purple-grey baseline, and a lavender sheet.
     */
    val Palette: ConveyPalette = ConveyPalette.Default.copy(
        primary = BrandColors.Accent, onPrimary = BrandColors.Ink,
        primaryContainer = BrandColors.Accent, onPrimaryContainer = BrandColors.Ink,
        secondary = BrandColors.Guide, onSecondary = BrandColors.Ink,
        secondaryContainer = BrandColors.Raised, onSecondaryContainer = BrandColors.Bone,
        tertiary = BrandColors.Ok, onTertiary = BrandColors.Ink,
        tertiaryContainer = BrandColors.Raised, onTertiaryContainer = BrandColors.Bone,
        error = BrandColors.Accent, onError = BrandColors.Ink,
        errorContainer = BrandColors.Accent, onErrorContainer = BrandColors.Ink,
        warning = BrandColors.Guide, onWarning = BrandColors.Ink,
        warningContainer = BrandColors.Raised, onWarningContainer = BrandColors.Bone,
        success = BrandColors.Ok, onSuccess = BrandColors.Ink,
        successContainer = BrandColors.Raised, onSuccessContainer = BrandColors.Bone,
        surface = BrandColors.Ink, surfaceDim = BrandColors.Ink, surfaceBright = BrandColors.Raised,
        onSurface = BrandColors.Bone, surfaceVariant = BrandColors.Raised, onSurfaceVariant = BrandColors.Mute,
        surfaceContainerLowest = BrandColors.Ink, surfaceContainerLow = BrandColors.Ink,
        surfaceContainer = BrandColors.Panel, surfaceContainerHigh = BrandColors.Raised,
        surfaceContainerHighest = BrandColors.Raised,
        outline = BrandColors.Accent, outlineVariant = BrandColors.Line,
        inverseSurface = BrandColors.Panel, inverseOnSurface = BrandColors.Bone, inversePrimary = BrandColors.Accent,
        scrim = BrandColors.Ink,
    )

    /**
 * convey 0.8.8 added a Rectangle shape set (Pill, Soft, Organic, Rectangle). The app uses it, with a hot-pink
 * outline (see [gxrOutline]) to carry the old outlined-button look.
 */
    val Style: ConveyStyle = ConveyStyle(
        tone = ConveyTone.Accent(BrandColors.Accent, BrandColors.Ink),
        shape = ConveyShapeSet.Rectangle,
        palette = Palette,
        // The app's own typeface for every convey element (convey 0.8.10's ConveyStyle.fontFamily).
        fontFamily = com.hereliesaz.graffitixr.design.theme.BlackoutFontFamily,
    )

    /** The outline every chip and card wears: the former UI's rectangle-with-an-outline, in the accent. */
    val OutlineWidth = 1.5.dp

    /** The one height of every text control (chip, button, stage switch). Icon buttons have no box. */
    val ControlHeight = 44.dp
    /** The same controls on the Paint and frozen bars, worked with a gloved or painted thumb. */
    val GloveControlHeight = 56.dp
    val ControlShape = ConveyShapeSet.Rectangle.control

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

/** The height controls are drawn at: [GxrConvey.ControlHeight], or the glove height while painting. */
val LocalControlHeight = androidx.compose.runtime.staticCompositionLocalOf { GxrConvey.ControlHeight }
