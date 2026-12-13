package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveyChip

/**
 * The app's one chip: a [ConveyChip] in the app's colours, with the accent outline convey draws on the
 * visible chip (`outline`, convey 0.8.10), inside its own 48 dp touch-target box. Used as convey designed it:
 * nothing is resized or worked around from outside.
 */
@Composable
fun GxrChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    role: Role = Role.Button,
    label: @Composable () -> Unit,
) {
    val colors = GxrConvey.chipColors
    ConveyChip(
        label = label,
        modifier = modifier,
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
