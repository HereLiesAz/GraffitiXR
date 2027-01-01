package com.hereliesaz.graffitixr.design.components

import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.convey.LocalControlHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveyChip
import compose.conveyance.tokens.ConveySize

/**
 * The app's one chip: a [ConveyChip] in the app's colours, with the accent outline convey draws on the
 * visible chip (`outline`, convey 0.8.10), inside its own 48 dp touch-target box. Used as convey designed it:
 * nothing is resized or worked around from outside.
 */
@Composable
fun GxrChip(
    onClick: () -> Unit,
    /** Required: what "?" says about this control. */
    help: HelpTopic,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    role: Role = Role.Button,
    /** An icon button: as wide as it is tall, so it can turn in place when the phone is held sideways. */
    square: Boolean = false,
    label: @Composable () -> Unit,
) {
    val colors = GxrConvey.chipColors
    val height = LocalControlHeight.current
    ConveyChip(
        // ConveyChip draws at its label's natural height, so the label's text style set the chip's height.
        // The label carries the one shared height instead: a fixed minimum, content centred, one text style.
        label = {
            val side = maxOf(SquareSide, height)
            Box(
                if (square) {
                    Modifier.size(width = side - SidePadding * 2, height = side - ConveySize.Small * 2)
                } else {
                    // Taller controls (a gloved thumb while painting) are widened too.
                    Modifier.heightIn(min = height - ConveySize.Small * 2)
                        .widthIn(min = if (height > GxrConvey.ControlHeight) height - ConveySize.Small * 2 else 0.dp)
                },
                contentAlignment = Alignment.Center,
            ) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge, label)
            }
        },
        modifier = modifier.turnedIfSquare().helped(help),
        selected = selected,
        onClick = onClick,
        selectedColor = colors.selected,
        selectedContentColor = colors.onSelected,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = role,
        outline = BorderStroke(GxrConvey.OutlineWidth, BrandColors.Accent),
    )
}

/** What [ConveyChip] pads each side of its label. */
private val SidePadding = 16.dp

/** The smallest square a 24 dp icon fits once the chip has padded it. */
private val SquareSide = 56.dp
