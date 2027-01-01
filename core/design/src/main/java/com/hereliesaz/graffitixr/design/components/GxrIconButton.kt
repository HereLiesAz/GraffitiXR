package com.hereliesaz.graffitixr.design.components

import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import com.hereliesaz.graffitixr.design.convey.GxrConvey

/**
 * The app's one icon-only button: a [GxrChip] holding an icon, so it keeps the outlined box and shares the
 * one control height ([GxrConvey.ControlHeight]) with every text chip. The icon takes the chip's content
 * colour (on-selected when [selected], on-unselected otherwise) unless [tint] is given. A [Role.Switch]
 * is announced as a toggle.
 */
@Composable
fun GxrIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    help: HelpTopic,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    role: Role = Role.Button,
    tint: Color? = null,
) {
    val colors = GxrConvey.chipColors
    GxrChip(onClick = onClick, help = help, modifier = modifier, selected = selected, role = role, square = true) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: if (selected) colors.onSelected else colors.onUnselected,
        )
    }
}
