package com.hereliesaz.graffitixr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.stringResource
import com.hereliesaz.graffitixr.common.model.LineModelState
import com.hereliesaz.graffitixr.design.components.GxrDialog
import com.hereliesaz.graffitixr.design.components.GxrDialogText
import com.hereliesaz.graffitixr.design.feedback.HudMessages
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.R as DesignR

/** Asks before the line-drawing model is downloaded, and says how the download is going. */
@Composable
internal fun LineModelPrompt(
    state: LineModelState,
    /** What would be downloaded: the models still missing, together. */
    megabytes: Int,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onFailureShown: () -> Unit,
    title: Int = DesignR.string.line_model_title,
    help: HelpTopic = HelpTopic.LINE_MODEL,
) {
    LaunchedEffect(state) {
        if (state == LineModelState.DOWNLOADING) {
            HudMessages.show(HudMessages.appString(DesignR.string.line_model_downloading), long = false)
        } else if (state == LineModelState.FAILED) {
            HudMessages.show(HudMessages.appString(DesignR.string.line_model_failed), long = true)
            onFailureShown()
        }
    }
    if (state != LineModelState.ASK) return
    GxrDialog(
        confirmHelp = help,
        title = stringResource(title),
        confirmLabel = stringResource(DesignR.string.line_model_download),
        onConfirm = onAccept,
        dismissLabel = stringResource(DesignR.string.line_model_not_now),
        onDismiss = onDecline,
    ) {
        GxrDialogText(stringResource(DesignR.string.line_model_message, megabytes))
    }
}
