package com.hereliesaz.graffitixr.common.util

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The geometry under a line network's "ink" map: which strokes it is made of and in what order. The
 * artist never sees these polylines; they order and follow the drawing, whose own pixels are shown.
 *
 * Hysteresis threshold, pinholes filled, Zhang-Suen thinning, tracing of the one-pixel skeleton,
 * short spurs pruned, the straightest ends joined into long strokes, specks dropped, smoothed and
 * simplified. Pure and deterministic: the same map always gives the same strokes in the same order.
 * All distances are fractions of the map's longer side.
 */
object StrokeTracer {

    class Settings(
        val low: Float = 0.12f,
        val high: Float = 0.35f,
        /** Dead-end branches off a junction shorter than this are removed. */
        val spur: Float = 0.035f,
        /** Finished strokes shorter than this are dropped as specks. */
        val minLength: Float = 0.035f,
        /** Free ends this close, and in line, are joined across the gap. */
        val gap: Float = 0.012f,
        /** The sharpest turn a stroke is carried through where two ends meet. */
        val maxTurnDegrees: Float = 60f,
        /** Holes smaller than this square are filled first; thinning would turn each into a mesh. */
        val hole: Float = 0.016f,
    )

    /**
     * @param ink row-major, [width] x [height]; 0 is paper, 1 is a line.
     * @return polylines as x0,y0,x1,y1… in pixel-index coordinates of the map, longest first
     *   (ties: top to bottom, then left to right). A closed stroke repeats its first point.
     */
    fun trace(ink: FloatArray, width: Int, height: Int, settings: Settings = Settings()): List<FloatArray> {
        require(width > 0 && height > 0 && ink.size == width * height) { "ink map size" }
        val long = max(width, height).toFloat()
        val mask = hysteresis(ink, width, height, settings.low, settings.high)
        val holeSide = long * settings.hole
        fillHoles(mask, width, height, (holeSide * holeSide).toInt())
        thin(mask, width, height)
        var graph = graph(mask, width, height)
        graph = prune(graph, long * settings.spur)
        graph = prune(graph, long * settings.spur / 2)
        val joined = join(graph, settings.maxTurnDegrees, max(2f, long * settings.gap))
        val minLength = long * settings.minLength
        return order(joined.filter { length(it) >= minLength }.map { simplify(smooth(it), SIMPLIFY) })
    }

