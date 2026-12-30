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
) {
    /** This plan for the picture [key]: the same plan, or a fresh start when the picture changed. */
    fun forPicture(key: String, source: StepSource): StepPlan =
        if (picture == key && this.source == source) this
        else copy(picture = key, source = source, current = 0, done = emptySet())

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

    /** Nothing has been painted yet. */
    val untouched: Boolean get() = current == 0 && done.isEmpty()

    companion object {
        const val MIN_TONES = 2
        const val MAX_TONES = 8
        const val DEFAULT_TONES = 4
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
 * frozen when it opens is unfrozen.
 */
val EditorUiState.freezeOffered: Boolean get() = !stepsShowing

/** The base-coat warning is due: step 1 with Cover under paints nearly the whole Doodle at once. */
val EditorUiState.stepWarningDue: Boolean
    get() = stepsShowing && !stepWarningSeen && stepPlan?.let { it.coverUnder && it.untouched } == true

/**
 * The highlight to draw in place of the picture, or null to draw the picture. Never a mask cut from a
 * bitmap other than the one on screen.
 */
val EditorUiState.stepLayer: Bitmap?
    get() = stepBitmap?.takeIf { stepsShowing && !stepWarningDue && stepSourceBitmap === design?.bitmap }
