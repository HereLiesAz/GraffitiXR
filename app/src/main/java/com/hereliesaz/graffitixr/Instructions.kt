package com.hereliesaz.graffitixr

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.hereliesaz.graffitixr.common.model.Stage
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.components.GxrDialogText
import com.hereliesaz.graffitixr.design.components.GxrPopup
import com.hereliesaz.graffitixr.design.help.HelpTopic
import kotlinx.coroutines.delay

/** completedTutorials keys. Reset tutorials clears them, so each instruction plays again. */
internal const val PRACTICE_RESULT_KEY = "first_run_result"
internal const val RECAPTURE_KEY = "recapture_explainer"

/** The one-time instructions tied to a stage, in the order they are shown when several are due. */
internal enum class Instruction(
    val key: String,
    @StringRes val title: Int,
    @StringRes val text: Int,
) {
    STEPS("hint_steps", DesignR.string.steps_button, DesignR.string.hint_steps),
    PLACE("hint_place", DesignR.string.stage_place, DesignR.string.hint_place),
    PAINT("hint_paint", DesignR.string.stage_paint, DesignR.string.hint_paint),
    COVER_DOODLES("hint_cover_doodles", DesignR.string.stage_paint, DesignR.string.hint_cover_doodles),
}

/** The one instruction due now, or null. [busy]: something else owns the screen, so none is. */
internal fun nextInstruction(
    stage: Stage?,
    hasPicture: Boolean,
    hasDoodle: Boolean,
    busy: Boolean,
    completed: Set<String>,
    /** Learning is on screen; it works outside the stages too (Overlay, Trace). */
    steps: Boolean = false,
): Instruction? {
    if (busy || !hasPicture) return null
    return Instruction.entries.firstOrNull {
        it.key !in completed && when (it) {
            Instruction.STEPS -> steps
            Instruction.PLACE -> stage == Stage.PLACE
            // It says to Freeze, which Learning hides.
            Instruction.PAINT -> stage == Stage.PAINT && !steps
            Instruction.COVER_DOODLES -> stage == Stage.PAINT && hasDoodle
        }
    }
}

/** A capture arms itself on entering a stage; wait this long so a popup doesn't flash up ahead of it. */
private const val INSTRUCTION_SETTLE_MS = 600L

@Composable
internal fun InstructionPopup(due: Instruction?, onSeen: (Instruction) -> Unit) {
    var settled by remember { mutableStateOf<Instruction?>(null) }
    LaunchedEffect(due) {
        settled = null
        if (due != null) {
            delay(INSTRUCTION_SETTLE_MS)
            settled = due
        }
    }
    val shown = settled?.takeIf { it == due } ?: return
    OneTimePopup(stringResource(shown.title), stringResource(shown.text)) { onSeen(shown) }
}

@Composable
internal fun OneTimePopup(title: String, text: String, onSeen: () -> Unit) {
    GxrPopup(
        title = title,
        confirmLabel = stringResource(DesignR.string.done_button),
        onConfirm = onSeen,
        onDismiss = onSeen,
        confirmHelp = HelpTopic.CLOSE,
    ) {
        GxrDialogText(text)
    }
}
