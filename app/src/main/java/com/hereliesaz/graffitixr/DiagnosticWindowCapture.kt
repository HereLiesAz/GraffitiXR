package com.hereliesaz.graffitixr

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Photographs the app window to a PNG.
 *
 * ## Why `PixelCopy` and not the view hierarchy
 *
 * The obvious implementation — `decorView.draw(Canvas(bitmap))`, or the old drawing cache — produces
 * an image of the Compose UI over a **black rectangle**. The camera preview and the AR overlay are a
 * hardware-composited surface: they are never drawn by the view hierarchy's canvas, they are handed
 * to the compositor. So the one thing a diagnostic screenshot exists to show is the one thing that
 * method cannot capture. `PixelCopy` reads what was actually rendered, but a window request returns
 * only the window's own surface: a [SurfaceView] (the AR `GLSurfaceView`) has a surface of its own
 * and is a hole in it. So each visible SurfaceView is copied separately and drawn under the window.
 *
 * ## What the timestamp on the image means
 *
 * Less than it looks like. The request is raised from the diagnostics tick, dispatched to a
 * coroutine, and satisfied by the compositor some frames later. The image is therefore *shortly
 * after* the transition that asked for it, not at it — which is the useful direction for a
 * correction spike (it shows where the overlay landed) and the awkward one for a lost lock (the
 * camera may already have moved on). It is worth knowing which is which when reading one.
 */
suspend fun captureWindowToPng(
    activity: Activity,
    dest: File,
    maxDim: Int = DIAGNOSTIC_CAPTURE_MAX_DIM,
): File {
    val decor = activity.window?.decorView
        ?: throw IllegalStateException("no window")
    val w = decor.width
    val h = decor.height
    if (w <= 0 || h <= 0) throw IllegalStateException("window not laid out (${w}x$h)")

    val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val status = awaitPixelCopy { done, handler ->
        PixelCopy.request(activity.window!!, full, done, handler)
    }
    if (status != PixelCopy.SUCCESS) {
        full.recycle()
        throw IllegalStateException("PixelCopy failed (status $status)")
    }

    // A surface that cannot be copied leaves its hole; the rest of the picture is still worth having.
    val surfaces = mutableListOf<Pair<Bitmap, IntArray>>()
    for (view in visibleSurfaceViews(decor)) {
        val copy = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        val copied = awaitPixelCopy { done, handler -> PixelCopy.request(view, copy, done, handler) }
        if (copied == PixelCopy.SUCCESS) {
            surfaces += copy to IntArray(2).also { view.getLocationInWindow(it) }
        } else {
            copy.recycle()
        }
    }

    return withContext(Dispatchers.IO) {
        val composed = if (surfaces.isEmpty()) full else {
            val under = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(under)
            for ((bitmap, at) in surfaces) {
                bitmap.setHasAlpha(false) // the surface is opaque on screen, whatever its alpha says
                canvas.drawBitmap(bitmap, at[0].toFloat(), at[1].toFloat(), null)
                bitmap.recycle()
            }
            canvas.drawBitmap(full, 0f, 0f, null)
            full.recycle()
            under
        }
        // Downscaled before encoding, not after: sixteen full-resolution PNGs of a 1080×2400 screen
        // is tens of megabytes written to a user's phone for a debugging aid.
        //
        // 1280 on the long edge is chosen for the SCENE, not the HUD. On a 1080×2400 phone that is a
        // 0.53× reduction, which takes the overlay's 11 sp rows to about six pixels — not reliably
        // legible, and it does not need to be: every number on that HUD is in the report, at full
        // precision, aggregated over a window rather than caught at one instant. What only the
        // image can supply is what the camera was pointed at, and a wall stays identifiable well
        // below this.
        val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
        val out = if (scale < 1f) {
            Bitmap.createScaledBitmap(composed, (w * scale).toInt(), (h * scale).toInt(), true)
        } else {
            composed
        }
        dest.parentFile?.mkdirs()
        dest.outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (out !== composed) out.recycle()
        composed.recycle()
        dest
    }
}

private suspend fun awaitPixelCopy(
    request: (PixelCopy.OnPixelCopyFinishedListener, Handler) -> Unit,
): Int = suspendCancellableCoroutine { cont ->
    try {
        request(
            PixelCopy.OnPixelCopyFinishedListener { result -> if (cont.isActive) cont.resume(result) },
            Handler(Looper.getMainLooper()),
        )
    } catch (_: IllegalArgumentException) {
        // Thrown when there is no backing surface yet — mid-rotation, or a request that raced the
        // Activity going down. A real outcome, not a crash.
        if (cont.isActive) cont.resume(PixelCopy.ERROR_SOURCE_NO_DATA)
    }
}

private fun visibleSurfaceViews(view: View): List<SurfaceView> = when {
    view is SurfaceView ->
        if (view.isShown && view.width > 0 && view.height > 0 && view.holder.surface.isValid) listOf(view)
        else emptyList()
    view is ViewGroup -> (0 until view.childCount).flatMap { visibleSurfaceViews(view.getChildAt(it)) }
    else -> emptyList()
}

/** Long-edge cap for a diagnostic capture, in pixels. */
const val DIAGNOSTIC_CAPTURE_MAX_DIM = 1280
