package com.hereliesaz.graffitixr.ui.glasses

import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.hereliesaz.graffitixr.design.components.GxrButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun GlassesStatusBanner(
    isFallback: Boolean,
    fallbackReason: String?,
    onReconnect: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (isFallback) com.hereliesaz.graffitixr.design.theme.Danger else com.hereliesaz.graffitixr.design.theme.HudScrim)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (isFallback) {
                "Glasses disconnected — phone-only mode (${fallbackReason.orEmpty()})"
            } else {
                "Glasses active"
            },
            color = Color.White,
            modifier = Modifier.weight(1f),
        )
        if (isFallback) {
            GxrButton(help = HelpTopic.GLASSES_RECONNECT, text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.glasses_reconnect), onClick = onReconnect)
        } else {
            GxrButton(help = HelpTopic.GLASSES_END, text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.glasses_end), onClick = onLeave)
        }
    }
}
