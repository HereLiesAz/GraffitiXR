package com.hereliesaz.graffitixr.ui.coop

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max

/*
 * Link, hand phone: a one-finger swipe left or right switches between this phone's view and the
 * tripod's. Design gestures own the rest of the screen, so the swipe must START in a band a quarter of
 * the screen tall at the top (below the layer bar, which scrolls sideways itself), and is claimed only
 * once it is clearly horizontal. Taps, vertical drags and two fingers reach the design untouched.
 */

internal enum class SwipeVerdict { UNDECIDED, OURS, NOT_OURS }

internal fun startsInSwipeBand(startY: Float, height: Int, topInset: Float): Boolean =
    startY >= topInset && startY <= topInset + height * 0.25f

internal fun classifySwipe(dx: Float, dy: Float, slop: Float): SwipeVerdict = when {
    max(abs(dx), abs(dy)) < slop -> SwipeVerdict.UNDECIDED
    abs(dx) > 2f * abs(dy) -> SwipeVerdict.OURS
    else -> SwipeVerdict.NOT_OURS
}

/** Put this on a common ancestor of the design surface and the overlays: it sees events before them. */
internal fun Modifier.linkViewSwipe(enabled: Boolean, topInset: () -> Float, onSwipe: () -> Unit): Modifier = composed {
    val swipe by rememberUpdatedState(onSwipe)
    val inset by rememberUpdatedState(topInset)
    if (!enabled) return@composed Modifier
    pointerInput(Unit) {
        val minDistance = 64.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!startsInSwipeBand(down.position.y, size.height, inset())) return@awaitEachGesture
            var claimed = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!claimed && event.changes.count { it.pressed } > 1) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val delta = change.position - down.position
                if (change.pressed && !claimed) {
                    when (classifySwipe(delta.x, delta.y, viewConfiguration.touchSlop)) {
                        SwipeVerdict.OURS -> claimed = true
                        SwipeVerdict.NOT_OURS -> break
                        SwipeVerdict.UNDECIDED -> Unit
                    }
                }
                if (claimed) event.changes.forEach { it.consume() }
                if (!change.pressed) {
                    if (claimed && abs(delta.x) >= minDistance) swipe()
                    break
                }
            }
        }
    }
}
