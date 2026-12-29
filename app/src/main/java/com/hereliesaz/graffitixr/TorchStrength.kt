package com.hereliesaz.graffitixr

import androidx.compose.ui.Modifier
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.camera.core.TorchState
import com.hereliesaz.graffitixr.feature.ar.ArViewModel
import com.hereliesaz.graffitixr.common.model.ArUiState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.camera.view.LifecycleCameraController
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import compose.conveyance.foundation.ConveyScrubAxis
import compose.conveyance.foundation.ConveyScrubField
import compose.conveyance.foundation.ConveyScrubShape
import compose.conveyance.foundation.ConveyScrubSize
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import com.hereliesaz.graffitixr.design.R as DesignR

/**
 * Where the flashlight's brightness can be set: only where CameraX drives it (Overlay, and AR on a phone
 * without ARCore). ARCore holds the camera in AR otherwise and offers the torch on or off, nothing between.
 */
internal fun torchStrengthApplies(mode: EditorMode, torchOn: Boolean, arCoreResolved: Boolean, arCore: Boolean): Boolean =
    torchOn && (mode == EditorMode.OVERLAY || (mode == EditorMode.AR && arCoreResolved && !arCore))

/** The brightness scrub field. Draws nothing unless [active] and this phone's torch has levels. */
@Composable
internal fun TorchStrengthField(controller: LifecycleCameraController, active: Boolean) {
    var max by remember { mutableIntStateOf(0) }
    // 0 until chosen or read from the camera.
    var level by rememberSaveable { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(controller, active, owner) {
        max = 0
        if (!active) return@LaunchedEffect
        // Every return to the screen: the camera reopens, then the torch, at its default strength.
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            repeat(TORCH_READY_TRIES) {
                val info = controller.cameraInfo
                if (info != null && controller.torchState.value == TorchState.ON) {
                    max = if (info.isTorchStrengthSupported) info.maxTorchStrengthLevel else 0
                    if (level in 1..max) controller.cameraControl?.setTorchStrengthLevel(level)
                    else level = info.torchStrengthLevel.value ?: max
                    return@repeatOnLifecycle
                }
                delay(TORCH_READY_WAIT_MS)
            }
        }
    }
    if (!active || max < 2) return
    CameraScrub(stringResource(DesignR.string.nav_light), level, 1..max) {
        level = it
        controller.cameraControl?.setTorchStrengthLevel(it)
    }
}

/** Exposure and, with the flashlight on, its brightness on the shared camera. Nothing when it is not in use. */
@Composable
internal fun SharedCameraFields(state: ArUiState, viewModel: ArViewModel) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.exposureMax > state.exposureMin) {
            CameraScrub(
                stringResource(DesignR.string.camera_exposure), state.exposure,
                state.exposureMin..state.exposureMax, viewModel::setCameraExposure,
            )
        }
        if (state.isFlashlightOn && state.torchLevelMax > 1) {
            CameraScrub(
                stringResource(DesignR.string.nav_light),
                state.torchLevel.takeIf { it > 0 } ?: state.torchLevelMax,
                1..state.torchLevelMax, viewModel::setCameraTorchLevel,
            )
        }
    }
}

@Composable
private fun CameraScrub(label: String, value: Int, range: IntRange, onValue: (Int) -> Unit) {
    ConveyScrubField(
        modifier = Modifier.helped(HelpTopic.TORCH),
        value = value.toFloat(),
        onValueChange = { onValue(it.roundToInt().coerceIn(range.first, range.last)) },
        label = label,
        axis = ConveyScrubAxis.Vertical,
        size = ConveyScrubSize.Diameter(76.dp),
        shape = ConveyScrubShape.Square,
        colors = GxrConvey.scrubColors(),
        valueRange = range.first.toFloat()..range.last.toFloat(),
        step = 1f,
    )
}

private const val TORCH_READY_TRIES = 15
private const val TORCH_READY_WAIT_MS = 300L
