package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StepPlanTest {
    private val picture: Bitmap = mockk()
    private val highlight: Bitmap = mockk()
    private val design = Layer(id = "d", name = "d", bitmap = picture, isInverted = true, brightness = 0.3f)

    private fun showing(mode: EditorMode = EditorMode.OVERLAY, plan: StepPlan = StepPlan(on = true, current = 1)) =
        EditorUiState(
            design = design, editorMode = mode, stepPlan = plan,
            stepBitmap = highlight, stepSourceBitmap = picture,
        )

    @Test
    fun `a covered coat is ticked and the next one shown, ending at the whole picture`() {
        var plan = StepPlan()
        plan = plan.markDone(3)
        assertEquals(1, plan.current)
        plan = plan.copy(current = 2).markDone(3)
        assertEquals(setOf(0, 2), plan.done)
        assertEquals(3, plan.current)
        assertEquals(plan, plan.markDone(3))
    }

    @Test
    fun `tapping the next number ticks the coat left behind, back and jumps do not`() {
        val next = StepPlan().goTo(1, 3)
        assertEquals(setOf(0), next.done)
        assertEquals(emptySet<Int>(), StepPlan().goTo(2, 3).done)
        assertEquals(setOf(0), next.goTo(0, 3).done)
        assertEquals(setOf(0, 2), next.copy(current = 2).goTo(3, 3).done)
        // Back undoes a coat that moved on too soon.
        assertEquals(StepPlan(), next.back())
        assertEquals(StepPlan(), StepPlan().back())
    }

    @Test
    fun `another picture or another number of tones starts again`() {
        val plan = StepPlan(picture = "a", current = 2, done = setOf(0, 1), coverUnder = false)
        assertEquals(plan, plan.forPicture("a", StepSource.TONES))
        val next = plan.forPicture("b", StepSource.TONES)
        assertTrue(next.untouched)
        assertFalse(next.coverUnder)
        assertTrue(plan.withTones(6).untouched)
        assertEquals(StepPlan.MAX_TONES, plan.withTones(99).tones)
        assertEquals(StepPlan.MIN_TONES, plan.withTones(0).tones)
    }

    @Test
    fun `effects and sheets change the picture, tone knobs and placement do not`() {
        val key = stepPictureKey(design)
        assertEquals(key, stepPictureKey(design.copy(brightness = -0.5f, scale = 3f, opacity = 0.2f)))
        assertNotEquals(key, stepPictureKey(design.copy(isSketch = true)))
        assertNotEquals(key, stepPictureKey(design.copy(isInverted = false)))
        val sheet = StencilSheetSource("a", "file:///x/a.png", 0xFF000000L)
        assertNotEquals(key, stepPictureKey(design.copy(stencilSheets = listOf(sheet))))
        // A shared project file puts the same files in another folder.
        assertEquals(
            stepPictureKey(design.copy(stencilSheets = listOf(sheet))),
            stepPictureKey(design.copy(stencilSheets = listOf(sheet.copy(uri = "file:///y/a.png")))),
        )
    }

    @Test
    fun `steps are offered in Paint, Overlay and Trace only`() {
        assertTrue(stepsApply(EditorMode.AR, true, true))
        assertFalse(stepsApply(EditorMode.AR, true, false))
        assertTrue(stepsApply(EditorMode.OVERLAY, true, false))
        assertTrue(stepsApply(EditorMode.TRACE, true, false))
        assertFalse(stepsApply(EditorMode.MOCKUP, true, true))
        assertFalse(stepsApply(EditorMode.DESIGN, true, true))
        assertFalse(stepsApply(EditorMode.OVERLAY, false, false))
    }

    @Test
    fun `the highlight is drawn in place of the picture and the design keeps its own bitmap`() {
        val state = showing()
        val drawn = state.shown(design)
        assertSame(highlight, drawn.bitmap)
        assertFalse(drawn.isInverted)
        assertEquals(0f, drawn.brightness, 0f)
        assertEquals(design.scale, drawn.scale, 0f)
        assertEquals(design.opacity, drawn.opacity, 0f)
        assertSame(picture, state.design?.bitmap)
        assertSame(picture, design.bitmap)
        // Export draws the picture.
        assertSame(picture, state.shown(design, steps = false).bitmap)
    }

    @Test
    fun `no highlight from another picture, outside painting or before the starting questions`() {
        assertNull(showing().copy(design = design.copy(bitmap = mockk())).stepLayer)
        assertNull(showing(EditorMode.MOCKUP).stepLayer)
        assertNull(showing(plan = StepPlan(on = false, current = 1)).stepLayer)
        val fresh = showing(plan = StepPlan(on = true))
        assertTrue(fresh.stepWarningDue)
        assertNull(fresh.stepLayer)
        assertSame(highlight, fresh.copy(stepWarningSeen = true).stepLayer)
        // Asked whatever the plan, but only while nothing is painted.
        assertTrue(showing(plan = StepPlan(on = true, coverUnder = false)).stepWarningDue)
        assertFalse(showing(plan = StepPlan(on = true, current = 1)).stepWarningDue)
    }

    @Test
    fun `the plan round-trips and a project without one still loads`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val project = GraffitiProject(
            id = "p",
            stepPlan = StepPlan(StepSource.SHEETS, 5, 2, setOf(0, 1), false, "key", true),
        )
        val text = json.encodeToString(GraffitiProject.serializer(), project)
        assertEquals(project.stepPlan, json.decodeFromString(GraffitiProject.serializer(), text).stepPlan)
        assertNull(json.decodeFromString(GraffitiProject.serializer(), """{"id":"old"}""").stepPlan)
    }

    @Test
    fun `the sketch is offered on every screen Learning works on`() {
        assertTrue(showing().linesApply)
        assertTrue(showing(EditorMode.OVERLAY).linesApply)
        assertTrue(showing(EditorMode.TRACE).linesApply)
        assertFalse(showing(EditorMode.MOCKUP).linesApply)
    }

    @Test
    fun `freeze is not offered while Learning shows, except in Trace, and is again after`() {
        assertFalse(showing().freezeOffered)
        assertFalse(showing(EditorMode.OVERLAY).freezeOffered)
        assertTrue(showing(EditorMode.TRACE).freezeOffered)
        assertTrue(showing(plan = StepPlan(on = false)).freezeOffered)
        assertTrue(showing(EditorMode.MOCKUP).freezeOffered)
    }
}
