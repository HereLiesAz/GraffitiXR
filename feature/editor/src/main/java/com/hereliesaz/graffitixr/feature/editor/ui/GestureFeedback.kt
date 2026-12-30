// FILE: feature/editor/src/main/java/com/hereliesaz/graffitixr/feature/editor/ui/GestureFeedback.kt
package com.hereliesaz.graffitixr.feature.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.EditorUiState
import com.hereliesaz.graffitixr.design.components.RotationAxisFeedback

/**
 * Whether the gesture on screen moves nothing. In DESIGN gestures move the picture, which the image lock
 * pins; in every other mode they move that mode's placement, which only its transform lock pins.
 */
internal fun isGestureLocked(state: EditorUiState): Boolean =
    if (state.editorMode == EditorMode.DESIGN) state.design?.isImageLocked == true
    else state.modeAdjustments[state.editorMode]?.isTransformLocked == true

/**
 * The one rotation-axis read-out, in every mode: up while a gesture that moves something is on screen,
 * and briefly after the axis is cycled. The host places it, once.
 */
@Composable
fun GestureFeedback(state: EditorUiState, onFeedbackShown: () -> Unit, modifier: Modifier = Modifier) {
    // The cycle's flag is cleared here, not by the chip's visibility, which a gesture may already hold up.
    LaunchedEffect(state.showRotationAxisFeedback) {
        if (state.showRotationAxisFeedback) onFeedbackShown()
    }
    RotationAxisFeedback(
        axis = state.activeRotationAxis,
        visible = state.showRotationAxisFeedback || (state.gestureInProgress && !isGestureLocked(state)),
        modifier = modifier,
    )
}
