package com.hereliesaz.graffitixr.feature.ar

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateWatchTest {

    private val watch = FrameRateWatch()
    private var now = 1L

    /** Runs [frames] frames at [fps] and returns every change reported. */
    private fun run(fps: Int, frames: Int): List<Boolean> = (0 until frames).mapNotNull {
        now += 1_000_000_000L / fps
        watch.frame(now)
    }

    @Test
    fun `a healthy frame rate says nothing`() {
        assertEquals(emptyList<Boolean>(), run(30, 300))
    }

    @Test
    fun `a sustained drop is reported once, and so is the recovery`() {
        run(30, 100)
        assertEquals(listOf(true), run(10, 200))
        assertEquals(emptyList<Boolean>(), run(22, 200))
        assertEquals(listOf(false), run(30, 200))
    }

    @Test
    fun `one stutter and a long pause are not a drop`() {
        run(30, 100)
        assertEquals(emptyList<Boolean>(), run(4, 1) + run(30, 100))
        now += 60_000_000_000L
        assertEquals(emptyList<Boolean>(), run(30, 100))
    }
}
