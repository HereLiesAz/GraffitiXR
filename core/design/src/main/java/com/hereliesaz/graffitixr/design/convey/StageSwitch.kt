package com.hereliesaz.graffitixr.design.convey

import com.hereliesaz.graffitixr.design.components.turned
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.border
import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.common.model.Stage
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.foundation.ConveySegmentedControl
import compose.conveyance.foundation.ConveyState

/** Localised words for the three stages, supplied by the caller. */
data class StageLabels(val picture: String, val place: String, val paint: String) {
    fun of(stage: Stage): String = when (stage) {
        Stage.PICTURE -> picture
        Stage.PLACE -> place
        Stage.PAINT -> paint
    }
}

/**
 * Picture / Place / Paint in a glass pill: [LocalControlHeight] tall, inner buttons 8dp less. A stage that cannot be entered
 * ([enabled] false) is not shown; the selected stage always is. [onRefuse] is kept for callers and unused.
 * [state] is the control's convey state (caller-owned), e.g. Blocked/Refused while explaining a refusal.
 */
@Composable
fun StageSwitch(
    selected: Stage,
    enabled: (Stage) -> Boolean,
    onSelect: (Stage) -> Unit,
    labels: StageLabels,
    modifier: Modifier = Modifier,
    state: ConveyState = ConveyState.Rest,
    onRefuse: (Stage) -> Unit = {},
) {
    Box(
        modifier = modifier
            .heightIn(min = LocalControlHeight.current)
            .background(BrandColors.Glass)
            .border(1.5.dp, BrandColors.Accent)
            .padding(StageSwitchInset),
        contentAlignment = Alignment.Center,
    ) {
        ConveySegmentedControl(
            // A stage that cannot be entered now is not shown at all.
            options = Stage.entries.filter { enabled(it) || it == selected },
            selected = selected,
            onSelect = onSelect,
            state = state,
        ) { stage, isSelected ->
            Box(
                modifier = Modifier
                    .helped(stage.help)
                    .heightIn(min = LocalControlHeight.current - StageSwitchInset * 2)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labels.of(stage),
                    modifier = Modifier.turned(),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) BrandColors.Ink else BrandColors.Bone,
                )
            }
        }
    }
}

private val Stage.help: HelpTopic
    get() = when (this) {
        Stage.PICTURE -> HelpTopic.TAB_PICTURE
        Stage.PLACE -> HelpTopic.TAB_PLACE
        Stage.PAINT -> HelpTopic.TAB_PAINT
    }

private val StageSwitchInset = 4.dp
