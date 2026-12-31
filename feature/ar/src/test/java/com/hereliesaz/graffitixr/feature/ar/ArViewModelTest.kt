package com.hereliesaz.graffitixr.feature.ar

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.viewModelScope
import com.google.ar.core.Session
import kotlinx.coroutines.cancel
import com.hereliesaz.graffitixr.common.wearable.WearableManager
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import com.hereliesaz.graffitixr.domain.repository.SettingsRepository
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import com.hereliesaz.graffitixr.common.util.isolateMarkings
import com.hereliesaz.graffitixr.common.util.NativeLibLoader
import com.hereliesaz.graffitixr.feature.ar.anchor.DoodlePartition
import com.hereliesaz.graffitixr.feature.ar.anchor.StandaloneFingerprintBuilder
import com.hereliesaz.sphereslam.SphereSlam
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.mockkObject
import io.mockk.mockkConstructor
import io.mockk.unmockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkConstructor
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import com.hereliesaz.graffitixr.common.model.ArUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import com.hereliesaz.graffitixr.common.DispatcherProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ArViewModelTest {

    private lateinit var viewModel: ArViewModel
    private val slamManager: SlamManager = mockk(relaxed = true)
    private val projectRepository: ProjectRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val projectManager: com.hereliesaz.graffitixr.data.ProjectManager = mockk(relaxed = true)
    private val collaborationManager: com.hereliesaz.graffitixr.core.collaboration.CollaborationManager = mockk(relaxed = true) {
        // A relaxed mock's StateFlow.collect returns Unit where Nothing is required, so the tripod
        // collectors in ArViewModel.init would throw; give them real flows.
        io.mockk.every { videoWanted } returns kotlinx.coroutines.flow.MutableStateFlow(false)
        io.mockk.every { video } returns kotlinx.coroutines.flow.MutableStateFlow<ByteArray?>(null)
    }
    private val wearableManager: WearableManager = mockk(relaxed = true)
    private val session: Session = mockk(relaxed = true)
    private val context: Context = mockk(relaxed = true)
    private val testDispatcher = StandardTestDispatcher()
    private val testDispatchers = object : DispatcherProvider {
        override val main: CoroutineDispatcher = testDispatcher
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
        override val unconfined: CoroutineDispatcher = testDispatcher
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(NativeLibLoader)
        every { NativeLibLoader.loadAll() } returns Unit
        mockkObject(SphereSlam)
        every { SphereSlam.isOperational() } returns true
        mockkObject(ArAvailabilityChecker)
        coEvery { ArAvailabilityChecker.check(any()) } returns ArAvailabilityChecker.Result.Supported
        // Reference-persistence tests exercise the atomic URI/metadata transaction, not feature
        // extraction. Supply a valid doodle so the mandatory teleological-SLAM precondition is
        // satisfied without making those tests depend on OpenCV/native descriptor extraction.
        mockkObject(StandaloneFingerprintBuilder)
        every {
            StandaloneFingerprintBuilder.build(any(), any(), any())
        } returns mockk(relaxed = true)
        mockkStatic(Bitmap::class)
        mockkStatic(Canvas::class)
        mockkConstructor(Canvas::class)
        mockkStatic(Matrix::class)
        mockkStatic(Paint::class)
        mockkConstructor(Paint::class)
        val fakeBitmap = mockk<Bitmap>(relaxed = true)
        every { fakeBitmap.width } returns 100
        every { fakeBitmap.height } returns 100
        every { Bitmap.createBitmap(any<Int>(), any<Int>(), any<Bitmap.Config>()) } returns fakeBitmap
        every { Bitmap.createBitmap(any<Bitmap>(), any<Int>(), any<Int>(), any<Int>(), any<Int>(), any<android.graphics.Matrix>(), any<Boolean>()) } returns fakeBitmap
        mockkStatic("com.hereliesaz.graffitixr.common.util.ImageExtKt")
        // Match both the zero-arg call and the call with an explicit tapPos argument.
        every { any<Bitmap>().isolateMarkings() } returns fakeBitmap
        every { any<Bitmap>().isolateMarkings(any()) } returns fakeBitmap
        every { settingsRepository.ambientScanEnabled } returns flowOf(true)
        every { settingsRepository.isRightHanded } returns flowOf(true)
        every { settingsRepository.showAnchorBoundary } returns flowOf(false)
        every { settingsRepository.isImperialUnits } returns flowOf(false)
        // Keep the monocular-depth self-test inert: with it off, ArViewModel.init never constructs the
        // DepthEstimator, so no model (LiteRT) load runs against the relaxed-mock AssetManager (which would
        // otherwise spin/stall and exhaust the shared test JVM). The ARCore flags default on.
        every { settingsRepository.monocularDepthEnabled } returns flowOf(false)
        every { settingsRepository.arCoreEnabled } returns flowOf(true)
        every { settingsRepository.arCoreDepthEnabled } returns flowOf(true)
        every { projectRepository.currentProject } returns MutableStateFlow(null)
        every { context.filesDir } returns File("/tmp")
        viewModel = ArViewModel(slamManager, projectRepository, settingsRepository, projectManager, collaborationManager, wearableManager, context, testDispatchers, io.mockk.mockk(relaxed = true))
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        // Drain real threads, then flush job-cleanup tasks queued on the test dispatcher before
        // resetMain(), preventing UncaughtExceptionsBeforeTest in subsequent tests.
        Thread.sleep(200)
        testDispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
        unmockkStatic("com.hereliesaz.graffitixr.common.util.ImageExtKt")
        unmockkStatic(Bitmap::class)
        unmockkStatic(Canvas::class)
        unmockkConstructor(Canvas::class)
        unmockkStatic(Matrix::class)
        unmockkStatic(Paint::class)
        unmockkConstructor(Paint::class)
        unmockkObject(StandaloneFingerprintBuilder)
        unmockkObject(ArAvailabilityChecker)
        unmockkObject(SphereSlam)
        unmockkObject(NativeLibLoader)
    }

    @Test
    fun `init loads AI models via slamManager`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        verify { slamManager.loadSuperPoint(any()) }
        verify { slamManager.loadLowLightEnhancer(any()) }
    }

    @Test
    fun `initial state is correct`() = runTest {
        val state = viewModel.uiState.first()
        assertFalse(state.isScanning)
        assertFalse(state.isFlashlightOn)
    }

    @Test
    fun `init resolves SphereSLAM packaged runtime capability`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isSphereSlamAvailabilityResolved)
        assertTrue(viewModel.uiState.value.isSphereSlamAvailable)
        verify { SphereSlam.isOperational() }
    }

    @Test
    fun `toggleFlashlight updates flashlight state`() = runTest {
        assertFalse(viewModel.uiState.value.isFlashlightOn)
        viewModel.toggleFlashlight()
        assertTrue(viewModel.uiState.value.isFlashlightOn)
        viewModel.toggleFlashlight()
        assertFalse(viewModel.uiState.value.isFlashlightOn)
    }

    @Test
    fun `setTrackingState with true sets correct state`() = runTest {
        viewModel.setTrackingState(true, 0, false)

        val state = viewModel.uiState.value
        assertTrue(state.isScanning)
    }

    @Test
    fun `setTrackingState with false sets correct state`() = runTest {
        viewModel.setTrackingState(true, 0, false)
        assertTrue(viewModel.uiState.value.isScanning)

        viewModel.setTrackingState(false, 0, false)

        val state = viewModel.uiState.value
        assertFalse(state.isScanning)
    }

    @Test
    fun `setTrackingState propagates isDepthApiSupported`() = runTest {
        viewModel.setTrackingState(true, 100, true)
        assertTrue(viewModel.uiState.value.isDepthApiSupported)

        viewModel.setTrackingState(true, 100, false)
        assertFalse(viewModel.uiState.value.isDepthApiSupported)
    }

    // Skipping ensureEngineInitialized test because SlamManager loads native library in init block
    // which causes UnsatisfiedLinkError in JVM unit tests.

    // ==================== Capture Workflow Tests ====================

    /** Drives a (non-tap) capture through onDoodleCaptured and lets its off-thread preparation land. */
    private fun captureBitmap(bitmap: Bitmap) {
        viewModel.onDoodleCaptured(
            bitmap = bitmap, depthBuffer = null,
            colorW = 100, colorH = 100,
            depthBufW = 0, depthBufH = 0, depthBufStride = 0,
            intrinsics = null, viewMatrix = FloatArray(16), displayRotation = 0, tapDistanceMeters = -1f,
        )
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `onDoodleCaptured stores the prepared capture in state`() = runTest {
        val mockBitmap = mockk<Bitmap>(relaxed = true)

        assertNull(viewModel.uiState.value.tempCaptureBitmap)
        captureBitmap(mockBitmap)

        assertEquals(mockBitmap, viewModel.uiState.value.tempCaptureBitmap)
        assertNotNull(viewModel.uiState.value.annotatedCaptureBitmap)
    }

    @Test
    fun `awaitLatestDoodleCapture returns the staged capture and mask`() = runTest {
        val mockBitmap = mockk<Bitmap>(relaxed = true)
        captureBitmap(mockBitmap)

        val (raw, mask) = viewModel.awaitLatestDoodleCapture()

        assertEquals(mockBitmap, raw)
        assertEquals(viewModel.uiState.value.annotatedCaptureBitmap, mask)
    }

    @Test
    fun `onCaptureConsumed clears temp capture`() = runTest {
        val mockBitmap = mockk<Bitmap>(relaxed = true)
        captureBitmap(mockBitmap)
        assertNotNull(viewModel.uiState.value.tempCaptureBitmap)

        viewModel.onCaptureConsumed()
        assertNull(viewModel.uiState.value.tempCaptureBitmap)
    }

    @Test
    fun `onCaptureConsumed clears the capture bitmap without recycling it`() = runTest {
        // Deliberately does NOT recycle: a background doodle/save coroutine may still hold
        // the same instance. The reference is dropped (GC reclaims); recycle() must not be called.
        val mockBitmap = mockk<Bitmap>(relaxed = true)
        every { mockBitmap.isRecycled } returns false
        captureBitmap(mockBitmap)

        viewModel.onCaptureConsumed()

        verify(exactly = 0) { mockBitmap.recycle() }
        assertNull(viewModel.uiState.value.tempCaptureBitmap)
    }

    @Test
    fun `setUnwarpPoints updates state`() = runTest {
        val points = listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 100f), Offset(0f, 100f))

        assertTrue(viewModel.uiState.value.unwarpPoints.isEmpty())
        viewModel.setUnwarpPoints(points)

        assertEquals(4, viewModel.uiState.value.unwarpPoints.size)
        assertEquals(points, viewModel.uiState.value.unwarpPoints)
    }

    @Test
    fun `requestCapture sets flag`() = runTest {
        assertFalse(viewModel.uiState.value.isCaptureRequested)

        viewModel.requestCapture()
        assertTrue(viewModel.uiState.value.isCaptureRequested)
    }

    @Test
    fun `onCaptureFailed drops the request so the next one can re-arm`() = runTest {
        viewModel.requestCapture()
        assertTrue(viewModel.uiState.value.isCaptureRequested)

        viewModel.onCaptureFailed(IllegalStateException("boom"))
        assertFalse(viewModel.uiState.value.isCaptureRequested)

        viewModel.requestCapture()
        assertTrue(viewModel.uiState.value.isCaptureRequested)
    }

    @Test
    fun `onCaptureRequestHandled clears isCaptureRequested flag`() = runTest {
        viewModel.requestCapture()
        assertTrue(viewModel.uiState.value.isCaptureRequested)

        viewModel.onCaptureRequestHandled()
        assertFalse(viewModel.uiState.value.isCaptureRequested)
    }

    @Test
    fun `onScreenTap triggers capture request and onDoodleCaptured clears it`() = runTest {
        assertFalse(viewModel.uiState.value.isCaptureRequested)

        viewModel.onScreenTap(0.5f, 0.5f)
        assertTrue(viewModel.uiState.value.isCaptureRequested)

        // Simulate frame arrival for a tap (non-null depth buffer to trigger logic)
        val bmp = mockk<Bitmap>(relaxed = true).also { every { it.width } returns 100; every { it.height } returns 100 }
        viewModel.onDoodleCaptured(
            bitmap = bmp,
            depthBuffer = java.nio.ByteBuffer.allocate(10),
            colorW = 100, colorH = 100,
            depthBufW = 100, depthBufH = 100, depthBufStride = 200,
            intrinsics = null,
            viewMatrix = FloatArray(16),
            displayRotation = 0,
            tapDistanceMeters = -1f
        )

        // The request flag drops at once (the renderer re-arms a capture every frame while it is up);
        // the tap mark lands with the prepared capture, off the calling thread.
        assertFalse(viewModel.uiState.value.isCaptureRequested)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.tapMarks.size)
    }

    @Test
    fun `computePhysicalExtent divides sensor dimensions by sensor-frame focals`() {
        // 1x1 DEPTH16 buffer reading 2000 mm at the centre.
        val depth = java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.nativeOrder())
        depth.putShort(0, 2000.toShort())
        // Sensor fx=1000, fy=500 on a 1920x1080 frame; after a 90 degree capture rotation the
        // intrinsics arrive swapped as [500, 1000]. Each axis must still use its own sensor focal.
        val rotated = viewModel.computePhysicalExtent(
            depth, 1, 1, colorW = 1920, colorH = 1080,
            intrinsics = floatArrayOf(500f, 1000f), stride = 2, rotationDeg = 90,
        )
        val unrotated = viewModel.computePhysicalExtent(
            depth, 1, 1, colorW = 1920, colorH = 1080,
            intrinsics = floatArrayOf(1000f, 500f), stride = 2, rotationDeg = 0,
        )
        requireNotNull(rotated); requireNotNull(unrotated)
        val f = ArViewModel.ANCHOR_BORDER_FRAME_FRACTION
        assertEquals(2f * 960f / 1000f * f, rotated.first, 1e-5f)
        assertEquals(2f * 540f / 500f * f, rotated.second, 1e-5f)
        assertEquals(unrotated.first, rotated.first, 1e-6f)
        assertEquals(unrotated.second, rotated.second, 1e-6f)
    }

    @Test
    fun `clearTapHighlights clears keypoints and bitmaps`() = runTest {
        viewModel.clearTapHighlights()
        val state = viewModel.uiState.value
        assertTrue(state.tapMarks.isEmpty())
        assertNull(state.annotatedCaptureBitmap)
        assertNull(state.tempCaptureBitmap)
    }

    // ==================== Standalone SphereSLAM persistence tests ====================

    @Test
    fun `SphereSLAM recapture commits URI and scale together then deletes old reference`() = runTest {
        val oldUri = mockk<Uri>(relaxed = true)
        val newUri = mockk<Uri>(relaxed = true)
        val project = com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "slam",
            name = "Wall",
            sphereSlamReferenceUri = oldUri,
            sphereSlamReferenceWidthMeters = 1f,
            sphereSlamReferencePhysicallyMetric = false,
            sphereSlamAnchorGeneration = 7L,
        )
        val flow = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(project)
        every { projectRepository.currentProject } returns flow
        coEvery { projectManager.saveSphereSlamReference(context, "slam", any()) } returns newUri
        coEvery {
            projectRepository.updateProject(
                any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject>(),
            )
        } coAnswers {
            val transform = firstArg<
                (com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject
            >()
            flow.value = transform(requireNotNull(flow.value))
        }
        val bitmap = mockk<Bitmap>(relaxed = true)

        viewModel.saveSphereSlamReference(bitmap, 2.5f, true)
        testDispatcher.scheduler.advanceUntilIdle()

        val updated = requireNotNull(flow.value)
        assertEquals(newUri, updated.sphereSlamReferenceUri)
        assertEquals(2.5f, updated.sphereSlamReferenceWidthMeters, 0f)
        assertTrue(updated.sphereSlamReferencePhysicallyMetric)
        assertEquals(8L, updated.sphereSlamAnchorGeneration)
        assertEquals(
            com.hereliesaz.graffitixr.common.model.SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
            updated.sphereSlamAnchorFrameVersion,
        )
        coVerify {
            projectManager.deleteSphereSlamReference(context, "slam", oldUri)
        }
        coVerify(exactly = 0) {
            projectManager.deleteSphereSlamReference(context, "slam", newUri)
        }
    }

    @Test
    fun `cancellation after SphereSLAM metadata commit keeps candidate and deletes old reference`() = runTest {
        val oldUri = mockk<Uri>(relaxed = true)
        val candidateUri = mockk<Uri>(relaxed = true)
        val project = com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "slam",
            name = "Wall",
            sphereSlamReferenceUri = oldUri,
            sphereSlamReferenceWidthMeters = 1f,
            sphereSlamReferencePhysicallyMetric = false,
        )
        val flow = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(project)
        every { projectRepository.currentProject } returns flow
        coEvery { projectManager.saveSphereSlamReference(context, "slam", any()) } returns candidateUri
        coEvery { projectManager.loadProjectMetadata(context, "slam") } returns null
        coEvery {
            projectRepository.updateProject(
                any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject>(),
            )
        } coAnswers {
            val transform = firstArg<
                (com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject
            >()
            // Simulate ProjectRepositoryImpl's order: disk commit, then currentProject publish.
            // Cancellation is delivered immediately after that publication but before the caller
            // can set any local "committed" flag.
            flow.value = transform(requireNotNull(flow.value))
            throw kotlinx.coroutines.CancellationException("cancel after commit")
        }

        viewModel.saveSphereSlamReference(mockk(relaxed = true), 2.5f, true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(candidateUri, flow.value?.sphereSlamReferenceUri)
        assertEquals(2.5f, flow.value?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        assertTrue(flow.value?.sphereSlamReferencePhysicallyMetric == true)
        coVerify {
            projectManager.deleteSphereSlamReference(context, "slam", oldUri)
        }
        coVerify(exactly = 0) {
            projectManager.deleteSphereSlamReference(context, "slam", candidateUri)
        }
    }

    @Test
    fun `competing SphereSLAM recapture keeps newer metadata and deletes uncommitted candidate`() = runTest {
        val oldUri = mockk<Uri>(relaxed = true)
        val newerUri = mockk<Uri>(relaxed = true)
        val candidateUri = mockk<Uri>(relaxed = true)
        val original = com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "slam",
            name = "Wall",
            sphereSlamReferenceUri = oldUri,
        )
        val flow = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(original)
        every { projectRepository.currentProject } returns flow
        coEvery { projectManager.saveSphereSlamReference(context, "slam", any()) } returns candidateUri
        coEvery {
            projectRepository.updateProject(
                any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject>(),
            )
        } coAnswers {
            val transform = firstArg<
                (com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject
            >()
            flow.value = transform(requireNotNull(flow.value))
        }
        val bitmap = mockk<Bitmap>(relaxed = true)

        viewModel.saveSphereSlamReference(bitmap, 2f, true)
        // Simulate a newer save/project update winning before this coroutine reaches updateProject.
        flow.value = original.copy(
            sphereSlamReferenceUri = newerUri,
            sphereSlamReferenceWidthMeters = 3f,
            sphereSlamReferencePhysicallyMetric = true,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(newerUri, flow.value?.sphereSlamReferenceUri)
        assertEquals(3f, flow.value?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        coVerify {
            projectManager.deleteSphereSlamReference(context, "slam", candidateUri)
        }
        coVerify(exactly = 0) {
            projectManager.deleteSphereSlamReference(context, "slam", oldUri)
        }
    }

    @Test
    fun `invalid persisted SphereSLAM URI clears only matching standalone fields`() = runTest {
        val uri = mockk<Uri>(relaxed = true)
        val project = com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "slam",
            name = "Wall",
            sphereSlamReferenceUri = uri,
            sphereSlamReferenceWidthMeters = 2.5f,
            sphereSlamReferencePhysicallyMetric = true,
            sphereSlamAnchorGeneration = 11L,
        )
        val flow = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(project)
        every { projectRepository.currentProject } returns flow
        coEvery {
            projectRepository.updateProject(
                any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject>(),
            )
        } coAnswers {
            val transform = firstArg<
                (com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject
            >()
            flow.value = transform(requireNotNull(flow.value))
        }

        viewModel.clearSphereSlamReferenceIfMatches(uri)
        testDispatcher.scheduler.advanceUntilIdle()

        val updated = requireNotNull(flow.value)
        assertNull(updated.sphereSlamReferenceUri)
        assertEquals(1f, updated.sphereSlamReferenceWidthMeters, 0f)
        assertFalse(updated.sphereSlamReferencePhysicallyMetric)
        assertEquals(12L, updated.sphereSlamAnchorGeneration)
        assertEquals("Wall", updated.name)
        coVerify {
            projectManager.deleteSphereSlamReference(context, "slam", uri)
        }
    }

    @Test
    fun `stale invalid-reference callback cannot clear a newer SphereSLAM recapture`() = runTest {
        val oldUri = mockk<Uri>(relaxed = true)
        val newUri = mockk<Uri>(relaxed = true)
        val project = com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "slam",
            name = "Wall",
            sphereSlamReferenceUri = newUri,
            sphereSlamReferenceWidthMeters = 3f,
            sphereSlamReferencePhysicallyMetric = true,
        )
        val flow = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(project)
        every { projectRepository.currentProject } returns flow
        coEvery {
            projectRepository.updateProject(
                any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject>(),
            )
        } coAnswers {
            val transform = firstArg<
                (com.hereliesaz.graffitixr.common.model.GraffitiProject) ->
                    com.hereliesaz.graffitixr.common.model.GraffitiProject
            >()
            flow.value = transform(requireNotNull(flow.value))
        }

        viewModel.clearSphereSlamReferenceIfMatches(oldUri)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(newUri, flow.value?.sphereSlamReferenceUri)
        assertEquals(3f, flow.value?.sphereSlamReferenceWidthMeters ?: 0f, 0f)
        coVerify(exactly = 0) {
            projectManager.deleteSphereSlamReference(any(), any(), any())
        }
    }

    // ==================== Session Lifecycle Tests ====================

    @Suppress("UNCHECKED_CAST")
    @Test
    fun `ARCore runtime refuses entry while capability is unresolved`() = runTest {
        val field = viewModel.javaClass.getDeclaredField("_uiState")
        field.isAccessible = true
        val flow = field.get(viewModel) as MutableStateFlow<ArUiState>
        flow.value = flow.value.copy(
            isArCoreAvailable = true,
            isArCoreAvailabilityResolved = false,
        )

        viewModel.setArMode(true, context)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(getPrivateField(viewModel, "isInArMode") as Boolean)
    }

    @Test
    fun `session resumes only when in AR mode and activity is resumed`() = runTest {
        setPrivateField(viewModel, "session", session)
        enableArCore()
        assertFalse(getPrivateField(viewModel, "isSessionResumed") as Boolean)

        // Enter AR mode, but activity is paused
        viewModel.setArMode(true, context)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(getPrivateField(viewModel, "isSessionResumed") as Boolean)

        // Resume activity
        viewModel.onActivityResumed()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(getPrivateField(viewModel, "isSessionResumed") as Boolean)
        verify { session.resume() }
    }

    @Test
    fun `session pauses when activity is paused or not in AR mode`() = runTest {
        setPrivateField(viewModel, "session", session)
        enableArCore()
        viewModel.setArMode(true, context)
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onActivityResumed()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(getPrivateField(viewModel, "isSessionResumed") as Boolean)

        // Pause activity
        viewModel.onActivityPaused()
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(getPrivateField(viewModel, "isSessionResumed") as Boolean)
        verify { session.pause() }

        // Resume activity, then exit AR mode
        viewModel.onActivityResumed()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(getPrivateField(viewModel, "isSessionResumed") as Boolean)
        viewModel.setArMode(false, context)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(getPrivateField(viewModel, "isSessionResumed") as Boolean)
        verify { session.pause() }
    }

    // ==================== ORB Annotation Tests ====================

    @Test
    fun `onDoodleCaptured normal path annotates keypoints asynchronously`() = runTest {
        val rawBmp = mockk<Bitmap>(relaxed = true)
        every { slamManager.getKeypoints(any()) } returns emptyList()

        viewModel.onDoodleCaptured(
            bitmap = rawBmp, depthBuffer = null,
            colorW = 100, colorH = 100,
            depthBufW = 0, depthBufH = 0, depthBufStride = 0,
            intrinsics = null, viewMatrix = FloatArray(16), displayRotation = 0, tapDistanceMeters = -1f
        )
        // withContext(Dispatchers.Default) runs on a real thread pool; give it time to finish,
        // then advance testDispatcher to process the resulting state-update continuation.
        testDispatcher.scheduler.advanceUntilIdle()
        Thread.sleep(1000)
        testDispatcher.scheduler.advanceUntilIdle()

        assertNotNull(viewModel.uiState.value.annotatedCaptureBitmap)
    }

    // ==================== Mark erase vs capture reset ====================

    @Suppress("UNCHECKED_CAST")
    private fun uiStateFlow(vm: ArViewModel): MutableStateFlow<ArUiState> {
        val f = ArViewModel::class.java.getDeclaredField("_uiState")
        f.isAccessible = true
        return f.get(vm) as MutableStateFlow<ArUiState>
    }

    /**
     * A drag sample that a drain has already polled when the capture is discarded must not erase the
     * NEXT capture's mask. The drain polls its batch, the artist retakes (the pipeline reset bumps the
     * capture generation and clears the queue - too late for the polled batch), the new mask is
     * published, and only then does the drain read "the current mask". Without the generation
     * carried by each sample, the stale batch lands on the new capture.
     */
    @Test
    fun `a polled mark erase from a discarded capture never touches the next capture's mask`() = runTest {
        mockkConstructor(com.hereliesaz.graffitixr.common.util.MarkEraser::class)
        try {
            every { anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().isFor(any()) } returns true
            every { anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().erase(any(), any()) } returns true
            every { anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().publish() } returns
                mockk<Bitmap>(relaxed = true)

            captureBitmap(mockk<Bitmap>(relaxed = true))
            val newMask = mockk<Bitmap>(relaxed = true)
            viewModel.markBatchPolledHookForTest = {
                viewModel.clearCaptureForRetry()
                uiStateFlow(viewModel).value = uiStateFlow(viewModel).value.copy(annotatedCaptureBitmap = newMask)
            }

            viewModel.removeMarkAt(0.5f, 0.5f)
            testDispatcher.scheduler.advanceUntilIdle()

            verify(exactly = 0) {
                anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().erase(any(), any())
            }
            assertSame("the new capture's mask must be left alone", newMask, viewModel.uiState.value.annotatedCaptureBitmap)
        } finally {
            viewModel.markBatchPolledHookForTest = null
            unmockkConstructor(com.hereliesaz.graffitixr.common.util.MarkEraser::class)
        }
    }

    @Test
    fun `a mark erase queued for the current capture is still applied`() = runTest {
        mockkConstructor(com.hereliesaz.graffitixr.common.util.MarkEraser::class)
        try {
            val erased = mockk<Bitmap>(relaxed = true)
            every { anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().isFor(any()) } returns true
            every { anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().erase(any(), any()) } returns true
            every { anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().publish() } returns erased

            captureBitmap(mockk<Bitmap>(relaxed = true))
            viewModel.removeMarkAt(0.5f, 0.5f)
            testDispatcher.scheduler.advanceUntilIdle()

            verify(exactly = 1) {
                anyConstructed<com.hereliesaz.graffitixr.common.util.MarkEraser>().erase(0.5f, 0.5f)
            }
            assertSame(erased, viewModel.uiState.value.annotatedCaptureBitmap)
        } finally {
            unmockkConstructor(com.hereliesaz.graffitixr.common.util.MarkEraser::class)
        }
    }

    // ==================== Scan Mode Tests ====================

    /**
     * The setting reaches uiState through the repository flow, so the flow is what the test drives.
     * A fresh ArViewModel is constructed after re-stubbing because the one from @Before already
     * collected the default stub.
     */
    @Test
    fun `the ambient scan flag reaches uiState in both directions`() = runTest {
        val flow = MutableStateFlow(false)
        every { settingsRepository.ambientScanEnabled } returns flow
        val vm = ArViewModel(
            slamManager, projectRepository, settingsRepository, projectManager,
            collaborationManager, wearableManager, context, testDispatchers,
            io.mockk.mockk(relaxed = true),
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.ambientScanEnabled)

        flow.value = true
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.ambientScanEnabled)

        flow.value = false
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.ambientScanEnabled)
    }

    @Test
    fun `setTrackingState false with isDepthApiSupported true reflects correctly`() = runTest {
        viewModel.setTrackingState(true, 0, false)

        viewModel.setTrackingState(false, 0, true)

        val state = viewModel.uiState.value
        assertFalse(state.isScanning)
        assertTrue(state.isDepthApiSupported)
    }

    @Test
    fun `setTrackingState false with zero splats reflects correctly`() = runTest {
        viewModel.setTrackingState(true, 100, true)
        assertEquals(100, viewModel.uiState.value.splatCount)

        viewModel.setTrackingState(false, 0, true)

        val state = viewModel.uiState.value
        assertFalse(state.isScanning)
        assertEquals(0, state.splatCount)
    }

    @Test
    fun `onDoodleCaptured tap path sets annotatedCaptureBitmap to isolated markings and populates unwarpPoints`() = runTest {
        val rawBmp = mockk<Bitmap>(relaxed = true)
        viewModel.onScreenTap(0.5f, 0.5f)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onDoodleCaptured(
            bitmap = rawBmp, depthBuffer = null,
            colorW = 100, colorH = 100,
            depthBufW = 0, depthBufH = 0, depthBufStride = 0,
            intrinsics = null, viewMatrix = FloatArray(16), displayRotation = 0, tapDistanceMeters = -1f
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        // The tap path isolates markings on the raw capture; onUnwarpConfirm later reads this mask
        // and unwarps it, so it MUST be non-null here (nulling it loses the mask through RECTIFY).
        assertNotNull(state.annotatedCaptureBitmap)
        assertEquals(4, state.unwarpPoints.size)
    }

    // ==================== First-run walkthrough (doodle) tests ====================

    @Test
    fun `doodle detect phase ends itself when ARCore never establishes an anchor`() = runTest {
        // The room never yields a trackable surface, so isAnchorEstablished stays false and the detect
        // budget is never armed. The phase must still terminate: the marks the user drew are only a
        // teaching aid for the sixty-second walkthrough, and an unbounded phase would leave onboarding
        // running forever — the tutorial never marked complete, doodleLockActive latched on.
        assertFalse(viewModel.uiState.value.isAnchorEstablished)

        viewModel.setDoodlePhase(true)
        testDispatcher.scheduler.advanceTimeBy(ArViewModel.DOODLE_PHASE_TIMEOUT_MS + 1_000L)
        testDispatcher.scheduler.runCurrent()

        assertTrue(
            "detect phase must self-terminate without an anchor",
            viewModel.uiState.value.doodleLocked,
        )
    }

    @Test
    fun `doodle detect phase does not end early while it still has budget`() = runTest {
        viewModel.setDoodlePhase(true)
        // Well past a couple of capture intervals but far short of the phase cap.
        testDispatcher.scheduler.advanceTimeBy(ArViewModel.DOODLE_CAPTURE_INTERVAL_MS * 3)
        testDispatcher.scheduler.runCurrent()

        assertFalse(viewModel.uiState.value.doodleLocked)
    }

    @Test
    fun `setDoodlePhase false cancels the capture loop`() = runTest {
        viewModel.setDoodlePhase(true)
        testDispatcher.scheduler.advanceTimeBy(ArViewModel.DOODLE_CAPTURE_INTERVAL_MS * 2)
        testDispatcher.scheduler.runCurrent()

        viewModel.setDoodlePhase(false)
        // Past the cap: a cancelled loop must not fire the completion signal afterwards.
        testDispatcher.scheduler.advanceTimeBy(ArViewModel.DOODLE_PHASE_TIMEOUT_MS * 2)
        testDispatcher.scheduler.runCurrent()

        assertFalse(viewModel.uiState.value.doodleLocked)
    }

    // ==================== Doodle load / partition cascade ====================

    /**
     * A doodle whose points straddle a 0.5 x 0.5 m design placed at the anchor: three under it,
     * three well outside. The absolute positions only have to survive Φ's classification; what the
     * tests below care about is that the partition is non-trivial, so an "already partitioned"
     * fixture cannot be confused with an empty one.
     */
    private val fixturePoints = listOf(
        0f, 0f, 0f, 0.1f, 0.1f, 0f, -0.2f, 0.05f, 0f,
        1.0f, 0f, 0f, 0f, -1.2f, 0f, -0.9f, 0.8f, 0f,
    )

    private val fixtureFootprint = DoodlePartition.DesignFootprint(
        rigidModelAnchorLocal = identityMatrix(),
        halfW = 0.5f,
        halfH = 0.5f,
    )

    /** Unpartitioned: `regions` empty, extents unknown. The state a fresh capture is saved in. */
    private fun unpartitionedDoodle() = com.hereliesaz.graffitixr.common.model.Doodle(
        keypoints = emptyList(),
        points3d = fixturePoints,
        descriptorsData = ByteArray(fixturePoints.size / 3 * 32),
        descriptorsRows = fixturePoints.size / 3,
        descriptorsCols = 32,
        descriptorsType = 0,
        // Non-negative so `isLegacyFrame` is false and the pre-Phase-0 refusal doesn't short-circuit
        // the restore this test is measuring.
        captureRotationDeg = 0,
        captureAnchorCam = identityMatrix().toList(),
    )

    private fun projectWith(fp: com.hereliesaz.graffitixr.common.model.Doodle) =
        com.hereliesaz.graffitixr.common.model.GraffitiProject(
            id = "partition-fixture",
            doodle = fp,
            // The metric restore is gated on both being present; without them the load takes the
            // descriptors-only legacy branch and never reaches the partition at all.
            doodleIntrinsics = listOf(500f, 500f, 320f, 240f),
            doodleAnchor = identityMatrix().toList(),
            doodleCaptureRotationDeg = 0,
        )

    private fun identityMatrix() = floatArrayOf(
        1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f,
    )

    /**
     * `loadDoodleIfExists` and the partition both run off the test dispatcher — IO and Default
     * respectively — so the sequence load → partition → (possible) write only completes on real
     * threads. Interleave scheduler drains with real pauses until it has.
     */
    private fun settle(rounds: Int = 6, pauseMs: Long = 150L) {
        repeat(rounds) {
            testDispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(pauseMs)
        }
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun viewModelOn(projects: MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>): ArViewModel {
        every { projectRepository.currentProject } returns projects
        return ArViewModel(
            slamManager, projectRepository, settingsRepository, projectManager,
            collaborationManager, wearableManager, context, testDispatchers,
            io.mockk.mockk(relaxed = true),
        )
    }

    /**
     * Loading an already-correctly-partitioned doodle must push it to native once and write
     * nothing.
     *
     * `loadDoodleIfExists` runs on EVERY `currentProject` emission and the partition itself
     * calls `updateProject`, so a partition that writes on load is a cycle: load → partition →
     * write → emission → load. Before the idempotence check in `onDesignFootprintChanged` that is
     * exactly what happened — two partitions, two `restoreWallDoodleMetric` calls (each
     * resetting native's reloc state) and two full project writes per load. It terminated only
     * because `Doodle.equals` compares `regions` by content and `MutableStateFlow` conflates
     * equal values, which is an accident of an override written for a serialization test: one
     * non-value-equal field added to `Doodle` turns it into an unbounded write loop.
     *
     * The stored regions come from `DoodlePartition.partition` itself rather than a literal, so
     * the fixture cannot drift away from what the implementation would compute.
     */
    @Test
    fun `loading an already-partitioned doodle pushes once and writes nothing`() = runTest {
        val stored = DoodlePartition.partition(unpartitionedDoodle(), fixtureFootprint)
        assertNotEquals(
            "fixture must actually be partitioned, or this test proves nothing",
            0, stored.regions.size,
        )
        val projects = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(null)
        val vm = viewModelOn(projects)
        // The footprint edge fires before the doodle arrives — the ordering a project load
        // always has, since the artwork is placed from the saved project.
        vm.onDesignFootprintChanged(fixtureFootprint)

        projects.value = projectWith(stored)
        settle()

        verify(exactly = 1) {
            slamManager.restoreWallDoodleMetric(
                any(), any(), any(), any(), any(), any(), any(), any(), any(),
            )
        }
        coVerify(exactly = 0) { projectRepository.updateProject(any<com.hereliesaz.graffitixr.common.model.GraffitiProject>()) }
        coVerify(exactly = 0) {
            projectRepository.updateProject(any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) -> com.hereliesaz.graffitixr.common.model.GraffitiProject>())
        }
    }

    /** The repository publishes the incoming project before the loader replaces the live Doodle. */
    @Test
    fun `a design move after a project switch writes nothing`() = runTest {
        val projects = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(null)
        val vm = viewModelOn(projects)
        vm.onDesignFootprintChanged(fixtureFootprint)
        projects.value = projectWith(unpartitionedDoodle())
        settle()
        io.mockk.clearMocks(projectRepository, slamManager, answers = false)

        // Switched, and the collector not yet run.
        projects.value = com.hereliesaz.graffitixr.common.model.GraffitiProject(id = "other")
        vm.onDesignFootprintChanged(DoodlePartition.DesignFootprint(identityMatrix(), halfW = 1.1f, halfH = 1.1f))
        Thread.sleep(600)

        coVerify(exactly = 0) {
            projectRepository.updateProject(any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) -> com.hereliesaz.graffitixr.common.model.GraffitiProject>())
        }
        verify(exactly = 0) {
            slamManager.restoreWallDoodleMetric(
                any(), any(), any(), any(), any(), any(), any(), any(), any(),
            )
        }
    }

    @Test
    fun `a save native does not own is reported as refused`() = runTest {
        val project = com.hereliesaz.graffitixr.common.model.GraffitiProject(id = "not-loaded")
        assertFalse(viewModel.saveProjectWallMap(outgoing = project))
    }

    @Test
    fun `the standalone guide is registered again for the same design key`() {
        val bitmap = mockk<Bitmap>(relaxed = true)
        viewModel.updateStandalonePaintingGuide(bitmap, "same")
        verify(timeout = 5_000, exactly = 1) {
            slamManager.setArtworkDoodle(bitmap, any(), any(), any(), any(), any(), any())
        }
        Thread.sleep(100) // the in-flight flag drops after the call returns
        viewModel.updateStandalonePaintingGuide(bitmap, "same")
        verify(timeout = 5_000, exactly = 2) {
            slamManager.setArtworkDoodle(bitmap, any(), any(), any(), any(), any(), any())
        }
    }

    @Test
    fun `a cancelled standalone capture never reaches review`() = runTest {
        val bitmap = mockk<Bitmap>(relaxed = true)
        every { bitmap.width } returns 100
        every { bitmap.height } returns 100

        viewModel.onStandaloneTargetCaptured(bitmap)
        viewModel.clearCaptureForRetry()
        testDispatcher.scheduler.advanceUntilIdle()

        assertNull(viewModel.uiState.value.tempCaptureBitmap)
        assertNull(viewModel.uiState.value.annotatedCaptureBitmap)
    }

    @Test
    fun `a session ending remotely resets the co-op role`() = runTest {
        val state = MutableStateFlow<com.hereliesaz.graffitixr.common.model.CoopSessionState>(
            com.hereliesaz.graffitixr.common.model.CoopSessionState.Idle,
        )
        every { collaborationManager.state } returns state
        every { collaborationManager.guestEditDropped } returns kotlinx.coroutines.flow.MutableSharedFlow()
        every { collaborationManager.hostEditDropped } returns kotlinx.coroutines.flow.MutableSharedFlow()
        viewModel.joinFromQr("qr")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(com.hereliesaz.graffitixr.common.model.CoopRole.GUEST, viewModel.uiState.value.coopRole)

        val ended = com.hereliesaz.graffitixr.common.model.CoopSessionState.Ended(
            com.hereliesaz.graffitixr.common.model.CoopSessionState.EndReason.HostClosed,
        )
        state.value = ended
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(com.hereliesaz.graffitixr.common.model.CoopRole.NONE, viewModel.uiState.value.coopRole)
        assertEquals(ended, viewModel.uiState.value.coopSessionState)
    }

    /**
     * The other half, without which the test above would also pass if partitioning were broken
     * outright: an UNpartitioned doodle must be partitioned and persisted — once.
     */
    @Test
    fun `loading an unpartitioned doodle partitions it and writes exactly once`() = runTest {
        val projects = MutableStateFlow<com.hereliesaz.graffitixr.common.model.GraffitiProject?>(null)
        val vm = viewModelOn(projects)
        vm.onDesignFootprintChanged(fixtureFootprint)

        projects.value = projectWith(unpartitionedDoodle())
        settle()

        coVerify(exactly = 1) {
            projectRepository.updateProject(any<(com.hereliesaz.graffitixr.common.model.GraffitiProject) -> com.hereliesaz.graffitixr.common.model.GraffitiProject>())
        }
        // The restore on load, plus the one that hands native the freshly partitioned regions.
        verify(exactly = 2) {
            slamManager.restoreWallDoodleMetric(
                any(), any(), any(), any(), any(), any(), any(), any(), any(),
            )
        }
    }


    /**
     * Attaching a renderer re-asserts the standing self-grow intent on the engine.
     *
     * Exactly twice: once from the toggle itself, once from the attach. One call would mean the
     * attach did not re-apply it, which is the whole point.
     *
     * ## Why the fusion half of this fix has no test
     *
     * `attachSessionToRenderer` also pushes the fusion intent onto the renderer, and that is the
     * half that actually fixes a user-visible desync — `ArRenderer` is rebuilt when the AR view is,
     * so a new one starts at its shipped `fusionEnabled = true` while the toggle may read OFF.
     *
     * It is not covered because `ArRenderer` cannot be mocked in this harness: `mockk(relaxed = true)`
     * does not intercept it, so `attachSession` runs its real body and dereferences a `sessionLock`
     * that a constructor-less mock never initialised. Every route to the assertion goes through that
     * call. Passing `null` — as this test does — exercises the engine write but skips the renderer
     * write entirely, since it is behind `renderer?.`.
     *
     * So the fusion re-apply is verified by reading, not by a test, and this note exists so nobody
     * later mistakes the presence of a nearby green test for coverage of it.
     */
    @Test
    fun `attaching re-applies the self-grow intent`() = runTest {
        // Self-grow now defaults on, so the init-time restore has already written `true` once.
        io.mockk.clearMocks(slamManager, answers = false)
        viewModel.evalSetSelfGrowEnabled(true)
        viewModel.attachSessionToRenderer(null)
        verify(exactly = 2) { slamManager.setSelfGrowEnabled(true) }
    }

    /**
     * A toggle with no renderer attached still records the intent, and still reports it.
     *
     * The inverse of this was asserted here, and defended in a comment as honest mirroring: the
     * setter read the flag back through the renderer, so a tap with none attached silently dropped
     * the request and reported OFF. Entering AR, a surface rebuild, the moments around a target
     * capture — any of them and the artist turns drift correction on and watches the button say it
     * is off. It was reported from the field as "I wasn't the one that turned it off".
     *
     * `attachSessionToRenderer` pushes this value onto every renderer that attaches, so recording
     * the intent is not a claim about something that never happened. It is a promise that gets kept
     * on the next attach, which for a control only reachable inside AR is immediate.
     */
    @Test
    fun `enabling fusion with no renderer still records the intent`() = runTest {
        viewModel.evalSetFusionEnabled(true)
        assertTrue(
            "the request must survive the absence of a renderer, not be silently dropped",
            viewModel.evalFusionEnabled.value,
        )
    }

    /** And turning it back off is equally unconditional. */
    @Test
    fun `disabling fusion with no renderer records the intent too`() = runTest {
        viewModel.evalSetFusionEnabled(true)
        viewModel.evalSetFusionEnabled(false)
        assertFalse(viewModel.evalFusionEnabled.value)
    }

    /**
     * A design registered while another registration is in flight was DROPPED (nothing retried, and
     * the caller does not fire again for the same design), so progress validated against the previous
     * layer stack. It is now deferred and applied when the in-flight one finishes.
     */
    @Test
    fun `a design registered while another is in flight is applied afterwards, not dropped`() {
        val started = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val a = mockk<Bitmap>(relaxed = true)
        val b = mockk<Bitmap>(relaxed = true)
        // The registration ends by trying an auto-fit on another IO thread. A relaxed mock would return
        // an empty array there and the resulting exception would surface in a LATER test
        // (UncaughtExceptionsBeforeTest), so say plainly that there is no fit.
        every { slamManager.autoFitDesign(any()) } returns null
        every { slamManager.setArtworkDoodle(a, any(), any(), any(), any(), any(), any()) } answers {
            started.countDown()
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            Unit
        }

        viewModel.updatePaintingGuide(a, "A")
        assertTrue("the first registration never started", started.await(5, java.util.concurrent.TimeUnit.SECONDS))
        viewModel.updatePaintingGuide(b, "B")           // arrives while A is still registering
        release.countDown()

        // A, then the deferred B (a copy of it, since the caller may recycle its bitmap).
        verify(exactly = 2, timeout = 5_000) {
            slamManager.setArtworkDoodle(any(), any(), any(), any(), any(), any(), any())
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun enableArCore() {
        // setArMode(true) early-returns unless ARCore is reported available; flip the flag on the
        // private state flow so the lifecycle tests can actually enter AR mode. Let init's real
        // availability resolution (unsupported in the JVM) land first: "Use ARCore" is applied live, so
        // a resolution arriving after this override would read as a switch to standalone and tear the
        // session down.
        testDispatcher.scheduler.advanceUntilIdle()
        val field = viewModel.javaClass.getDeclaredField("_uiState")
        field.isAccessible = true
        val flow = field.get(viewModel) as MutableStateFlow<ArUiState>
        flow.value = flow.value.copy(
            isArCoreAvailable = true,
            isArCoreAvailabilityResolved = true,
        )
    }

    private fun setPrivateField(obj: Any, fieldName: String, value: Any?) {
        val field = obj.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(obj, value)
    }

    private fun getPrivateField(obj: Any, fieldName: String): Any? {
        val field = obj.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(obj)
    }
}
