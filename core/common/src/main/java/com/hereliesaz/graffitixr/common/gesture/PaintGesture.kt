package com.hereliesaz.graffitixr.common.gesture

import kotlin.math.abs
import kotlin.math.hypot

/** The screen edge a curtain was pulled from. */
enum class CurtainEdge { LEFT, RIGHT }

/**
 * A curtain across the picture. [fraction] (0..1) is the share of the screen width it covers, measured
 * from [edge]. Zero means no curtain; [edge] is then meaningless.
 */
data class Curtain(val edge: CurtainEdge = CurtainEdge.LEFT, val fraction: Float = 0f) {
    val isNone: Boolean get() = fraction <= 0f

    companion object { val NONE = Curtain() }
}

/** The axis a touch locked to on its first movement past slop. */
enum class GestureAxis { NONE, VERTICAL, HORIZONTAL }

/** Where the current touch is: [PRESSED] is a still finger that can still become a hold or a tap. */
enum class GesturePhase { IDLE, PRESSED, DRAGGING, HOLD_FIRED }

/** Tunables, in dp so the reducer stays density-free; [pxPerDp] converts to the pixels the inputs use. */
data class PaintGestureConfig(
    val pxPerDp: Float = 1f,
    val slopDp: Float = SLOP_DP,
    val edgeZoneDp: Float = EDGE_ZONE_DP,
    val grabZoneDp: Float = GRAB_ZONE_DP,
    val opacityRangeDp: Float = OPACITY_RANGE_DP,
) {
    internal val slopPx get() = slopDp * pxPerDp
    internal val edgeZonePx get() = edgeZoneDp * pxPerDp
    internal val grabZonePx get() = grabZoneDp * pxPerDp
    internal val opacityRangePx get() = opacityRangeDp * pxPerDp

    companion object {
        /** Movement a touch may make and still count as a press (hold / tap). */
        const val SLOP_DP = 8f
        /** A touch starting within this distance of a screen edge can pull a curtain. */
        const val EDGE_ZONE_DP = 24f
        /** A touch starting within this distance of a held curtain's edge grabs it (spec: ~32dp). */
        const val GRAB_ZONE_DP = 32f
        /** Vertical drag that sweeps opacity across its whole 0..1 range: 300dp up = +1.0. */
        const val OPACITY_RANGE_DP = 300f
        /** How long a still press must last to open the controls tray. The caller owns the timer. */
        const val HOLD_MS = 450L
    }
}

/**
 * Everything the Paint-stage reducer remembers. [curtain] and [opacity] outlive a touch; the rest is the
 * current touch's bookkeeping and is reset by Up. Callers set [opacity] (copy) before Down to sync it
 * with the app's current value.
 */
data class PaintGestureState(
    val curtain: Curtain = Curtain.NONE,
    val opacity: Float = 1f,
    val axis: GestureAxis = GestureAxis.NONE,
    val phase: GesturePhase = GesturePhase.IDLE,
    internal val width: Float = 0f,
    internal val downX: Float = 0f,
    internal val downY: Float = 0f,
    /** Edge the touch started on when it may pull a new curtain; null otherwise. */
    internal val pullEdge: CurtainEdge? = null,
    /** The touch started on a held curtain's edge. */
    internal val grabbed: Boolean = false,
    /** The grabbed curtain's edge, kept for the touch because the curtain itself may be cleared mid-drag. */
    internal val grabEdge: CurtainEdge = CurtainEdge.LEFT,
    // Anchors recorded when the axis locks, so locking never makes the value jump by the slop travelled.
    internal val anchorX: Float = 0f,
    internal val anchorY: Float = 0f,
    internal val anchorOpacity: Float = 0f,
    internal val anchorFraction: Float = 0f,
)

sealed interface PaintGestureInput {
    data class Down(val x: Float, val y: Float, val width: Float, val height: Float) : PaintGestureInput
    data class Move(val x: Float, val y: Float) : PaintGestureInput
    /** Finger lifted (or the touch was cancelled). */
    data object Up : PaintGestureInput
    /** The caller's hold timer ran out ([PaintGestureConfig.HOLD_MS] after the last still moment). */
    data object HoldElapsed : PaintGestureInput
    /** The "show whole picture" action: clears the curtain. */
    data object ShowWhole : PaintGestureInput
}

/**
 * The outputs of one input. [opacity] / [curtain] are non-null only when that value changed, so the
 * caller pushes only what moved. [openTray] is an event, true on exactly one result per hold. [tap] is a
 * press released without moving or holding.
 */
data class PaintGestureResult(
    val state: PaintGestureState,
    val opacity: Float? = null,
    val curtain: Curtain? = null,
    val openTray: Boolean = false,
    val tap: Boolean = false,
)

/**
 * Pure reducer for the locked Paint stage, where the whole screen is one surface:
 *
 * - A vertical drag adjusts opacity (up = more; [PaintGestureConfig.OPACITY_RANGE_DP] sweeps 0..1).
 * - A horizontal drag from a screen edge pulls a [Curtain] that hides the picture behind the finger. It
 *   holds where the finger lifts. A later horizontal drag starting on the curtain's edge (grab zone)
 *   continues hiding or, reversed, reveals; dragging it fully back clears it.
 * - A still press of [PaintGestureConfig.HOLD_MS] opens the tray (event only).
 *
 * The first movement past slop locks the axis to the larger delta (a tie goes vertical) for the rest of
 * that touch; the other axis is ignored. A horizontal lock on a touch that began neither on a screen edge
 * nor on the curtain does nothing. While a curtain is held, a screen-edge touch does not start a second.
 */
object PaintGestureReducer {

