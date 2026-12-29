package com.hereliesaz.graffitixr.feature.ar.anchor

import android.graphics.Bitmap
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.Session
import com.google.ar.core.exceptions.ImageInsufficientQualityException
import com.hereliesaz.graffitixr.feature.ar.rendering.ArRenderer
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import com.hereliesaz.sphereslam.math.RigidMath
import timber.log.Timber
import java.lang.ref.WeakReference
import java.nio.ByteBuffer

/** ARCore's image pose, read as an anchor pose. */
object ImageTargetPose {
    /**
     * `worldFromImage · inverse(fpFromImage) · captureAnchorCam`: the image pose places the Doodle
     * frame in the world, and [captureAnchorCam] is the anchor in that frame. The image pose is in
     * ARCore's world already, so no view matrix or CV/GL flip enters (compare
     * [PoseFusion.composeCorrected]).
     *
     * @param worldFromImage `AugmentedImage.centerPose`, column-major.
     * @param fpFromImage Doodle frame <- image frame, from `ImageTargetPayload`.
     */
    fun correctedAnchor(
        worldFromImage: FloatArray,
        fpFromImage: FloatArray,
        captureAnchorCam: FloatArray,
    ): FloatArray = RigidMath.multiply(
        worldFromImage,
        RigidMath.multiply(RigidMath.rigidInverse(fpFromImage), captureAnchorCam),
    )
}

/** A database configured into [session]: the pictures in it, by [names], and where they lie. */
class InstalledImageTarget(
    val session: Session,
    val doodleGeneration: Long,
    val fpFromImage: FloatArray,
    val names: Set<String>,
)

/**
 * Keeps ARCore's Augmented Images database matching the target native holds: the flattened capture
 * photo and, once cells are painted, the refreshed one. [tick] blocks (ARCore extracts features), so it
 * runs off the main and GL threads, and the caller keeps [Session.close] out while it does.
 */
class ImageTargetFeeder(private val slamManager: SlamManager) {
    private var handledRevision = 0
    private var handledSession = WeakReference<Session>(null)
    private var builtAtMs = 0L

    fun tick(session: Session, renderer: ArRenderer, nowMs: Long) {
        val revision = slamManager.getImageTargetRevision()
        if (revision == 0 || (revision == handledRevision && handledSession.get() === session)) return
        val current = renderer.imageTarget?.takeIf {
            it.session === session && it.doodleGeneration == slamManager.getDoodleGeneration()
        }
        if (!rebuildDue(current != null, nowMs - builtAtMs)) return
        val payload = slamManager.exportImageTarget() ?: return
        builtAtMs = nowMs

        val database = AugmentedImageDatabase(session)
        var busy = false
        fun add(kind: String, rgba: ByteArray): String? {
            val name = "r${payload.revision}-$kind"
            val bitmap = Bitmap.createBitmap(payload.width, payload.height, Bitmap.Config.ARGB_8888)
            return try {
                bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
                // Under the renderer's session lock, one picture at a time, so it cannot run beside update().
                renderer.withLockedSession { s ->
                    if (s !== session) return@withLockedSession null
                    database.addImage(name, bitmap, payload.widthMeters)
                    name
                }.also { if (it == null) busy = true }
            } catch (e: ImageInsufficientQualityException) {
                Timber.i("Image target $name rejected: too few features")
                null
            } finally {
                bitmap.recycle()
            }
        }
        val original = add("original", payload.original)
        val latest = payload.latest?.let { add("latest", it) }
        val latestRejected = payload.latest != null && latest == null
        val names = setOfNotNull(original, latest)
        if (busy) return   // the session was not free: try again next tick
        if (names.isNotEmpty() && !keepStanding(current != null, original == null, latestRejected)) {
            val target = InstalledImageTarget(session, payload.doodleGeneration, payload.fpFromImage, names)
            if (!renderer.installImageTarget(target, database)) return   // try again next tick
        }
        handledRevision = payload.revision
        handledSession = WeakReference(session)
    }

    companion object {
        const val POLL_MS = 2_000L
        /** Swapping the database costs ARCore a hiccup, so a standing one is refreshed no oftener. */
        const val MIN_REBUILD_INTERVAL_MS = 15_000L

        /** A rejected picture, either one, leaves a standing database in place. */
        fun keepStanding(hasCurrent: Boolean, originalRejected: Boolean, latestRejected: Boolean): Boolean =
            hasCurrent && (originalRejected || latestRejected)

        /** A first database for this session and Doodle is built at once; a refresh waits. */
        fun rebuildDue(hasCurrent: Boolean, sinceLastBuildMs: Long): Boolean =
            !hasCurrent || sinceLastBuildMs >= MIN_REBUILD_INTERVAL_MS
    }
}
