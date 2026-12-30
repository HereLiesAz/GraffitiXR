package com.hereliesaz.graffitixr.common.util

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import kotlin.math.max

/**
 * One stroke of a line drawing.
 *
 * @property points x0,y0,x1,y1… in picture pixels, in drawing order. Not to be modified.
 * @property length in picture pixels.
 * @property pass which network's additions it belongs to: 0 the construction, 1 what was added after.
 */
class LineStroke(val points: FloatArray, val pass: Int = 0) {
    val length: Float = StrokeTracer.length(points)
}

/**
 * The strokes under a picture's line drawing, as geometry: not for showing (see [LineArtRenderer.reveal]).
 * [strokes] are in drawing order: pass by pass, longest first. The same picture and models give the same list on
 * one device; [key] tells when it is not the same list.
 */
class LineArt(val width: Int, val height: Int, val strokes: List<LineStroke>) {
    /** How many passes [strokes] holds. */
    val passes: Int get() = strokes.map { it.pass }.distinct().size

    /**
     * One part per pass, `count.hash` of its strokes' rough positions, joined by `;`. Saved progress indexes
     * [strokes], so it holds only while this starts with the key it was saved under ([continues]): a pass
     * added at the end keeps it.
     */
    val key: String by lazy {
        strokes.map { it.pass }.distinct().joinToString(";") { pass ->
            val part = strokes.filter { it.pass == pass }
            var hash = 17
            for (stroke in part) for (v in stroke.points) hash = hash * 31 + (v / 8f).toInt()
            "${part.size}.${Integer.toHexString(hash)}"
        }
    }

    /** Whether progress saved under [saved] still names the same strokes. */
    fun continues(saved: String): Boolean = saved == key || (saved.isNotEmpty() && key.startsWith("$saved;"))

    companion object {
        /** Scales strokes traced on a [mapWidth] x [mapHeight] map up to the picture; [passes] in drawing order. */
        fun fromMap(passes: List<List<FloatArray>>, mapWidth: Int, mapHeight: Int, width: Int, height: Int): LineArt {
            val sx = width.toFloat() / mapWidth
            val sy = height.toFloat() / mapHeight
            return LineArt(
                width,
                height,
                passes.flatMapIndexed { pass, traced ->
                    traced.map { p ->
                        LineStroke(FloatArray(p.size) { (p[it] + 0.5f) * (if (it % 2 == 0) sx else sy) }, pass)
                    }
                },
            )
        }
    }
}

/**
 * A picture's line drawing: [sketch] is what the artist sees (the network's own drawing, as alpha
 * lines, picture-sized) and [art] the invisible strokes that order it.
 */
class LineDrawing(val sketch: Bitmap, val art: LineArt) {
    /** The part of [sketch] that belongs to the strokes at [indices]. */
    fun reveal(indices: Iterable<Int>): Bitmap = LineArtRenderer.reveal(sketch, art, indices)
}

/** Shows parts of a line drawing by its strokes. The strokes themselves are never drawn visibly. */
object LineArtRenderer {

    /** Wide enough to take in the sketch's doubled and searching lines around one stroke. */
    fun bandWidth(art: LineArt): Float = max(4f, max(art.width, art.height) / 80f)

    /**
     * Draws [sketch]'s own pixels within a band of [strokes] onto [canvas], in [color] (its alpha included).
     * [canvas] is in [art]'s coordinates; only the strokes' surroundings are touched.
     */
    fun tinted(canvas: Canvas, sketch: Bitmap, art: LineArt, strokes: List<LineStroke>, color: Int) {
        val bounds = bounds(art, strokes) ?: return
        val band = band(bandWidth(art))
        val layer = canvas.saveLayer(bounds, Paint().apply { colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) })
        for (stroke in strokes) canvas.drawPath(path(stroke), band)
        canvas.drawBitmap(sketch, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        canvas.restoreToCount(layer)
    }

