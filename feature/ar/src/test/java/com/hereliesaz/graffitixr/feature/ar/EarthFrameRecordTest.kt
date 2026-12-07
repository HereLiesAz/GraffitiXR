package com.hereliesaz.graffitixr.feature.ar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class EarthFrameRecordTest {
    private fun frame(angle: Float = 0f, cx: Float = 0f): FloatArray {
        val c = cos(angle); val s = sin(angle)
        return floatArrayOf(c, -s, 0f, s, c, 0f, 0f, 0f, 1f, cx, 0f, 1f)
    }

    @Test fun `a first record is saved`() = assertTrue(EarthFrameRecord.worthSaving(emptyList(), frame()))

    @Test fun `an unchanged record is not saved again`() =
        assertFalse(EarthFrameRecord.worthSaving(frame().toList(), frame()))

    @Test fun `a small drift is not worth a rewrite`() =
        assertFalse(EarthFrameRecord.worthSaving(frame().toList(), frame(angle = 0.01f, cx = 0.05f)))

    @Test fun `a turn of a few degrees is saved`() =
        assertTrue(EarthFrameRecord.worthSaving(frame().toList(), frame(angle = 0.1f)))

    @Test fun `a camera moved across the wall is saved`() =
        assertTrue(EarthFrameRecord.worthSaving(frame().toList(), frame(cx = 1f)))

    @Test fun `a non-finite or short record is never saved`() {
        assertFalse(EarthFrameRecord.worthSaving(emptyList(), FloatArray(12) { Float.NaN }))
        assertFalse(EarthFrameRecord.worthSaving(emptyList(), FloatArray(9)))
    }
}
