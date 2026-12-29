package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.components.GxrDialog
import com.hereliesaz.graffitixr.design.components.GxrDialogText
import com.hereliesaz.graffitixr.design.R as DesignR

/** Google's ARCore "learn more" page, required beside the Cloud Anchor disclosure. */
internal const val ARCORE_DATA_URL = "https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data"

/** Asks once, when edges are first marked, before anything is sent. Dismissing it is a no. */
@Composable
internal fun CloudAnchorPrompt(consent: CloudAnchorConsent, gate: CloudAnchorGate?) {
    if (gate == null) return
    val state by consent.state.collectAsState()
    val edgesMarked by gate.edgesMarked.collectAsState()
    if (!CloudAnchorPolicy.shouldPrompt(state, edgesMarked)) return
    val uriHandler = LocalUriHandler.current
    GxrDialog(
        confirmHelp = HelpTopic.CLOUD_CONSENT,
        title = stringResource(DesignR.string.cloud_anchors_title),
        confirmLabel = stringResource(DesignR.string.cloud_anchors_allow),
        onConfirm = { consent.set(true) },
        dismissLabel = stringResource(DesignR.string.cloud_anchors_deny),
        onDismiss = { consent.set(false) },
    ) {
        Column {
            GxrDialogText(stringResource(DesignR.string.cloud_anchors_disclosure))
            Text(
                text = stringResource(DesignR.string.cloud_anchors_learn_more),
                style = MaterialTheme.typography.bodyMedium,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .helped(HelpTopic.WEB_LINK)
                    .clickable { runCatching { uriHandler.openUri(ARCORE_DATA_URL) } }
                    .padding(vertical = 12.dp),
            )
        }
    }
}
