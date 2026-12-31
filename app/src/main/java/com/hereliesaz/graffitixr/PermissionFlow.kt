package com.hereliesaz.graffitixr

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.components.GxrDialog
import com.hereliesaz.graffitixr.design.components.GxrDialogText
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.R as DesignR

/** One thing the app asks for. Gallery storage (Android 8-9 only) is asked at export instead. */
internal enum class PermissionStep { CAMERA, LOCATION, GOOGLE }

internal object PermissionFlowPolicy {
    /** What is still unanswered, in the order it is asked. */
    fun pending(cameraGranted: Boolean, locationGranted: Boolean, googleUnasked: Boolean): List<PermissionStep> =
        listOfNotNull(
            PermissionStep.CAMERA.takeUnless { cameraGranted },
            PermissionStep.LOCATION.takeUnless { locationGranted },
            PermissionStep.GOOGLE.takeIf { googleUnasked },
        )
}

/** Whether the guide has been walked through once on this install. */
internal class PermissionFlowStore(context: Context) {
    private val prefs = context.getSharedPreferences("permission_flow", Context.MODE_PRIVATE)
    var done: Boolean
        get() = prefs.getBoolean("done", false)
        set(value) = prefs.edit().putBoolean("done", value).apply()
}

/**
 * One step of the guide: what is asked, why, and the choice. [blocked] is a camera refusal Android will no
 * longer prompt for, so the action becomes the system settings page.
 */
@Composable
internal fun PermissionStepDialog(
    step: PermissionStep,
    number: Int,
    count: Int,
    blocked: Boolean,
    onAllow: () -> Unit,
    onSkip: () -> Unit,
) {
    val title = when (step) {
        PermissionStep.CAMERA -> DesignR.string.perm_camera_title
        PermissionStep.LOCATION -> DesignR.string.perm_location_title
        PermissionStep.GOOGLE -> DesignR.string.cloud_anchors_title
    }
    val body = when (step) {
        PermissionStep.CAMERA -> if (blocked) DesignR.string.perm_camera_blocked else DesignR.string.perm_camera_body
        PermissionStep.LOCATION -> DesignR.string.perm_location_body
        PermissionStep.GOOGLE -> DesignR.string.cloud_anchors_disclosure
    }
    GxrDialog(
        confirmHelp = if (step == PermissionStep.GOOGLE) HelpTopic.CLOUD_CONSENT else HelpTopic.PERMISSIONS,
        title = stringResource(title),
        confirmLabel = stringResource(
            if (blocked) DesignR.string.perm_open_settings else DesignR.string.cloud_anchors_allow,
        ),
        onConfirm = onAllow,
        dismissLabel = stringResource(DesignR.string.perm_skip),
        onDismiss = onSkip,
    ) {
        Column {
            Text(
                stringResource(DesignR.string.perm_step, number, count),
                style = MaterialTheme.typography.labelSmall,
            )
            GxrDialogText(stringResource(body))
            if (step == PermissionStep.GOOGLE) {
                GxrDialogText(stringResource(DesignR.string.perm_arcore_notice))
                val uriHandler = LocalUriHandler.current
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
}
