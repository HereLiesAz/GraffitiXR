// FILE: core/common/src/main/java/com/hereliesaz/graffitixr/common/util/StepMasks.kt
package com.hereliesaz.graffitixr.common.util

/**
 * The pixel logic of Learning, with no OpenCV or Android so it runs (and is tested) on the JVM.
 *
 * A tone picture is one label per pixel: the index of its coat in paint order, or [NONE] where the picture
 * is transparent. A coat's mask is cut from the labels when it is wanted, so one 8-bit mask exists at a time.
 */
object StepMasks {
    const val NONE: Byte = -1

    /** Speck size on the wall, and as a fraction of the width when the size on the wall is not known. */
    private const val SPECK_METERS = 0.02f
    private const val SPECK_FRACTION = 0.006f

    /**
     * [labels] in paint order, and [tones] the mean luminance (0..255) of each coat. [tones] may be shorter
     * than asked for: a picture with two greys has two coats.
     */
    class Tones(val labels: ByteArray, val tones: IntArray)

    /**
     * Splits a picture into at most [count] tones by 1-D k-means on luminance, started at the quantiles so
     * the same picture always splits the same way. Paint order follows the stencil: a picture that is mostly
     * dark is painted dark to light, a mostly light one light to dark.
     *
     * [luma] holds 0..255 per pixel, or -1 where the pixel is transparent.
     */
    fun tones(luma: IntArray, count: Int): Tones {
        require(count in 1..127)
        val histogram = IntArray(256)
        for (v in luma) if (v >= 0) histogram[v]++
        val centres = centres(histogram, count)
        if (centres.isEmpty()) return Tones(ByteArray(luma.size) { NONE }, IntArray(0))
        val toneOf = IntArray(256) { v -> nearest(centres, v) }
        // Only tones some pixel actually falls in, darkest first.
        val used = (0..255).filter { histogram[it] > 0 }.map { toneOf[it] }.distinct().sorted()
        val dark = StencilTones.isDarkByArea(histogram)
        val order = if (dark) used else used.reversed()
        val step = IntArray(centres.size)
        order.forEachIndexed { index, tone -> step[tone] = index }
        val labels = ByteArray(luma.size) { i -> if (luma[i] < 0) NONE else step[toneOf[luma[i]]].toByte() }
        val sum = LongArray(order.size)
        val n = LongArray(order.size)
        for (v in 0..255) {
            if (histogram[v] == 0) continue
            val s = step[toneOf[v]]
            sum[s] += v.toLong() * histogram[v]
            n[s] += histogram[v].toLong()
        }
        return Tones(labels, IntArray(order.size) { (sum[it] / n[it]).toInt() })
    }

    private fun nearest(centres: DoubleArray, v: Int): Int {
        var best = 0
        for (k in 1 until centres.size) if (kotlin.math.abs(v - centres[k]) < kotlin.math.abs(v - centres[best])) best = k
        return best
    }

    private fun centres(histogram: IntArray, count: Int): DoubleArray {
        val present = (0..255).filter { histogram[it] > 0 }
        if (present.size <= count) return DoubleArray(present.size) { present[it].toDouble() }
        val total = histogram.sum()
        val centres = DoubleArray(count) { k ->
            val target = (2 * k + 1) / (2.0 * count) * total
            var seen = 0
            present.firstOrNull { seen += histogram[it]; seen >= target }?.toDouble() ?: 255.0
        }
        repeat(50) {
            val sum = DoubleArray(count)
            val n = IntArray(count)
            for (v in present) {
                val k = nearest(centres, v)
                sum[k] += v.toDouble() * histogram[v]
                n[k] += histogram[v]
            }
            for (k in 0 until count) if (n[k] > 0) centres[k] = sum[k] / n[k]
        }
        centres.sort()
        return centres
    }

    /**
     * Each covered pixel takes the commonest label of its 3x3 neighbourhood (its own on a tie), which
     * takes the ragged edge off tone areas. Transparency is unchanged.
     */
    fun smooth(labels: ByteArray, width: Int, height: Int): ByteArray {
        require(labels.size == width * height)
        val out = labels.copyOf()
        val count = IntArray(128)
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val own = labels[i].toInt()
            if (own < 0) continue
            val seen = IntArray(9)
            var size = 0
            for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                    val v = labels[ny * width + nx].toInt()
                    if (v < 0) continue
                    if (count[v]++ == 0) seen[size++] = v
                }
            }
            var best = own
            for (k in 0 until size) if (count[seen[k]] > count[best]) best = seen[k]
            for (k in 0 until size) count[seen[k]] = 0
            out[i] = best.toByte()
        }
        return out
    }

    /**
     * Connected areas smaller than [minArea] pixels (4-connected) take the label that borders them most, so
     * every covered pixel stays covered. A speck with nothing but transparency round it is left alone.
     */
    fun dropSpecks(labels: ByteArray, width: Int, height: Int, minArea: Int): ByteArray {
        require(labels.size == width * height)
        val out = labels.copyOf()
        if (minArea <= 1) return out
        val visited = BooleanArray(labels.size)
        val queue = IntArray(labels.size)
        val border = IntArray(128)
        val step = intArrayOf(-1, 1, -width, width)
        for (start in labels.indices) {
            val label = out[start]
            if (visited[start] || label == NONE) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            border.fill(0)
            while (head < tail) {
                val i = queue[head++]
                val x = i % width
                for (d in step) {
                    val j = i + d
                    if (j < 0 || j >= labels.size || (d == -1 && x == 0) || (d == 1 && x == width - 1)) continue
                    val other = out[j]
                    if (other == label) {
                        if (!visited[j]) {
                            visited[j] = true
                            queue[tail++] = j
                        }
                    } else if (other != NONE) {
                        border[other.toInt()]++
                    }
                }
            }
            if (tail >= minArea) continue
            var best = -1
            for (k in border.indices) if (border[k] > 0 && (best < 0 || border[k] > border[best])) best = k
            if (best >= 0) for (n in 0 until tail) out[queue[n]] = best.toByte()
        }
        return out
    }

    /**
     * The smallest area worth painting, in mask pixels: about 2 cm across on the wall when the picture's
     * width there ([wallWidthMeters]) is known, else a small fraction of the picture.
     */
    fun minSpeckArea(maskWidth: Int, wallWidthMeters: Float?): Int {
        val side = if (wallWidthMeters != null && wallWidthMeters > 0f) {
            SPECK_METERS / wallWidthMeters * maskWidth
        } else {
            SPECK_FRACTION * maskWidth
        }.coerceIn(3f, maxOf(3f, maskWidth / 20f))
        return (side * side).toInt()
    }

    /**
     * The 8-bit mask of coat [step]: 255 where it is painted. With [coverUnder] it also fills everything the
     * later coats will go over.
     */
    fun mask(labels: ByteArray, step: Int, coverUnder: Boolean): ByteArray = ByteArray(labels.size) { i ->
        val label = labels[i].toInt()
        if (label == step || (coverUnder && label > step)) 255.toByte() else 0
    }
}
