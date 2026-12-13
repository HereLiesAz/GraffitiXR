package com.hereliesaz.graffitixr.design.components

import com.hereliesaz.graffitixr.design.convey.gxrOutline
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import compose.conveyance.foundation.ConveyChip

/** Visual weight of a [GxrButton]: one primary per screen, the rest secondary. */
enum class GxrButtonKind { Primary, Secondary }

/**
 * The app's one button. Convey has no button, so this is a [ConveyChip] pressed once: accent fill for
 * primary, raised ink for secondary, 44dp minimum height, the same chip the stage chrome uses.
 */
@Composable
fun GxrButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: GxrButtonKind = GxrButtonKind.Secondary,
    enabled: Boolean = true,
) {
    val colors = GxrConvey.chipColors
    val primary = kind == GxrButtonKind.Primary
    ConveyChip(
        modifier = modifier.heightIn(min = 44.dp).gxrOutline(),
        selected = primary,
        onClick = if (enabled) onClick else ({}),
        selectedColor = colors.selected,
        selectedContentColor = colors.onSelected,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = Role.Button,
        label = {
            Text(
                text,
                color = if (!enabled) colors.onUnselected.copy(alpha = 0.5f) else if (primary) colors.onSelected else colors.onUnselected,
                style = MaterialTheme.typography.labelLarge,
            )
        },
    )
}
