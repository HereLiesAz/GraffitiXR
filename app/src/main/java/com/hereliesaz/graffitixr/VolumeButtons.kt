package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.Stage

/** How long a whole unlock attempt has to land before it resets. */
internal const val VOLUME_UNLOCK_WINDOW_MS = 3500L

/** Trace ▸ Freeze's unlock beat: Up, Down, Up, Down (true = Up). */
private val UNLOCK_SEQUENCE = booleanArrayOf(true, false, true, false)

/**
 * What the two volume buttons do in the app: unlock a frozen screen (Up-Down-Up-Down), and Down alone steps
 * through a stencil's layers. An Up right before a Down is an unlock starting, so that Down never steps.
 * Fed each new press (not repeats); the clock is the caller's.
 */
internal class VolumeButtons {
    private var stage = 0
    private var firstPressAt = 0L
    private var upAt: Long? = null

    data class Press(
        /** Keep it from the system: no volume change. */
        val consumed: Boolean,
        /** The next beat of the unlock: pulse, so a gloved thumb knows it landed. */
        val buzz: Boolean = false,
        val unlock: Boolean = false,
        val nextLayer: Boolean = false,
    )

    /**
     * [locked] is the frozen screen; [layers] is true where a stencil with layers is being painted or traced.
     * With neither, the buttons stay the system's.
     */
    fun press(up: Boolean, now: Long, locked: Boolean, layers: Boolean): Press {
        // "Immediately before": the previous press was Up, recently enough to be the same attempt.
        val afterUp = upAt?.let { now - it <= VOLUME_UNLOCK_WINDOW_MS } == true
        upAt = if (up) now else null
        val nextLayer = !up && layers && !afterUp
        if (!locked) {
            stage = 0
            return Press(consumed = nextLayer, nextLayer = nextLayer)
        }
        // The deadline is for the whole attempt, from its first press: a per-press gap alone would let a
        // slow press-by-press sequence through, which a touch-lock bypass must not.
        if (stage != 0 && now - firstPressAt > VOLUME_UNLOCK_WINDOW_MS) stage = 0
        if (stage == 0) firstPressAt = now
        val expected = up == UNLOCK_SEQUENCE[stage]
        stage = when {
            expected -> stage + 1
            // A wrong beat may still be starting a fresh attempt.
            up == UNLOCK_SEQUENCE[0] -> { firstPressAt = now; 1 }
            else -> 0
        }
        val unlock = stage == UNLOCK_SEQUENCE.size
        if (unlock) stage = 0
        // Locked means no volume changes either.
        return Press(consumed = true, buzz = expected, unlock = unlock, nextLayer = nextLayer)
    }
}

/** Whether the screen in front of the user is one a stencil is painted or traced from. */
internal fun paintsFromLayers(mode: EditorMode, stage: Stage?): Boolean =
    stage == Stage.PAINT || mode == EditorMode.TRACE || mode == EditorMode.OVERLAY

/** The step after [selected] among [count] layers: All (null), 1, 2, …, then All again. */
internal fun nextLayer(selected: Int?, count: Int): Int? = when {
    selected == null -> 0.takeIf { count > 0 }
    selected + 1 < count -> selected + 1
    else -> null
}
