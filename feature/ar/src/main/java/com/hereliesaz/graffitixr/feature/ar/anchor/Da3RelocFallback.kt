package com.hereliesaz.graffitixr.feature.ar.anchor

import android.content.Context
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.common.model.LineModelState
import com.hereliesaz.graffitixr.common.model.RelocReject
import com.hereliesaz.graffitixr.common.util.ImageUtils
import com.hereliesaz.graffitixr.feature.ar.rendering.ArRenderer
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The second search: when the Doodle has not been found for a while, DA3 compares the capture photo with the
 * live view and guesses where the camera is; native then looks for the Doodle there.
 */
class Da3RelocFallback @Inject constructor(
    private val model: Da3Model,
    private val slamManager: SlamManager,
    @param:ApplicationContext private val context: Context,
) {
    private val _download = MutableStateFlow(LineModelState.IDLE)
    /** The download's consent and progress, for the prompt. */
    val download: StateFlow<LineModelState> = _download
    val downloadMegabytes: Int get() = model.downloadMegabytes

    private val schedule = Da3Schedule()
    private var declined = false
    @Volatile private var busy = false

    /** Call on every UI tick (~15 Hz). [eligible]: in AR, tracking, so a miss means the search is failing. */
    fun onTick(
        nowMs: Long,
        eligible: Boolean,
        reject: RelocReject,
        project: GraffitiProject?,
        renderer: ArRenderer?,
        scope: CoroutineScope,
    ) {
        val doodle = project?.doodle
        if (!schedule.due(nowMs, eligible && doodle != null && !busy, reject)) return
        if (doodle == null || renderer == null) return
        val photo = project.arCoreCaptureImageUri?.takeIf { it in project.doodleImageUris } ?: return
        val intrinsics = project.doodleIntrinsics.toFloatArray()
        if (intrinsics.size != 4) return
        if (!model.isPresent) {
            if (!declined && _download.value == LineModelState.IDLE) _download.value = LineModelState.ASK
            return
        }
        renderer.relocFrameRequest = { frame, view ->
            busy = true
            scope.launch(Dispatchers.Default) {
                try {
                    val reference = ImageUtils.loadBitmapAsync(context, photo) ?: return@launch
                    val pair = model.pair(reference, frame) ?: return@launch
                    val keypoints = FloatArray(doodle.keypoints.size * 2)
                    doodle.keypoints.forEachIndexed { i, k ->
                        keypoints[2 * i] = k.pt.x.toFloat()
                        keypoints[2 * i + 1] = k.pt.y.toFloat()
                    }
                    val prior = Da3Prior.camFromDoodle(pair, keypoints, doodle.points3d.toFloatArray(), intrinsics)
                    android.util.Log.i("Da3Reloc", "ARDIAG da3: prior=${prior != null}")
                    if (prior != null) slamManager.submitRelocPrior(frame, prior, view)
                } finally {
                    busy = false
                }
            }
        }
    }

    /** "Not now" holds until the app is started again. */
    fun decline() {
        declined = true
        _download.value = LineModelState.IDLE
    }

    fun accept(scope: CoroutineScope) {
        if (_download.value == LineModelState.DOWNLOADING) return
        _download.value = LineModelState.DOWNLOADING
        scope.launch(Dispatchers.IO) {
            val result = runCatching { model.download() }
            _download.value = if (result.isSuccess) LineModelState.IDLE else LineModelState.FAILED
        }
    }

    fun failureShown() {
        _download.value = LineModelState.IDLE
    }
}

/** When to spend a DA3 run: after [PATIENCE_MS] of unbroken failure, then no more often than [COOLDOWN_MS]. */
class Da3Schedule {
    private var failingSince = -1L
    private var lastRun = -1L

    fun due(nowMs: Long, eligible: Boolean, reject: RelocReject): Boolean {
        val failing = eligible && reject in FAILURES
        if (!failing) {
            failingSince = -1L
            return false
        }
        if (failingSince < 0) failingSince = nowMs
        if (nowMs - failingSince < PATIENCE_MS) return false
        if (lastRun >= 0 && nowMs - lastRun < COOLDOWN_MS) return false
        lastRun = nowMs
        return true
    }

    companion object {
        const val PATIENCE_MS = 5_000L
        const val COOLDOWN_MS = 20_000L
        private val FAILURES = setOf(
            RelocReject.FEW_MATCHES, RelocReject.PNP_FAILED, RelocReject.FEW_INLIERS, RelocReject.WALL_INCONSISTENT,
        )
    }
}
