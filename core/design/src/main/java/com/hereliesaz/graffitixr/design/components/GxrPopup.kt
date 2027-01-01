package com.hereliesaz.graffitixr.design.components

import com.hereliesaz.graffitixr.design.help.LocalHelp
import com.hereliesaz.graffitixr.design.help.HelpCard
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import com.hereliesaz.graffitixr.design.convey.GxrConveyTheme
import com.hereliesaz.graffitixr.design.theme.BrandColors

/**
 * A real popup: a small outlined panel floating over a dimmed screen, for a quick question that should not
 * take the whole screen (a name, a short confirmation). [GxrDialog] stays the full-screen sheet for longer
 * forms. The panel is black with the accent outline, the actions at its foot; a tap outside or Back dismisses
 * it. An action that cannot be taken yet ([confirmEnabled] false) is not shown, never greyed out.
 */
@Composable
fun GxrPopup(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmHelp: HelpTopic,
    modifier: Modifier = Modifier,
    dismissLabel: String? = null,
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
    confirmEnabled: Boolean = true,
    dismissHelp: HelpTopic = HelpTopic.CLOSE,
    secondaryHelp: HelpTopic = HelpTopic.CHOOSE,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = true)) {
        // A dialog is its own window: bring convey's system and the app's palette into it.
        GxrConveyTheme {
            // A window of its own: it turns by how the phone is held, even when opened from a turned layer.
            CompositionLocalProvider(LocalUiTurn provides LocalPhoneTurn.current) {
            TurnedWhole {
            Column(
                modifier
                    .fillMaxWidth()
                    .background(BrandColors.Panel)
                    .border(GxrConvey.OutlineWidth, BrandColors.Accent)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(title, color = BrandColors.Bone, style = MaterialTheme.typography.titleMedium)
                content()
                // A dialog is its own window, over the screen's help card: it says its own.
                HelpCard(LocalHelp.current)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (dismissLabel != null) {
                        GxrButton(text = dismissLabel, onClick = onDismiss, help = dismissHelp, kind = GxrButtonKind.Secondary)
                    }
                    // A second choice that is not 'dismiss' (a tap outside must not run it).
                    if (secondaryLabel != null) {
                        GxrButton(text = secondaryLabel, onClick = onSecondary, help = secondaryHelp, kind = GxrButtonKind.Secondary)
                    }
                    if (confirmEnabled) {
                        GxrButton(text = confirmLabel, onClick = onConfirm, help = confirmHelp, kind = GxrButtonKind.Primary)
                    }
                }
            }
            }
            }
        }
    }
}
