package com.hereliesaz.graffitixr.common.util

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Where the camera looks to follow one stroke: at [stations] places along it, a row of probes across it. The
 * middle ones are the band the artist's line may fall in; the outer two on each side are bare wall the line
 * does not reach, which tell light from paint and a clear view from a hand in the way.
 *
 * @property points x,y per probe in picture pixels, station by station, [OFFSETS] order.
 */
class StrokeProbes(val stations: Int, val points: FloatArray) {
    companion object {
        /** Across the stroke, in tolerances. */
        internal val OFFSETS = floatArrayOf(-2.5f, -1.9f, -1f, -2f / 3, -1f / 3, 0f, 1f / 3, 2f / 3, 1f, 1.9f, 2.5f)
        val ACROSS = OFFSETS.size
        private const val MIN_STATIONS = 8
        private const val MAX_STATIONS = 40

        /** How far to either side of the stroke a drawn line still counts, in picture pixels. */
        fun tolerance(width: Int, height: Int): Float = max(3f, max(width, height) / 70f)

        fun of(stroke: LineStroke, width: Int, height: Int): StrokeProbes {
            val tol = tolerance(width, height)
            val stations = (stroke.length / tol).roundToInt().coerceIn(MIN_STATIONS, MAX_STATIONS)
            val p = stroke.points
            fun at(distance: Float): Pair<Float, Float> {
                var left = distance.coerceIn(0f, stroke.length)
                for (i in 2 until p.size step 2) {
                    val l = hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1])
                    if (left <= l && l > 0f) {
                        return (p[i - 2] + (p[i] - p[i - 2]) * left / l) to (p[i - 1] + (p[i + 1] - p[i - 1]) * left / l)
                    }
                    left -= l
                }
                return p[p.size - 2] to p[p.size - 1]
            }
            val out = FloatArray(stations * ACROSS * 2)
            for (s in 0 until stations) {
                val d = stroke.length * (s + 0.5f) / stations
                val (x, y) = at(d)
                val (ax, ay) = at(d - tol)
                val (bx, by) = at(d + tol)
                val l = hypot(bx - ax, by - ay)
                val nx = if (l > 0f) -(by - ay) / l else 0f
                val ny = if (l > 0f) (bx - ax) / l else 1f
                for (k in 0 until ACROSS) {
                    out[(s * ACROSS + k) * 2] = x + nx * OFFSETS[k] * tol
                    out[(s * ACROSS + k) * 2 + 1] = y + ny * OFFSETS[k] * tol
                }
            }
            return StrokeProbes(stations, out)
        }
    }
}

/**
 * Follows the artist along one stroke from the camera's brightness readings at [StrokeProbes], each compared
 * with how the wall looked when the stroke began. It errs towards not moving on: a station is drawn only after
 * [HITS] clear views in a row show a narrow change across it with the wall on both sides unchanged, and a view
 * it cannot judge (a hand, a shadow's edge, out of the picture) counts for nothing.
 *
 * A reading is one luminance (0..255) per probe, negative where the camera does not see it.
 */
class StrokeFollower(val stations: Int) {
    private val across = StrokeProbes.ACROSS
    private val early = ArrayList<FloatArray>()
    private var base: FloatArray? = null
    private val hits = IntArray(stations)
    private val misses = IntArray(stations)
    private val done = BooleanArray(stations)
    private var blind = 0

    /** Which stations the camera has seen drawn, first to last along the stroke. */
    val drawn: List<Boolean> get() = done.toList()

