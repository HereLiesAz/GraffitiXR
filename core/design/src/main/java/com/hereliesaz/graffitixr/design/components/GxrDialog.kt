package com.hereliesaz.graffitixr.design.components

import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The app's one confirmation dialog. Anything shaped like a popup (a title, a sentence or a short form, and an
 * action or two) is a popup, so this is a [GxrPopup]: a small outlined panel floating over a dimmed screen, not a
 * full-screen sheet. Every caller goes through here so they all look alike.
 *
 * The action is a plain primary button; a hold-to-confirm control replaces a confirmation popup, never lives
 * inside one (deleting a project is a hold on the project card). An action that cannot be taken yet
 * ([confirmEnabled] false) is not shown at all, never greyed out. A tap outside or Back runs [onDismiss].
 *
 * @param title the headline, short.
 * @param confirmLabel the action; [onConfirm] runs it.
 * @param dismissLabel the way out (null for none); [onDismiss] runs on it, on Back and on a tap outside.
 * @param content the body: [GxrDialogText] for a sentence, anything for a short form.
 */
@Composable
fun GxrDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmHelp: HelpTopic,
    modifier: Modifier = Modifier,
    dismissLabel: String? = null,
    confirmEnabled: Boolean = true,
    content: (@Composable () -> Unit)? = null,
) {
    GxrPopup(
        title = title,
        confirmLabel = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        confirmHelp = confirmHelp,
        modifier = modifier,
        dismissLabel = dismissLabel,
        confirmEnabled = confirmEnabled,
    ) {
        content?.invoke()
    }
}

/** A dialog's body sentence, in the body face. */
@Composable
fun GxrDialogText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
}
