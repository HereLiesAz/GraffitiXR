package com.hereliesaz.graffitixr

import androidx.navigation.NavController

/**
 * Navigates to [route] in place of the current destination. The back stack stays one deep: the modes
 * are not a history to walk back through, and a deeper stack turns on NavHost's own Back handler,
 * which takes Back away from the freeze lock, the capture cancel and the return to the Library.
 */
internal fun NavController.replaceWith(route: String) {
    val current = currentDestination?.route
    navigate(route) {
        if (current != route) current?.let { popUpTo(it) { inclusive = true } }
        launchSingleTop = true
    }
}
