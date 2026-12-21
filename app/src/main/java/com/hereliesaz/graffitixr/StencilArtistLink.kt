package com.hereliesaz.graffitixr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.net.toUri
import timber.log.Timber

/**
 * Where the Stencil tool sends the user when no stencil is loaded: the separate Stencil Artist app. A build
 * installed from the Play Store points at Stencil Artist's Play listing; any other build (sideloaded, a GitHub
 * release) points at the project page.
 */
object StencilArtistLink {
    /** Stencil Artist's application id (`androidApp/build.gradle.kts` in its repository). */
    const val PACKAGE = "com.hereliesaz.stencil_artist"

    /** The installer package the Play Store reports for apps it installed. */
    const val PLAY_INSTALLER = "com.android.vending"

    const val GITHUB_URL = "https://github.com/HereLiesAz/stencil-artist"

    /** The addresses to try, in order, for an app installed by [installer] (null when unknown or sideloaded). */
    fun uris(installer: String?): List<String> =
        if (installer == PLAY_INSTALLER) {
            listOf(
                "market://details?id=$PACKAGE",
                "https://play.google.com/store/apps/details?id=$PACKAGE",
            )
        } else {
            listOf(GITHUB_URL)
        }

    /** Opens the right place for how GraffitiXR itself was installed. */
    fun open(context: Context) {
        for (uri in uris(installerOf(context))) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                Timber.w(e, "Could not open %s", uri)
            }
        }
    }

    private fun installerOf(context: Context): String? = runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
        }
    }.getOrNull()
}
