package com.hereliesaz.graffitixr

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.common.timelapse.TimelapseFrame
import com.hereliesaz.graffitixr.common.timelapse.TimelapseMath
import com.hereliesaz.graffitixr.common.timelapse.TimelapseRecorder
import com.hereliesaz.graffitixr.design.theme.HudPillShape
import com.hereliesaz.graffitixr.design.theme.HudScrim
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.hereliesaz.graffitixr.design.R as DesignR

/** Shown while recording: a dot and the frames taken. It is chrome, so it is never in the video. */
@Composable
internal fun TimelapseIndicator(recorder: TimelapseRecorder) {
    val state by recorder.state.collectAsState()
    if (!state.recording) return
    Row(
        modifier = Modifier
            .background(HudScrim, HudPillShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).background(Color.White, CircleShape))
        Text(
            stringResource(DesignR.string.timelapse_indicator, state.frames),
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
        )
    }
}

/** One Overlay frame waiting to be drawn: the camera as shown, and whether the draw pass took it. */
internal class OverlayShot(val camera: ImageBitmap) {
    val recorded = CompletableDeferred<Unit>()
}

/**
 * Overlay's frame source. The camera comes from the preview as it is displayed; the caller's design
 * layer draws it and the design into [layer] on its next draw pass (see MainScreen), so placement,
 * curtain, gyro, blend and opacity are the screen's own.
 */
@Composable
internal fun OverlayTimelapseCapture(
    recorder: TimelapseRecorder,
    preview: PreviewView,
    layer: GraphicsLayer,
    onShot: (OverlayShot?) -> Unit,
) {
    LaunchedEffect(recorder, preview, layer) {
        while (true) {
            delay(POLL_MS)
            // No picture (camera starting, taken by another app, stopped): the frame is skipped.
            if (preview.previewStreamState.value != PreviewView.StreamState.STREAMING) continue
            if (!recorder.claimFrame(SystemClock.elapsedRealtime())) continue
            try {
                val camera = preview.bitmap ?: continue
                if (isCovered(camera)) continue
                val shot = OverlayShot(camera.asImageBitmap())
                onShot(shot)
                withTimeoutOrNull(DRAW_TIMEOUT_MS) { shot.recorded.await() } ?: continue
                // getPixels needs a software bitmap.
                val picture = layer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
                    ?: continue
                recorder.offer(TimelapseFrame(picture))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                timber.log.Timber.w(e, "Time-lapse: Overlay frame skipped")
            } catch (e: OutOfMemoryError) {
                timber.log.Timber.w(e, "Time-lapse: no memory for an Overlay frame")
            } finally {
                onShot(null)
            }
        }
    }
}

private fun isCovered(camera: Bitmap): Boolean {
    val thumb = Bitmap.createScaledBitmap(camera, 16, 16, true)
    val pixels = IntArray(thumb.width * thumb.height)
    thumb.copy(Bitmap.Config.ARGB_8888, false)?.getPixels(pixels, 0, thumb.width, 0, 0, thumb.width, thumb.height)
        ?: return false
    return TimelapseMath.isCameraCovered(pixels)
}

private const val POLL_MS = 250L
private const val DRAW_TIMEOUT_MS = 1_000L
