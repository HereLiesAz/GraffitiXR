package com.hereliesaz.graffitixr.ui.coop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import com.hereliesaz.graffitixr.design.components.GxrButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun CoopSpectatorBanner(
    peerName: String,
    isReconnecting: Boolean,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.7f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            // "Painting with", not "Spectating": since co-op v4 the guest's edits reach the host.
            text = if (isReconnecting) "Reconnecting to $peerName…" else "Painting with $peerName",
            color = Color.White,
            modifier = Modifier.weight(1f),
        )
        GxrButton(text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.coop_leave), onClick = onLeave)
    }
}
