package com.hereliesaz.graffitixr

/** One thing the device-warning pill says. */
internal enum class DeviceWarning { BATTERY, HOT, SLOW }

/**
 * What the device-warning pill in the top HUD has to say; empty hides it. A low battery counts only while not
 * charging ([batteryLowPercent] is null otherwise). Heat explains a slow frame rate, so only one of the two is
 * said. The frame rate is the AR camera view's, so it is dropped outside AR ([inAr]).
 */
internal fun deviceWarnings(
    batteryLowPercent: Int?,
    hot: Boolean,
    frameRateLow: Boolean,
    inAr: Boolean,
): List<DeviceWarning> = buildList {
    if (batteryLowPercent != null) add(DeviceWarning.BATTERY)
    if (hot) add(DeviceWarning.HOT) else if (frameRateLow && inAr) add(DeviceWarning.SLOW)
}
