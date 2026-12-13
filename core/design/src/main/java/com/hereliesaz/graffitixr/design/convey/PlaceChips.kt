package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ScatterPlot
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveyChip

/** What a Place chip reports: its [label], a short mono [stateLine] (e.g. a count), and whether it is on. */
data class ChipState(val label: String, val stateLine: String, val selected: Boolean = false)

/**
 * Points, Edges and Mockup as three equal chips (icon, label, mono state line), then the Lock to wall
 * button. Each chip reports its own state; none explains itself.
 */
@Composable
fun PlaceChips(
    points: ChipState?,
    edges: ChipState?,
    mockup: ChipState?,
    onPoints: () -> Unit,
    onEdges: () -> Unit,
    onMockup: () -> Unit,
    lockLabel: String,
    onLock: () -> Unit,
    modifier: Modifier = Modifier,
    lockStateLine: String? = null,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // A chip that cannot be used now (null) is not shown.
            points?.let { PlaceChip(Icons.Outlined.ScatterPlot, it, onPoints, Modifier) }
            edges?.let { PlaceChip(Icons.Outlined.Timeline, it, onEdges, Modifier) }
            mockup?.let { PlaceChip(Icons.Outlined.Image, it, onMockup, Modifier) }
        }
        LockToWallButton(lockLabel, onLock, stateLine = lockStateLine)
    }
}

@Composable
private fun PlaceChip(icon: ImageVector, state: ChipState, onClick: () -> Unit, modifier: Modifier) {
    val colors = GxrConvey.chipColors
    val content = if (state.selected) colors.onSelected else colors.onUnselected
    ConveyChip(
        modifier = modifier.heightIn(min = 40.dp).gxrOutline(),
        selected = state.selected,
        onClick = onClick,
        selectedColor = colors.selected,
        selectedContentColor = colors.onSelected,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = Role.Checkbox,
        label = {
            // One line: icon, label, and the mono state beside it. A chip is a toggle, not a panel.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
                Text(
                    text = state.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp),
                )
                Text(
                    text = state.stateLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = content,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        },
    )
}

/** The Heroic act of the Place stage: 60dp, accent fill, ink text, as a selected [ConveyChip]. */
@Composable
fun LockToWallButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stateLine: String? = null,
) {
    val colors = GxrConvey.chipColors
    ConveyChip(
        modifier = modifier.heightIn(min = 44.dp).gxrOutline(),
        selected = true,
        onClick = onClick,
        selectedColor = colors.selected,
        selectedContentColor = colors.onSelected,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = Role.Button,
        label = {
            Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, contentDescription = null, tint = colors.onSelected, modifier = Modifier.size(22.dp))
                Column(Modifier.padding(start = 10.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium, color = colors.onSelected)
                    if (stateLine != null) {
                        Text(
                            stateLine,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = colors.onSelected,
                        )
                    }
                }
            }
        },
    )
}
