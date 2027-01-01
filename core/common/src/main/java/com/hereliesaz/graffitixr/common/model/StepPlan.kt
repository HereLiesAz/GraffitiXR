// FILE: core/common/src/main/java/com/hereliesaz/graffitixr/common/model/StepPlan.kt
package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap
import kotlinx.serialization.Serializable

/** Where the coats come from: tones cut from the picture, or an imported stencil's sheets. */
@Serializable
enum class StepSource { TONES, SHEETS }

/**
 * Learning: painting the picture one coat at a time (tasks/step-mode.md). Saved in the project; the masks are
 * not, they are cut again from the picture, so only a plan is stored and it can never carry another
 * picture's areas.
 *
 * With `coats` coats there are `coats + 1` steps: indices 0 until coats are the coats in paint order, and
 * index `coats` is the whole picture, to check.
 */
@Serializable
data class StepPlan(
    val source: StepSource = StepSource.TONES,
    /** Tones asked for; unused with [StepSource.SHEETS], and a picture may hold fewer. */
    val tones: Int = DEFAULT_TONES,
    val current: Int = 0,
    val done: Set<Int> = emptySet(),
    /** Each coat also fills what later coats will cover. */
    val coverUnder: Boolean = true,
    /** [stepPictureKey] of the picture [current] and [done] belong to. */
    val picture: String = "",
    /** Learning is showing; off keeps the progress for next time. */
    val on: Boolean = false,
    /** The drawing is transferred stroke by stroke before the coats. */
    val lines: Boolean = true,
    /** The stroke being drawn; the stroke count when the whole drawing is up to check. */
    val line: Int = 0,
    val lineDone: Set<Int> = emptySet(),
    /** The strokes come from, newest last: what Back returns to. */
    val lineTrail: List<Int> = emptyList(),
    /** The artist has gone on to the coats. */
    val linesOver: Boolean = false,
    /** The stroke list [line] and [lineDone] index (`LineArt.key`). */
    val lineKey: String = "",
    /** Coats are colours cut from the picture rather than tones; [tones] is then the number of colours. */
    val colours: Boolean = false,
    /** Coats are painted smallest first and never under each other, so the Doodle is covered gradually. */
    val keepDoodle: Boolean = false,
) {
    /** This plan for the picture [key]: the same plan, or a fresh start when the picture changed. */
    fun forPicture(key: String, source: StepSource): StepPlan =
        if (picture == key && this.source == source) this
        else copy(picture = key, source = source, current = 0, done = emptySet()).withoutLineProgress()

    /** What the coats are cut and judged by: following strokes changes nothing about them. */
    val coatPart: StepPlan
        get() = copy(line = 0, lineDone = emptySet(), lineTrail = emptyList(), linesOver = false, lineKey = "")

    private fun withoutLineProgress(): StepPlan =
        copy(line = 0, lineDone = emptySet(), lineTrail = emptyList(), linesOver = false, lineKey = "")

    /** This plan for a stroke list: progress is kept only while [same] says it indexes the same strokes. */
    fun forLines(key: String, same: Boolean): StepPlan = when {
        lineKey == key -> this
        same -> copy(lineKey = key)
        else -> copy(line = 0, lineDone = emptySet(), lineTrail = emptyList(), lineKey = key)
    }

    /**
     * The current stroke is drawn: tick it and go to the next one not done, wrapping to any passed over, else
     * the whole drawing.
     */
    fun lineCovered(count: Int): StepPlan {
        if (line !in 0 until count) return this
        val ticked = lineDone + line
        val next = (line + 1 until count).firstOrNull { it !in ticked }
            ?: (0 until line).firstOrNull { it !in ticked } ?: count
        return copy(line = next, lineDone = ticked, lineTrail = trailed(line))
    }

    /** A tapped line. As with coats, tapping the next one ticks the stroke left behind; others do not. */
    fun lineTo(index: Int, count: Int): StepPlan {
        if (index !in 0 until count || index == line) return this
        val ticked = if (index == line + 1) lineDone + line else lineDone - index
        return copy(line = index, lineDone = ticked, lineTrail = trailed(line))
    }

    /** Back to the stroke before, unticked. */
    fun lineBack(): StepPlan {
        val previous = lineTrail.lastOrNull() ?: return this
        return copy(line = previous, lineDone = lineDone - previous, lineTrail = lineTrail.dropLast(1))
    }

    private fun trailed(index: Int): List<Int> = (lineTrail + index).takeLast(MAX_TRAIL)

    /** The current coat is painted: tick it and move to the next one not done, else the whole picture. */
    fun markDone(coats: Int): StepPlan {
        if (current !in 0 until coats) return this
        val ticked = done + current
        val next = (current + 1 until coats).firstOrNull { it !in ticked } ?: coats
        return copy(done = ticked, current = next)
    }

    /** Back to the coat before, unticked: it undoes a coat that moved on too soon. */
    fun back(): StepPlan = if (current == 0) this else copy(current = current - 1, done = done - (current - 1))

    /** A tapped number. Tapping the next one ticks the coat left behind; going anywhere else does not. */
    fun goTo(step: Int, coats: Int): StepPlan {
        val target = step.coerceIn(0, coats)
        val ticked = if (target == current + 1 && current < coats) done + current else done
        return copy(current = target, done = ticked)
    }

    /** A different number of tones is a different set of coats, so progress starts again. */
    fun withTones(count: Int): StepPlan {
        val next = count.coerceIn(MIN_TONES, MAX_TONES)
        return if (next == tones) this else copy(tones = next, current = 0, done = emptySet())
    }

    /** Colours and tones are different sets of coats, so progress starts again. */
    fun withColours(on: Boolean): StepPlan =
        if (on == colours) this else copy(colours = on, current = 0, done = emptySet())

    /** A different order and different areas, so progress starts again. */
    fun withKeepDoodle(on: Boolean): StepPlan =
        if (on == keepDoodle) this else copy(keepDoodle = on, current = 0, done = emptySet())

    /** [coverUnder] as it applies: keeping the Doodle rules it out. */
    val paintsUnder: Boolean get() = coverUnder && !keepDoodle

    /** Nothing has been painted yet. */
    val untouched: Boolean get() = current == 0 && done.isEmpty()

    companion object {
        const val MIN_TONES = 2
        const val MAX_TONES = 8
        const val DEFAULT_TONES = 4
        const val MAX_TRAIL = 64
    }
}

