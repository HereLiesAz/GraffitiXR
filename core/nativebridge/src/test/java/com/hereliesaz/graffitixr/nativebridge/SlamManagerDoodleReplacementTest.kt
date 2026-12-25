package com.hereliesaz.graffitixr.nativebridge

import com.hereliesaz.graffitixr.common.util.NativeLibLoader
import com.hereliesaz.graffitixr.common.wearable.WearableManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The re-capture gate: between the anchor being replaced and the NEW doodle + NEW capture pose
 * being installed, reloc results describe the previous wall and must not be used.
 *
 * Only the Kotlin state machine is testable here (no `libgraffitixr.so` on the JVM classpath); the
 * native generation counter has its own host tests, and the renderer/arbiter consume this flag.
 */
class SlamManagerDoodleReplacementTest {
    private lateinit var slamManager: SlamManager

    @Before
    fun setup() {
        mockkObject(NativeLibLoader)
        every { NativeLibLoader.loadAll() } returns Unit
        slamManager = SlamManager(mockk<WearableManager>(relaxed = true))
    }

    @After
    fun tearDown() {
        unmockkObject(NativeLibLoader)
    }

    @Test
    fun `no gate until a re-capture begins`() {
        assertFalse(slamManager.awaitingNewDoodle)
    }

    @Test
    fun `beginning a replacement drops the old pose and raises the gate`() {
        slamManager.captureAnchorCam = FloatArray(16) { 1f }
        slamManager.beginDoodleReplacement()
        assertTrue(slamManager.awaitingNewDoodle)
        assertNull(slamManager.captureAnchorCam)
    }

    @Test
    fun `the gate stays up until the new pose is installed, and the pose lands first`() {
        slamManager.beginDoodleReplacement()
        // Nothing installed yet: still gated, still no pose.
        assertTrue(slamManager.awaitingNewDoodle)
        assertNull(slamManager.captureAnchorCam)

        val fresh = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        slamManager.completeDoodleReplacement(fresh)
        assertFalse(slamManager.awaitingNewDoodle)
        assertArrayEquals(fresh, slamManager.captureAnchorCam, 0f)
    }

    @Test
    fun `a doodle with no capture pose still lowers the gate and leaves reloc uncorrected`() {
        slamManager.beginDoodleReplacement()
        slamManager.completeDoodleReplacement(null)
        assertFalse(slamManager.awaitingNewDoodle)
        assertNull(slamManager.captureAnchorCam)
    }

    @Test
    fun `an abandoned replacement restores the previous pose and lowers the gate`() {
        val previous = FloatArray(16) { 2f }
        slamManager.captureAnchorCam = previous
        slamManager.beginDoodleReplacement()

        slamManager.abortDoodleReplacement()

        assertFalse(slamManager.awaitingNewDoodle)
        assertArrayEquals(previous, slamManager.captureAnchorCam, 0f)
    }

    @Test
    fun `abort after completion keeps the new pose`() {
        slamManager.captureAnchorCam = FloatArray(16) { 2f }
        slamManager.beginDoodleReplacement()
        val fresh = FloatArray(16) { 3f }
        slamManager.completeDoodleReplacement(fresh)

        slamManager.abortDoodleReplacement()

        assertArrayEquals(fresh, slamManager.captureAnchorCam, 0f)
    }

    // Capture-view staleness. libgraffitixr is not on this classpath, so reaching native throws
    // UnsatisfiedLinkError: that is how these tell "marked stale" from "left alone" (the technique
    // of EvalRngSeedGuardTest).

    private fun push(seed: Int) {
        try {
            slamManager.restoreWallDoodleMetric(
                ByteArray(32) { seed.toByte() }, 1, 32, 0, FloatArray(3), FloatArray(16), FloatArray(4),
            )
        } catch (expected: UnsatisfiedLinkError) {
        }
    }

    private fun marksStale(): Boolean = try {
        slamManager.markDoodleViewStaleUnlessCapturedThisSession()
        false
    } catch (reachedNative: UnsatisfiedLinkError) {
        true
    }

    private fun capture(seed: Int) {
        slamManager.beginDoodleReplacement()
        push(seed)
        slamManager.completeDoodleReplacement(FloatArray(16))
    }

    private fun load(seed: Int): Boolean {
        push(seed)
        val stale = marksStale()
        slamManager.completeDoodleReplacement(FloatArray(16))
        return stale
    }

    @Test
    fun `loading one project does not make the next one look captured here`() {
        assertTrue(load(1))
        assertTrue(load(2))
        assertTrue(load(1))
    }

    @Test
    fun `the capture just made is not stale when reloaded, another project is`() {
        capture(1)
        assertFalse(load(1))
        assertTrue(load(2))
        assertFalse(load(1))
    }

    @Test
    fun `a capture from an earlier AR session is stale`() {
        capture(1)
        slamManager.clearAnchorEstablished()
        assertTrue(load(1))
    }

    @Test
    fun `an abandoned capture does not turn the next load into a capture`() {
        slamManager.beginDoodleReplacement()
        slamManager.abortDoodleReplacement()
        assertTrue(load(1))
        assertTrue(load(1))
    }

    @Test
    fun `a later stage of the capture is not stale when reloaded`() {
        capture(1)
        push(2)
        slamManager.recordCapturedDoodle()
        slamManager.completeDoodleReplacement(FloatArray(16))
        assertFalse(load(2))
    }
}
