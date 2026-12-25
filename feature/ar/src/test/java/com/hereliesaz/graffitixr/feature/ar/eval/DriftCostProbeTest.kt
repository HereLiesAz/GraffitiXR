package com.hereliesaz.graffitixr.feature.ar.eval

import android.content.Context
import android.os.BatteryManager
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DriftCostProbeTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun probe(microAmps: Int): DriftCostProbe {
        val battery = mockk<BatteryManager> { every { getIntProperty(any()) } returns microAmps }
        val context = mockk<Context> {
            every { filesDir } returns tmp.root
            every { getSystemService(Context.BATTERY_SERVICE) } returns battery
        }
        return DriftCostProbe(context, "mono") { 0L }.also { it.start() }
    }

    private fun DriftCostProbe.tick(tracking: Boolean, ms: Long) =
        onTick(FloatArray(16), null, tracking, FloatArray(5), -1f, frameTimestampNs = ms * 1_000_000L)

    @Test fun `recovery is timed from a loss that was actually seen`() {
        val p = probe(-1000)
        p.tick(true, 100)
        p.markTrackingLoss()
        p.tick(true, 200) // the loss has not taken effect yet
        assertNull(p.recoveryMs())
        p.tick(false, 300)
        p.tick(true, 900)
        assertEquals(800L, p.recoveryMs())
    }

    @Test fun `a real -1 mA reading is not the not-sampled marker`() {
        val real = probe(-1000).also { it.tick(true, 100) }
        assertEquals(-1f, real.lastMetrics.batteryMa, 0f)
        val unsupported = probe(Int.MIN_VALUE).also { it.tick(true, 100) }
        assertTrue(unsupported.lastMetrics.batteryMa.isNaN())
    }
}