/**
 * What makes a picture a different picture to Learning: the file, the sheets and the effects that redraw it.
 * File names only: opening a shared project file moves every file to a new folder. Tone and colour
 * adjustments are left out: they shift where the tones are cut, not which picture is being painted.
 */
fun stepPictureKey(design: Layer): String = buildString {
    append(design.uri?.toString()?.substringAfterLast('/').orEmpty())
    append('|').append(design.isSubjectIsolated).append(design.isSketch).append(design.isInverted)
    append('|').append(design.isStencil)
    if (design.isStencil) append(design.stencilView.name).append(design.stencilVisibleLayers)
    design.stencilSheets.filter { it.visible }.forEach {
        append('|').append(it.uri.substringAfterLast('/')).append(':').append(it.color)
    }
}

/** Learning is offered where painting happens: Paint, and its fallbacks Overlay and Trace. */
fun stepsApply(mode: EditorMode, hasPicture: Boolean, placementLocked: Boolean): Boolean = hasPicture && when (mode) {
    EditorMode.AR -> placementLocked
    EditorMode.OVERLAY, EditorMode.TRACE -> true
    EditorMode.DESIGN, EditorMode.MOCKUP -> false
}

/** Learning is on and this screen is one it works on. */
val EditorUiState.stepsShowing: Boolean
    get() = stepPlan?.on == true &&
        stepsApply(editorMode, design != null, modeAdjustments[EditorMode.AR]?.isTransformLocked == true)

/**
 * Freeze is not offered while Learning shows: the artist has coats and Back to tap, and a screen already
 * frozen when it opens is unfrozen. Trace is the exception: a hand on paper needs the picture locked, and
 * the locked screen follows its touches along the lines.
 */
val EditorUiState.freezeOffered: Boolean get() = !stepsShowing || editorMode == EditorMode.TRACE

/**
 * The starting questions are due, once the sketch is done and before anything is painted: colour or shades, the paint list,
 * and, with Cover under, the warning that coat 1 paints nearly the whole Doodle at once.
 */
val EditorUiState.stepWarningDue: Boolean
    get() = stepsShowing && !stepWarningSeen && !linesDue && !stepLinesPending &&
        lineModel != LineModelState.ASK && lineModel != LineModelState.DOWNLOADING &&
        stepPlan?.untouched == true

/** Learning starts with the sketch on every screen it works on; a hand phone shows it when told there is one. */
val EditorUiState.linesApply: Boolean
    get() = stepsShowing && (stepPeer?.linesAvailable ?: true)

/** Learning is on the lines: a stroke at a time, before any coat. */
val EditorUiState.linesDue: Boolean
    get() {
        val plan = stepPlan ?: return false
        val art = stepLineArt ?: return false
        return linesApply && plan.lines && !plan.linesOver && plan.untouched && art.strokes.isNotEmpty() &&
            stepLineBitmap === design?.bitmap
    }

/** The strokes are on the wall. */
val EditorUiState.linesShowing: Boolean get() = linesDue && stepLineLayer != null

/**
 * The highlight to draw in place of the picture, or null to draw the picture. Never a mask cut from a
 * bitmap other than the one on screen.
 */
val EditorUiState.stepLayer: Bitmap?
    get() = if (linesShowing) stepLineLayer
    else stepBitmap?.takeIf {
        stepsShowing && !stepWarningDue && !stepLinesPending && !linesDue && stepSourceBitmap === design?.bitmap
    }
