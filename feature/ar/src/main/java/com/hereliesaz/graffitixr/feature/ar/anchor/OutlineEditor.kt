package com.hereliesaz.graffitixr.feature.ar.anchor

import com.hereliesaz.graffitixr.feature.ar.anchor.SurfaceOutline.Validity

/**
 * The state machine behind drawing the surface outline with a crosshair (tasks/todo.md "Surface
 * outline"). Pure: it knows nothing about the camera. The caller turns each shutter press into a
 * wall-plane point (x, y metres, the design's base frame) and hands it to [place].
 *
 *  - Drawing: each [place] drops a corner. A press near the first corner (with three or more placed)
 *    closes the shape, if the result is a valid polygon.
 *  - Closed: a [place] near a corner grabs it; the next [place] drops it there (if the polygon stays
 *    valid). A press that is near no corner does nothing, so a stray tap cannot damage a finished shape.
 *  - [undo] removes the last corner while drawing, or reopens a closed shape; [removeGrabbed] deletes
 *    the grabbed corner (keeping at least three); [clear] starts over.
 */
class OutlineEditor(
    initial: FloatArray = FloatArray(0),
    closed: Boolean = false,
    /** How near (m) a press must be to the first corner to close, or to a corner to grab it. */
    private val reachM: Float = DEFAULT_REACH_M,
) {
    enum class Outcome { ADDED, CLOSED, GRABBED, MOVED, REMOVED, REFUSED_CROSSES, REFUSED_INVALID, NOTHING_NEAR, BAD_INPUT }

    private var pts: FloatArray = initial.copyOf()
    var isClosed: Boolean = closed && SurfaceOutline.validate(initial) == Validity.OK
        private set
    /** Index of the corner being carried, or null. Only while closed. */
    var grabbed: Int? = null
        private set

    /** A copy of the corners, flat `[x0, y0, x1, y1, ...]`. */
    val points: FloatArray get() = pts.copyOf()
    val vertexCount: Int get() = SurfaceOutline.vertexCount(pts)
    val areaM2: Float get() = if (isClosed) SurfaceOutline.area(pts) else 0f

    /** Length of the edge ending at the newest corner while drawing, or of every edge once closed. */
    fun edgeLengths(): FloatArray =
        if (isClosed) SurfaceOutline.edgeLengths(pts)
        else FloatArray((vertexCount - 1).coerceAtLeast(0)) { SurfaceOutline.edgeLength(pts, it) }

    /** Whether the outline may be saved: closed and valid. */
    val canSave: Boolean get() = isClosed && SurfaceOutline.validate(pts) == Validity.OK

    fun place(x: Float, y: Float): Outcome {
        if (!x.isFinite() || !y.isFinite()) return Outcome.BAD_INPUT
        return if (isClosed) placeClosed(x, y) else placeOpen(x, y)
    }

    private fun placeOpen(x: Float, y: Float): Outcome {
        if (SurfaceOutline.closesAt(pts, x, y, reachM)) {
            return if (SurfaceOutline.validate(pts) == Validity.OK) {
                isClosed = true
                Outcome.CLOSED
            } else {
                Outcome.REFUSED_INVALID
            }
        }
        if (!SurfaceOutline.canExtend(pts, x, y)) return Outcome.REFUSED_CROSSES
        if (vertexCount >= GuestLimit.MAX_VERTICES) return Outcome.REFUSED_INVALID
        pts += floatArrayOf(x, y)
        return Outcome.ADDED
    }

    private fun placeClosed(x: Float, y: Float): Outcome {
        val held = grabbed
        if (held == null) {
            val near = SurfaceOutline.nearestVertex(pts, x, y, reachM) ?: return Outcome.NOTHING_NEAR
            grabbed = near
            return Outcome.GRABBED
        }
        val moved = pts.copyOf().also { it[2 * held] = x; it[2 * held + 1] = y }
        if (SurfaceOutline.validate(moved) != Validity.OK) return Outcome.REFUSED_CROSSES
        pts = moved
        grabbed = null
        return Outcome.MOVED
    }

    /** Drop the carried corner back where it was. */
    fun release() { grabbed = null }

    /** Delete the carried corner, keeping a valid polygon of at least three. */
    fun removeGrabbed(): Outcome {
        val held = grabbed ?: return Outcome.NOTHING_NEAR
        if (vertexCount <= SurfaceOutline.MIN_VERTICES) return Outcome.REFUSED_INVALID
        val next = FloatArray(pts.size - 2)
        var o = 0
        for (i in 0 until vertexCount) if (i != held) { next[o++] = pts[2 * i]; next[o++] = pts[2 * i + 1] }
        if (SurfaceOutline.validate(next) != Validity.OK) return Outcome.REFUSED_INVALID
        pts = next
        grabbed = null
        return Outcome.REMOVED
    }

    /** Remove the newest corner while drawing; reopen (without removing anything) a closed shape. */
    fun undo(): Boolean {
        grabbed = null
        if (isClosed) { isClosed = false; return true }
        if (pts.size < 2) return false
        pts = pts.copyOf(pts.size - 2)
        return true
    }

    fun clear() { pts = FloatArray(0); isClosed = false; grabbed = null }

    private object GuestLimit { const val MAX_VERTICES = 64 }   // the co-op policy's cap

    companion object {
        const val DEFAULT_REACH_M = 0.2f
    }
}
