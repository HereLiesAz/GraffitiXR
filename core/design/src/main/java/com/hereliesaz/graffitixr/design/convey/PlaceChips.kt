package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // A chip that cannot be used now (null) is not shown.
            points?.let { PlaceChip(Icons.Outlined.ScatterPlot, it, onPoints, Modifier.weight(1f)) }
            edges?.let { PlaceChip(Icons.Outlined.Timeline, it, onEdges, Modifier.weight(1f)) }
            mockup?.let { PlaceChip(Icons.Outlined.Image, it, onMockup, Modifier.weight(1f)) }
        }
        LockToWallButton(lockLabel, onLock, stateLine = lockStateLine)
    }
}

@Composable
private fun PlaceChip(icon: ImageVector, state: ChipState, onClick: () -> Unit, modifier: Modifier) {
    val colors = GxrConvey.chipColors
    val content = if (state.selected) colors.onSelected else colors.onUnselected
    ConveyChip(
        modifier = modifier,
        selected = state.selected,
        onClick = onClick,
        selectedColor = colors.selected,
        selectedContentColor = colors.onSelected,
        unselectedColor = colors.unselected,
        unselectedContentColor = colors.onUnselected,
        role = Role.Checkbox,
        label = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(24.dp))
                Text(
                    text = state.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Text(
                    text = state.stateLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = content,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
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
        modifier = modifier.fillMaxWidth().height(60.dp),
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
