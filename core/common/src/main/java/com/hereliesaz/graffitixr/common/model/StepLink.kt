package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap
import kotlin.math.abs

/** Learning in Link: what a plan looks like on the wire, and when a peer may act on it. */
object StepLink {
    /** More coats than any stencil pack or tone split holds; a peer asking for more is refused. */
    const val MAX_COATS = 64
    private const val GRID = 8
    private const val SUB = 5
    private const val MAX_LUMA_DIFFERENCE = 16
    private const val MAX_ASPECT_DIFFERENCE = 0.02f

    /**
     * What a [width] x [height] picture looks like, coarsely: the mean luminance (0..255, -1 where
     * transparent) of each cell of an 8x8 split. The same picture decoded at another size reads the same.
     */
    fun signature(width: Int, height: Int, argbAt: (Int, Int) -> Int): List<Int> = List(GRID * GRID) { cell ->
        var sum = 0
        var opaque = 0
        for (j in 0 until SUB) for (i in 0 until SUB) {
            val x = (((cell % GRID) + (i + 0.5f) / SUB) * width / GRID).toInt().coerceIn(0, width - 1)
            val y = (((cell / GRID) + (j + 0.5f) / SUB) * height / GRID).toInt().coerceIn(0, height - 1)
            val p = argbAt(x, y)
            if ((p ushr 24) < 128) continue
            sum += (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            opaque++
        }
        if (opaque * 2 < SUB * SUB) -1 else sum / opaque
    }

    fun signature(bitmap: Bitmap): List<Int> = signature(bitmap.width, bitmap.height, bitmap::getPixel)

    fun samePicture(a: List<Int>, b: List<Int>): Boolean =
        a.size == b.size && a.indices.sumOf { i ->
            if ((a[i] < 0) != (b[i] < 0)) 255 else abs(a[i] - b[i])
        } <= MAX_LUMA_DIFFERENCE * a.size

    /** The colours of the sheets [design] is painted from; empty when its coats are tones. */
    fun sheetsOf(design: Layer): List<Long> = design.stencilSheets.filter { it.visible }.map { it.color }

    fun sourceOf(design: Layer): StepSource =
        if (design.stencilSheets.any { it.visible }) StepSource.SHEETS else StepSource.TONES

    /** Whether values from the wire are ones this app could have sent. */
    fun plausible(op: Op.StepShare): Boolean =
        op.tones in StepPlan.MIN_TONES..StepPlan.MAX_TONES &&
            op.current in 0..MAX_COATS &&
            op.done.size <= MAX_COATS && op.done.all { it in 0 until MAX_COATS } &&
            op.sheets.size <= MAX_COATS &&
            op.signature.size == GRID * GRID && op.signature.all { it in -1..255 } &&
            op.aspect.isFinite() && op.aspect > 0f &&
            op.covered in -1 until MAX_COATS &&
            op.line in 0..LineWire.MAX_STROKES && op.lineDone.size <= LineWire.MAX_STROKES &&
            op.lineDone.all { it in 0 until LineWire.MAX_STROKES } && op.lineTrail.size <= StepPlan.MAX_TRAIL &&
            op.lineTrail.all { it in 0 until LineWire.MAX_STROKES } && op.lineKey.length <= LineWire.MAX_KEY

    /** Null while the picture's pixels are not loaded. */
    fun share(plan: StepPlan, design: Layer, linesAvailable: Boolean = false): Op.StepShare? {
        val bitmap = design.bitmap ?: return null
        return Op.StepShare(
            source = plan.source,
            tones = plan.tones,
            current = plan.current,
            done = plan.done.sorted(),
            coverUnder = plan.coverUnder,
            on = plan.on,
            sheets = sheetsOf(design),
            signature = signature(bitmap),
            aspect = bitmap.width.toFloat() / bitmap.height,
            linesAvailable = linesAvailable,
            lines = plan.lines,
            line = plan.line,
            lineDone = plan.lineDone.sorted(),
            lineTrail = plan.lineTrail,
            linesOver = plan.linesOver,
            lineKey = plan.lineKey,
            colours = plan.colours,
            keepDoodle = plan.keepDoodle,
        )
    }

    /**
     * Whether [design] can show the coats [op] counts: the same picture and the same sheets. True while
     * the pixels are not loaded, as there is nothing to judge yet; it is asked again before cutting.
     */
    fun matches(op: Op.StepShare, design: Layer): Boolean {
        val bitmap = design.bitmap ?: return true
        return op.source == sourceOf(design) && op.sheets == sheetsOf(design) &&
            abs(bitmap.width.toFloat() / bitmap.height - op.aspect) <= op.aspect * MAX_ASPECT_DIFFERENCE &&
            samePicture(op.signature, signature(bitmap))
    }

    /** [op] as this phone's plan, [picture] being its own key for the picture. */
    fun plan(op: Op.StepShare, picture: String): StepPlan = StepPlan(
        source = op.source,
        tones = op.tones,
        current = op.current,
        done = op.done.toSet(),
        coverUnder = op.coverUnder,
        picture = picture,
        on = op.on,
        lines = op.lines,
        line = op.line,
        lineDone = op.lineDone.toSet(),
        lineTrail = op.lineTrail,
        linesOver = op.linesOver,
        lineKey = op.lineKey,
        colours = op.colours,
        keepDoodle = op.keepDoodle,
    )
}
