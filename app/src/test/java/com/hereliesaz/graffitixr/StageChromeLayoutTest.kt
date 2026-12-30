package com.hereliesaz.graffitixr

import org.junit.Assert.assertEquals
import org.junit.Test

class StageChromeLayoutTest {
    @Test
    fun `a tall phone keeps the full stack`() {
        assertEquals(StageChromeLayout(compact = false, trayOneRow = false, scrolls = false), stageChromeLayout(400, 850))
    }

    @Test
    fun `landscape is compact with the tray in one row`() {
        assertEquals(StageChromeLayout(compact = true, trayOneRow = true, scrolls = false), stageChromeLayout(800, 360))
    }

    @Test
    fun `a short narrow window keeps the tray in two rows`() {
        assertEquals(StageChromeLayout(compact = true, trayOneRow = false, scrolls = false), stageChromeLayout(360, 480))
    }

    @Test
    fun `split screen scrolls`() {
        assertEquals(StageChromeLayout(compact = true, trayOneRow = false, scrolls = true), stageChromeLayout(360, 320))
    }
}
