package com.hereliesaz.graffitixr

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.hereliesaz.aznavrail.updates.AzUpdateChannel
import com.hereliesaz.aznavrail.updates.AzUpdateChecker
import com.hereliesaz.aznavrail.updates.AzUpdateResult
import com.hereliesaz.aznavrail.updates.play.AzPlayUpdates
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import timber.log.Timber

/** A newer build than the one running, and where to get it. */
sealed class UpdateOffer {
    /** Installed from the Play Store: Play has a newer build (Play reports no version name). */
    object Play : UpdateOffer()

    /** Sideloaded: a newer GitHub Android release. */
    class GitHub(val versionLabel: String, val url: String) : UpdateOffer()
}

/**
 * Adapter from AzNavRail's headless, channel-aware checker to the existing GraffitiXR dialog.
 * The activity owns presentation and its lifecycle; there is no second automatic update prompt.
 */
object UpdateChecker {
    suspend fun check(context: Context): UpdateOffer? = suspendCancellableCoroutine { continuation ->
        AzUpdateChecker.query(context, "HereLiesAz/GraffitiXR", playSource = AzPlayUpdates) { result ->
            if (!continuation.isActive) return@query
            val offer = when (result) {
                is AzUpdateResult.Available -> when (result.channel) {
                    AzUpdateChannel.PLAY -> UpdateOffer.Play
                    AzUpdateChannel.GITHUB -> UpdateOffer.GitHub(result.offer.version, result.url)
                    AzUpdateChannel.OTHER -> null
                }
                is AzUpdateResult.Failed -> null.also { Timber.w("Update check failed: %s", result.reason) }
                else -> null
            }
            continuation.resume(offer)
        }
    }

    /** Sends the user to the store or release page the [offer] came from. */
    fun open(context: Context, offer: UpdateOffer) {
        val uris = when (offer) {
            is UpdateOffer.Play -> listOf(
                "market://details?id=${context.packageName}",
                "https://play.google.com/store/apps/details?id=${context.packageName}",
            )
            is UpdateOffer.GitHub -> listOf(offer.url)
        }
        for (uri in uris) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
    }

}
