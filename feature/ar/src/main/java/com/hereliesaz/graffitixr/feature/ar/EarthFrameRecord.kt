package com.hereliesaz.graffitixr.feature.ar

import kotlin.math.abs
import kotlin.math.acos

/**
 * Decides when the earth-frame record (earth←doodle rotation, 9 floats row-major, then the camera
 * centre in the doodle frame, 3 floats) is worth writing to the project: when it is new, or the
 * rotation moved more than [RESAVE_ANGLE_RAD] or the centre more than [RESAVE_CENTRE_UNITS]. Saves
 * are rare on purpose: each one rewrites project.json.
 */
object EarthFrameRecord {
    const val SIZE = 12
    const val RESAVE_ANGLE_RAD = 0.035f // ~2°
    const val RESAVE_CENTRE_UNITS = 0.25f // doodle-frame units (metres-scale)

    fun worthSaving(saved: List<Float>, fresh: FloatArray): Boolean {
        if (fresh.size != SIZE || fresh.any { !it.isFinite() }) return false
        if (saved.size != SIZE) return true
        // trace(Rsᵀ·Rf) = Σ saved_i · fresh_i
        var trace = 0f
        for (i in 0 until 9) trace += saved[i] * fresh[i]
        val angle = acos(((trace - 1f) / 2f).coerceIn(-1f, 1f))
        if (angle > RESAVE_ANGLE_RAD) return true
        for (i in 9 until 12) if (abs(saved[i] - fresh[i]) > RESAVE_CENTRE_UNITS) return true
        return false
    }
}
