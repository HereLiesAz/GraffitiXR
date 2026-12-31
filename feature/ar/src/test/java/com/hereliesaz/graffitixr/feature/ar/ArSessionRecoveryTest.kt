package com.hereliesaz.graffitixr.feature.ar

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.hereliesaz.graffitixr.common.DispatcherProvider
import com.hereliesaz.graffitixr.common.model.CameraTargetFps
import com.hereliesaz.graffitixr.common.util.NativeLibLoader
import com.hereliesaz.graffitixr.common.wearable.WearableManager
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import com.hereliesaz.graffitixr.domain.repository.SettingsRepository
import com.hereliesaz.graffitixr.feature.ar.anchor.AnchorOrchestrator
import com.hereliesaz.graffitixr.feature.ar.rendering.ArRenderer
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import com.hereliesaz.sphereslam.SphereSlam
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * What happens to a live AR session when it is paused and resumed under a running renderer, and to
 * its anchors when it is replaced. The renderer here is a real [ArRenderer]: the handshake between
 * it and the view model is what broke.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ArSessionRecoveryTest {

    private val slamManager: SlamManager = mockk(relaxed = true)
    private val projectRepository: ProjectRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val collaborationManager: com.hereliesaz.graffitixr.core.collaboration.CollaborationManager =
        mockk(relaxed = true) {
            every { videoWanted } returns MutableStateFlow(false)
            every { video } returns MutableStateFlow<ByteArray?>(null)
        }
    private val context: Context = mockk(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()
    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = testDispatcher
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
        override val unconfined: CoroutineDispatcher = testDispatcher
    }
    private val cameraTargetFps = MutableStateFlow(CameraTargetFps.DEVICE_DEFAULT)
    private val host: SharedCameraHost = mockk(relaxed = true)
    private var viewModel: ArViewModel? = null

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(NativeLibLoader)
        every { NativeLibLoader.loadAll() } returns Unit
        mockkObject(SphereSlam)
        every { SphereSlam.isOperational() } returns true
        mockkObject(ArAvailabilityChecker)
        coEvery { ArAvailabilityChecker.check(any()) } returns ArAvailabilityChecker.Result.Supported
        mockkObject(SharedCameraHost.Companion)
        // A rebuild stops here: ARCore's Session cannot be constructed on the JVM.
        every { SharedCameraHost.wanted(any(), any(), any(), any()) } throws IllegalStateException("no ARCore here")
        every { slamManager.getRelocResultInto(any()) } answers { firstArg() }
        every { host.open() } returns true
        every { settingsRepository.ambientScanEnabled } returns flowOf(true)
        every { settingsRepository.isRightHanded } returns flowOf(true)
        every { settingsRepository.showAnchorBoundary } returns flowOf(false)
        every { settingsRepository.isImperialUnits } returns flowOf(false)
        every { settingsRepository.monocularDepthEnabled } returns flowOf(false)
        every { settingsRepository.arCoreEnabled } returns flowOf(true)
        every { settingsRepository.arCoreDepthEnabled } returns flowOf(true)
        every { settingsRepository.cameraTargetFps } returns cameraTargetFps
        every { settingsRepository.adaptiveRateEnabled } returns flowOf(true)
        every { settingsRepository.sharedCameraEnabled } returns flowOf(false)
        every { projectRepository.currentProject } returns MutableStateFlow(null)
        every { context.filesDir } returns File("/tmp")
        every { context.getSystemService(Context.DISPLAY_SERVICE) } returns
            mockk<android.hardware.display.DisplayManager>(relaxed = true)
        every { context.getSystemService(Context.WINDOW_SERVICE) } returns
            mockk<android.view.WindowManager>(relaxed = true)
    }

    @After
    fun tearDown() {
        viewModel?.viewModelScope?.cancel()
        testDispatcher.scheduler.runCurrent()
        Dispatchers.resetMain()
        unmockkObject(SharedCameraHost.Companion)
        unmockkObject(ArAvailabilityChecker)
        unmockkObject(SphereSlam)
        unmockkObject(NativeLibLoader)
    }

    private fun newViewModel(): ArViewModel = ArViewModel(
        slamManager, projectRepository, settingsRepository, mockk(relaxed = true),
        collaborationManager, mockk<WearableManager>(relaxed = true), context, testDispatchers,
        io.mockk.mockk(relaxed = true),
    ).also { viewModel = it }

    private fun newRenderer(): ArRenderer = ArRenderer(
        context, slamManager,
        onDoodleCaptured = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
        onTrackingUpdated = { _, _, _, _, _, _, _, _ -> },
        onLightUpdated = {},
    ).also { set(it, "isSurfaceCreated", true) }

    private fun sharedSession(): Session {
        val session: Session = mockk(relaxed = true)
        every { session.config } returns mockk<Config>(relaxed = true)
        every { SharedCameraHost.of(session) } returns host
        every { SharedCameraHost.release(session) } returns Unit
        every { SharedCameraHost.discard(session) } returns Unit
        return session
    }

    private fun liveViewModel(session: Session, resumed: Boolean): ArViewModel {
        val vm = newViewModel()
        set(vm, "session", session)
        set(vm, "isSessionResumed", resumed)
        set(vm, "isActivityResumed", true)
        set(vm, "isInArMode", true)
        set(vm, "appliedDepthRequested", true)
        set(vm, "appliedCameraFps", CameraTargetFps.DEVICE_DEFAULT)
        set(vm, "appliedFpsSetting", CameraTargetFps.DEVICE_DEFAULT to true)
        return vm
    }

    @Test
    fun `a live fps change keeps the shared-camera session under an attached renderer`() {
        val session = sharedSession()
        val vm = liveViewModel(session, resumed = true)
        val renderer = newRenderer()
        vm.attachSessionToRenderer(renderer)
        testDispatcher.scheduler.runCurrent()
        set(vm, "appliedCameraFps", CameraTargetFps.FPS_30)

        set(vm, "appliedFpsSetting", CameraTargetFps.FPS_30 to true)
        cameraTargetFps.value = CameraTargetFps.FPS_30
        testDispatcher.scheduler.runCurrent()
        cameraTargetFps.value = CameraTargetFps.DEVICE_DEFAULT
        testDispatcher.scheduler.runCurrent()

        verify { session.pause() }
        verify { host.open() }
        verify { session.resume() }
        verify(exactly = 0) { session.close() }
        assertSame(session, get(vm, "session"))
        assertSame(session, renderer.session)
        assertTrue(get(vm, "isSessionResumed") as Boolean)
    }

    @Test
    fun `a battery cap that moved since session build does not swap the camera`() {
        val session = sharedSession()
        val vm = liveViewModel(session, resumed = true)
        set(vm, "appliedCameraFps", CameraTargetFps.DEVICE_DEFAULT)
        testDispatcher.scheduler.runCurrent()
        // Battery fell to the medium tier, which would now cap the rate to 30.
        val state = get(vm, "_uiState") as MutableStateFlow<com.hereliesaz.graffitixr.common.model.ArUiState>
        state.value = state.value.copy(batteryTier = 2)

        cameraTargetFps.value = CameraTargetFps.DEVICE_DEFAULT // DataStore re-emits on any write
        testDispatcher.scheduler.runCurrent()

        verify(exactly = 0) { session.pause() }
    }

    @Test
    fun `a shared camera with no renderer yet waits, and resumes when one attaches`() {
        val session = sharedSession()
        val vm = liveViewModel(session, resumed = false)
        testDispatcher.scheduler.runCurrent()

        invoke(vm, "resumeArSessionInternal")
        verify(exactly = 0) { session.close() }
        verify(exactly = 0) { session.resume() }
        assertFalse(get(vm, "sharedCameraFailed") as Boolean)

        vm.attachSessionToRenderer(newRenderer())
        testDispatcher.scheduler.runCurrent()

        verify { session.resume() }
        assertTrue(get(vm, "isSessionResumed") as Boolean)
    }

    @Test
    fun `a resume that throws closes the camera and gives up the shared session`() {
        val session = sharedSession()
        every { session.resume() } throws CameraNotAvailableException()
        val vm = liveViewModel(session, resumed = false)
        vm.attachSessionToRenderer(newRenderer())
        testDispatcher.scheduler.runCurrent()

        invoke(vm, "resumeArSessionInternal")

        verify { SharedCameraHost.release(session) }
        verify { session.close() }
        assertTrue(get(vm, "sharedCameraFailed") as Boolean)
        assertFalse(get(vm, "isSessionResumed") as Boolean)
        verify { slamManager.clearAnchorEstablished() }
    }

    @Test
    fun `the renderer drops its anchor for a new session, not for the same one`() {
        val renderer = newRenderer()
        val first: Session = mockk(relaxed = true)
        renderer.attachSession(first)
        renderer.anchorEstablished = true

        assertTrue(renderer.detachSessionBounded(100L))
        renderer.attachSession(first)
        assertTrue(renderer.anchorEstablished)

        renderer.detachSessionBounded(100L)
        renderer.attachSession(mockk(relaxed = true))
        assertFalse(renderer.anchorEstablished)
    }

    private class Recapture(val renderer: ArRenderer, val old: Anchor, val new: Anchor, val orchestrator: AnchorOrchestrator)

    /** A renderer anchored on [Recapture.old] whose capture has just placed [Recapture.new]. */
    private fun recapture(): Recapture {
        every { slamManager.awaitingNewDoodle } returns true
        val renderer = newRenderer()
        val orchestrator = get(renderer, "anchorOrchestrator") as AnchorOrchestrator
        val old: Anchor = mockk(relaxed = true)
        val new: Anchor = mockk(relaxed = true)
        orchestrator.setInitialAnchor(old)
        renderer.anchorEstablished = true
        renderer.holdPreCaptureAnchor(renderer.snapshotPreCaptureAnchor())
        renderer.setPrimaryAnchor(new)
        return Recapture(renderer, old, new, orchestrator)
    }

    @Test
    fun `an abandoned recapture puts the old anchor back`() {
        val it = recapture()
        verify(exactly = 0) { it.old.detach() }

        it.renderer.restorePreCaptureAnchor()
        every { slamManager.awaitingNewDoodle } returns false
        it.renderer.settlePreCaptureAnchor()

        verify { it.new.detach() }
        verify(exactly = 0) { it.old.detach() }
        assertTrue(it.renderer.anchorEstablished)
    }

    @Test
    fun `a recapture that installed its Doodle lets the old anchor go`() {
        val it = recapture()
        it.renderer.settlePreCaptureAnchor() // still building
        verify(exactly = 0) { it.old.detach() }

        every { slamManager.awaitingNewDoodle } returns false
        it.renderer.settlePreCaptureAnchor()

        verify { it.old.detach() }
        verify(exactly = 0) { it.new.detach() }
        assertNull(get(it.renderer, "preCaptureAnchor"))
    }

    @Test
    fun `focus stays fixed in camera safe mode when a renderer attaches`() {
        val vm = newViewModel()
        vm.onCameraStreamStalled()
        val renderer = newRenderer()

        vm.attachSessionToRenderer(renderer)

        assertFalse(get(renderer, "isAutoFocusRequested") as Boolean)
    }

    @Test
    fun `Overlay is offered after a long loss with an anchor, and withdrawn on tracking`() {
        val vm = newViewModel()
        testDispatcher.scheduler.runCurrent()
        vm.onPrimaryAnchorEstablished()
        fun tick(tracking: Boolean) = vm.setTrackingState(tracking, 0, false)

        tick(false)
        assertFalse(vm.uiState.value.offersOverlay)
        set(vm, "anchoredLossSinceMs", System.currentTimeMillis() - 60_000L)
        tick(false)
        assertTrue(vm.uiState.value.offersOverlay)
        tick(true)
        assertFalse(vm.uiState.value.offersOverlay)
    }

    @Test
    fun `agreeing solves outvote the compass, disagreeing ones do not`() {
        fun at(x: Float) = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, x, 0f, 0f, 1f)
        val veto = TurnVetoOverride()
        repeat(10) { i -> assertFalse(veto.overrules(at(i * 5f))) }
        veto.reset()
        repeat(TurnVetoOverride.REQUIRED - 1) { assertFalse(veto.overrules(at(1f))) }
        assertTrue(veto.overrules(at(1f)))
    }

    @Test
    fun `the search card does not wait for an anchor`() {
        fun shows(anchored: Boolean, locked: Boolean) =
            showsDoodleSearch(hasSavedTarget = true, standalone = false, anchored, locked, capturing = false)
        assertTrue(shows(anchored = false, locked = false))
        assertTrue(shows(anchored = false, locked = true))
        assertTrue(shows(anchored = true, locked = false))
        assertFalse(shows(anchored = true, locked = true))
    }

    @Test
    fun `discarding a shared host forgets it`() {
        unmockkObject(SharedCameraHost.Companion)
        try {
            val session: Session = mockk(relaxed = true)
            SharedCameraHost.attach(mockk(relaxed = true) {
                every { getSystemService(Context.CAMERA_SERVICE) } returns
                    mockk<android.hardware.camera2.CameraManager>(relaxed = true)
            }, session)
            SharedCameraHost.release(session)
            assertTrue(SharedCameraHost.of(session) != null) // kept for the next resume
            SharedCameraHost.discard(session)
            assertNull(SharedCameraHost.of(session))
        } finally {
            mockkObject(SharedCameraHost.Companion)
        }
    }

    private fun field(obj: Any, name: String) = obj.javaClass.getDeclaredField(name).apply { isAccessible = true }
    private fun set(obj: Any, name: String, value: Any?) = field(obj, name).set(obj, value)
    private fun get(obj: Any, name: String): Any? = field(obj, name).get(obj)
    private fun invoke(obj: Any, name: String, vararg args: Any): Any? =
        obj.javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size }
            .apply { isAccessible = true }.invoke(obj, *args)
}
