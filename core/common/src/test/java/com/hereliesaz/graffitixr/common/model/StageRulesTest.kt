package com.hereliesaz.graffitixr.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StageRulesTest {

    @Test fun designIsPicture() {
        assertEquals(Stage.PICTURE, StageRules.stageFor(EditorMode.DESIGN, hasPicture = true, placementLocked = true))
    }

    @Test fun arWithoutPictureIsPicture() {
        assertEquals(Stage.PICTURE, StageRules.stageFor(EditorMode.AR, hasPicture = false, placementLocked = false))
    }

    @Test fun arWithPictureIsPlaceUntilLocked() {
        assertEquals(Stage.PLACE, StageRules.stageFor(EditorMode.AR, hasPicture = true, placementLocked = false))
        assertEquals(Stage.PAINT, StageRules.stageFor(EditorMode.AR, hasPicture = true, placementLocked = true))
    }

    @Test fun lockWithoutPictureDoesNotMeanPaint() {
        assertEquals(Stage.PICTURE, StageRules.stageFor(EditorMode.AR, hasPicture = false, placementLocked = true))
    }

    @Test fun otherModesHaveNoStage() {
        for (m in listOf(EditorMode.TRACE, EditorMode.MOCKUP, EditorMode.OVERLAY)) {
            assertNull(m.name, StageRules.stageFor(m, hasPicture = true, placementLocked = true))
        }
    }

    @Test fun placeAndPaintNeedAPicture() {
        assertTrue(StageRules.canEnter(Stage.PICTURE, hasPicture = false, placementLocked = false))
        assertFalse(StageRules.canEnter(Stage.PLACE, hasPicture = false, placementLocked = false))
        assertTrue(StageRules.canEnter(Stage.PLACE, hasPicture = true, placementLocked = false))
    }

    @Test fun paintNeedsALockedPlacement() {
        assertFalse(StageRules.canEnter(Stage.PAINT, hasPicture = true, placementLocked = false))
        assertTrue(StageRules.canEnter(Stage.PAINT, hasPicture = true, placementLocked = true))
    }

    @Test fun everyStageThatIsEnterableIsWhatStageForReports() {
        for (picture in listOf(false, true)) for (locked in listOf(false, true)) for (s in Stage.values()) {
            if (!StageRules.canEnter(s, picture, locked)) continue
            val mode = StageRules.modeFor(s)
            val reported = StageRules.stageFor(mode, picture, locked)
            // Entering a stage must not land the user in a different one, except Place when the placement is
            // already locked (which reads as Paint: the lock is the transition).
            if (!(s == Stage.PLACE && locked)) assertEquals("$s picture=$picture locked=$locked", s, reported)
        }
    }

    @Test fun nextWalksPicturePlacePaint() {
        assertEquals(Stage.PLACE, StageRules.next(Stage.PICTURE))
        assertEquals(Stage.PAINT, StageRules.next(Stage.PLACE))
        assertNull(StageRules.next(Stage.PAINT))
    }
}
