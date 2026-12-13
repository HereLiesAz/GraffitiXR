package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveyYield
import compose.conveyance.foundation.conveyYield

/**
 * Progress, the convey way: a bar that fills in place ([ConveyYield]) in the accent, inside an accent
 * outline, replacing the Material progress indicators. [progress] is 0..1, or null when how long it
 * will take is not known (the bar then breathes). Under reduced motion convey rests it on a steady tint.
 */
@Composable
fun GxrYieldBar(
    progress: Float?,
    modifier: Modifier = Modifier,
    width: Dp = 150.dp,
    height: Dp = 8.dp,
) {
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .border(1.dp, BrandColors.Accent)
            .conveyYield(
                yield = if (progress != null) ConveyYield.Determinate(progress.coerceIn(0f, 1f)) else ConveyYield.Indeterminate(),
                fillColor = BrandColors.Accent,
            ),
    )
}
