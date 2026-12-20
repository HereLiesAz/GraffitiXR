package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.BrandColors

/**
 * The app's one icon-only button: no box, no fill, no outline. A 48 dp touch target holding the icon,
 * tinted Mute when off and the accent when [selected]. A [Role.Switch] shows its on state by tint alone
 * (and to a screen reader as a toggle). Text buttons stay [GxrChip]s; an icon needs no box.
 */
@Composable
fun GxrIconButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    role: Role = Role.Button,
    tint: androidx.compose.ui.graphics.Color? = null,
) {
    val color = tint ?: if (selected) BrandColors.Accent else BrandColors.Mute
    val press = if (role == Role.Switch) {
        Modifier.toggleable(value = selected, role = role, onValueChange = { onClick() })
    } else {
        Modifier.clickable(role = role, onClick = onClick)
    }
    Box(modifier = modifier.size(GxrIconButtonTarget).then(press), contentAlignment = Alignment.Center) {
        Icon(imageVector = icon, contentDescription = contentDescription, tint = color)
    }
}

/** Touch target of an icon button. */
val GxrIconButtonTarget = 48.dp
