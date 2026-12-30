package com.hereliesaz.graffitixr.feature.editor

import com.hereliesaz.graffitixr.common.model.StepPlan
import com.hereliesaz.graffitixr.common.util.LineArt
import com.hereliesaz.graffitixr.common.util.LineHit
import com.hereliesaz.graffitixr.common.util.ProbeRequest
import com.hereliesaz.graffitixr.common.util.StrokeFollower
import com.hereliesaz.graffitixr.common.util.StrokeProbes

/** Follows the current stroke: asks for probes, and judges what comes back. Main thread only. */
internal class LineWatch {
    private var key: List<Any>? = null
    private var follower: StrokeFollower? = null
    private var request: ProbeRequest? = null
    private var lastFrame = -1f
    private var ids = 0

    /** The probes for [plan]'s stroke on a picture turned by [rotationDegrees]; the same object while it is the same stroke. */
    fun watch(art: LineArt, plan: StepPlan, rotationDegrees: Float): ProbeRequest? {
        val stroke = art.strokes.getOrNull(plan.line) ?: return stop()
        val next = listOf(art, plan.line, rotationDegrees)
        if (next == key) return request
        key = next
        val probes = StrokeProbes.of(stroke, art.width, art.height)
        val uv = FloatArray(probes.points.size)
        for (i in uv.indices step 2) {
            val (u, v) = LineHit.toTexture(probes.points[i], probes.points[i + 1], art.width, art.height, rotationDegrees)
            uv[i] = u
            uv[i + 1] = v
        }
        follower = StrokeFollower(probes.stations)
        return ProbeRequest(++ids, uv).also { request = it }
    }

    fun stop(): ProbeRequest? {
        key = null
        follower = null
        request = null
        return null
    }

    /** What has been seen drawn of the current stroke. */
    val drawn: List<Boolean> get() = follower?.drawn.orEmpty()

    /**
     * One reading from the engine, {frame, id, luminance…}. True once the stroke is covered; a reading for
     * another stroke, or one already taken, counts for nothing.
     */
    fun read(reading: FloatArray): Boolean {
        val current = request ?: return false
        if (reading.size < 2 || reading[1] != current.id.toFloat() || reading[0] == lastFrame) return false
        lastFrame = reading[0]
        return follower?.add(reading.copyOfRange(2, reading.size)) == true
    }
}
