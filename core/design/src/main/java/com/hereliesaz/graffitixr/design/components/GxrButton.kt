package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.BrandColors

/** Visual weight of a [GxrButton]: one primary per screen, the rest secondary. */
enum class GxrButtonKind { Primary, Secondary }

/**
 * The app's one button, matching the stage chrome's pills: 44dp minimum height, fully rounded,
 * accent fill for primary, raised ink with a hairline for secondary. Replaces AzButton outside the
 * AzNavRail-specific surfaces so every screen shares one shape, colour and type.
 */
@Composable
fun GxrButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: GxrButtonKind = GxrButtonKind.Secondary,
    enabled: Boolean = true,
) {
    val primary = kind == GxrButtonKind.Primary
    val bg = if (primary) BrandColors.Accent else BrandColors.Raised
    val fg = if (primary) BrandColors.Ink else BrandColors.Bone
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(bg)
            .then(if (primary) Modifier else Modifier.border(BorderStroke(1.dp, BrandColors.Line), CircleShape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (enabled) fg else BrandColors.Mute,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }
}
