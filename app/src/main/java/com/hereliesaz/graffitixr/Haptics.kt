package com.hereliesaz.graffitixr

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Eyes-off feedback for a hand that is holding a can. View haptics need no permission and follow the
 * phone's own "touch feedback" setting; before API 30 both kinds are the long-press pulse.
 */
internal fun View.buzz(good: Boolean) {
    val kind = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R -> HapticFeedbackConstants.LONG_PRESS
        good -> HapticFeedbackConstants.CONFIRM
        else -> HapticFeedbackConstants.REJECT
    }
    performHapticFeedback(kind)
}
