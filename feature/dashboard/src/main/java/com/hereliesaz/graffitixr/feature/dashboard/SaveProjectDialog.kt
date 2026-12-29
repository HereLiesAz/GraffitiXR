package com.hereliesaz.graffitixr.feature.dashboard

import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.components.GxrPopup
import com.hereliesaz.graffitixr.design.theme.AppStrings
import compose.conveyance.foundation.ConveyField
import compose.conveyance.foundation.ConveyState

@Composable
fun SaveProjectDialog(
    initialName: String,
    onDismissRequest: () -> Unit,
    onSaveRequest: (String) -> Unit,
    strings: AppStrings,
    isBusy: Boolean = false
) {
    // Project Save is persistence only. Sharing/exporting is never initiated by this dialog.
    // Force re-initialization if initialName changes, ensuring the field is editable
    // and correctly populated when the dialog appears.
    var name by remember(initialName) { mutableStateOf(initialName) }
    val save = { if (!isBusy && name.isNotBlank()) onSaveRequest(name.trim()) }

    GxrPopup(
        title = stringResource(DesignR.string.save_project_title),
        confirmHelp = HelpTopic.CONFIRM_SAVE,
        confirmLabel = strings.common.save,
        onConfirm = save,
        confirmEnabled = !isBusy && name.isNotBlank(),
        dismissLabel = strings.common.cancel,
        onDismiss = { if (!isBusy) onDismissRequest() },
    ) {
        // convey's field: the label travels up when there is a value; busy is its own state (async work in
        // place), which also stops it taking input, so there is no disabled field.
        ConveyField(
            value = name,
            onValueChange = { name = it },
            label = strings.editor.saveProjectHint,
            modifier = Modifier.helped(HelpTopic.TYPE).fillMaxWidth(),
            state = if (isBusy) ConveyState.Yielding else ConveyState.Rest,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onSubmit = { save() },
        )
    }
}
