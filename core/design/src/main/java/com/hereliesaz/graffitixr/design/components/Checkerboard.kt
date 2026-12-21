package com.hereliesaz.graffitixr.design.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The two greys of the canvas checkerboard (a transparency-style pattern). */
val CheckerLight = Color(0xFFA0A0A0)
val CheckerDark = Color(0xFF6E6E6E)

/**
 * Paints a grey checkerboard behind the content: squares of [cell], alternating [light] and [dark], starting
 * with light at the top left. Used for the checkerboard canvas background and its Settings swatch.
 */
fun Modifier.checkerboard(
    cell: Dp = 16.dp,
    light: Color = CheckerLight,
    dark: Color = CheckerDark,
): Modifier = drawBehind {
    val c = cell.toPx().coerceAtLeast(1f)
    drawRect(light, size = size)
    var row = 0
    var y = 0f
    while (y < size.height) {
        var col = 0
        var x = 0f
        while (x < size.width) {
            if ((row + col) % 2 == 1) {
                drawRect(
                    dark,
                    topLeft = Offset(x, y),
                    size = Size(minOf(c, size.width - x), minOf(c, size.height - y)),
                )
            }
            x += c
            col++
        }
        y += c
        row++
    }
}