    /** A soft light around [sketch]'s own pixels along [stroke]. */
    fun glow(canvas: Canvas, sketch: Bitmap, art: LineArt, stroke: LineStroke, color: Int) {
        val bounds = bounds(art, listOf(stroke)) ?: return
        val left = bounds.left.toInt()
        val top = bounds.top.toInt()
        val width = bounds.width().toInt()
        val height = bounds.height().toInt()
        if (width <= 0 || height <= 0) return
        val cut = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(cut).apply {
            translate(-left.toFloat(), -top.toFloat())
            drawPath(path(stroke), band(bandWidth(art)))
            drawBitmap(sketch, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        }
        val offset = IntArray(2)
        val halo = cut.extractAlpha(
            Paint().apply { maskFilter = BlurMaskFilter(bandWidth(art) / 2, BlurMaskFilter.Blur.NORMAL) },
            offset,
        )
        val paint = Paint().apply { this.color = color }
        // Twice: a blurred thin line is faint.
        repeat(2) { canvas.drawBitmap(halo, (left + offset[0]).toFloat(), (top + offset[1]).toFloat(), paint) }
        halo.recycle()
        cut.recycle()
    }

    private fun band(width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun bounds(art: LineArt, strokes: List<LineStroke>): RectF? {
        if (strokes.isEmpty()) return null
        val box = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (stroke in strokes) {
            val p = stroke.points
            for (i in p.indices step 2) {
                box.left = minOf(box.left, p[i])
                box.top = minOf(box.top, p[i + 1])
                box.right = maxOf(box.right, p[i])
                box.bottom = maxOf(box.bottom, p[i + 1])
            }
        }
        val pad = bandWidth(art)
        box.left = maxOf(0f, box.left - pad)
        box.top = maxOf(0f, box.top - pad)
        box.right = minOf(art.width.toFloat(), box.right + pad)
        box.bottom = minOf(art.height.toFloat(), box.bottom + pad)
        return box
    }

    /** The stroke as a curve through the midpoints of its polyline, e.g. to follow it. */
    fun path(stroke: LineStroke): Path {
        val p = stroke.points
        val path = Path()
        path.moveTo(p[0], p[1])
        if (p.size <= 4) {
            path.lineTo(p[p.size - 2], p[p.size - 1])
            return path
        }
        for (i in 2 until p.size - 2 step 2) {
            val last = i == p.size - 4
            val endX = if (last) p[i + 2] else (p[i] + p[i + 2]) / 2
            val endY = if (last) p[i + 3] else (p[i + 1] + p[i + 3]) / 2
            path.quadTo(p[i], p[i + 1], endX, endY)
        }
        return path
    }

    /**
     * A picture-sized bitmap holding [sketch]'s own pixels within a band of the strokes at [indices],
     * transparent elsewhere. Faint lines that no stroke runs along are only in [sketch] itself.
     */
    fun reveal(sketch: Bitmap, art: LineArt, indices: Iterable<Int>, width: Float = bandWidth(art)): Bitmap {
        val out = Bitmap.createBitmap(art.width, art.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val band = band(width)
        for (i in indices) art.strokes.getOrNull(i)?.let { canvas.drawPath(path(it), band) }
        canvas.drawBitmap(sketch, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        return out
    }
}

/** The part of this stroke between [from] and [to], as shares of its length. */
fun LineStroke.part(from: Float, to: Float): LineStroke {
    val out = ArrayList<Float>()
    val start = from * length
    val end = to * length
    var walked = 0f
    fun add(x: Float, y: Float) {
        out.add(x)
        out.add(y)
    }
    for (i in 2 until points.size step 2) {
        val ax = points[i - 2]
        val ay = points[i - 1]
        val dx = points[i] - ax
        val dy = points[i + 1] - ay
        val l = kotlin.math.hypot(dx, dy)
        if (l > 0f && walked + l > start && walked < end) {
            val a = ((start - walked) / l).coerceIn(0f, 1f)
            val b = ((end - walked) / l).coerceIn(0f, 1f)
            if (out.isEmpty()) add(ax + dx * a, ay + dy * a)
            add(ax + dx * b, ay + dy * b)
        }
        walked += l
    }
    if (out.size < 4) return LineStroke(floatArrayOf(points[0], points[1], points[0], points[1]), pass)
    return LineStroke(out.toFloatArray(), pass)
}