    fun reduce(
        state: PaintGestureState,
        input: PaintGestureInput,
        config: PaintGestureConfig = PaintGestureConfig(),
    ): PaintGestureResult = when (input) {
        is PaintGestureInput.Down -> down(state, input, config)
        is PaintGestureInput.Move -> move(state, input, config)
        PaintGestureInput.Up -> up(state)
        PaintGestureInput.HoldElapsed ->
            if (state.phase == GesturePhase.PRESSED) {
                PaintGestureResult(state.copy(phase = GesturePhase.HOLD_FIRED), openTray = true)
            } else PaintGestureResult(state)
        PaintGestureInput.ShowWhole ->
            if (state.curtain.isNone) PaintGestureResult(state)
            else PaintGestureResult(state.copy(curtain = Curtain.NONE), curtain = Curtain.NONE)
    }

    /** The x of the curtain's leading edge in a screen [width] wide. */
    fun curtainEdgeX(curtain: Curtain, width: Float): Float = when (curtain.edge) {
        CurtainEdge.LEFT -> curtain.fraction * width
        CurtainEdge.RIGHT -> width - curtain.fraction * width
    }

    private fun down(s: PaintGestureState, i: PaintGestureInput.Down, c: PaintGestureConfig): PaintGestureResult {
        val w = i.width
        val grabbed = !s.curtain.isNone && w > 0f && abs(i.x - curtainEdgeX(s.curtain, w)) <= c.grabZonePx
        val pull = when {
            grabbed || !s.curtain.isNone || w <= 0f -> null
            i.x <= c.edgeZonePx -> CurtainEdge.LEFT
            i.x >= w - c.edgeZonePx -> CurtainEdge.RIGHT
            else -> null
        }
        return PaintGestureResult(
            s.copy(
                axis = GestureAxis.NONE, phase = GesturePhase.PRESSED, width = w,
                downX = i.x, downY = i.y, pullEdge = pull, grabbed = grabbed, grabEdge = s.curtain.edge,
            )
        )
    }

    private fun move(s: PaintGestureState, i: PaintGestureInput.Move, c: PaintGestureConfig): PaintGestureResult =
        when (s.phase) {
            GesturePhase.IDLE, GesturePhase.HOLD_FIRED -> PaintGestureResult(s)
            GesturePhase.PRESSED -> {
                val dx = i.x - s.downX
                val dy = i.y - s.downY
                if (hypot(dx, dy) <= c.slopPx) {
                    PaintGestureResult(s)
                } else {
                    val axis = if (abs(dx) > abs(dy)) GestureAxis.HORIZONTAL else GestureAxis.VERTICAL
                    val locked = s.copy(
                        axis = axis, phase = GesturePhase.DRAGGING,
                        anchorX = i.x, anchorY = i.y, anchorOpacity = s.opacity, anchorFraction = s.curtain.fraction,
                    )
                    // The locking move is applied too, so a fast flick is not delayed by one event.
                    apply(locked, i, c)
                }
            }
            GesturePhase.DRAGGING -> apply(s, i, c)
        }

    private fun apply(s: PaintGestureState, i: PaintGestureInput.Move, c: PaintGestureConfig): PaintGestureResult =
        when (s.axis) {
            GestureAxis.VERTICAL -> {
                val next = (s.anchorOpacity + (s.anchorY - i.y) / c.opacityRangePx).coerceIn(0f, 1f)
                if (next == s.opacity) PaintGestureResult(s)
                else PaintGestureResult(s.copy(opacity = next), opacity = next)
            }
            GestureAxis.HORIZONTAL -> horizontal(s, i, c)
            GestureAxis.NONE -> PaintGestureResult(s)
        }

    private fun horizontal(s: PaintGestureState, i: PaintGestureInput.Move, c: PaintGestureConfig): PaintGestureResult {
        val w = s.width
        if (w <= 0f) return PaintGestureResult(s)
        val pull = s.pullEdge
        val next: Curtain = when {
            pull != null -> {
                // The curtain's edge sits under the finger.
                val f = when (pull) {
                    CurtainEdge.LEFT -> i.x / w
                    CurtainEdge.RIGHT -> (w - i.x) / w
                }.coerceIn(0f, 1f)
                Curtain(pull, f)
            }
            s.grabbed -> {
                // The edge moves by the finger's travel since the lock, in the hiding direction.
                val dir = if (s.grabEdge == CurtainEdge.LEFT) 1f else -1f
                // The finger keeps its offset from the edge it grabbed, so it could never reach the screen
                // edge to clear or fill: a finger within the edge zone of either end snaps to that end.
                val toOrigin = if (s.grabEdge == CurtainEdge.LEFT) i.x else w - i.x
                val f = when {
                    toOrigin <= c.edgeZonePx -> 0f
                    w - toOrigin <= c.edgeZonePx -> 1f
                    else -> (s.anchorFraction + dir * (i.x - s.anchorX) / w).coerceIn(0f, 1f)
                }
                Curtain(s.grabEdge, f)
            }
            else -> return PaintGestureResult(s)
        }
        // Fully back means none, whichever edge it was.
        val normalised = if (next.isNone) Curtain.NONE else next
        val unchanged = normalised == s.curtain || (normalised.isNone && s.curtain.isNone)
        return if (unchanged) PaintGestureResult(s)
        else PaintGestureResult(s.copy(curtain = normalised), curtain = normalised)
    }

    private fun up(s: PaintGestureState): PaintGestureResult {
        val tap = s.phase == GesturePhase.PRESSED
        return PaintGestureResult(
            s.copy(axis = GestureAxis.NONE, phase = GesturePhase.IDLE, pullEdge = null, grabbed = false),
            tap = tap,
        )
    }
}
