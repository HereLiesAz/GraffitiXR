package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import com.hereliesaz.graffitixr.design.convey.gxrOutline
import compose.conveyance.foundation.ConveyChip

/**
 * The app's one chip: a [ConveyChip] in the app's colours with its accent outline.
 *
 * convey draws a chip at its natural size inside a touch-target box of 48 dp or more, and a modifier lands on
 * the box, not on the chip, so an outline or a size set from outside rings the box while the fill sits smaller
 * inside it. So the box is made no bigger than the chip (`minTouchTarget` off) and the chip's own height is
 * set from inside, on its label, which keeps the outline on the visible edge and the chip a real touch size.
 * Do not size a [GxrChip] from outside with `fillMaxWidth` or `heightIn`: it will not follow.
 */
@Composable
fun GxrChip(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    role: Role = Role.Button,
    minHeight: Dp = 28.dp,
    label: @Composable () -> Unit,
) {
    val colors = GxrConvey.chipColors
    ConveyChip(
        label = { Box(Modifier.heightIn(min = minHeight), contentAlignment = Alignment.Center) { label() } },
        modifier = modifier.gxrOutline(),
        selected = selected,
        onClick = onClick,
        selectedColor = colors.selected,
        selectedContentColor = colors.onSelected,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = role,
        minTouchTarget = Dp.Unspecified,
    )
}
