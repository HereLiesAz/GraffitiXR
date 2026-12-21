package com.hereliesaz.graffitixr.design.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hereliesaz.graffitixr.design.R

/** The screen side a frozen curtain swipe started from; the curtain covers from that side to the finger. */
enum class LockSwipeEdge { LEFT, RIGHT, TOP, BOTTOM }

/**
 * Blocks every touch while frozen, with two deliberate exceptions the user still needs:
 * - one finger swiped from off the picture (a screen side) onto it, in any of the four directions,
 *   pulls the curtain: [onCurtain] gets the side it started from and how far across the screen it reached;
 * - two fingers dragged vertically change opacity: [onOpacityDelta] gets the change (up is positive,
 *   300dp of travel = 1.0).
 * When the gesture ends ([onGestureEnd]) the host resets the curtain and eases opacity back.
 * Every new finger-down is reported ([onTouchDown]) so rapid taps can surface the unfreeze hint.
 * Unlock itself stays on the volume buttons (see MainActivity.dispatchKeyEvent): a resting hand or paper
 * being traced over the screen must not be able to brush it by accident.
 */
@Composable
fun TouchLockOverlay(
    isLocked: Boolean,
    onTouchDown: () -> Unit = {},
    onCurtain: (LockSwipeEdge, Float) -> Unit = { _, _ -> },
    onOpacityDelta: (Float) -> Unit = {},
    onGestureEnd: (curtainUsed: Boolean, opacityUsed: Boolean) -> Unit = { _, _ -> },
) {
    if (!isLocked) return
    val currentTouchDown by rememberUpdatedState(onTouchDown)
    val currentCurtain by rememberUpdatedState(onCurtain)
    val currentOpacity by rememberUpdatedState(onOpacityDelta)
    val currentEnd by rememberUpdatedState(onGestureEnd)
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(100f)
            .background(Color.Transparent)
            .pointerInput(Unit) {
                val slop = 12.dp.toPx()
                val opacityRange = 300.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    currentTouchDown()
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    // A curtain swipe must begin in the outer fifth of the screen: off the picture.
                    var edge: LockSwipeEdge? = null
                    var undecided = true
                    var twoFinger = false
                    var curtainUsed = false
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Main)
                        if (ev.changes.any { it.changedToDown() }) currentTouchDown()
                        val pressed = ev.changes.filter { it.pressed }
                        ev.changes.forEach { it.consume() }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            twoFinger = true
                            val dy = pressed.map { it.position.y - it.previousPosition.y }.average().toFloat()
                            if (dy != 0f) currentOpacity(-dy / opacityRange)
                            continue
                        }
                        if (twoFinger) continue
                        val ch = pressed[0]
                        val dx = ch.position.x - down.position.x
                        val dy = ch.position.y - down.position.y
                        if (undecided && maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) > slop) {
                            undecided = false
                            val x0 = down.position.x
                            val y0 = down.position.y
                            edge = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                                when {
                                    x0 < w * 0.2f -> LockSwipeEdge.LEFT
                                    x0 > w * 0.8f -> LockSwipeEdge.RIGHT
                                    else -> null
                                }
                            } else {
                                when {
                                    y0 < h * 0.2f -> LockSwipeEdge.TOP
                                    y0 > h * 0.8f -> LockSwipeEdge.BOTTOM
                                    else -> null
                                }
                            }
                        }
                        if (edge != null) curtainUsed = true
                        when (edge) {
                            LockSwipeEdge.LEFT -> currentCurtain(LockSwipeEdge.LEFT, (ch.position.x / w).coerceIn(0f, 1f))
                            LockSwipeEdge.RIGHT -> currentCurtain(LockSwipeEdge.RIGHT, ((w - ch.position.x) / w).coerceIn(0f, 1f))
                            LockSwipeEdge.TOP -> currentCurtain(LockSwipeEdge.TOP, (ch.position.y / h).coerceIn(0f, 1f))
                            LockSwipeEdge.BOTTOM -> currentCurtain(LockSwipeEdge.BOTTOM, ((h - ch.position.y) / h).coerceIn(0f, 1f))
                            null -> Unit
                        }
                    }
                    // The finger left the screen: the host drops the curtain and eases opacity back in.
                    currentEnd(curtainUsed && !twoFinger, twoFinger)
                }
            }
    )
}

@Composable
fun UnlockInstructionsPopup(visible: Boolean) {
    AnimatedVisibility(visible, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }, modifier = Modifier.fillMaxSize().zIndex(200f)) {
        Box(Modifier.fillMaxSize().padding(bottom = 120.dp), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.background(Color.Black.copy(0.8f), RoundedCornerShape(16.dp)).padding(24.dp, 16.dp)) {
                Text(stringResource(R.string.unlock_hint), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
    }
}
