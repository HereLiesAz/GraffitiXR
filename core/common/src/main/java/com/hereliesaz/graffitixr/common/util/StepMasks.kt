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

    /** Like [Tones], with each coat's colour as 0xRRGGBB. */
    class Colours(val labels: ByteArray, val colours: IntArray)

    /** Colours closer than this (CIELAB) are one coat. */
    private const val SAME_COLOUR = 10.0
    private const val CHROMATIC = 40
    private const val CHROMATIC_SHARE = 0.02

    /** Whether enough of the picture ([rgb]: 0xRRGGBB, or -1 where transparent) is not grey. */
    fun colourful(rgb: IntArray): Boolean {
        var opaque = 0
        var chromatic = 0
        for (p in rgb) {
            if (p < 0) continue
            opaque++
            val r = p shr 16 and 0xFF
            val g = p shr 8 and 0xFF
            val b = p and 0xFF
            if (maxOf(r, g, b) - minOf(r, g, b) > CHROMATIC) chromatic++
        }
        return opaque > 0 && chromatic >= opaque * CHROMATIC_SHARE
    }

    /**
     * Splits a picture into at most [count] colours by k-means in CIELAB over a 15-bit histogram. The start
     * is the commonest colour and then whichever is worst served, so the same picture always splits the same
     * way. Paint order is by lightness, as for tones.
     */
    fun colours(rgb: IntArray, count: Int): Colours {
        require(count in 1..127)
        val number = IntArray(1 shl 15)
        val red = LongArray(1 shl 15)
        val green = LongArray(1 shl 15)
        val blue = LongArray(1 shl 15)
        val histogram = IntArray(256)
        for (p in rgb) {
            if (p < 0) continue
            val bin = bin(p)
            number[bin]++
            red[bin] += (p shr 16 and 0xFF).toLong()
            green[bin] += (p shr 8 and 0xFF).toLong()
            blue[bin] += (p and 0xFF).toLong()
            histogram[luma(p)]++
        }
        val bins = number.indices.filter { number[it] > 0 }.toIntArray()
        if (bins.isEmpty()) return Colours(ByteArray(rgb.size) { NONE }, IntArray(0))
        val lab = Array(bins.size) { i ->
            val b = bins[i]
            val n = number[b].toDouble()
            lab(red[b] / n, green[b] / n, blue[b] / n)
        }
        fun distance(a: DoubleArray, b: DoubleArray): Double =
            (a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2])
        val centres = mutableListOf(lab[bins.indices.maxByOrNull { number[bins[it]] } ?: 0].copyOf())
        val gap = DoubleArray(bins.size) { distance(lab[it], centres[0]) }
        while (centres.size < count) {
            var pick = -1
            var most = 0.0
            for (i in bins.indices) {
                if (gap[i] < SAME_COLOUR * SAME_COLOUR) continue
                val want = gap[i] * number[bins[i]]
                if (want > most) {
                    most = want
                    pick = i
                }
            }
            if (pick < 0) break
            val next = lab[pick].copyOf()
            centres += next
            for (i in bins.indices) gap[i] = minOf(gap[i], distance(lab[i], next))
        }
        fun nearestCentre(c: DoubleArray): Int = centres.indices.minByOrNull { distance(c, centres[it]) } ?: 0
        val of = IntArray(bins.size)
        repeat(30) {
            for (i in bins.indices) of[i] = nearestCentre(lab[i])
            val sum = Array(centres.size) { DoubleArray(3) }
            val n = LongArray(centres.size)
            for (i in bins.indices) {
                val w = number[bins[i]]
                for (d in 0 until 3) sum[of[i]][d] += lab[i][d] * w
                n[of[i]] += w.toLong()
            }
            for (k in centres.indices) if (n[k] > 0) for (d in 0 until 3) centres[k][d] = sum[k][d] / n[k]
        }
        for (i in bins.indices) of[i] = nearestCentre(lab[i])
        val used = of.distinct().sortedBy { centres[it][0] }
        val order = if (StencilTones.isDarkByArea(histogram)) used else used.reversed()
        val step = IntArray(centres.size)
        order.forEachIndexed { index, centre -> step[centre] = index }
        val stepOfBin = ByteArray(1 shl 15)
        val sum = Array(order.size) { LongArray(4) }
        for (i in bins.indices) {
            val b = bins[i]
            val s = step[of[i]]
            stepOfBin[b] = s.toByte()
            sum[s][0] += red[b]
            sum[s][1] += green[b]
            sum[s][2] += blue[b]
            sum[s][3] += number[b].toLong()
        }
        val labels = ByteArray(rgb.size) { i -> if (rgb[i] < 0) NONE else stepOfBin[bin(rgb[i])] }
        val colours = IntArray(order.size) { k ->
            val n = sum[k][3]
            ((sum[k][0] / n).toInt() shl 16) or ((sum[k][1] / n).toInt() shl 8) or (sum[k][2] / n).toInt()
        }
        return Colours(labels, colours)
    }

    private fun bin(p: Int): Int = (p shr 19 and 0x1F shl 10) or (p shr 11 and 0x1F shl 5) or (p shr 3 and 0x1F)

    private fun luma(p: Int): Int =
        ((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000

    private fun lab(r: Double, g: Double, b: Double): DoubleArray {
        fun linear(v: Double): Double {
            val c = v / 255.0
            return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        fun f(t: Double): Double = if (t > 0.008856) Math.cbrt(t) else 7.787 * t + 16.0 / 116.0
        val lr = linear(r)
        val lg = linear(g)
        val lb = linear(b)
        val x = f((0.4124 * lr + 0.3576 * lg + 0.1805 * lb) / 0.95047)
        val y = f(0.2126 * lr + 0.7152 * lg + 0.0722 * lb)
        val z = f((0.0193 * lr + 0.1192 * lg + 0.9505 * lb) / 1.08883)
        return doubleArrayOf(116 * y - 16, 500 * (x - y), 200 * (y - z))
    }

    /** How many pixels each of [coats] labels has. */
    fun areas(labels: ByteArray, coats: Int): IntArray {
        val areas = IntArray(coats)
        for (label in labels) if (label >= 0 && label < coats) areas[label.toInt()]++
        return areas
    }

    /** The paint order that covers the least first: `order[step]` is the coat painted at `step`. */
    fun smallestFirst(areas: IntArray): IntArray = areas.indices.sortedBy { areas[it] }.toIntArray()

    /** [labels] renumbered so that coat `order[step]` becomes `step`. */
    fun reorder(labels: ByteArray, order: IntArray): ByteArray {
        val step = ByteArray(order.size)
        order.forEachIndexed { index, coat -> step[coat] = index.toByte() }
        return ByteArray(labels.size) { i -> labels[i].let { if (it < 0) it else step[it.toInt()] } }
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