    /** Pixels above [low] that touch, directly or through others, a pixel above [high]. */
    internal fun hysteresis(ink: FloatArray, w: Int, h: Int, low: Float, high: Float): BooleanArray {
        val keep = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var tail = 0
        for (i in ink.indices) if (ink[i] > high) { keep[i] = true; queue[tail++] = i }
        var head = 0
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            for (k in 0 until 8) {
                val nx = x + DX[k]
                val ny = y + DY[k]
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val j = ny * w + nx
                if (!keep[j] && ink[j] > low) { keep[j] = true; queue[tail++] = j }
            }
        }
        return keep
    }

    /** Sets every 4-connected patch of background no larger than [maxArea] pixels. */
    internal fun fillHoles(mask: BooleanArray, w: Int, h: Int, maxArea: Int) {
        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        for (start in mask.indices) {
            if (mask[start] || seen[start]) continue
            var head = 0
            var tail = 0
            seen[start] = true
            queue[tail++] = start
            while (head < tail) {
                val i = queue[head++]
                val x = i % w
                val y = i / w
                for (k in 1 until 8 step 2) { // the odd entries are the four straight neighbours
                    val nx = x + DX[k]
                    val ny = y + DY[k]
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (!seen[j] && !mask[j]) { seen[j] = true; queue[tail++] = j }
                }
            }
            if (tail <= maxArea) for (n in 0 until tail) mask[queue[n]] = true
        }
    }

    /** Zhang-Suen thinning, in place: what is left is one pixel wide and keeps its connections. */
    internal fun thin(mask: BooleanArray, w: Int, h: Int) {
        var live = mask.indices.filter { mask[it] }.toIntArray()
        val doomed = IntArray(live.size)
        val p = BooleanArray(8) // north, then clockwise
        var changed = true
        while (changed) {
            changed = false
            for (step in 0..1) {
                var count = 0
                for (i in live) {
                    if (!mask[i]) continue
                    val x = i % w
                    val y = i / w
                    for (k in 0 until 8) {
                        val nx = x + CX[k]
                        val ny = y + CY[k]
                        p[k] = nx >= 0 && ny >= 0 && nx < w && ny < h && mask[ny * w + nx]
                    }
                    var set = 0
                    var rises = 0
                    for (k in 0 until 8) {
                        if (p[k]) set++ else if (p[(k + 1) % 8]) rises++
                    }
                    if (set < 2 || set > 6 || rises != 1) continue
                    val keep = if (step == 0) {
                        (p[0] && p[2] && p[4]) || (p[2] && p[4] && p[6])
                    } else {
                        (p[0] && p[2] && p[6]) || (p[0] && p[4] && p[6])
                    }
                    if (!keep) doomed[count++] = i
                }
                for (n in 0 until count) mask[doomed[n]] = false
                if (count > 0) changed = true
            }
            if (changed) live = live.filter { mask[it] }.toIntArray()
        }
    }

    /** A stretch of skeleton between nodes [a] and [b] (-1: a loop with no node). */
    internal class Edge(val a: Int, val b: Int, val points: FloatArray)

    /** Splits the skeleton into edges between its ends and junctions (touching junction pixels are one). */
    internal fun graph(mask: BooleanArray, w: Int, h: Int): List<Edge> {
        // Diagonal neighbours count only when no straight neighbour already links the two.
        val adj = HashMap<Int, IntArray>()
        val pixels = mask.indices.filter { mask[it] }
        val found = IntArray(8)
        fun set(x: Int, y: Int) = x >= 0 && y >= 0 && x < w && y < h && mask[y * w + x]
        for (i in pixels) {
            val x = i % w
            val y = i / w
            var n = 0
            for (k in 0 until 8) {
                val dx = DX[k]
                val dy = DY[k]
                if (!set(x + dx, y + dy)) continue
                if (dx != 0 && dy != 0 && (set(x + dx, y) || set(x, y + dy))) continue
                found[n++] = (y + dy) * w + x + dx
            }
            adj[i] = found.copyOf(n)
        }

        val node = HashMap<Int, Int>()
        val centres = ArrayList<FloatArray>()
        for (i in pixels) {
            val degree = adj.getValue(i).size
            if (degree == 2 || i in node) continue
            val id = centres.size
            val cluster = arrayListOf(i)
            node[i] = id
            if (degree > 2) {
                var head = 0
                while (head < cluster.size) {
                    for (n in adj.getValue(cluster[head++])) {
                        if (n !in node && adj.getValue(n).size > 2) { node[n] = id; cluster.add(n) }
                    }
                }
            }
            centres.add(
                floatArrayOf(
                    (cluster.sumOf { it % w }).toFloat() / cluster.size,
                    (cluster.sumOf { it / w }).toFloat() / cluster.size,
                ),
            )
        }

        fun polyline(path: List<Int>): FloatArray {
            val out = FloatArray(path.size * 2)
            path.forEachIndexed { n, i -> out[n * 2] = (i % w).toFloat(); out[n * 2 + 1] = (i / w).toFloat() }
            return out
        }
        fun next(cur: Int, prev: Int): Int = adj.getValue(cur).let { if (it[0] != prev) it[0] else it[1] }

        val edges = ArrayList<Edge>()
        val used = HashSet<Long>()
        val visited = HashSet<Int>()
        fun key(x: Int, y: Int) = (minOf(x, y).toLong() shl 32) or maxOf(x, y).toLong()
        for (start in pixels) {
            val a = node[start] ?: continue
            for (first in adj.getValue(start)) {
                if (node[first] == a || !used.add(key(start, first))) continue
                val path = arrayListOf(start)
                var prev = start
                var cur = first
                while (cur !in node) {
                    path.add(cur)
                    visited.add(cur)
                    val n = next(cur, prev)
                    used.add(key(cur, n))
                    prev = cur
                    cur = n
                }
                path.add(cur)
                val b = node.getValue(cur)
                val points = polyline(path)
                points[0] = centres[a][0]
                points[1] = centres[a][1]
                points[points.size - 2] = centres[b][0]
                points[points.size - 1] = centres[b][1]
                edges.add(Edge(a, b, points))
            }
        }
        for (start in pixels) { // closed loops with no junction
            if (start in node || start in visited) continue
            val path = arrayListOf(start)
            visited.add(start)
            var prev = start
            var cur = adj.getValue(start)[0]
            while (cur != start) {
                path.add(cur)
                visited.add(cur)
                val n = next(cur, prev)
                prev = cur
                cur = n
            }
            path.add(start)
            edges.add(Edge(-1, -1, polyline(path)))
        }
        return edges
    }

    private fun degrees(edges: List<Edge>): HashMap<Int, Int> {
        val degree = HashMap<Int, Int>()
        for (e in edges) for (n in intArrayOf(e.a, e.b)) if (n >= 0) degree[n] = (degree[n] ?: 0) + 1
        return degree
    }

    private fun prune(edges: List<Edge>, spur: Float): List<Edge> {
        val degree = degrees(edges)
        fun deg(n: Int) = if (n < 0) 0 else degree.getValue(n)
        return edges.filterNot { e ->
            val dangling = (deg(e.a) == 1) != (deg(e.b) == 1)
            dangling && (deg(e.a) >= 3 || deg(e.b) >= 3) && length(e.points) < spur
        }
    }

    /** Pairs the straightest ends at every node, then free ends across small gaps, and walks the pairs. */
    private fun join(edges: List<Edge>, maxTurnDegrees: Float, gap: Float): List<FloatArray> {
        // An "end" is edge * 2 + side (0: its first point, 1: its last).
        val count = edges.size * 2
        val partner = IntArray(count) { -1 }
        val dirX = FloatArray(count)
        val dirY = FloatArray(count)
        val atX = FloatArray(count)
        val atY = FloatArray(count)
        for (end in 0 until count) {
            val pts = edges[end / 2].points
            val n = pts.size / 2
            val first = end % 2 == 0
            val here = if (first) 0 else n - 1
            val into = if (first) minOf(DIRECTION_SPAN, n - 1) else max(n - 1 - DIRECTION_SPAN, 0)
            atX[end] = pts[here * 2]
            atY[end] = pts[here * 2 + 1]
            val dx = pts[into * 2] - atX[end]
            val dy = pts[into * 2 + 1] - atY[end]
            val d = hypot(dx, dy)
            if (d > 0f) { dirX[end] = dx / d; dirY[end] = dy / d }
        }
        val limit = cos(Math.toRadians(maxTurnDegrees.toDouble())).toFloat()
        fun straightness(x: Int, y: Int) = -(dirX[x] * dirX[y] + dirY[x] * dirY[y])
        fun pair(x: Int, y: Int) {
            if (partner[x] < 0 && partner[y] < 0) { partner[x] = y; partner[y] = x }
        }

        class Candidate(val score: Float, val x: Int, val y: Int)

        val atNode = LinkedHashMap<Int, MutableList<Int>>()
        edges.forEachIndexed { i, e ->
            if (e.a >= 0) atNode.getOrPut(e.a) { mutableListOf() }.add(i * 2)
            if (e.b >= 0) atNode.getOrPut(e.b) { mutableListOf() }.add(i * 2 + 1)
        }
        for (ends in atNode.values) {
            val candidates = ArrayList<Candidate>()
            for (i in ends.indices) for (j in i + 1 until ends.size) {
                val s = straightness(ends[i], ends[j])
                if (s >= limit) candidates.add(Candidate(s, ends[i], ends[j]))
            }
            candidates.sortByDescending { it.score }
            candidates.forEach { pair(it.x, it.y) }
        }

        val free = atNode.values.filter { it.size == 1 }.map { it[0] }.sorted()
        fun cell(v: Float) = floor(v / gap).toInt()
        val grid = HashMap<Pair<Int, Int>, MutableList<Int>>()
        for (e in free) grid.getOrPut(cell(atX[e]) to cell(atY[e])) { mutableListOf() }.add(e)
        val gaps = ArrayList<Candidate>()
        for (e in free) {
            for (i in cell(atX[e]) - 1..cell(atX[e]) + 1) for (j in cell(atY[e]) - 1..cell(atY[e]) + 1) {
                for (f in grid[i to j].orEmpty()) {
                    if (f <= e) continue
                    val d = hypot(atX[f] - atX[e], atY[f] - atY[e])
                    if (d > gap || d == 0f) continue
                    val ux = (atX[f] - atX[e]) / d
                    val uy = (atY[f] - atY[e]) / d
                    // Both strokes must run along the gap, not merely be near each other.
                    val outOfE = -(dirX[e] * ux + dirY[e] * uy)
                    val intoF = dirX[f] * ux + dirY[f] * uy
                    if (straightness(e, f) >= limit && outOfE >= limit && intoF >= limit) gaps.add(Candidate(d, e, f))
                }
            }
        }
        gaps.sortBy { it.score }
        gaps.forEach { pair(it.x, it.y) }

        val done = BooleanArray(edges.size)
        fun walk(from: Int): FloatArray {
            val out = ArrayList<Float>()
            var end = from
            while (true) {
                val i = end / 2
                done[i] = true
                val pts = edges[i].points
                val n = pts.size / 2
                for (k in 0 until n) {
                    val at = if (end % 2 == 0) k else n - 1 - k
                    val x = pts[at * 2]
                    val y = pts[at * 2 + 1]
                    if (k == 0 && out.size >= 2 && out[out.size - 2] == x && out[out.size - 1] == y) continue
                    out.add(x)
                    out.add(y)
                }
                val next = partner[end xor 1]
                if (next < 0) break
                if (done[next / 2]) {
                    // Came round to the start: close the loop.
                    if (out[0] != out[out.size - 2] || out[1] != out[out.size - 1]) { out.add(out[0]); out.add(out[1]) }
                    break
                }
                end = next
            }
            return out.toFloatArray()
        }
        val strokes = ArrayList<FloatArray>()
        for (end in 0 until count) if (!done[end / 2] && partner[end] < 0) strokes.add(walk(end))
        for (i in edges.indices) if (!done[i]) strokes.add(walk(i * 2))
        return strokes
    }

    /** Length of a polyline given as x0,y0,x1,y1… */
    fun length(points: FloatArray): Float {
        var total = 0f
        for (i in 2 until points.size step 2) total += hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1])
        return total
    }

    /** Takes the pixel staircase out. Ends stay put; a closed stroke is smoothed across its seam. */
    private fun smooth(points: FloatArray): FloatArray {
        val n = points.size / 2
        val closed = n > 3 && points[0] == points[points.size - 2] && points[1] == points[points.size - 1]
        var p = points
        repeat(SMOOTH_PASSES) {
            val q = p.copyOf()
            for (i in 2 until p.size - 2) q[i] = (p[i - 2] + 2 * p[i] + p[i + 2]) / 4
            if (closed) {
                for (axis in 0..1) {
                    val v = (p[p.size - 4 + axis] + 2 * p[axis] + p[2 + axis]) / 4
                    q[axis] = v
                    q[p.size - 2 + axis] = v
                }
            }
            p = q
        }
        return p
    }

    /** Douglas-Peucker. */
    private fun simplify(points: FloatArray, tolerance: Float): FloatArray {
        val n = points.size / 2
        if (n < 3) return points
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = ArrayList<IntArray>()
        stack.add(intArrayOf(0, n - 1))
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeAt(stack.size - 1)
            val ax = points[a * 2]
            val ay = points[a * 2 + 1]
            val dx = points[b * 2] - ax
            val dy = points[b * 2 + 1] - ay
            val l = hypot(dx, dy)
            var worst = -1f
            var at = -1
            for (i in a + 1 until b) {
                val px = points[i * 2] - ax
                val py = points[i * 2 + 1] - ay
                val d = if (l == 0f) hypot(px, py) else abs(dx * py - dy * px) / l
                if (d > worst) { worst = d; at = i }
            }
            if (worst > tolerance) {
                keep[at] = true
                stack.add(intArrayOf(a, at))
                stack.add(intArrayOf(at, b))
            }
        }
        val out = FloatArray(keep.count { it } * 2)
        var o = 0
        for (i in 0 until n) if (keep[i]) { out[o++] = points[i * 2]; out[o++] = points[i * 2 + 1] }
        return out
    }

    /** Each stroke drawn from its upper end; longest first, ties top to bottom then left to right. */
    private fun order(strokes: List<FloatArray>): List<FloatArray> =
        strokes.map { p ->
            val last = p.size - 2
            val upward = p[last + 1] < p[1] || (p[last + 1] == p[1] && p[last] < p[0])
            if (!upward) p else FloatArray(p.size) { p[last - it / 2 * 2 + it % 2] }
        }.sortedWith(
            compareByDescending<FloatArray> { length(it).roundToInt() }.thenBy { it[1] }.thenBy { it[0] },
        )

    // Eight neighbours, clockwise from the upper left (odd entries are up, right, down, left).
    private val DX = intArrayOf(-1, 0, 1, 1, 1, 0, -1, -1)
    private val DY = intArrayOf(-1, -1, -1, 0, 1, 1, 1, 0)
    // The same ring starting from north, as Zhang-Suen numbers it.
    private val CX = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
    private val CY = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)

    private const val DIRECTION_SPAN = 8
    private const val SMOOTH_PASSES = 3
    private const val SIMPLIFY = 0.8f
}
