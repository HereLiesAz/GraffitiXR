package com.hereliesaz.graffitixr.common.model

/**
 * The three stages of putting a picture on a wall: Picture (choose and adjust the image), Place (fit it
 * on the wall: capture points, find edges, optional mockup, lock) and Paint (locked; the painting stage).
 *
 * A stage is derived from the editor state, never stored: [stageFor] is the only source of truth, so the
 * stage switch cannot disagree with the screen. Docs: `tasks/ui-revamp.md`.
 */
enum class Stage { PICTURE, PLACE, PAINT }

object StageRules {

    /**
     * The stage the user is in, or null when [mode] has no stages (Trace, Mockup used on its own, Overlay).
     *
     * - [EditorMode.DESIGN] is the Picture stage: the image is being chosen or adjusted.
     * - [EditorMode.AR] without a picture is still Picture: there is nothing to place.
     * - [EditorMode.AR] with a picture is Place until the placement is locked, then Paint.
     */
    fun stageFor(mode: EditorMode, hasPicture: Boolean, placementLocked: Boolean): Stage? = when (mode) {
        EditorMode.DESIGN -> Stage.PICTURE
        EditorMode.AR -> when {
            !hasPicture -> Stage.PICTURE
            placementLocked -> Stage.PAINT
            else -> Stage.PLACE
        }
        EditorMode.TRACE, EditorMode.MOCKUP, EditorMode.OVERLAY -> null
    }

    /** Whether [stage] can be entered. Place and Paint need a picture; Paint also needs a locked placement. */
    fun canEnter(stage: Stage, hasPicture: Boolean, placementLocked: Boolean): Boolean = when (stage) {
        Stage.PICTURE -> true
        Stage.PLACE -> hasPicture
        Stage.PAINT -> hasPicture && placementLocked
    }

    /** The mode a stage lives in. Picture is the design editor; Place and Paint are AR. */
    fun modeFor(stage: Stage): EditorMode = when (stage) {
        Stage.PICTURE -> EditorMode.DESIGN
        Stage.PLACE, Stage.PAINT -> EditorMode.AR
    }

    /** The stage the primary action leads to, or null at the last one. Place on wall, Lock to wall. */
    fun next(stage: Stage): Stage? = when (stage) {
        Stage.PICTURE -> Stage.PLACE
        Stage.PLACE -> Stage.PAINT
        Stage.PAINT -> null
    }
}
