package com.hereliesaz.graffitixr.ui.glasses

import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import com.hereliesaz.graffitixr.design.components.GxrButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun GlassesPairingOverlay(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.glasses_pairing), color = Color.White)
            Text(
                "Complete pairing in the Meta companion app, then return here.",
                color = Color.White,
            )
            GxrButton(help = HelpTopic.GLASSES_CANCEL, text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.dialog_cancel), onClick = onCancel)
        }
    }
}
