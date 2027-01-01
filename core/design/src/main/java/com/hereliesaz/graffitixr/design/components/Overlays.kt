package com.hereliesaz.graffitixr.design.components

import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Offset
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
import com.hereliesaz.graffitixr.common.gesture.Curtain
import com.hereliesaz.graffitixr.common.gesture.PaintGestureConfig
import com.hereliesaz.graffitixr.common.gesture.PaintGestureInput
import com.hereliesaz.graffitixr.common.gesture.PaintGestureReducer
import com.hereliesaz.graffitixr.common.gesture.PaintGestureState
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.hereliesaz.graffitixr.design.R

/**
 * Blocks every touch while frozen. With [gestures] (frozen AR, where the hand holds a can, not the screen)
 * the two gestures the Paint stage already has still work, run through the same [PaintGestureReducer] so
 * they cannot drift apart; without them (frozen Trace, a lightbox under a hand on paper) nothing does:
 * - one finger from a screen edge pulls (or grabs and moves) the curtain, in any of the four directions;
 * - two fingers dragged vertically anywhere change opacity (300dp = 1.0).
 * [curtain] / [opacity] read the current values when a touch begins; [onCurtain] / [onOpacity] receive changes.
 * [onOpacityStart] and [onOpacityEnd] bracket the [onOpacity] calls of one touch.
 * Every new finger-down is reported ([onTouchDown]) so rapid taps can surface the unfreeze hint.
 * Unlock itself stays on the volume buttons (see MainActivity.dispatchKeyEvent): a resting hand or paper
 * being traced over the screen must not be able to brush it by accident.
 */
@Composable
fun TouchLockOverlay(
    isLocked: Boolean,
    gestures: Boolean = true,
    onTouchDown: () -> Unit = {},
    curtain: () -> Curtain = { Curtain.NONE },
    opacity: () -> Float = { 1f },
    onCurtain: (Curtain) -> Unit = {},
    onOpacity: (Float) -> Unit = {},
    onOpacityStart: () -> Unit = {},
    onOpacityEnd: () -> Unit = {},
    /** With [gestures] off, each contact as it is read: its id, place, the overlay's size, and whether it is still down. */
    onContact: (Long, Offset, IntSize, Boolean) -> Unit = { _, _, _, _ -> },
) {
    if (!isLocked) return
    val currentContact by rememberUpdatedState(onContact)
    val currentGestures by rememberUpdatedState(gestures)
    val currentTouchDown by rememberUpdatedState(onTouchDown)
    val currentGetCurtain by rememberUpdatedState(curtain)
    val currentGetOpacity by rememberUpdatedState(opacity)
    val currentOnCurtain by rememberUpdatedState(onCurtain)
    val currentOnOpacity by rememberUpdatedState(onOpacity)
    val currentOnOpacityStart by rememberUpdatedState(onOpacityStart)
    val currentOnOpacityEnd by rememberUpdatedState(onOpacityEnd)
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(100f)
            .background(Color.Transparent)
            .pointerInput(Unit) {
                val cfg = PaintGestureConfig(pxPerDp = density)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    currentTouchDown()
                    if (!currentGestures) {
                        // Swallow the whole touch: it neither draws the curtain nor changes opacity.
                        currentContact(down.id.value, down.position, size, true)
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            if (ev.changes.any { it.changedToDown() }) currentTouchDown()
                            ev.changes.forEach {
                                currentContact(it.id.value, it.position, size, it.pressed)
                                it.consume()
                            }
                        } while (ev.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    var g = PaintGestureState(curtain = currentGetCurtain(), opacity = currentGetOpacity())
                    var opacityStarted = false
                    fun push(input: PaintGestureInput) {
                        val r = PaintGestureReducer.reduce(g, input, cfg)
                        g = r.state
                        r.opacity?.let {
                            if (!opacityStarted) {
                                opacityStarted = true
                                currentOnOpacityStart()
                            }
                            currentOnOpacity(it)
                        }
                        r.curtain?.let { currentOnCurtain(it) }
                    }
                    // The end is reported even if the touch is cancelled (unfrozen mid-drag).
                    try {
                        push(PaintGestureInput.Down(down.position.x, down.position.y, w, h))
                        var twoFinger = false
                        var baseY = 0f
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            if (ev.changes.any { it.changedToDown() }) currentTouchDown()
                            val pressed = ev.changes.filter { it.pressed }
                            ev.changes.forEach { it.consume() }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                val cy = pressed.map { it.position.y }.average().toFloat()
                                if (!twoFinger) {
                                    twoFinger = true
                                    push(PaintGestureInput.Up)
                                    // A fresh touch in mid-screen with no curtain in play, so the pair can only mean
                                    // opacity; its travel is the pair's vertical travel.
                                    g = PaintGestureState(curtain = Curtain.NONE, opacity = currentGetOpacity())
                                    push(PaintGestureInput.Down(w / 2f, h / 2f, w, h))
                                    baseY = cy
                                } else {
                                    push(PaintGestureInput.Move(w / 2f, h / 2f + (cy - baseY)))
                                }
                                continue
                            }
                            if (twoFinger) continue
                            push(PaintGestureInput.Move(pressed[0].position.x, pressed[0].position.y))
                        }
                        push(PaintGestureInput.Up)
                    } finally {
                        if (opacityStarted) currentOnOpacityEnd()
                    }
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
