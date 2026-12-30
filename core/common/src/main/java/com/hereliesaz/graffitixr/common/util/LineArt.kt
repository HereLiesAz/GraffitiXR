package com.hereliesaz.graffitixr.common.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlin.math.max

/**
 * One stroke of a line drawing.
 *
 * @property points x0,y0,x1,y1… in picture pixels, in drawing order. Not to be modified.
 * @property length in picture pixels.
 */
class LineStroke(val points: FloatArray) {
    val length: Float = StrokeTracer.length(points)
}

/**
 * The strokes under a picture's line drawing, as geometry: not for showing (see [LineArtRenderer.reveal]). [strokes] are longest first; the same picture and model give the
 * same list, so an index names a stroke for as long as neither changes.
 */
class LineArt(val width: Int, val height: Int, val strokes: List<LineStroke>) {
    companion object {
        /** Scales strokes traced on a [mapWidth] x [mapHeight] map up to the picture. */
        fun fromMap(traced: List<FloatArray>, mapWidth: Int, mapHeight: Int, width: Int, height: Int): LineArt {
            val sx = width.toFloat() / mapWidth
            val sy = height.toFloat() / mapHeight
            return LineArt(
                width,
                height,
                traced.map { p -> LineStroke(FloatArray(p.size) { (p[it] + 0.5f) * (if (it % 2 == 0) sx else sy) }) },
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
        val band = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (i in indices) art.strokes.getOrNull(i)?.let { canvas.drawPath(path(it), band) }
        canvas.drawBitmap(sketch, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN) })
        return out
    }
}
