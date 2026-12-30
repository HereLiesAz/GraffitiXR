// FILE: core/design/src/main/java/com/hereliesaz/graffitixr/design/convey/StepBar.kt
package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.R
import com.hereliesaz.graffitixr.design.components.GxrChip
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.theme.HudPillShape
import com.hereliesaz.graffitixr.design.theme.HudScrim

/** What [StepBar] can be asked to do. */
class StepBarActions(
    val onSelect: (Int) -> Unit,
    val onDone: () -> Unit,
    val onBack: () -> Unit,
    val onTones: (Int) -> Unit,
    val onCoverUnder: (Boolean) -> Unit,
)

/**
 * Steps: a numbered swatch per coat in its own tone or sheet colour, then one for the whole picture, and
 * under them Back, Done, the step count, the number of tones and Cover under. What has nothing to do on
 * the current step is hidden.
 *
 * [current] runs from 0 to `swatches.size`, the last being the whole picture. [tones] is the number asked
 * for, or null when the coats are imported sheets.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StepBar(
    swatches: List<Long>,
    current: Int,
    done: Set<Int>,
    tones: Int?,
    toneRange: IntRange,
    coverUnder: Boolean,
    actions: StepBarActions,
    modifier: Modifier = Modifier,
) {
    val coats = swatches.size
    val whole = current >= coats
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            swatches.forEachIndexed { index, argb ->
                val name = stringResource(R.string.steps_count, index + 1, coats + 1)
                Swatch(
                    // A painted coat shows a tick in place of its number; its place in the row still says which.
                    text = if (index in done) "✓" else "${index + 1}",
                    description = if (index in done) "$name, ${stringResource(R.string.done_button)}" else name,
                    chosen = current == index,
                    fill = swatchColor(argb),
                    ink = swatchNumberColor(argb),
                    help = HelpTopic.STEP_PICK,
                    onClick = { actions.onSelect(index) },
                )
            }
            val all = stringResource(R.string.stencil_layer_all)
            val chips = GxrConvey.chipColors
            Swatch(
                text = all,
                description = all,
                chosen = whole,
                fill = if (whole) chips.selected else chips.unselected,
                ink = if (whole) chips.onSelected else chips.onUnselected,
                help = HelpTopic.STEP_WHOLE,
                onClick = { actions.onSelect(coats) },
            )
        }
        FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (current > 0) Chip(stringResource(R.string.steps_back), HelpTopic.STEP_BACK) { actions.onBack() }
            Text(
                text = stringResource(R.string.steps_count, current.coerceAtMost(coats) + 1, coats + 1),
                color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .background(HudScrim, HudPillShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            if (!whole) {
                Chip(stringResource(R.string.done_button), HelpTopic.STEP_DONE) { actions.onDone() }
                Chip(
                    stringResource(R.string.steps_cover),
                    HelpTopic.STEP_COVER,
                    selected = coverUnder,
                    role = Role.Switch,
                ) { actions.onCoverUnder(!coverUnder) }
            }
            if (tones != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (tones > toneRange.first) {
                        Chip("−", HelpTopic.STEP_FEWER, description = stringResource(R.string.steps_fewer)) {
                            actions.onTones(tones - 1)
                        }
                    }
                    Text(
                        text = stringResource(R.string.steps_tones, tones),
                        color = androidx.compose.ui.graphics.Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.background(HudScrim, HudPillShape).padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    if (tones < toneRange.last) {
                        Chip("+", HelpTopic.STEP_MORE, description = stringResource(R.string.steps_more)) {
                            actions.onTones(tones + 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(
    text: String,
    help: HelpTopic,
    selected: Boolean = false,
    role: Role = Role.Button,
    description: String? = null,
    onClick: () -> Unit,
) {
    val colors = GxrConvey.chipColors
    GxrChip(
        onClick = onClick,
        help = help,
        selected = selected,
        role = role,
        modifier = if (description == null) Modifier else Modifier.semantics { contentDescription = description },
    ) {
        Text(text, color = if (selected) colors.onSelected else colors.onUnselected)
    }
}
