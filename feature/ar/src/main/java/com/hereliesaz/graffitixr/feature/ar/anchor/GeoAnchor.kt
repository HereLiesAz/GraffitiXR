package com.hereliesaz.graffitixr.feature.ar.anchor

/**
 * Where the wall stands on Earth, as ARCore Geospatial measured it: latitude, longitude, altitude, an
 * East-Up-South quaternion (x, y, z, w) and a key for the Doodle it belongs to.
 */
data class GeoAnchor(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val quaternion: FloatArray,
    val doodleKey: Int,
) {
    fun toList(): List<Double> =
        listOf(latitude, longitude, altitude) + quaternion.map { it.toDouble() } + doodleKey.toDouble()

    companion object {
        /** Street View positioning is well inside these; GPS alone is not. */
        const val MAX_HORIZONTAL_M = 3.0
        const val MAX_YAW_DEG = 10.0

        fun accurate(horizontalMeters: Double, yawDegrees: Double): Boolean =
            horizontalMeters <= MAX_HORIZONTAL_M && yawDegrees <= MAX_YAW_DEG

        /** The stored record, or null when it is missing, malformed or another Doodle's. */
        fun of(record: List<Double>, doodleKey: Int): GeoAnchor? {
            if (record.size != 8 || record.any { !it.isFinite() } || record[7].toInt() != doodleKey) return null
            return GeoAnchor(record[0], record[1], record[2], FloatArray(4) { record[3 + it].toFloat() }, doodleKey)
        }
    }
}

/** What the renderer needs from the open project to keep and use its [GeoAnchor]. */
data class GeoProject(val id: String, val doodleKey: Int, val record: List<Double>)
