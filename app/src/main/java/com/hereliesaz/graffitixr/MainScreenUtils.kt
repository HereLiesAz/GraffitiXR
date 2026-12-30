package com.hereliesaz.graffitixr

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.scale
import com.hereliesaz.graffitixr.common.model.ArUiState
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.EditorUiState
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.theme.HotPink
import com.hereliesaz.graffitixr.design.theme.Cyan
import kotlin.math.atan2

/**
 * Angle in degrees to rotate an up-pointing arrow so it points from the screen centre toward a
 * target at ([dx], [dy]) in screen coordinates (y-down). Compass-convention: 0° = up,
 * CW-positive, matching `Modifier.rotate`.
 */
internal fun screenSpaceArrowAngleDeg(dx: Float, dy: Float): Float =
    Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()

/**
 * Angle in degrees to rotate an up-pointing arrow so it points from the screen centre toward a
 * target at view-space direction ([lx], [ly]) (camera-right / camera-up, y-up). Compass-convention:
 * 0° = up, CW-positive, matching `Modifier.rotate`.
 */
internal fun viewSpaceArrowAngleDeg(lx: Float, ly: Float): Float =
    Math.toDegrees(atan2(lx.toDouble(), ly.toDouble())).toFloat()

/**
 * The Doodle (AR target) is off screen: behind the camera, or past a rough half-FOV. 0.45 approximates
 * tan(half-FOV) for a typical phone camera's horizontal field of view (~63° full FOV); no per-device FOV
 * is plumbed in here. Shared by the arrow and by anything else that needs to know the image has left the view.
 */
internal fun isDoodleOffscreen(lx: Float, ly: Float, lz: Float): Boolean =
    lz > 0 || Math.abs(lx) > 0.45f || Math.abs(ly) > 0.45f

/**
 * Whether the AR arrow toward the Doodle may be drawn. Not while ARCore has lost tracking: the direction
 * comes from the anchor's last known place, and it contradicted the search card ("BEHIND" beside
 * "You're facing it", device session 2026-12-07). The card is the guide then.
 */
internal fun showsDoodleArrow(arUiState: ArUiState): Boolean =
    arUiState.isAnchorEstablished && arUiState.isScanning

private val ARROW_ORBIT = 150.dp
/** From the arrow's centre to the farthest corner of the arrow and its labels, at any angle. */
private val ARROW_REACH = 44.dp   // 40 dp arrow + two 12 sp lines

/**
 * How far from the middle of the free area (between the top HUD and the bottom chrome) the arrow sits:
 * [ARROW_ORBIT], or less where the area is too small for the arrow to stay inside it.
 */
internal fun offscreenArrowRadius(freeWidth: Dp, freeHeight: Dp): Dp =
    minOf(ARROW_ORBIT, minOf(freeWidth, freeHeight) / 2 - ARROW_REACH).coerceAtLeast(0.dp)

/** Whichever image [OffscreenIndicators] would point an arrow at is off screen right now. */
internal fun isArtworkOffscreen(
    uiState: EditorUiState,
    arUiState: ArUiState,
    screenSize: IntSize,
    modeAdj: ModeAdjustment,
): Boolean {
    if (screenSize.width <= 0 || screenSize.height <= 0) return false
    val layer = uiState.design
    if (layer != null && uiState.editorMode != EditorMode.AR) {
        val cx = screenSize.width / 2f + modeAdj.offsetX + modeAdj.scale * layer.offset.x
        val cy = screenSize.height / 2f + modeAdj.offsetY + modeAdj.scale * layer.offset.y
        return cx < 0 || cx > screenSize.width || cy < 0 || cy > screenSize.height
    }
    if (uiState.editorMode == EditorMode.AR && arUiState.isAnchorEstablished) {
        val (lx, ly, lz) = arUiState.anchorRelativeDirection ?: return false
        return isDoodleOffscreen(lx, ly, lz)
    }
    return false
}

@Composable
fun OffscreenIndicators(
    uiState: EditorUiState,
    arUiState: ArUiState,
    screenSize: IntSize,
    modeAdj: ModeAdjustment = ModeAdjustment(),
    modifier: Modifier = Modifier,
    /** What the top HUD and the bottom chrome take: the arrow stays between them. */
    topClearance: Dp = 0.dp,
    bottomClearance: Dp = 0.dp,
) {
    if (screenSize.width <= 0 || screenSize.height <= 0) return

    // 1. Indicator for Active Layer (HotPink). Excluded from AR mode, matching MainScreen.kt's
    // 2D layer draw (`uiState.editorMode != EditorMode.AR`) — the active-layer graphicsLayer isn't
    // even composed in AR mode, so this indicator shouldn't point at it either.
    val activeLayer = uiState.design
    if (activeLayer != null && uiState.editorMode != EditorMode.AR) {
        val centerX = screenSize.width / 2f
        val centerY = screenSize.height / 2f

        // Mirrors MainScreen.kt's composition: the outer graphicsLayer applies modeAdj's
        // offset/scale, then the inner Image applies the layer's own offset.
        val layerCenterX = centerX + modeAdj.offsetX + modeAdj.scale * activeLayer.offset.x
        val layerCenterY = centerY + modeAdj.offsetY + modeAdj.scale * activeLayer.offset.y

        if (layerCenterX < 0 || layerCenterX > screenSize.width || layerCenterY < 0 || layerCenterY > screenSize.height) {
            DirectionalIndicator(
                angle = screenSpaceArrowAngleDeg(layerCenterX - centerX, layerCenterY - centerY),
                label = stringResource(DesignR.string.stage_picture),
                color = HotPink,
                modifier = modifier.padding(top = topClearance, bottom = bottomClearance)
            )
        }
    }

    // 2. Indicator for Target (Cyan) - AR Mode only
    if (uiState.editorMode == EditorMode.AR && showsDoodleArrow(arUiState)) {
        val relDir = arUiState.anchorRelativeDirection
        if (relDir != null) {
            val (lx, ly, lz) = relDir
            
            // If lz > 0, it's behind the camera. 
            // If lz < 0, it's in front.
            // We want the indicator if it's offscreen.
            
            // 0.45 approximates tan(half-FOV) for a typical phone camera's horizontal field of
            // view (~63° full FOV); there's no per-device FOV plumbed in here, so this is a
            // deliberately rough stand-in rather than 0.8f (~53° off-axis), which was far wider
            // than any real phone's half-FOV and so rarely fired for targets genuinely offscreen.
            val isOffscreen = isDoodleOffscreen(lx, ly, lz)
            
            if (isOffscreen) {
                // relDir is in view space: +x = camera-right, +y = up, +z = behind the camera.
                DirectionalIndicator(
                    angle = viewSpaceArrowAngleDeg(lx, ly),
                    label = stringResource(DesignR.string.offscreen_doodle),
                    color = Cyan,
                    modifier = modifier.padding(top = topClearance, bottom = bottomClearance),
                    distance = if (lz > 0) stringResource(DesignR.string.offscreen_behind) else null
                )
            }
        }
    }
}

@Composable
private fun DirectionalIndicator(
    angle: Float,
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    distance: String? = null
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val radius = offscreenArrowRadius(maxWidth, maxHeight)
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .rotate(angle)
                .offset(y = -radius),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Just the arrow, in the indicator's colour: no disc behind it.
            Icon(
                imageVector = Icons.Default.ArrowUpward,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(40.dp)
            )
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier.rotate(-angle), // Keep text upright
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = label,
                    color = color,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                if (distance != null) {
                    Text(
                        text = distance,
                        color = color,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}