    /** Takes one reading; true once the stroke is mostly drawn and this view shows it. */
    fun add(reading: FloatArray): Boolean {
        if (reading.size != stations * across) return false
        val before = base ?: run {
            settle(reading)
            return false
        }
        val gain = FloatArray(stations) { -1f }
        for (s in 0 until stations) {
            val from = s * across
            if ((0 until across).any { reading[from + it] < 0f || before[from + it] < 0f }) continue
            gain[s] = median(FLANKS.map { reading[from + it] / max(DARKEST, before[from + it]) })
        }
        val seen = gain.filter { it >= 0f }
        if (seen.isEmpty()) return false
        val light = median(seen)
        if (light < MIN_LIGHT || light > MAX_LIGHT) return false

        // How far the bare wall beside the stroke strays from its earlier self: the noise a line must beat.
        val strays = ArrayList<Float>()
        for (s in 0 until stations) if (gain[s] >= 0f) {
            for (k in FLANKS) strays.add(abs(residual(reading, before, s, k, gain[s])))
        }
        // The wall beside the stroke must still be itself, probe for probe, at one small sideways slip for
        // the whole stroke. Neighbours alone would forgive a hand: any skin falls within a rough wall's range.
        val slips = (-1..1).map { slip ->
            FloatArray(stations) { s ->
                if (gain[s] < 0f) Float.MAX_VALUE else FLANKS.map { k ->
                    val was = before[s * across + (k + slip).coerceIn(0, across - 1)]
                    abs(reading[s * across + k] - was * light)
                }.let(::median)
            }
        }
        val strayed = slips.minBy { slip -> median(slip.filter { it < Float.MAX_VALUE }) }
        if (median(strayed.filter { it < Float.MAX_VALUE }) > MAX_STRAY) return false
        val delta = max(MIN_DELTA, NOISE_MARGIN * median(strays))

        var clear = 0
        var shown = 0
        for (s in 0 until stations) {
            val g = gain[s]
            if (g < 0f || g < light * (1 - GAIN_SPREAD) || g > light * (1 + GAIN_SPREAD)) continue
            val from = s * across
            val left = (ratio(reading, before, from) + ratio(reading, before, from + 1)) / 2
            val right = (ratio(reading, before, from + across - 2) + ratio(reading, before, from + across - 1)) / 2
            if (abs(left - right) > SIDES_APART * g) continue
            if (strayed[s] > delta || FLANKS.any { abs(residual(reading, before, s, it, g)) > delta }) continue
            var darker = 0
            var lighter = 0
            for (k in BAND) {
                val r = residual(reading, before, s, k, g)
                if (r < -delta) darker++ else if (r > delta) lighter++
            }
            // A line is narrow. The whole band changing is something over the wall, or too near to call.
            val changed = max(darker, lighter)
            if (darker + lighter >= BAND.count()) continue
            clear++
            if (changed > 0) {
                shown++
                misses[s] = 0
                if (++hits[s] >= HITS) done[s] = true
            } else {
                hits[s] = 0
                if (++misses[s] >= MISSES) done[s] = false
            }
        }

        if (clear * 10 < stations * 3 && done.none { it }) {
            // It has not seen the wall since the stroke began: what it took for the wall was not.
            if (++blind >= REBASE) restart()
        } else {
            blind = 0
        }
        val covered = done.count { it }
        var gap = 0
        var longest = 0
        for (d in done) {
            gap = if (d) 0 else gap + 1
            longest = max(longest, gap)
        }
        return covered * 100 >= stations * COVERED_PERCENT && longest <= max(1, stations * 15 / 100) &&
            clear * 10 >= stations * 6 && shown * 10 >= clear * 7
    }

    private fun restart() {
        base = null
        early.clear()
        hits.fill(0)
        misses.fill(0)
        done.fill(false)
        blind = 0
    }

    /** The wall as the stroke began: the median of [BASELINE] steady views in a row. */
    private fun settle(reading: FloatArray) {
        if (reading.count { it >= 0f } * 10 < reading.size * 7) {
            early.clear()
            return
        }
        early.lastOrNull()?.let { last ->
            val moved = reading.indices.filter { reading[it] >= 0f && last[it] >= 0f }.map { abs(reading[it] - last[it]) }
            if (moved.isEmpty() || median(moved) > STEADY) early.clear()
        }
        early.add(reading.copyOf())
        if (early.size < BASELINE) return
        base = FloatArray(reading.size) { i ->
            if (early.any { it[i] < 0f }) -1f else median(early.map { it[i] })
        }
        early.clear()
    }

    private fun ratio(reading: FloatArray, before: FloatArray, i: Int) = reading[i] / max(DARKEST, before[i])

    /**
     * How far probe [k] of station [s] is outside what it and its neighbours across looked like, in this
     * light: negative darker, positive lighter. The neighbours forgive a view that has shifted by a probe.
     */
    private fun residual(reading: FloatArray, before: FloatArray, s: Int, k: Int, gain: Float): Float {
        var low = Float.MAX_VALUE
        var high = 0f
        for (j in max(0, k - 1)..minOf(across - 1, k + 1)) {
            val b = before[s * across + j]
            if (b < low) low = b
            if (b > high) high = b
        }
        val v = reading[s * across + k]
        return if (v < low * gain) v - low * gain else if (v > high * gain) v - high * gain else 0f
    }

    private fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val s = values.sorted()
        return (s[(s.size - 1) / 2] + s[s.size / 2]) / 2
    }

    private companion object {
        val FLANKS = listOf(0, 1, StrokeProbes.ACROSS - 2, StrokeProbes.ACROSS - 1)
        val BAND = 2..StrokeProbes.ACROSS - 3
        const val BASELINE = 3
        const val HITS = 3
        const val MISSES = 2
        const val REBASE = 20
        const val COVERED_PERCENT = 80
        const val STEADY = 8f
        const val DARKEST = 8f
        const val MIN_DELTA = 16f
        const val NOISE_MARGIN = 4f
        const val MAX_STRAY = 8f
        const val MIN_LIGHT = 0.4f
        const val MAX_LIGHT = 2.5f
        const val GAIN_SPREAD = 0.25f
        const val SIDES_APART = 0.2f
    }
}

/** Where the camera is to look, for one stroke: [uv] on the wall texture, [id] naming the set. */
class ProbeRequest(val id: Int, val uv: FloatArray)
