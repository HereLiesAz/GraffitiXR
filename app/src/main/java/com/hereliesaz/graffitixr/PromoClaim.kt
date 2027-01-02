package com.hereliesaz.graffitixr

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.core.net.toUri
import com.google.android.gms.tasks.Task
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import com.hereliesaz.graffitixr.design.R as DesignR

/**
 * A Play buyer of GraffitiXR gets Stencil Artist free: the server in `server/promo-codes` checks a Play
 * Integrity token and answers with a Play redeem link.
 */
object PromoClaim {
    /** Only a Play install can be verified, and there is nothing to give someone who has Stencil Artist. */
    internal fun offered(server: String, project: Long, installer: String?, hasOther: Boolean): Boolean =
        server.isNotBlank() && project > 0 && installer == StencilArtistLink.PLAY_INSTALLER && !hasOther

    fun hasOther(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(StencilArtistLink.PACKAGE) != null

    fun available(context: Context): Boolean = offered(
        BuildConfig.PROMO_SERVER_URL,
        BuildConfig.PROMO_CLOUD_PROJECT,
        StencilArtistLink.installerOf(context),
        hasOther(context),
    )

    /** What the server compares with the token: base64url SHA-256 of the device id, unpadded. */
    internal fun requestHash(device: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(device.toByteArray()))

    /** Opens Play's redeem screen with this device's code, or says why not. */
    @SuppressLint("HardwareIds") // One code per device is the point.
    suspend fun claim(context: Context) {
        val failure = try {
            val device = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            val provider = IntegrityManagerFactory.createStandard(context).prepareIntegrityToken(
                PrepareIntegrityTokenRequest.builder()
                    .setCloudProjectNumber(BuildConfig.PROMO_CLOUD_PROJECT).build(),
            ).await()
            val token = provider.request(
                StandardIntegrityTokenRequest.builder().setRequestHash(requestHash(device)).build(),
            ).await().token()
            val (status, body) = withContext(Dispatchers.IO) { post(context.packageName, device, token) }
            when (status) {
                200 -> {
                    val link = JSONObject(body).getString("url").toUri()
                    noteCodesLeft(context, true)
                    context.startActivity(Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    null
                }
                410 -> DesignR.string.promo_none_left.also { noteCodesLeft(context, false) }
                else -> DesignR.string.promo_failed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Promo claim failed")
            DesignR.string.promo_failed
        }
        if (failure != null) Toast.makeText(context, failure, Toast.LENGTH_LONG).show()
    }

    private fun post(app: String, device: String, token: String): Pair<Int, String> {
        val connection = URL("${BuildConfig.PROMO_SERVER_URL.trimEnd('/')}/claim").openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")
            val request = JSONObject().put("app", app).put("device", device).put("token", token)
            connection.outputStream.use { it.write(request.toString().toByteArray()) }
            val status = connection.responseCode
            status to if (status == 200) connection.inputStream.bufferedReader().use { it.readText() } else ""
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
    }
}
