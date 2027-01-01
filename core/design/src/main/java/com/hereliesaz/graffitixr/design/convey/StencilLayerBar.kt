package com.hereliesaz.graffitixr.design.convey

import com.hereliesaz.graffitixr.design.components.turnedIfSquare
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.R
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveyChip
import compose.conveyance.tokens.ConveySize
import kotlin.math.pow

/**
 * An imported stencil's layers, as Stencil Artist's top bar shows them: "All", then one swatch per
 * sheet in paint order, filled with the sheet's own colour and numbered from 1. Scrolls sideways.
 *
 * [selected] is the sheet shown alone, or null for every visible sheet. Showing one alone never
 * changes what is saved or exported, but it does aim the adjustment controls and Invert at that
 * sheet, and those edits are saved.
 */
@Composable
fun StencilLayerBar(
    colors: List<Long>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // "All" is the first swatch: the same square, in the app's chip colours.
        val chips = GxrConvey.chipColors
        val all = stringResource(R.string.stencil_layer_all)
        Swatch(
            text = all,
            description = all,
            chosen = selected == null,
            fill = if (selected == null) chips.selected else chips.unselected,
            ink = if (selected == null) chips.onSelected else chips.onUnselected,
            help = HelpTopic.LAYER_ALL,
            onClick = { onSelect(null) },
        )
        colors.forEachIndexed { index, argb ->
            Swatch(
                text = "${index + 1}",
                description = stringResource(R.string.stencil_sheet_position, index + 1, colors.size),
                chosen = selected == index,
                fill = swatchColor(argb),
                ink = swatchNumberColor(argb),
                help = HelpTopic.LAYER_ONE,
                onClick = { onSelect(index) },
            )
        }
    }
}

/** One 48 dp square with an accent bar under it when chosen, so the choice reads on any sheet colour. */
@Composable
internal fun Swatch(
    text: String,
    description: String,
    chosen: Boolean,
    fill: Color,
    ink: Color,
    help: HelpTopic,
    onClick: () -> Unit,
) {
    Column(Modifier.helped(help), horizontalAlignment = Alignment.CenterHorizontally) {
        ConveyChip(
            label = {
                // The chip pads 16 dp each side of this, making a 48 dp square. A word wider than the
                // box ("All", "Lahat") draws into the padding rather than stretching the square.
                Box(
                    Modifier
                        .size(width = 16.dp, height = GxrConvey.ControlHeight - ConveySize.Small * 2)
                        .clearAndSetSemantics { contentDescription = description },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text,
                        color = ink,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.wrapContentWidth(unbounded = true),
                    )
                }
            },
            modifier = Modifier.turnedIfSquare(),
            selected = chosen,
            onClick = onClick,
            selectedColor = fill,
            selectedContentColor = ink,
            unselectedColor = fill,
            unselectedContentColor = ink,
            role = Role.RadioButton,
            // Gray, not black: a black sheet must still have an edge on the dark stage.
            outline = BorderStroke(GxrConvey.OutlineWidth, if (chosen) BrandColors.Accent else Color.Gray),
        )
        Box(
            Modifier
                .width(32.dp)
                .height(4.dp)
                .background(if (chosen) BrandColors.Accent else Color.Transparent),
        )
    }
}

/** A sheet's ARGB as an opaque colour. */
internal fun swatchColor(argb: Long): Color = Color((argb and 0xFFFFFFL or 0xFF000000L).toInt())

/** Black or white, whichever has the higher WCAG contrast against the sheet's colour. */
internal fun swatchNumberColor(argb: Long): Color {
    fun linear(shift: Int): Double {
        val c = ((argb shr shift) and 0xFF) / 255.0
        return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    val luminance = 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    return if ((luminance + 0.05) / 0.05 >= 1.05 / (luminance + 0.05)) Color.Black else Color.White
}
