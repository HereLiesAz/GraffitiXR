// FILE: feature/editor/src/main/java/com/hereliesaz/graffitixr/feature/editor/EditorUi.kt
package com.hereliesaz.graffitixr.feature.editor

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.common.model.*
import com.hereliesaz.graffitixr.design.components.AdjustmentsPanel
import com.hereliesaz.graffitixr.design.components.AdjustmentsState
import com.hereliesaz.graffitixr.feature.editor.ui.GestureFeedback
import com.hereliesaz.graffitixr.design.theme.AppStrings

private val AXIS_READOUT_HEIGHT = 44.dp

@Composable
fun EditorUi(
    actions: EditorViewModel,
    uiState: EditorUiState,
    isTouchLocked: Boolean,
    strings: AppStrings,
    isCapturingDoodle: Boolean = false,
    /** Height of the host's top HUD: what this overlay pins to the top starts below it. */
    topClearance: androidx.compose.ui.unit.Dp = 56.dp,
) {
    val configuration = LocalConfiguration.current
    val screenHeight = configuration.screenHeightDp.dp
    val isLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE

    Box(modifier = Modifier.fillMaxSize()) {

        // At the top: the stage chrome's bar and tray own the bottom of the screen, and the colour
        // balance knobs (all this panel still draws) collided with them there.
        Column(
            modifier = Modifier.align(Alignment.TopCenter).padding(top = topClearance + 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // The rotation-axis read-out has its own slot above the knobs: a fixed height, so it neither
            // overprints them nor moves them when it comes and goes.
            Box(Modifier.height(AXIS_READOUT_HEIGHT), contentAlignment = Alignment.TopCenter) {
                GestureFeedback(state = uiState, onFeedbackShown = actions::onFeedbackShown)
            }

            // Integrated Adjustments Panel (Knobs + Undo/Redo)
            val overlayLayer = uiState.design?.let {
                OverlayLayer(
                    id = it.id,
                    name = it.name,
                    uri = it.uri ?: android.net.Uri.EMPTY,
                    opacity = it.opacity,
                    brightness = it.brightness,
                    contrast = it.contrast,
                    saturation = it.saturation,
                    colorBalanceR = it.colorBalanceR,
                    colorBalanceG = it.colorBalanceG,
                    colorBalanceB = it.colorBalanceB,
                    isImageLocked = it.isImageLocked,
                    isInverted = it.isInverted
                )
            }

            // Modes (anything but the Design screen) show the finished design with off-rail adjustment
            // knobs; undo/redo sit beneath those knobs here too, so every mode keeps history controls.
            val inMode = uiState.editorMode != EditorMode.DESIGN
            // In a Mode the adjust knobs drive the whole-design mode adjustment (which always exists),
            // not the active layer — so they work without a selected layer and tone the whole design.
            val modeAdj = if (inMode) uiState.modeAdjustments[uiState.editorMode] ?: ModeAdjustment() else null
            AdjustmentsPanel(
                state = AdjustmentsState(
                    hideUiForCapture = uiState.hideUiForCapture,
                    isTouchLocked = isTouchLocked,
                    hasImage = uiState.design != null,
                    isArMode = uiState.editorMode == EditorMode.AR,
                    hasHistory = uiState.undoCount > 0 || uiState.redoCount > 0,
                    undoCount = uiState.undoCount,
                    redoCount = uiState.redoCount,
                    isResetActive = uiState.transformStash != null,
                    isRightHanded = uiState.isRightHanded,
                    isCapturingDoodle = isCapturingDoodle,
                    activeLayer = overlayLayer,
                    // History lives in the stage chrome (app StageChrome); this panel no longer draws a row under it.
                    showUndoRedo = false,
                    canvasBackground = uiState.canvasBackground,
                ),
                // In a Mode the adjust knobs are the off-rail tools (opacity/saturation/…); in Design
                // they're rail-triggered via the Adjust panel. Hidden while capturing a target so they
                // don't overlap the target-creation dialog.
                // Off: the stage chrome's tray (Picture, Paint) is the tone control now. The knob row drew under
                // the stage bar and collided with the Place chips and the history chips.
                showKnobs = false,
                showColorBalance = uiState.activePanel == EditorPanel.COLOR,
                isLandscape = isLandscape,
                screenHeight = screenHeight,
                onOpacityChange = actions::onOpacityChanged,
                onBrightnessChange = actions::onBrightnessChanged,
                onContrastChange = actions::onContrastChanged,
                onSaturationChange = actions::onSaturationChanged,
                onColorBalanceRChange = actions::onColorBalanceRChanged,
                onColorBalanceGChange = actions::onColorBalanceGChanged,
                onColorBalanceBChange = actions::onColorBalanceBChanged,
                onUndo = actions::onUndoClicked,
                onRedo = actions::onRedoClicked,
                onReset = actions::onResetClicked,
                onAdjustmentStart = actions::onAdjustmentStart,
                onAdjustmentEnd = actions::onAdjustmentEnd,
                strings = strings,
                modeOpacity = modeAdj?.opacity,
                modeBrightness = modeAdj?.brightness,
                modeContrast = modeAdj?.contrast,
                modeSaturation = modeAdj?.saturation,
            )
        }
    }
}
