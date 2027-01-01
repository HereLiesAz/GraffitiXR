package com.hereliesaz.graffitixr

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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

    internal fun installerOf(context: Context): String? = runCatching {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(context.packageName)
        }
    }.getOrNull()

    /**
     * Sends the user's picture to Stencil Artist (the image the user chose, as the untouched import) and, when
     * Stencil Artist is not installed, falls back to [open]. Stencil Artist answers by sharing a Graffux project back
     * to GraffitiXR as a Graffux `.fux` (see MainActivity.incomingFuxUri), which opens it as a new project with every layer. With no picture it simply
     * opens the app, or its listing.
     *
     * Stencil Artist needs an `ACTION_SEND` intent filter for all image MIME subtypes to receive the picture; without one the send
     * finds no receiver and the app is only launched.
     */
    fun sendImage(context: Context, source: Uri?, scope: CoroutineScope?) {
        if (source == null || scope == null) { launchOrOpen(context); return }
        scope.launch {
            val file = withContext(Dispatchers.IO) { copyToCache(context, source) }
            if (file == null) { launchOrOpen(context); return@launch }
            val shared = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = context.contentResolver.getType(source) ?: "image/png"
                putExtra(Intent.EXTRA_STREAM, shared)
                clipData = ClipData.newRawUri(null, shared)
                setPackage(PACKAGE)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(send)
            } catch (e: Exception) {
                Timber.w(e, "Stencil Artist did not take the picture")
                launchOrOpen(context)
            }
        }
    }

    /** Opens Stencil Artist itself when it is installed, otherwise where to get it. */
    private fun launchOrOpen(context: Context) {
        val launch = context.packageManager.getLaunchIntentForPackage(PACKAGE)
        if (launch != null) context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else open(context)
    }

    private fun copyToCache(context: Context, source: Uri): File? = runCatching {
        val dir = File(context.cacheDir, "stencil_out").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val out = File(dir, "picture")
        context.contentResolver.openInputStream(source)?.use { input -> out.outputStream().use { input.copyTo(it) } } ?: return null
        out
    }.getOrNull()
}
