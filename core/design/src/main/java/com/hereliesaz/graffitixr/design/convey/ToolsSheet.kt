package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.BrandColors

/** One tile: [label], a mono [stateLine] reporting its own state, and what a press does. */
data class ToolTile(
    val icon: ImageVector,
    val label: String,
    val stateLine: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
)

/** Default icons for the four fixed tiles, so callers only supply words and callbacks. */
object ToolIcons {
    val ArMural: ImageVector get() = Icons.Outlined.ViewInAr
    val Trace: ImageVector get() = Icons.Outlined.Gesture
    val Projects: ImageVector get() = Icons.Outlined.FolderOpen
    val Settings: ImageVector get() = Icons.Outlined.Settings
}

/**
 * The tools sheet: a 2x2 grid (AR mural, Trace, Projects, Settings), then any [extraTiles]
 * (Link, Export, ...) in rows of two. Set [ToolTile.selected] on the tile of the active mode.
 */
@Composable
fun ToolsSheet(
    arMural: ToolTile,
    trace: ToolTile,
    projects: ToolTile,
    settings: ToolTile,
    modifier: Modifier = Modifier,
    extraTiles: List<ToolTile> = emptyList(),
) {
    val tiles = listOf(arMural, trace, projects, settings) + extraTiles
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        tiles.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { Tile(it, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tile(tile: ToolTile, modifier: Modifier) {
    val bg = if (tile.selected) BrandColors.Accent else BrandColors.Raised
    val fg = if (tile.selected) BrandColors.Ink else BrandColors.Bone
    Column(
        modifier = modifier
            .heightIn(min = 96.dp)
            .background(bg)
            .border(1.5.dp, BrandColors.Accent)
            .clickable(role = Role.Button, onClick = tile.onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(tile.icon, contentDescription = null, tint = fg, modifier = Modifier.size(28.dp))
        Text(tile.label, style = MaterialTheme.typography.titleSmall, color = fg)
        Text(
            tile.stateLine,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = if (tile.selected) BrandColors.Ink else BrandColors.Mute,
            maxLines = 1,
        )
    }
}
