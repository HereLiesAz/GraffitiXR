package com.hereliesaz.graffitixr.feature.ar.anchor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.PowerManager
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Finishes the close-ups and tilted views ([TiltedViews]) a capture deferred ([PendingCloseUps]) while
 * the app is in use, and adds them to the saved Doodle. Watches the open project, so the same path
 * serves a capture just saved and one interrupted in an earlier run. One view at a time on a
 * low-priority thread, with a pause between them, and none while the phone is saving power or hot, or
 * a new capture is being built.
 */
@Singleton
class CloseUpBackgroundBuilder @Inject constructor(
    private val projectRepository: ProjectRepository,
    private val slam: SlamManager,
    @param:ApplicationContext private val context: Context,
) {
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        val dispatcher = Executors.newSingleThreadExecutor { r ->
            Thread(r, "close-ups").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
        }.asCoroutineDispatcher()
        CoroutineScope(SupervisorJob() + dispatcher).launch {
            combine(
                // Only a change of project or of Doodle restarts the work; other saves do not.
                projectRepository.currentProject
                    .map { p -> p?.let { it.id to it.doodle?.descriptorsRows } }
                    .distinctUntilChanged(),
                PendingCloseUps.saved,
            ) { key, _ -> key?.first }.collectLatest { id ->
                if (id == null) return@collectLatest
                try {
                    finish(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // The job stays on disk: the next open tries again.
                    Timber.w(t, "ARDIAG background close-ups failed")
                }
            }
        }
    }

    private suspend fun finish(projectId: String) {
        val dir = PendingCloseUps.projectDir(context.filesDir, projectId)
        var job = PendingCloseUps.load(dir) ?: return
        val project = currentProject(projectId) ?: return
        if (!job.belongsTo(project.doodle)) {
            // The Doodle was replaced or removed, or already has its close-ups.
            PendingCloseUps.finish(dir, job)
            return
        }
        val photo = decode(PendingCloseUps.photoFile(dir))
        if (photo == null) {
            PendingCloseUps.finish(dir, job)
            return
        }
        val maskFile = PendingCloseUps.maskFile(dir)
        val mask = if (maskFile.isFile) decode(maskFile) ?: run {
            // Without the artist's selection the close-ups would learn what they erased.
            PendingCloseUps.finish(dir, job)
            photo.recycle()
            return
        } else null
        try {
            if (job.work.superPoint && !awaitSuperPoint(photo)) return
            while (job.next < job.steps) {
                awaitQuiet()
                val tilt = job.next - job.work.views.size
                job = if (tilt < 0) {
                    job.copy(found = plus(job.found, detect(photo, job.work, job.work.views[job.next])), next = job.next + 1)
                } else {
                    job.copy(tilted = plus(job.tilted, detect(photo, job.work, job.work.tilts[tilt])), next = job.next + 1)
                }
                if (!PendingCloseUps.checkpoint(dir, job)) return
                delay(CROP_GAP_MS)
            }
            val found = job.found?.let { StandaloneFingerprintBuilder.filterByMask(it, mask, photo.width, photo.height) }
            val tilted = job.tilted?.let { StandaloneFingerprintBuilder.filterByMask(it, mask, photo.width, photo.height) }
            val done = job
            // Publishing the grown Doodle cancels this run (the rows changed): the write and the
            // clean-up must still both happen.
            withContext(NonCancellable) {
                if ((found?.rows ?: 0) > 0 || (tilted?.rows ?: 0) > 0) {
                    projectRepository.updateStoredProject(projectId) { p ->
                        val doodle = p.doodle
                        if (doodle == null || !done.belongsTo(doodle)) return@updateStoredProject p
                        var grown: com.hereliesaz.graffitixr.common.model.Doodle = doodle
                        if (found != null) grown = CloseUpAppend.append(grown, found, done.work, pinned = mask != null)
                        // After the close-ups, so the tilted views are checked against those too.
                        if (tilted != null) grown = CloseUpAppend.appendTilted(grown, tilted, done.work, pinned = mask != null)
                        if (grown === doodle) p else p.copy(doodle = grown)
                    }
                    Timber.i("ARDIAG background close-ups added up to ${(found?.rows ?: 0) + (tilted?.rows ?: 0)} features")
                }
                PendingCloseUps.finish(dir, done)
            }
        } finally {
            photo.recycle()
            mask?.recycle()
        }
    }

    private fun currentProject(id: String): GraffitiProject? =
        projectRepository.currentProject.value?.takeIf { it.id == id }

    private fun decode(file: File): Bitmap? =
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })

    private fun plus(a: StandaloneFingerprintBuilder.DetectedFeatures?, b: StandaloneFingerprintBuilder.DetectedFeatures?) =
        CloseUpFeatures.concat(listOfNotNull(a, b))

    private fun detect(
        photo: Bitmap, work: DeferredCloseUps, v: CloseUpFeatures.View,
    ): StandaloneFingerprintBuilder.DetectedFeatures? {
        val crop = Bitmap.createBitmap(photo, v.x, v.y, v.w, v.h)
        val (outW, outH) = CloseUpFeatures.outputSize(v, photo.width, photo.height, work.viewSide)
        val view = Bitmap.createScaledBitmap(crop, outW, outH, true)
        try {
            val found = if (work.superPoint) StandaloneFingerprintBuilder.detectSuperPoint(slam, view)
            else StandaloneFingerprintBuilder.detectOrb(view, null, work.perView, slam)
            return found?.let { CloseUpFeatures.mapBack(CloseUpFeatures.truncated(it, work.perView), v, outW, outH) }
        } finally {
            if (view !== crop) view.recycle()
            if (crop !== photo) crop.recycle()
        }
    }

    private fun detect(
        photo: Bitmap, work: DeferredCloseUps, tilt: TiltedViews.Tilt,
    ): StandaloneFingerprintBuilder.DetectedFeatures? {
        val view = TiltedViews.render(photo, tilt)
        try {
            // ORB is asked for spare features: some land on the black beyond the photo.
            val found = if (work.superPoint) StandaloneFingerprintBuilder.detectSuperPoint(slam, view)
            else StandaloneFingerprintBuilder.detectOrb(view, null, work.perTilt * 2, slam)
            return found?.let { TiltedViews.mapBack(it, tilt, photo.width, photo.height, work.perTilt) }
        } finally {
            view.recycle()
        }
    }

    /**
     * SuperPoint answers null both for "nothing here" and "not loaded yet". The photo it built a
     * Doodle from has features, so wait for it to find some before trusting an empty crop.
     */
    private suspend fun awaitSuperPoint(photo: Bitmap): Boolean {
        repeat(READY_TRIES) {
            if (StandaloneFingerprintBuilder.detectSuperPoint(slam, photo) != null) return true
            delay(READY_WAIT_MS)
        }
        return false
    }

    private suspend fun awaitQuiet() {
        val power = context.getSystemService(PowerManager::class.java)
        while (
            slam.awaitingNewDoodle || DoodleBuildProgress.state.value != null ||
            power?.isPowerSaveMode == true ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && power != null &&
                power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
        ) {
            delay(BUSY_WAIT_MS)
        }
    }

    private companion object {
        const val CROP_GAP_MS = 1_000L
        const val BUSY_WAIT_MS = 10_000L
        const val READY_TRIES = 20
        const val READY_WAIT_MS = 3_000L
    }
}
