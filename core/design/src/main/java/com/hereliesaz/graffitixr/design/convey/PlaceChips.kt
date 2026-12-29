package com.hereliesaz.graffitixr.design.convey

import com.hereliesaz.graffitixr.design.help.HelpTopic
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
import com.hereliesaz.graffitixr.design.components.GxrChip
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveyChip

/** What a Place chip reports: its [label], a short mono [stateLine] (e.g. a count), and whether it is on. */
data class ChipState(val label: String, val stateLine: String, val selected: Boolean = false)

/**
 * Points, Edges and Mockup as three chips (icon, label, mono state line). Each chip reports its own state;
 * none explains itself. Locking is the Paint tab, not a button here.
 */
@Composable
fun PlaceChips(
    points: ChipState?,
    edges: ChipState?,
    mockup: ChipState?,
    onPoints: () -> Unit,
    onEdges: () -> Unit,
    onMockup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // A chip that cannot be used now (null) is not shown.
            points?.let { PlaceChip(Icons.Outlined.ScatterPlot, it, onPoints, HelpTopic.DOODLE) }
            edges?.let { PlaceChip(Icons.Outlined.Timeline, it, onEdges, HelpTopic.EDGES) }
            mockup?.let { PlaceChip(Icons.Outlined.Image, it, onMockup, HelpTopic.MOCKUP) }
        }
    }
}

@Composable
private fun PlaceChip(icon: ImageVector, state: ChipState, onClick: () -> Unit, help: HelpTopic) {
    val colors = GxrConvey.chipColors
    val content = if (state.selected) colors.onSelected else colors.onUnselected
    GxrChip(onClick = onClick, help = help, selected = state.selected, role = Role.Checkbox) {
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
    }
}
