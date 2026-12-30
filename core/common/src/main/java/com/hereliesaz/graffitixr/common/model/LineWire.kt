package com.hereliesaz.graffitixr.common.model

import com.hereliesaz.graffitixr.common.util.LineArt
import com.hereliesaz.graffitixr.common.util.LineStroke
import kotlin.math.roundToInt

/** [Op.StepLines] to and from strokes. */
object LineWire {
    const val SCALE = 16_383
    const val MAX_STROKES = 1_500
    const val MAX_KEY = 64
    private const val MAX_VALUES = 120_000

    /** Null when the drawing is larger than a peer will take: the hand phone then shows no strokes. */
    fun encode(art: LineArt): Op.StepLines? {
        if (art.strokes.size > MAX_STROKES || art.strokes.sumOf { it.points.size } > MAX_VALUES) return null
        return Op.StepLines(
            key = art.key,
            passes = art.strokes.map { it.pass },
            strokes = art.strokes.map { stroke ->
                List(stroke.points.size) { i ->
                    val size = if (i % 2 == 0) art.width else art.height
                    (stroke.points[i] / size * SCALE).roundToInt().coerceIn(0, SCALE)
                }
            },
        )
    }

    fun plausible(op: Op.StepLines): Boolean =
        op.key.isNotEmpty() && op.key.length <= MAX_KEY && op.strokes.size in 1..MAX_STROKES &&
            op.passes.size == op.strokes.size && op.passes.all { it in 0..7 } &&
            op.strokes.sumOf { it.size } <= MAX_VALUES &&
            op.strokes.all { s -> s.size >= 4 && s.size % 2 == 0 && s.all { it in 0..SCALE } }

    /**
     * The strokes on a [width] x [height] picture. Their [LineArt.key] is not [Op.StepLines.key] (rounding):
     * the sender's names them.
     */
    fun decode(op: Op.StepLines, width: Int, height: Int): LineArt = LineArt(
        width,
        height,
        op.strokes.mapIndexed { n, s ->
            LineStroke(FloatArray(s.size) { s[it].toFloat() / SCALE * if (it % 2 == 0) width else height }, op.passes[n])
        },
    )
}
