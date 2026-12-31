package com.hereliesaz.graffitixr.feature.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import com.hereliesaz.graffitixr.common.model.StepPlan
import com.hereliesaz.graffitixr.common.util.LineArt
import com.hereliesaz.graffitixr.common.util.LineArtRenderer
import com.hereliesaz.graffitixr.common.util.part

// The sketch is one colour; only the brightness differs.
/** Strokes still to come, faint: they are there to be tapped. */
private const val TO_COME = 0x3339FF14
/** Finished strokes, and what the camera has seen drawn of the current one. */
private const val FINISHED = 0x8039FF14.toInt()

/**
 * Learning's lines on the wall, the size of the picture: the current stroke glowing, what the camera has seen
 * of it and finished strokes dimmed, the rest of its pass faint. Past the last stroke, the whole drawing.
 * Every pixel of line is the sketch's own.
 */
internal fun renderLines(
    width: Int,
    height: Int,
    sketch: Bitmap,
    art: LineArt,
    plan: StepPlan,
    drawn: List<Boolean>,
): Bitmap {
    val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.scale(width.toFloat() / art.width, height.toFloat() / art.height)
    val current = art.strokes.getOrNull(plan.line)
    if (current == null) {
        val paint = android.graphics.Paint().apply {
            colorFilter = android.graphics.PorterDuffColorFilter(STEP_HIGHLIGHT, android.graphics.PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(sketch, 0f, 0f, paint)
        return out
    }
    val finished = art.strokes.filterIndexed { i, _ -> i != plan.line && i in plan.lineDone }
    val toCome = art.strokes.filterIndexed { i, s -> i != plan.line && i !in plan.lineDone && s.pass == current.pass }
    LineArtRenderer.tinted(canvas, sketch, art, toCome, TO_COME)
    LineArtRenderer.tinted(canvas, sketch, art, finished, FINISHED)
    fun parts(seen: Boolean) =
        drawn.indices.filter { drawn[it] == seen }.map { current.part(it.toFloat() / drawn.size, (it + 1f) / drawn.size) }
    // What is left of the stroke glows.
    val left = if (drawn.isEmpty()) listOf(current) else parts(false)
    left.forEach { LineArtRenderer.glow(canvas, sketch, art, it, STEP_HIGHLIGHT) }
    LineArtRenderer.tinted(canvas, sketch, art, left, STEP_HIGHLIGHT)
    LineArtRenderer.tinted(canvas, sketch, art, parts(true), FINISHED)
    return out
}
