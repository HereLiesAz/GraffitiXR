package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import com.hereliesaz.graffitixr.design.theme.BrandColors
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compose.conveyance.foundation.ConveyHold
import compose.conveyance.foundation.ConveyLabels
import compose.conveyance.foundation.ConveySheet

/**
 * The app's one confirmation surface, built on convey rather than a modal dialog: a [ConveySheet] in the
 * app's palette, with the action row at its foot. Every dialog goes through here so they all look alike.
 *
 * convey's answer to "are you sure?" is a hold, so a [destructive] action is a [ConveyHold]: press and hold
 * to go ahead, release early and nothing happens. Any other action is a plain primary button. An action
 * that cannot be taken yet ([confirmEnabled] false) is not shown at all, never greyed out.
 *
 * The sheet fills the screen, as convey's sheets do. Escape or the dismiss button closes it; there is no
 * tap-outside, because there is no outside.
 *
 * @param title the headline, short.
 * @param confirmLabel the action; [onConfirm] runs it.
 * @param destructive the action deletes or replaces something: it is held, not tapped.
 * @param dismissLabel the way out (null for none); [onDismiss] runs on it and on Escape.
 * @param content the body: [GxrDialogText] for a sentence, anything for a form.
 */
@Composable
fun GxrDialog(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissLabel: String? = null,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: (@Composable () -> Unit)? = null,
) {
    // Inside the system bars, on black: the sheet fills the screen and the app draws edge to edge.
    Box(modifier.fillMaxSize().background(BrandColors.Ink).systemBarsPadding()) {
    ConveySheet(
        open = true,
        title = title,
        onDismiss = onDismiss,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dismissLabel != null) {
                    GxrButton(text = dismissLabel, onClick = onDismiss, kind = GxrButtonKind.Secondary)
                }
                if (confirmEnabled) {
                    if (destructive) {
                        ConveyHold(
                            onConfirm = onConfirm,
                            labels = ConveyLabels(rest = confirmLabel),
                            width = 180.dp,
                        )
                    } else {
                        GxrButton(text = confirmLabel, onClick = onConfirm, kind = GxrButtonKind.Primary)
                    }
                }
            }
        },
    ) {
        content?.invoke()
    }
    }
}

/** A dialog's body sentence, in the body face. */
@Composable
fun GxrDialogText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
}
