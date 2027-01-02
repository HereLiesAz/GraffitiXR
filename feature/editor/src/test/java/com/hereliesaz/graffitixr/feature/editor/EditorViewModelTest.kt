package com.hereliesaz.graffitixr.feature.editor

import com.hereliesaz.graffitixr.common.model.shown
import android.content.ContentResolver
import com.hereliesaz.graffitixr.common.model.LineModelState
import com.hereliesaz.graffitixr.common.model.OverlayLayer
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.util.ImageUtils
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.ui.geometry.Offset
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.data.ProjectManager
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import com.hereliesaz.graffitixr.domain.repository.SettingsRepository
import com.hereliesaz.graffitixr.common.coop.OpEmitter
import com.hereliesaz.graffitixr.common.util.NativeLibLoader
import io.mockk.coEvery
import io.mockk.every
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

import com.hereliesaz.graffitixr.common.DispatcherProvider
import kotlinx.coroutines.CoroutineDispatcher

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {

    private lateinit var viewModel: EditorViewModel
    private val projectRepository: ProjectRepository = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val currentProjectFlow = kotlinx.coroutines.flow.MutableStateFlow<GraffitiProject?>(null)
    private val context: Context = mockk(relaxed = true)
    private val projectManager: ProjectManager = mockk(relaxed = true)
    private val exportManager: com.hereliesaz.graffitixr.feature.editor.export.ExportManager = mockk(relaxed = true)
    private val opEmitter: OpEmitter = mockk(relaxed = true)
    private val subjectIsolator: SubjectIsolator = mockk(relaxed = true)
    private val lineArtExtractor: LineArtExtractor = mockk(relaxed = true) {
        every { isModelReady } returns true
        coEvery { sketch(any(), any()) } returns null
    }
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        // NativeLibLoader.loadAll() throws on a host JVM (the .so is Android-arm only); no-op it
        // for any object that still calls it from an init block.
        mockkObject(NativeLibLoader)
        every { NativeLibLoader.loadAll() } returns Unit
        // Emit a test project so projectId is non-null, enabling onAddLayer to work
        val testProject = GraffitiProject(id = "test-project")
        currentProjectFlow.value = testProject
        every { projectRepository.currentProject } returns currentProjectFlow
        every { settingsRepository.backgroundColor } returns kotlinx.coroutines.flow.flowOf(0xFF000000.toInt())
        // EditorViewModel now restores isRightHanded from SettingsRepository at init (a live
        // collector, same as backgroundColor above) — an unstubbed relaxed-mock Flow here would
        // leave the collector's behaviour undefined, so stub it explicitly like the other settings
        // flows this ViewModel collects.
        every { settingsRepository.isRightHanded } returns kotlinx.coroutines.flow.flowOf(true)

        // Mock static methods for Bitmap, Uri, and Toast
        mockkStatic(BitmapFactory::class)
        mockkStatic(android.graphics.Bitmap::class)
        mockkStatic(Uri::class)
        mockkStatic(Toast::class)
        every { Toast.makeText(any(), any<String>(), any()) } returns mockk(relaxed = true)
        mockkObject(com.hereliesaz.graffitixr.common.util.ImageUtils)

        val mockBitmap = mockk<Bitmap>(relaxed = true)
        every { mockBitmap.width } returns 100
        every { mockBitmap.height } returns 100
        every { mockBitmap.copy(any(), any()) } returns mockBitmap
        every { BitmapFactory.decodeStream(any()) } returns mockBitmap
        every { android.graphics.Bitmap.createBitmap(any<Int>(), any<Int>(), any()) } returns mockBitmap

        // Mock ImageUtils so ImageDecoder/BitmapFactory isn't invoked in unit tests
        coEvery { com.hereliesaz.graffitixr.common.util.ImageUtils.getBitmapDimensions(any(), any()) } returns Pair(100, 100)
        coEvery { com.hereliesaz.graffitixr.common.util.ImageUtils.loadBitmapAsync(any(), any(), any()) } returns mockBitmap
        coEvery { projectRepository.saveArtifact(any(), any(), any()) } returns "/path/to/artifact.png"
        every { com.hereliesaz.graffitixr.common.util.ImageUtils.bitmapToByteArray(any()) } returns ByteArray(0)

        every { Uri.parse(any()) } answers {
            val uriString = it.invocation.args[0] as String
            val mUri = mockk<Uri>()
            every { mUri.toString() } returns uriString
            every { mUri.scheme } returns if (uriString.contains("://")) uriString.split("://")[0] else null
            every { mUri.path } returns if (uriString.contains("://")) uriString.split("://")[1] else uriString
            mUri
        }

        // Mock Context and ContentResolver
        val contentResolver = mockk<ContentResolver>()
        val inputStream = ByteArrayInputStream(ByteArray(0))
        every { context.contentResolver } returns contentResolver
        every { contentResolver.openInputStream(any()) } returns inputStream

        // A relaxed Context leaves resources.displayMetrics at all-zero fields (plain field reads
        // aren't interceptable the way method calls are), which made onAddLayer's screen-fit scale
        // collapse to 0 instead of a sane value — silently poisoning every scale/zoom assertion
        // downstream. Stub a real DisplayMetrics with plausible dimensions instead.
        val displayMetrics = android.util.DisplayMetrics().apply {
            widthPixels = 1080
            heightPixels = 1920
        }
        val resources = mockk<android.content.res.Resources>()
        every { resources.displayMetrics } returns displayMetrics
        every { context.resources } returns resources

        val testDispatcherProvider = object : DispatcherProvider {
            override val main: CoroutineDispatcher = testDispatcher
            override val io: CoroutineDispatcher = testDispatcher
            override val default: CoroutineDispatcher = testDispatcher
            override val unconfined: CoroutineDispatcher = testDispatcher
        }

        viewModel = EditorViewModel(
            projectRepository, settingsRepository, projectManager, exportManager, context,
            testDispatcherProvider, opEmitter, subjectIsolator, lineArtExtractor
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkStatic(BitmapFactory::class)
        unmockkStatic(android.graphics.Bitmap::class)
        unmockkStatic(Uri::class)
        unmockkStatic(Toast::class)
        unmockkObject(com.hereliesaz.graffitixr.common.util.ImageUtils)
        unmockkObject(NativeLibLoader)
    }

    /** Imports an image, which is the only way a design comes into being. */
    private fun addDesign() {
        viewModel.onAddLayer(Uri.parse("content://test/image.png"))
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `switching projects cancels an old image decode`() = runTest {
        val oldUri = Uri.parse("file://old.png")
        val gate = kotlinx.coroutines.CompletableDeferred<Bitmap?>()
        coEvery { ImageUtils.loadBitmapAsync(context, oldUri, any()) } coAnswers { gate.await() }
        currentProjectFlow.value = GraffitiProject(id = "old", design = OverlayLayer(uri = oldUri))
        testDispatcher.scheduler.runCurrent()
        currentProjectFlow.value = GraffitiProject(id = "new")
        testDispatcher.scheduler.runCurrent()
        gate.complete(mockk(relaxed = true))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("new", viewModel.uiState.value.projectId)
        assertNull(viewModel.uiState.value.design)
    }

    @Test
    fun `switching to a project without a wall clears the old background`() = runTest {
        viewModel.setBackgroundImage(Uri.parse("content://wall"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.backgroundBitmap)
        currentProjectFlow.value = GraffitiProject(id = "empty")
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.backgroundBitmap)
    }

    @Test
    fun `clearing wall cancels an unfinished wall import`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Bitmap?>()
        coEvery { ImageUtils.loadBitmapAsync(any(), any(), any()) } coAnswers { gate.await() }
        viewModel.setBackgroundImage(Uri.parse("content://wall"))
        testDispatcher.scheduler.runCurrent()
        viewModel.clearBackgroundImage()
        gate.complete(mockk(relaxed = true))
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.backgroundBitmap)
        org.junit.Assert.assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun `undo replacement decodes the original image`() = runTest {
        coEvery { projectRepository.saveArtifact(any(), any(), any()) } answers {
            "/path/" + secondArg<String>()
        }
        addDesign()
        val original = viewModel.uiState.value.design!!
        val originalBitmap = mockk<Bitmap>(relaxed = true)
        coEvery { ImageUtils.loadBitmapAsync(context, original.uri, any()) } returns originalBitmap
        viewModel.onAddLayer(Uri.parse("content://replacement"))
        viewModel.confirmReplaceDesign()
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(original.uri, viewModel.uiState.value.design?.uri)
        org.junit.Assert.assertSame(originalBitmap, viewModel.uiState.value.design?.bitmap)
    }

    @Test
    fun `initial state is correct`() {
        val state = viewModel.uiState.value
        assertEquals(EditorMode.AR, state.editorMode)
        assertNull(state.design)
    }

    @Test
    fun `setEditorMode updates state`() {
        viewModel.setEditorMode(EditorMode.MOCKUP)
        assertEquals(EditorMode.MOCKUP, viewModel.uiState.value.editorMode)
    }

    @Test
    fun `onAddLayer sets the design`() = runTest {
        addDesign()
        assertNotNull(viewModel.uiState.value.design)
    }

    @Test
    fun `onAddLayer replaces the previous design rather than accumulating`() = runTest {
        // There is exactly one design. Importing a second image is how the artist changes it, not
        // how they add to it — the old multi-layer model is gone. Since a design is already
        // placed, the second pick stages behind a confirmation rather than applying immediately.
        addDesign()
        val first = viewModel.uiState.value.design!!.id
        viewModel.onAddLayer(Uri.parse("content://test/image2.png"))
        // Staged, not yet applied.
        assertEquals(first, viewModel.uiState.value.design!!.id)
        assertNotNull(viewModel.uiState.value.pendingReplaceUri)

        viewModel.confirmReplaceDesign()
        testDispatcher.scheduler.advanceUntilIdle()

        val second = viewModel.uiState.value.design!!.id
        assertNotEqualsId(first, second)
        assertNull(viewModel.uiState.value.pendingReplaceUri)
    }

    @Test
    fun `onAddLayer applies immediately when no design is placed yet`() = runTest {
        // Nothing to lose on a first import, so no confirmation should be staged.
        addDesign()
        assertNotNull(viewModel.uiState.value.design)
        assertNull(viewModel.uiState.value.pendingReplaceUri)
    }

    @Test
    fun `cancelReplaceDesign discards the staged pick and keeps the current design`() = runTest {
        addDesign()
        val first = viewModel.uiState.value.design!!.id
        viewModel.onAddLayer(Uri.parse("content://test/image2.png"))
        assertNotNull(viewModel.uiState.value.pendingReplaceUri)

        viewModel.cancelReplaceDesign()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(first, viewModel.uiState.value.design!!.id)
        assertNull(viewModel.uiState.value.pendingReplaceUri)
    }

    private fun assertNotEqualsId(a: String, b: String) =
        assertTrue("expected a fresh design id, both were '$a'", a != b)

    @Test
    fun `toggleImageLock updates state`() = runTest {
        addDesign()
        assertFalse(viewModel.uiState.value.design!!.isImageLocked)
        viewModel.toggleImageLock()
        assertTrue(viewModel.uiState.value.design!!.isImageLocked)
    }

    @Test
    fun `onCycleRotationAxis walks the axis and raises feedback`() = runTest {
        addDesign()
        val start = viewModel.uiState.value.activeRotationAxis
        viewModel.onCycleRotationAxis()
        assertTrue(viewModel.uiState.value.activeRotationAxis != start)
        assertTrue(viewModel.uiState.value.showRotationAxisFeedback)
        viewModel.onFeedbackShown()
        assertFalse(viewModel.uiState.value.showRotationAxisFeedback)
    }

    @Test
    fun `saveProject calls createProject when no project exists`() = runTest {
        currentProjectFlow.value = null
        addDesign()

        viewModel.saveProject()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { projectRepository.createProject(any<GraffitiProject>()) }
    }

    @Test
    fun `explicit save completes after persistence without exporting`() = runTest {
        addDesign()
        var saved = false
        viewModel.saveProject("Mural") { saved = it }
        org.junit.Assert.assertFalse(saved)
        testDispatcher.scheduler.advanceUntilIdle()
        org.junit.Assert.assertTrue(saved)
        coVerify { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) }
        io.mockk.verify(exactly = 0) { projectManager.exportProjectToUri(any(), any(), any()) }
    }

    @Test
    fun `sharing persists the editor's current state before exporting`() = runTest {
        addDesign()
        // The share archive is written under cacheDir. A relaxed Context hands back a mock File
        // whose internal path is null, so File(cacheDir, "share") would throw before the export.
        val cacheDir = kotlin.io.path.createTempDirectory("gxr_share_cache").toFile()
        try {
            every { context.cacheDir } returns cacheDir
            every { Uri.fromFile(any()) } returns mockk(relaxed = true)
            io.mockk.clearMocks(projectRepository, projectManager, answers = false)
            var stored = GraffitiProject(id = "test-project")
            coEvery { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) } coAnswers {
                stored = firstArg<(GraffitiProject) -> GraffitiProject>()(stored)
            }

            viewModel.shareProject()
            testDispatcher.scheduler.advanceUntilIdle()

            // The archive reads project.json off disk, so the in-memory design must be written first.
            assertNotNull(stored.design)
            coVerifyOrder {
                projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>())
                projectManager.exportProjectToUri(any(), "test-project", any())
            }
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `a host pixel replacement deletes the file the previous one wrote`() = runTest {
        addDesign()
        val dir = kotlin.io.path.createTempDirectory("gxr_guest_design").toFile()
        try {
            coEvery { projectRepository.saveArtifact(any(), any(), any()) } coAnswers {
                File(dir, secondArg<String>()).apply { writeBytes(thirdArg()) }.absolutePath
            }
            mockkStatic("com.hereliesaz.graffitixr.common.util.BitmapDecodeKt")
            every { com.hereliesaz.graffitixr.common.util.decodeBoundedBitmap(any(), any()) } returns
                mockk(relaxed = true)

            viewModel.applySpectatorOp(com.hereliesaz.graffitixr.common.model.Op.DesignBitmapReplace(byteArrayOf(1)))
            testDispatcher.scheduler.advanceUntilIdle()
            val first = dir.listFiles { f -> f.name.startsWith("design_") }!!.single()

            viewModel.applySpectatorOp(com.hereliesaz.graffitixr.common.model.Op.DesignBitmapReplace(byteArrayOf(2)))
            testDispatcher.scheduler.advanceUntilIdle()

            val designs = dir.listFiles { f -> f.name.startsWith("design_") }!!.toList()
            assertFalse("superseded design file was kept", first.exists())
            assertEquals(1, designs.size)
            assertEquals(designs.single().absolutePath, viewModel.uiState.value.design?.uri?.path)
        } finally {
            unmockkStatic("com.hereliesaz.graffitixr.common.util.BitmapDecodeKt")
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a replaced import keeps the previous design file while undo can still reach it`() = runTest {
        val dir = kotlin.io.path.createTempDirectory("gxr_import_design").toFile()
        try {
            coEvery { projectRepository.saveArtifact(any(), any(), any()) } coAnswers {
                File(dir, secondArg<String>()).apply { writeBytes(thirdArg()) }.absolutePath
            }
            addDesign()
            val first = dir.listFiles { f -> f.name.startsWith("design_") }!!.single()

            viewModel.onAddLayer(Uri.parse("content://test/second.png"))
            viewModel.confirmReplaceDesign()
            testDispatcher.scheduler.advanceUntilIdle()

            val designs = dir.listFiles { f -> f.name.startsWith("design_") }!!.toList()
            assertEquals(2, designs.size)
            assertTrue("undo restores the first design from its file", first.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `restore keeps the project that is already open`() = runTest {
        assertTrue(viewModel.restoreLastOpenProject())
        coVerify(exactly = 0) { projectRepository.loadProject(any()) }
    }

    @Test
    fun `restore reopens the remembered project when none is open`() = runTest {
        currentProjectFlow.value = null
        testDispatcher.scheduler.advanceUntilIdle()
        every { settingsRepository.lastOpenProjectId } returns kotlinx.coroutines.flow.flowOf("remembered")
        coEvery { projectRepository.loadProject("remembered") } returns Result.success(Unit)

        assertTrue(viewModel.restoreLastOpenProject())
        coVerify { projectRepository.loadProject("remembered") }
    }

    @Test
    fun `restore reports failure and forgets a project that can no longer be loaded`() = runTest {
        // Close the project the fixture opened and let that settle: closing a project that WAS open
        // legitimately forgets it (the collector calls setLastOpenProjectId(null)), which would make
        // the assertion below pass even with the restore path deleted. Forget the recorded calls so
        // only what the restore itself does is counted.
        currentProjectFlow.value = null
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.clearMocks(settingsRepository, answers = false)
        every { settingsRepository.lastOpenProjectId } returns kotlinx.coroutines.flow.flowOf("gone")
        coEvery { projectRepository.loadProject("gone") } returns Result.failure(Exception("Project not found"))
        coVerify(exactly = 0) { settingsRepository.setLastOpenProjectId(any()) }

        org.junit.Assert.assertFalse(viewModel.restoreLastOpenProject())
        testDispatcher.scheduler.advanceUntilIdle()

        coVerifyOrder {
            projectRepository.loadProject("gone")
            settingsRepository.setLastOpenProjectId(null)
        }
        coVerify(exactly = 1) { settingsRepository.setLastOpenProjectId(any()) }
    }

    @Test
    fun `a successful restore does not forget the project`() = runTest {
        currentProjectFlow.value = null
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.clearMocks(settingsRepository, answers = false)
        every { settingsRepository.lastOpenProjectId } returns kotlinx.coroutines.flow.flowOf("remembered")
        coEvery { projectRepository.loadProject("remembered") } returns Result.success(Unit)

        org.junit.Assert.assertTrue(viewModel.restoreLastOpenProject())
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify(exactly = 0) { settingsRepository.setLastOpenProjectId(null) }
    }

    @Test
    fun `restore does nothing when no project was remembered`() = runTest {
        currentProjectFlow.value = null
        testDispatcher.scheduler.advanceUntilIdle()
        every { settingsRepository.lastOpenProjectId } returns kotlinx.coroutines.flow.flowOf<String?>(null)

        org.junit.Assert.assertFalse(viewModel.restoreLastOpenProject())
        coVerify(exactly = 0) { projectRepository.loadProject(any()) }
    }

    @Test
    fun `saveProject calls updateProject when project exists`() = runTest {
        addDesign()

        viewModel.saveProject()
        testDispatcher.scheduler.advanceUntilIdle()

        // Updates now go through the atomic transform overload (read-modify-write) so a concurrent
        // AR wall-map save can't clobber the design edits — see the save-race fix.
        coVerify { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) }
    }

    @Test
    fun `undo restores previous state`() = runTest {
        addDesign()
        assertNotNull(viewModel.uiState.value.design)

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.design)
    }

    @Test
    fun `redo restores undone state`() = runTest {
        addDesign()

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.design)

        viewModel.onRedoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertNotNull(viewModel.uiState.value.design)
    }

    @Test
    fun `gesture undo restores state`() = runTest {
        viewModel.setEditorMode(EditorMode.DESIGN)
        addDesign()

        val initialScale = viewModel.uiState.value.design!!.scale

        viewModel.onGestureStart()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onTransformGesture(Offset.Zero, 2.0f, 0f)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(initialScale * 2.0f, viewModel.uiState.value.design!!.scale, 0.01f)

        viewModel.onGestureEnd()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(initialScale, viewModel.uiState.value.design!!.scale, 0.01f)
    }

    @Test
    fun `a guest edit applies, persists, is emitted once at apply time, and undoes`() = runTest {
        viewModel.setEditorMode(EditorMode.TRACE)
        addDesign()
        testDispatcher.scheduler.advanceUntilIdle()
        fun traceScale() = viewModel.uiState.value.modeAdjustments[EditorMode.TRACE]?.scale ?: 1f
        val before = traceScale()
        io.mockk.clearMocks(opEmitter, projectRepository, answers = false)

        val op = com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", ModeAdjustment(scale = 3f))
        viewModel.setEditorMode(EditorMode.DESIGN) // the host is elsewhere; undo must still target TRACE
        viewModel.applyGuestOp(op)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(3f, traceScale(), 0.001f)
        // Emitted exactly once, from the host's apply — that emit IS the re-broadcast.
        io.mockk.verify(exactly = 1) { opEmitter.emit(op) }
        coVerify { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) }

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, traceScale(), 0.001f)
        // The undo reaches the guest too.
        io.mockk.verify {
            opEmitter.emit(
                com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", ModeAdjustment(scale = before)),
            )
        }
    }

    @Test
    fun `Link edits wait while frozen and land in order on unlock`() = runTest {
        // A spectator op lands only on a shared copy.
        every { projectManager.isSpectatorProject(any()) } returns true
        viewModel.setEditorMode(EditorMode.TRACE)
        addDesign()
        testDispatcher.scheduler.advanceUntilIdle()
        fun traceScale() = viewModel.uiState.value.modeAdjustments[EditorMode.TRACE]?.scale ?: 1f
        val before = traceScale()

        viewModel.setFrozen(true)
        viewModel.applyGuestOp(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", ModeAdjustment(scale = 2f)))
        viewModel.receiveSpectatorOp(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", ModeAdjustment(scale = 3f)))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("nothing moves while frozen", before, traceScale(), 0.001f)

        viewModel.setFrozen(false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("the later op wins", 3f, traceScale(), 0.001f)
    }

    @Test
    fun `a guest AR placement on a standalone session lands in the standalone slot while the host is elsewhere`() = runTest {
        viewModel.setEditorMode(EditorMode.TRACE)
        addDesign()
        testDispatcher.scheduler.advanceUntilIdle()
        val arCoreSlot = ModeAdjustment(scale = 1.5f)
        var stored = GraffitiProject(id = "test-project", modeAdjustments = mapOf("AR" to arCoreSlot))
        io.mockk.clearMocks(opEmitter, projectRepository, answers = false)
        coEvery { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) } coAnswers {
            stored = firstArg<(GraffitiProject) -> GraffitiProject>()(stored)
        }
        val inMemoryAr = viewModel.uiState.value.modeAdjustments[EditorMode.AR]

        val placed = ModeAdjustment(scale = 2.5f, offsetX = 0.3f)
        val op = com.hereliesaz.graffitixr.common.model.Op.ModeTransform("AR", placed)
        viewModel.applyGuestOp(op, hostedArStandalone = true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(placed, stored.sphereSlamModeAdjustment)
        assertEquals(arCoreSlot, stored.modeAdjustments["AR"])
        // The exposed (ARCore) slot is untouched; the op is still re-broadcast once.
        assertEquals(inMemoryAr, viewModel.uiState.value.modeAdjustments[EditorMode.AR])
        io.mockk.verify(exactly = 1) { opEmitter.emit(op) }
    }

    @Test
    fun `redo after a mode switch restores the undone mode's adjustment`() = runTest {
        viewModel.setEditorMode(EditorMode.TRACE)
        addDesign()
        fun traceScale() = viewModel.uiState.value.modeAdjustments[EditorMode.TRACE]?.scale ?: 1f
        val before = traceScale()

        // Outside DESIGN a pinch goes to the mode's adjustment via onModeTransformGesture.
        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(EditorMode.TRACE, Offset.Zero, 2.0f, 0f)
        viewModel.onGestureEnd()
        testDispatcher.scheduler.advanceUntilIdle()
        val after = traceScale()
        assertEquals(before * 2.0f, after, 0.01f)

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(before, traceScale(), 0.01f)

        // The redo entry must describe TRACE, not the mode active when it was taken.
        viewModel.setEditorMode(EditorMode.MOCKUP)
        viewModel.onRedoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(after, traceScale(), 0.01f)
    }

    @Test
    fun `cycling blend mode steps through the list and undo restores it`() = runTest {
        addDesign()
        assertEquals(androidx.compose.ui.graphics.BlendMode.SrcOver, viewModel.uiState.value.design!!.blendMode)
        viewModel.onCycleBlendMode()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(androidx.compose.ui.graphics.BlendMode.Multiply, viewModel.uiState.value.design!!.blendMode)
        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(androidx.compose.ui.graphics.BlendMode.SrcOver, viewModel.uiState.value.design!!.blendMode)
    }

    @Test
    fun `standalone recapture clears only standalone placement and preserves ARCore adjustment`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        val wallUri = Uri.parse("file://wall")
        val arCoreAdjustment = ModeAdjustment(offsetX = 9f, scale = 2f, rotation = 33f)
        currentProjectFlow.value = requireNotNull(currentProjectFlow.value).copy(
            sphereSlamReferenceUri = wallUri,
            sphereSlamAnchorGeneration = 0L,
            sphereSlamPlacementAnchorGeneration = 0L,
            sphereSlamModeAdjustment = ModeAdjustment(opacity = 0.65f),
            modeAdjustments = mapOf(EditorMode.AR.name to arCoreAdjustment),
        )
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.setEditorMode(EditorMode.AR)
        viewModel.setStandaloneArBackendActive(true)
        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(
            EditorMode.AR,
            pan = Offset(0.4f, -0.2f),
            zoom = 1.5f,
            rotationDelta = 20f,
        )
        viewModel.onGestureEnd()
        testDispatcher.scheduler.advanceUntilIdle()

        var adjustment = requireNotNull(viewModel.uiState.value.modeAdjustments[EditorMode.AR])
        assertEquals(0.4f, adjustment.offsetX, 1e-4f)
        assertEquals(0.65f, adjustment.opacity, 1e-4f)
        assertTrue(viewModel.uiState.value.undoCount > 0)

        // Canonical standalone page changes; ARCore's independent adjustment remains valid.
        currentProjectFlow.value = requireNotNull(currentProjectFlow.value).copy(
            sphereSlamAnchorGeneration = 1L,
            sphereSlamPlacementAnchorGeneration = 0L,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        adjustment = requireNotNull(viewModel.uiState.value.modeAdjustments[EditorMode.AR])
        assertEquals(0f, adjustment.offsetX, 1e-4f)
        assertEquals(0f, adjustment.offsetY, 1e-4f)
        assertEquals(1f, adjustment.scale, 1e-4f)
        assertEquals(0f, adjustment.rotation, 1e-4f)
        assertEquals(0.65f, adjustment.opacity, 1e-4f)
        assertEquals(0, viewModel.uiState.value.undoCount)
        assertEquals(0, viewModel.uiState.value.redoCount)

        coEvery {
            projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>())
        } coAnswers {
            val transform = firstArg<(GraffitiProject) -> GraffitiProject>()
            currentProjectFlow.value = transform(requireNotNull(currentProjectFlow.value))
        }

        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(
            EditorMode.AR,
            pan = Offset(0.1f, 0.05f),
            zoom = 1.2f,
            rotationDelta = 5f,
        )
        viewModel.onGestureEnd()
        testDispatcher.scheduler.advanceUntilIdle()

        val saved = requireNotNull(currentProjectFlow.value)
        adjustment = requireNotNull(saved.sphereSlamModeAdjustment)
        assertEquals(0.1f, adjustment.offsetX, 1e-4f)
        assertEquals(0.05f, adjustment.offsetY, 1e-4f)
        assertEquals(1.2f, adjustment.scale, 1e-4f)
        assertEquals(1L, saved.sphereSlamPlacementAnchorGeneration)
        assertEquals(arCoreAdjustment, saved.modeAdjustments[EditorMode.AR.name])

        // Switching backend restores ARCore's untouched coordinate state.
        viewModel.setStandaloneArBackendActive(false)
        val restoredArCore = requireNotNull(viewModel.uiState.value.modeAdjustments[EditorMode.AR])
        assertEquals(arCoreAdjustment, restoredArCore)
    }

    @Test
    fun `AR transform lock blocks shared mode gesture used by both AR backends`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        testDispatcher.scheduler.advanceUntilIdle()

        val locked = viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!
        assertTrue(locked.isTransformLocked)

        viewModel.onModeTransformGesture(
            EditorMode.AR,
            pan = Offset(0.5f, -0.25f),
            zoom = 2f,
            rotationDelta = 30f,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val after = viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!
        assertEquals(0f, after.offsetX, 1e-4f)
        assertEquals(0f, after.offsetY, 1e-4f)
        assertEquals(1f, after.scale, 1e-4f)
        assertEquals(0f, after.rotation, 1e-4f)
        assertTrue(viewModel.uiState.value.showLockedFeedback)
    }

    @Test
    fun `AR mode gesture undo and redo restore the shared standalone adjustment`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()

        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(
            EditorMode.AR,
            pan = Offset(0.4f, -0.2f),
            zoom = 1.5f,
            rotationDelta = 20f,
        )
        viewModel.onGestureEnd()
        testDispatcher.scheduler.advanceUntilIdle()

        var adjustment = viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!
        assertEquals(0.4f, adjustment.offsetX, 1e-4f)
        assertEquals(-0.2f, adjustment.offsetY, 1e-4f)
        assertEquals(1.5f, adjustment.scale, 1e-4f)
        assertEquals(20f, adjustment.rotation, 1e-4f)

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        adjustment = viewModel.uiState.value.modeAdjustments[EditorMode.AR] ?: ModeAdjustment()
        assertEquals(0f, adjustment.offsetX, 1e-4f)
        assertEquals(0f, adjustment.offsetY, 1e-4f)
        assertEquals(1f, adjustment.scale, 1e-4f)
        assertEquals(0f, adjustment.rotation, 1e-4f)

        viewModel.onRedoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        adjustment = viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!
        assertEquals(0.4f, adjustment.offsetX, 1e-4f)
        assertEquals(-0.2f, adjustment.offsetY, 1e-4f)
        assertEquals(1.5f, adjustment.scale, 1e-4f)
        assertEquals(20f, adjustment.rotation, 1e-4f)
    }

    @Test
    fun `applyArFit moves the AR adjustment and undo restores it`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        viewModel.applyArFit(dx = 0.1f, dy = -0.2f, dThetaRad = (Math.PI / 2).toFloat(), scaleRatio = 2f)
        testDispatcher.scheduler.advanceUntilIdle()
        val a = viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!
        assertEquals(0.1f, a.offsetX, 1e-4f)
        assertEquals(-0.2f, a.offsetY, 1e-4f)
        assertEquals(-90f, a.rotation, 1e-3f)
        assertEquals(2f, a.scale, 1e-4f)
        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        val b = viewModel.uiState.value.modeAdjustments[EditorMode.AR] ?: com.hereliesaz.graffitixr.common.model.ModeAdjustment()
        assertEquals(0f, b.offsetX, 1e-4f)
        assertEquals(1f, b.scale, 1e-4f)
    }

    @Test
    fun `undo and redo on empty stacks do not crash`() {
        // Fresh ViewModel has empty undo and redo stacks; neither call should throw.
        viewModel.onUndoClicked()
        viewModel.onRedoClicked()

        val state = viewModel.uiState.value
        assertEquals(0, state.undoCount)
        assertEquals(0, state.redoCount)
        assertNull(state.design)
    }

    // ==================== Adjustment knobs: design vs mode ====================
    // The knobs behave differently depending on the mode: in DESIGN they tone the design itself, in
    // any projected mode they tone that mode's whole-design ModeAdjustment. Both paths must keep
    // working now that there is only one design.

    @Test
    fun `onOpacityChanged in Design updates the design`() = runTest {
        viewModel.setEditorMode(EditorMode.DESIGN)
        addDesign()
        viewModel.onOpacityChanged(0.25f)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.25f, viewModel.uiState.value.design!!.opacity)
    }

    @Test
    fun `onOpacityChanged in a Mode updates the mode adjustment, not the design`() = runTest {
        viewModel.setEditorMode(EditorMode.OVERLAY)
        addDesign()
        viewModel.onOpacityChanged(0.4f)
        testDispatcher.scheduler.advanceUntilIdle()
        val st = viewModel.uiState.value
        assertEquals(0.4f, st.modeAdjustments[EditorMode.OVERLAY]?.opacity)
        assertEquals(1.0f, st.design!!.opacity)
    }

    @Test
    fun `onBrightnessChanged in Design updates the design`() = runTest {
        viewModel.setEditorMode(EditorMode.DESIGN)
        addDesign()
        viewModel.onBrightnessChanged(0.3f)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.3f, viewModel.uiState.value.design!!.brightness)
    }

    @Test
    fun `color balance knobs always tone the design`() = runTest {
        // Unlike opacity/brightness/contrast/saturation, colour balance has no per-mode equivalent,
        // so it goes to the design regardless of the mode in view.
        viewModel.setEditorMode(EditorMode.OVERLAY)
        addDesign()
        viewModel.onColorBalanceRChanged(1.5f)
        viewModel.onColorBalanceGChanged(0.5f)
        viewModel.onColorBalanceBChanged(0.75f)
        testDispatcher.scheduler.advanceUntilIdle()
        val d = viewModel.uiState.value.design!!
        assertEquals(1.5f, d.colorBalanceR)
        assertEquals(0.5f, d.colorBalanceG)
        assertEquals(0.75f, d.colorBalanceB)
    }

    @Test
    fun `reset flattens placement and a second press restores it`() = runTest {
        viewModel.setEditorMode(EditorMode.DESIGN)
        addDesign()
        viewModel.onTransformGesture(pan = Offset(30f, 40f), zoom = 2.5f, rotationDelta = 0f)
        viewModel.onOpacityChanged(0.4f)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onResetClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        var d = viewModel.uiState.value.design!!
        assertEquals(1f, d.scale)
        assertEquals(Offset.Zero, d.offset)
        assertEquals("reset must not touch the knobs", 0.4f, d.opacity)

        viewModel.onResetClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        d = viewModel.uiState.value.design!!
        assertEquals(2.5f, d.scale)
        assertEquals(Offset(30f, 40f), d.offset)
        assertEquals(0.4f, d.opacity)
    }

    @Test
    fun `knob changes before an image is chosen do not crash`() = runTest {
        viewModel.setEditorMode(EditorMode.DESIGN)
        viewModel.onOpacityChanged(0.5f)
        viewModel.onToggleInvert()
        viewModel.toggleImageLock()
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.design)
    }

    // ==================== Dominant hand persistence ====================
    // Regression coverage for the bug where ToggleHandedness only flipped an in-memory field and
    // never reached SettingsRepository, so the choice never survived a restart.

    @Test
    fun `initial state restores isRightHanded from SettingsRepository`() = runTest {
        every { settingsRepository.isRightHanded } returns kotlinx.coroutines.flow.flowOf(false)
        val restoredViewModel = EditorViewModel(
            projectRepository, settingsRepository, projectManager, exportManager, context,
            object : DispatcherProvider {
                override val main: kotlinx.coroutines.CoroutineDispatcher = testDispatcher
                override val io: kotlinx.coroutines.CoroutineDispatcher = testDispatcher
                override val default: kotlinx.coroutines.CoroutineDispatcher = testDispatcher
                override val unconfined: kotlinx.coroutines.CoroutineDispatcher = testDispatcher
            }, opEmitter, subjectIsolator, lineArtExtractor
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(restoredViewModel.uiState.value.isRightHanded)
    }

    @Test
    fun `toggleHandedness flips state and persists through SettingsRepository`() = runTest {
        val before = viewModel.uiState.value.isRightHanded
        viewModel.toggleHandedness()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(!before, viewModel.uiState.value.isRightHanded)
        coVerify { settingsRepository.setRightHanded(!before) }
    }

    // ==================== Align in AR / per-mode co-op ops ====================

    private fun modeOp(mode: EditorMode) =
        com.hereliesaz.graffitixr.common.model.Op.ModeTransform(
            mode.name,
            viewModel.uiState.value.modeAdjustments[mode] ?: ModeAdjustment(),
        )

    @Test
    fun `Align refuses a pinned AR placement and shows the locked notice`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        assertFalse(viewModel.arPlacementLocked())
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.arPlacementLocked())
        assertTrue(viewModel.uiState.value.showLockedFeedback)
    }

    @Test
    fun `applyArFit reports whether it moved the design`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        assertTrue(viewModel.applyArFit(dx = 0.1f, dy = 0f, dThetaRad = 0f, scaleRatio = 1f))
        assertFalse(viewModel.applyArFit(dx = Float.NaN, dy = 0f, dThetaRad = 0f, scaleRatio = 1f))
        // No scale bounds: a large ratio is applied whole.
        assertTrue(viewModel.applyArFit(dx = 0f, dy = 0f, dThetaRad = 0f, scaleRatio = 20f))
        assertEquals(20f, viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!.scale, 1e-4f)
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        testDispatcher.scheduler.advanceUntilIdle()
        // Pinned while Align was matching: nothing moves, and the caller must not report success.
        assertFalse(viewModel.applyArFit(dx = 0.1f, dy = 0f, dThetaRad = 0f, scaleRatio = 1f))
    }

    @Test
    fun `a mode knob edit emits the mode adjustment to peers`() = runTest {
        viewModel.setEditorMode(EditorMode.TRACE)
        addDesign()
        io.mockk.clearMocks(opEmitter, answers = false)
        viewModel.onAdjustmentStart()
        viewModel.onOpacityChanged(0.3f)
        viewModel.onAdjustmentEnd()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.3f, viewModel.uiState.value.modeAdjustments[EditorMode.TRACE]!!.opacity, 0f)
        io.mockk.verify(exactly = 1) {
            opEmitter.emit(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", ModeAdjustment(opacity = 0.3f)))
        }
    }

    @Test
    fun `mode reset and mode lock emit the mode adjustment to peers`() = runTest {
        viewModel.setEditorMode(EditorMode.MOCKUP)
        addDesign()
        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(EditorMode.MOCKUP, Offset(10f, 0f), 2f, 0f)
        viewModel.onGestureEnd()
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.clearMocks(opEmitter, answers = false)

        viewModel.onResetClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.verify(exactly = 1) {
            opEmitter.emit(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("MOCKUP", ModeAdjustment()))
        }

        viewModel.onToggleModeTransformLocked(EditorMode.MOCKUP)
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.verify(exactly = 1) {
            opEmitter.emit(
                com.hereliesaz.graffitixr.common.model.Op.ModeTransform("MOCKUP", ModeAdjustment(isTransformLocked = true)),
            )
        }
    }

    @Test
    fun `applyArFit emits the fitted AR adjustment`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        io.mockk.clearMocks(opEmitter, answers = false)
        viewModel.applyArFit(dx = 0.1f, dy = 0f, dThetaRad = 0f, scaleRatio = 2f)
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.verify(exactly = 1) { opEmitter.emit(modeOp(EditorMode.AR)) }
        assertEquals(2f, viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!.scale, 1e-4f)
    }

    @Test
    fun `autoTuneActiveLayer is one undoable, saved, emitted step`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        val scaled = mockk<Bitmap>(relaxed = true)
        every { scaled.width } returns 64
        every { scaled.height } returns 64
        every { Bitmap.createScaledBitmap(any(), any(), any(), any()) } returns scaled
        val undoBefore = viewModel.uiState.value.undoCount
        io.mockk.clearMocks(opEmitter, projectRepository, answers = false)

        val wall = com.hereliesaz.graffitixr.common.util.ImageStats(200f, 120f, 80f, 140f, 50f)
        viewModel.autoTuneActiveLayer(wall)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(undoBefore + 1, viewModel.uiState.value.undoCount)
        val ar = viewModel.uiState.value.modeAdjustments[EditorMode.AR]!!
        assertTrue("auto-tune sets a sub-1 opacity", ar.opacity < 1f)
        coVerify { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) }
        io.mockk.verify(exactly = 1) { opEmitter.emit(modeOp(EditorMode.AR)) }
        io.mockk.verify { opEmitter.emit(ofType<com.hereliesaz.graffitixr.common.model.Op.DesignProps>()) }

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1f, viewModel.uiState.value.modeAdjustments[EditorMode.AR]?.opacity ?: 1f, 0f)
    }

    // ==================== Pinned placement and history ====================

    /** Places the design with one gesture and pins it, as tapping Paint does. */
    private fun placeAndPin() {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(EditorMode.AR, Offset(1f, 2f), 2f, 0f)
        viewModel.onGestureEnd()
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun ar() = viewModel.uiState.value.modeAdjustments[EditorMode.AR] ?: ModeAdjustment()

    @Test
    fun `undo while pinned restores tone and leaves the placement pinned`() = runTest {
        placeAndPin()
        viewModel.onAdjustmentStart()
        viewModel.onPlacementOpacityChanged(0.4f)
        viewModel.onAdjustmentEnd()
        testDispatcher.scheduler.advanceUntilIdle()
        val pinned = ar()

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(pinned.copy(opacity = 1f), ar())

        // Only placement (and the import itself) is left: nothing that may move while pinned.
        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(pinned.copy(opacity = 1f), ar())
        assertNotNull(viewModel.uiState.value.design)
        assertEquals(0, viewModel.uiState.value.undoCount)
    }

    @Test
    fun `undo never changes the transform lock`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        viewModel.onAdjustmentStart()
        viewModel.onPlacementOpacityChanged(0.4f)
        viewModel.onAdjustmentEnd()
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1f, ar().opacity, 0f)
        assertFalse(ar().isTransformLocked)
    }

    @Test
    fun `a gesture or reset on a pinned mode keeps the redo stack`() = runTest {
        viewModel.setEditorMode(EditorMode.OVERLAY)
        addDesign()
        viewModel.onAdjustmentStart()
        viewModel.onPlacementOpacityChanged(0.4f)
        viewModel.onAdjustmentEnd()
        viewModel.onUndoClicked()
        viewModel.onToggleModeTransformLocked(EditorMode.OVERLAY)
        testDispatcher.scheduler.advanceUntilIdle()
        val undo = viewModel.uiState.value.undoCount

        viewModel.onGestureStart()
        viewModel.onModeTransformGesture(EditorMode.OVERLAY, Offset(1f, 1f), 2f, 0f)
        viewModel.onGestureEnd()
        viewModel.onResetClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.redoCount)
        assertEquals(undo, viewModel.uiState.value.undoCount)
        assertTrue(viewModel.uiState.value.showLockedFeedback)
    }

    @Test
    fun `ops are not emitted on the calling thread`() = runTest {
        viewModel.setEditorMode(EditorMode.TRACE)
        addDesign()
        io.mockk.clearMocks(opEmitter, answers = false)
        viewModel.onToggleModeTransformLocked(EditorMode.TRACE)
        io.mockk.verify(exactly = 0) { opEmitter.emit(ofType<com.hereliesaz.graffitixr.common.model.Op.ModeTransform>()) }
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.verify(exactly = 1) { opEmitter.emit(ofType<com.hereliesaz.graffitixr.common.model.Op.ModeTransform>()) }
    }

    // ==================== Effects and stencil sheets ====================

    private fun openStencilProject(isolated: Boolean = false) {
        fun sheet(name: String) = com.hereliesaz.graffitixr.common.model.StencilSheetSource(
            name = name, uri = "file://$name.png", color = 0xFF000000,
        )
        currentProjectFlow.value = GraffitiProject(
            id = "stencil",
            design = OverlayLayer(
                uri = Uri.parse("file://design.png"),
                stencilSheets = listOf(sheet("base"), sheet("mid")),
                isSubjectIsolated = isolated,
            ),
        )
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun sheets() = viewModel.uiState.value.design!!.stencilSheets

    @Test
    fun `inverting a selected sheet is one undoable step`() = runTest {
        openStencilProject()
        viewModel.onSelectStencilSheet(1)
        viewModel.onToggleInvert()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(sheets()[1].inverted)
        assertEquals(1, viewModel.uiState.value.undoCount)

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(sheets()[1].inverted)
    }

    @Test
    fun `toggling an imported sheet hides only that sheet`() = runTest {
        openStencilProject()
        viewModel.onToggleImportedStencilSheet(0)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(false, true), sheets().map { it.visible })
    }

    @Test
    fun `a large import keeps its original, shown only while the phone is steady`() = runTest {
        val full = mockk<Bitmap>(relaxed = true)
        val source = mockk<Uri>(relaxed = true)
        val memory = mockk<android.app.ActivityManager>(relaxed = true)
        every { memory.getMemoryInfo(any()) } answers {
            firstArg<android.app.ActivityManager.MemoryInfo>().availMem = 4L shl 30
        }
        every { context.getSystemService(Context.ACTIVITY_SERVICE) } returns memory
        mockkObject(com.hereliesaz.graffitixr.common.util.GpuLimits)
        every { com.hereliesaz.graffitixr.common.util.GpuLimits.maxTextureSize } returns 8192
        every { context.contentResolver.openInputStream(source) } answers {
            ByteArrayInputStream(intArrayOf(0xFF, 0xD8, 0xFF, 0xD9, 0).map { it.toByte() }.toByteArray())
        }
        coEvery { ImageUtils.getBitmapDimensions(any(), any()) } returns Pair(4000, 3000)
        coEvery { projectRepository.saveArtifact(any(), any(), any()) } answers { "/p/${secondArg<String>()}" }
        coEvery { ImageUtils.loadBitmapAsync(any(), match { it.path?.endsWith("_full") == true }, any()) } returns full
        try {
            viewModel.onAddLayer(source)
            testDispatcher.scheduler.advanceUntilIdle()
            val design = viewModel.uiState.value.design!!
            assertTrue(design.originalUri?.path?.endsWith("_full") == true)
            assertEquals(null, viewModel.uiState.value.detailBitmap)

            viewModel.setSteady(true)
            testDispatcher.scheduler.advanceUntilIdle()
            val steady = viewModel.uiState.value
            assertTrue(steady.shown(steady.design!!).bitmap === full)
            // Display only: the design, which tracking, Learning and Link read, is the reduced copy.
            assertTrue(steady.design?.bitmap === design.bitmap)

            viewModel.setSteady(false)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(null, viewModel.uiState.value.detailBitmap)
        } finally {
            io.mockk.unmockkObject(com.hereliesaz.graffitixr.common.util.GpuLimits)
        }
    }

    @Test
    fun `a design without a kept original is the same steady or not`() = runTest {
        viewModel.onAddLayer(mockk<Uri>(relaxed = true))
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.setSteady(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(null, viewModel.uiState.value.design?.originalUri)
        assertEquals(null, viewModel.uiState.value.detailBitmap)
    }

    @Test
    fun `viewing one sheet draws it alone and leaves saved visibility alone`() = runTest {
        val base = mockk<Bitmap>(relaxed = true)
        val mid = mockk<Bitmap>(relaxed = true)
        val basePng = mockk<Uri>(relaxed = true)
        val midPng = mockk<Uri>(relaxed = true)
        every { Uri.parse("file://base.png") } returns basePng
        every { Uri.parse("file://mid.png") } returns midPng
        coEvery { ImageUtils.loadBitmapAsync(any(), basePng, any()) } returns base
        coEvery { ImageUtils.loadBitmapAsync(any(), midPng, any()) } returns mid
        io.mockk.mockkConstructor(android.graphics.Canvas::class)
        val drawn = mutableListOf<Bitmap>()
        every {
            anyConstructed<android.graphics.Canvas>().drawBitmap(capture(drawn), any(), any<android.graphics.Rect>(), any())
        } returns Unit
        try {
            openStencilProject()
            val full = viewModel.uiState.value.design?.bitmap
            io.mockk.clearMocks(projectRepository, opEmitter, answers = false)
            drawn.clear()
            viewModel.onSelectStencilSheet(1)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(listOf(mid), drawn)
            assertEquals(listOf(true, true), sheets().map { it.visible })
            // Looking is not editing: the design's own picture is untouched, nothing saved or sent.
            assertTrue(viewModel.uiState.value.design?.bitmap === full)
            assertNotNull(viewModel.uiState.value.soloSheetBitmap)
            coVerify(exactly = 0) { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) }
            coVerify(exactly = 0) { opEmitter.emit(any()) }

            drawn.clear()
            // All is the design's own picture again: nothing to redraw.
            viewModel.onSelectStencilSheet(null)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(emptyList<Bitmap>(), drawn)
            assertEquals(null, viewModel.uiState.value.soloSheetBitmap)
        } finally {
            io.mockk.unmockkConstructor(android.graphics.Canvas::class)
        }
    }

    @Test
    fun `placement opacity goes to the mode even with a sheet selected`() = runTest {
        openStencilProject()
        viewModel.setEditorMode(EditorMode.AR)
        viewModel.onSelectStencilSheet(0)
        viewModel.onPlacementOpacityChanged(0.2f)
        assertEquals(0.2f, ar().opacity, 0f)
        assertEquals(1f, sheets()[0].opacity, 0f)
    }

    @Test
    fun `a sheet slider does not rerun subject segmentation`() = runTest {
        val cutOut = mockk<Bitmap>(relaxed = true)
        every { cutOut.width } returns 100
        every { cutOut.height } returns 100
        coEvery { subjectIsolator.isolate(any()) } returns
            Result.success(IsolationResult(cutOut, FloatArray(100 * 100)))
        every { subjectIsolator.applyConfidenceThreshold(any(), any(), any(), any()) } returns cutOut
        openStencilProject(isolated = true)
        viewModel.onSelectStencilSheet(0)
        listOf(0.9f, 0.8f, 0.7f).forEach {
            viewModel.onOpacityChanged(it)
            testDispatcher.scheduler.advanceUntilIdle()
        }
        coVerify(exactly = 1) { subjectIsolator.isolate(any()) }
    }

    @Test
    fun `opening another project drops the sheet selection and the curtain`() = runTest {
        openStencilProject()
        viewModel.onSelectStencilSheet(1)
        viewModel.onPaintCurtainChanged(
            com.hereliesaz.graffitixr.common.gesture.Curtain(com.hereliesaz.graffitixr.common.gesture.CurtainEdge.LEFT, 0.5f),
        )
        currentProjectFlow.value = GraffitiProject(id = "other")
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.selectedStencilSheet)
        assertEquals(com.hereliesaz.graffitixr.common.gesture.Curtain.NONE, viewModel.uiState.value.paintCurtain)
    }

    @Test
    fun `outline renders from the source and toggling it off gives the source back`() = runTest {
        mockkObject(com.hereliesaz.graffitixr.common.util.SketchProcessor)
        try {
            val lines = mockk<Bitmap>(relaxed = true)
            every { com.hereliesaz.graffitixr.common.util.SketchProcessor.sketchEffect(any(), any(), any()) } returns lines
            addDesign()
            val source = viewModel.uiState.value.design!!.bitmap
            viewModel.onToggleOutline()
            testDispatcher.scheduler.advanceUntilIdle()
            org.junit.Assert.assertSame(lines, viewModel.uiState.value.design!!.bitmap)
            viewModel.onToggleOutline()
            testDispatcher.scheduler.advanceUntilIdle()
            org.junit.Assert.assertSame(source, viewModel.uiState.value.design!!.bitmap)
        } finally {
            unmockkObject(com.hereliesaz.graffitixr.common.util.SketchProcessor)
        }
    }

    @Test
    fun `outline shows the line model drawing when there is one`() = runTest {
        val drawn = mockk<Bitmap>(relaxed = true)
        coEvery { lineArtExtractor.sketch(any(), any()) } returns drawn
        addDesign()
        viewModel.onToggleOutline()
        testDispatcher.scheduler.advanceUntilIdle()
        org.junit.Assert.assertSame(drawn, viewModel.uiState.value.design!!.bitmap)
    }

    @Test
    fun `without the line model outline offers the download and fetches only on yes`() = runTest {
        every { lineArtExtractor.isModelReady } returns false
        coEvery { lineArtExtractor.download() } returns Result.success(Unit)
        coEvery { lineArtExtractor.sketch(any(), any()) } returns mockk(relaxed = true)
        addDesign()
        viewModel.onToggleOutline()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(LineModelState.ASK, viewModel.uiState.value.lineModel)
        coVerify(exactly = 0) { lineArtExtractor.download() }
        viewModel.onLineModelAccepted()
        testDispatcher.scheduler.advanceUntilIdle()
        coVerify(exactly = 1) { lineArtExtractor.download() }
        assertEquals(LineModelState.IDLE, viewModel.uiState.value.lineModel)
    }

    @Test
    fun `a declined line model is not offered again and a failed download says so`() = runTest {
        every { lineArtExtractor.isModelReady } returns false
        coEvery { lineArtExtractor.download() } returns Result.failure(java.io.IOException())
        coEvery { lineArtExtractor.sketch(any(), any()) } returns mockk(relaxed = true)
        addDesign()
        viewModel.onToggleOutline()
        viewModel.onLineModelAccepted()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(LineModelState.FAILED, viewModel.uiState.value.lineModel)
        viewModel.onLineModelFailureShown()
        viewModel.onToggleOutline()
        viewModel.onToggleOutline()
        assertEquals(LineModelState.ASK, viewModel.uiState.value.lineModel)
        viewModel.onLineModelDeclined()
        viewModel.onToggleOutline()
        viewModel.onToggleOutline()
        assertEquals(LineModelState.IDLE, viewModel.uiState.value.lineModel)
    }

    @Test
    fun `opening Learning while painting asks for the line models`() = runTest {
        every { lineArtExtractor.isModelReady } returns false
        every { lineArtExtractor.missingMegabytes } returns 34
        addDesign()
        viewModel.openSteps()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(LineModelState.ASK, viewModel.uiState.value.lineModel)
        assertEquals(34, viewModel.uiState.value.lineModelMegabytes)
    }

    @Test
    fun `isolation that finds no subject keeps the picture and says so`() = runTest {
        coEvery { subjectIsolator.isolate(any()) } returns Result.failure(SubjectNotFoundException())
        addDesign()
        val source = viewModel.uiState.value.design!!.bitmap
        viewModel.onToggleSubjectIsolation()
        testDispatcher.scheduler.advanceUntilIdle()
        org.junit.Assert.assertSame(source, viewModel.uiState.value.design!!.bitmap)
        assertNotNull(viewModel.uiState.value.effectFailureMessage)
    }

    // ==================== Import, peers and auto-tune ====================

    @Test
    fun `a failed replacement import leaves the loading design alive`() = runTest {
        val original = Uri.parse("file://original.png")
        val broken = Uri.parse("content://broken")
        val gate = kotlinx.coroutines.CompletableDeferred<Bitmap?>()
        val loaded = mockk<Bitmap>(relaxed = true)
        coEvery { ImageUtils.loadBitmapAsync(context, original, any()) } coAnswers { gate.await() }
        coEvery { ImageUtils.loadBitmapAsync(context, broken, any()) } returns null
        currentProjectFlow.value = GraffitiProject(id = "p", design = OverlayLayer(uri = original))
        testDispatcher.scheduler.runCurrent()

        viewModel.onAddLayer(broken)
        viewModel.confirmReplaceDesign()
        testDispatcher.scheduler.runCurrent()
        gate.complete(loaded)
        testDispatcher.scheduler.advanceUntilIdle()

        org.junit.Assert.assertSame(loaded, viewModel.uiState.value.design!!.bitmap)
    }

    @Test
    fun `a peer's pixels become the effect source`() = runTest {
        mockkObject(com.hereliesaz.graffitixr.common.util.SketchProcessor)
        try {
            val peer = mockk<Bitmap>(relaxed = true)
            every { BitmapFactory.decodeByteArray(any(), any(), any(), any()) } answers {
                arg<BitmapFactory.Options>(3).apply { outWidth = 10; outHeight = 10 }
                peer
            }
            every { com.hereliesaz.graffitixr.common.util.SketchProcessor.sketchEffect(any(), any(), any()) } returns
                mockk(relaxed = true)
            addDesign()
            viewModel.applySpectatorOp(com.hereliesaz.graffitixr.common.model.Op.DesignBitmapReplace(ByteArray(4)))
            testDispatcher.scheduler.advanceUntilIdle()
            viewModel.onToggleOutline()
            testDispatcher.scheduler.advanceUntilIdle()
            io.mockk.verify { com.hereliesaz.graffitixr.common.util.SketchProcessor.sketchEffect(peer, any(), any()) }
        } finally {
            unmockkObject(com.hereliesaz.graffitixr.common.util.SketchProcessor)
        }
    }

    @Test
    fun `auto-tune that finishes after a project switch changes nothing`() = runTest {
        viewModel.setEditorMode(EditorMode.AR)
        addDesign()
        val scaled = mockk<Bitmap>(relaxed = true)
        every { scaled.width } returns 64
        every { scaled.height } returns 64
        every { Bitmap.createScaledBitmap(any(), any(), any(), any()) } returns scaled
        io.mockk.clearMocks(opEmitter, answers = false)
        // The switch is queued ahead of the tune, so it lands while the stats are still being taken.
        currentProjectFlow.value = GraffitiProject(id = "other")
        viewModel.autoTuneActiveLayer(com.hereliesaz.graffitixr.common.util.ImageStats(200f, 120f, 80f, 140f, 50f))
        testDispatcher.scheduler.advanceUntilIdle()
        io.mockk.verify(exactly = 0) { opEmitter.emit(ofType<com.hereliesaz.graffitixr.common.model.Op.ModeTransform>()) }
    }

    // ── Regressions from the editor / data / Link audit ──────────────────────────────────────

    private fun u(value: String): Uri = mockk<Uri>(relaxed = true).also {
        every { it.toString() } returns value
        every { it.path } returns value.substringAfter("://")
    }

    /** Makes the mock repository behave like a store: transforms land, per project. */
    private fun liveRepo(): MutableMap<String, GraffitiProject> {
        val stored = mutableMapOf<String, GraffitiProject>()
        coEvery { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) } coAnswers {
            val transform = firstArg<(GraffitiProject) -> GraffitiProject>()
            currentProjectFlow.value?.let { current ->
                val updated = transform(current)
                stored[updated.id] = updated
                currentProjectFlow.value = updated
            }
        }
        coEvery { projectRepository.updateStoredProject(any(), any()) } coAnswers {
            val id = firstArg<String>()
            val transform = secondArg<(GraffitiProject) -> GraffitiProject>()
            stored[id] = transform(stored[id] ?: GraffitiProject(id = id))
        }
        coEvery { projectRepository.saveArtifact(any(), any(), any()) } coAnswers {
            "/files/projects/${firstArg<String>()}/${secondArg<String>()}"
        }
        return stored
    }

    private fun design(id: String, scale: Float = 1f) =
        com.hereliesaz.graffitixr.common.model.OverlayLayer(id = id, uri = u("file:///$id.png"), scale = scale)

    private fun open(project: GraffitiProject) {
        currentProjectFlow.value = project
        testDispatcher.scheduler.advanceUntilIdle()
    }

    private fun arScale() = viewModel.uiState.value.design?.scale

    private fun sharedCopy() = every { projectManager.isSpectatorProject(any()) } answers {
        firstArg<String>().startsWith("coop_")
    }

    @Test
    fun `rejoining the same host shows the new snapshot and never saves the old one back`() = runTest {
        sharedCopy()
        liveRepo()
        open(GraffitiProject(id = "coop_h", design = design("old"), snapshotId = "1"))

        open(GraffitiProject(id = "coop_h", design = design("new", scale = 2f), snapshotId = "2"))

        assertEquals("new", viewModel.uiState.value.design?.id)
        viewModel.saveProject()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("new", currentProjectFlow.value?.design?.id)
    }

    @Test
    fun `a host op never lands on a project of the guest's own`() = runTest {
        sharedCopy()
        liveRepo()
        open(GraffitiProject(id = "coop_h", design = design("hosts")))
        val replace = com.hereliesaz.graffitixr.common.model.Op.DesignReplace(Layer(id = "theirs", name = "d"))

        // Queued for the shared copy, then the guest imports a project before it runs.
        viewModel.receiveSpectatorOp(replace)
        currentProjectFlow.value = GraffitiProject(id = "mine", design = design("mine"))
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("mine", viewModel.uiState.value.design?.id)

        // And one arriving afterwards.
        viewModel.receiveSpectatorOp(replace)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("mine", viewModel.uiState.value.design?.id)
    }

    @Test
    fun `an edit made just before switching project is saved to the project it was made in`() = runTest {
        val stored = liveRepo()
        open(GraffitiProject(id = "a", design = design("a1")))

        viewModel.onPlacementOpacityChanged(0.25f)
        viewModel.setEditorMode(EditorMode.DESIGN)
        viewModel.saveProject()
        currentProjectFlow.value = GraffitiProject(id = "b")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("a1", stored["a"]?.design?.id)
        assertEquals(null, stored["b"]?.design)
    }

    @Test
    fun `a peer image still being written does not repaint the project opened meanwhile`() = runTest {
        sharedCopy()
        liveRepo()
        val gate = kotlinx.coroutines.CompletableDeferred<String>()
        coEvery { projectRepository.saveArtifact(any(), any(), any()) } coAnswers { gate.await() }
        mockkStatic("com.hereliesaz.graffitixr.common.util.BitmapDecodeKt")
        every { com.hereliesaz.graffitixr.common.util.decodeBoundedBitmap(any(), any()) } returns mockk(relaxed = true)
        open(GraffitiProject(id = "coop_h", design = design("hosts")))
        viewModel.receiveSpectatorOp(com.hereliesaz.graffitixr.common.model.Op.DesignBitmapReplace(ByteArray(1)))
        testDispatcher.scheduler.advanceUntilIdle()

        open(GraffitiProject(id = "mine", design = design("mine")))
        val shown = viewModel.uiState.value.design
        gate.complete("/files/projects/coop_h/design_x.png")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(shown, viewModel.uiState.value.design)
    }

    @Test
    fun `a guest undo takes back its own edit and keeps the host's newer move`() = runTest {
        sharedCopy()
        liveRepo()
        open(GraffitiProject(id = "coop_h", design = design("hosts")))
        viewModel.setEditorMode(EditorMode.TRACE)
        fun adjustment() = viewModel.uiState.value.modeAdjustments[EditorMode.TRACE] ?: ModeAdjustment()
        viewModel.onAdjustmentStart()
        viewModel.onPlacementOpacityChanged(0.5f)
        viewModel.onAdjustmentEnd()
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.receiveSpectatorOp(
            com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", adjustment().copy(offsetX = 7f)),
        )
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1f, adjustment().opacity, 0.001f)
        assertEquals(7f, adjustment().offsetX, 0.001f)
    }

    @Test
    fun `undoing the first import tells the guest the design is gone`() = runTest {
        val sent = mutableListOf<com.hereliesaz.graffitixr.common.model.Op>()
        every { opEmitter.emit(capture(sent)) } returns Unit
        liveRepo()
        open(GraffitiProject(id = "a"))
        viewModel.onAddLayer(u("content://picture"))
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(com.hereliesaz.graffitixr.common.model.Op.DesignCleared, sent.last())
    }

    @Test
    fun `a guest edit held by freeze is stored before the unlock`() = runTest {
        val stored = liveRepo()
        open(GraffitiProject(id = "a", design = design("a1")))
        viewModel.setFrozen(true)

        viewModel.applyGuestOp(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", ModeAdjustment(scale = 2f)))
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2f, stored["a"]!!.modeAdjustments.getValue("TRACE").scale, 0.001f)

        // A save made while still frozen (the opacity drag) must not put the old value back.
        viewModel.saveProject()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(2f, stored["a"]!!.modeAdjustments.getValue("TRACE").scale, 0.001f)
    }

    @Test
    fun `guest edits piling up behind freeze do not grow the held queue`() = runTest {
        val sent = mutableListOf<com.hereliesaz.graffitixr.common.model.Op>()
        every { opEmitter.emit(capture(sent)) } returns Unit
        val stored = liveRepo()
        open(GraffitiProject(id = "a", design = design("a1")))
        viewModel.setFrozen(true)

        repeat(300) { i ->
            val adjustment = ModeAdjustment(scale = 1f + i)
            viewModel.applyGuestOp(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("TRACE", adjustment))
            viewModel.applyGuestOp(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("OVERLAY", adjustment))
            viewModel.applyGuestOp(com.hereliesaz.graffitixr.common.model.Op.ModeTransform("junk$i", adjustment))
        }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(2, viewModel.heldOpCount)
        assertEquals(300f, stored["a"]!!.modeAdjustments.getValue("TRACE").scale, 0.001f)

        viewModel.setFrozen(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, viewModel.heldOpCount)
        assertEquals(2, sent.size)
        assertEquals(300f, viewModel.uiState.value.modeAdjustments.getValue(EditorMode.TRACE).scale, 0.001f)
        assertEquals(300f, viewModel.uiState.value.modeAdjustments.getValue(EditorMode.OVERLAY).scale, 0.001f)
    }

    @Test
    fun `changing AR backend keeps the undo history of the image`() = runTest {
        liveRepo()
        open(GraffitiProject(id = "a"))
        viewModel.onAddLayer(u("content://picture"))
        testDispatcher.scheduler.advanceUntilIdle()
        val before = viewModel.uiState.value.undoCount

        viewModel.setStandaloneArBackendActive(true)
        viewModel.setStandaloneArBackendActive(false)

        assertEquals(before, viewModel.uiState.value.undoCount)
    }

    @Test
    fun `export while one sheet is shown alone still exports every visible sheet`() = runTest {
        openStencilProject()
        viewModel.onSelectStencilSheet(1)
        testDispatcher.scheduler.advanceUntilIdle()
        val passed = io.mockk.slot<com.hereliesaz.graffitixr.common.model.Layer>()
        every { exportManager.composite(capture(passed), any(), any(), any(), any(), any()) } returns mockk(relaxed = true)

        viewModel.exportImage()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(passed.captured.bitmap === viewModel.uiState.value.design?.bitmap)
    }


    @Test
    fun `a locked placement knocked loose can be put back after undo has nothing left`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.applyArFit(dx = 0.1f, dy = -0.2f, dThetaRad = 0f, scaleRatio = 2f)
        viewModel.onToggleModeTransformLocked(EditorMode.AR) // lock
        viewModel.onToggleModeTransformLocked(EditorMode.AR) // unlock: remembered
        viewModel.applyArFit(dx = 0.5f, dy = 0.5f, dThetaRad = 1f, scaleRatio = 3f) // the knock
        viewModel.onToggleModeTransformLocked(EditorMode.AR) // re-locked at once, unnoticed
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.restoreLockedPlacement()
        testDispatcher.scheduler.advanceUntilIdle()

        val restored = viewModel.uiState.value.modeAdjustments.getValue(EditorMode.AR)
        assertEquals(0.1f, restored.offsetX, 1e-4f)
        assertEquals(-0.2f, restored.offsetY, 1e-4f)
        assertEquals(2f, restored.scale, 1e-4f)
        assertFalse(restored.isTransformLocked)
    }

    @Test
    fun `putting the last lock back is one undo step and leaves a locked design alone`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.applyArFit(dx = 0.1f, dy = 0f, dThetaRad = 0f, scaleRatio = 1f)
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        viewModel.restoreLockedPlacement()
        assertTrue(viewModel.uiState.value.modeAdjustments.getValue(EditorMode.AR).isTransformLocked)
        viewModel.onToggleModeTransformLocked(EditorMode.AR)
        viewModel.applyArFit(dx = 0.3f, dy = 0f, dThetaRad = 0f, scaleRatio = 1f)

        viewModel.restoreLockedPlacement()
        assertEquals(0.1f, viewModel.uiState.value.modeAdjustments.getValue(EditorMode.AR).offsetX, 1e-4f)
        viewModel.onUndoClicked()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0.4f, viewModel.uiState.value.modeAdjustments.getValue(EditorMode.AR).offsetX, 1e-4f)
    }

    @Test
    fun `the design grid is separate from the plane grids`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        val planes = viewModel.uiState.value.showPlaneGrids
        viewModel.toggleDesignGrid()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showDesignGrid)
        assertEquals(planes, viewModel.uiState.value.showPlaneGrids)
    }

    @Test
    fun `a peer opening Learning ends freeze at once`() = runTest {
        liveRepo()
        open(GraffitiProject(id = "a", design = design("a1")))
        viewModel.setEditorMode(EditorMode.OVERLAY)
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.setFrozen(true)

        // The mocked picture is blank all over, which the fingerprint says as -1 in every cell.
        viewModel.applyGuestOp(
            com.hereliesaz.graffitixr.common.model.Op.StepShare(
                com.hereliesaz.graffitixr.common.model.StepSource.TONES, 4, 1, listOf(0), true, true,
                emptyList(), List(64) { -1 }, 1f,
            )
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.stepPlan?.current)
        assertEquals(true, viewModel.uiState.value.stepPlan?.on)
    }

    @Test
    fun `a frozen Trace screen holds a peer's Learning until it is unfrozen`() = runTest {
        liveRepo()
        open(GraffitiProject(id = "a", design = design("a1")))
        viewModel.setEditorMode(EditorMode.TRACE)
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.setFrozen(true)

        // The mocked picture is blank all over, which the fingerprint says as -1 in every cell.
        viewModel.applyGuestOp(
            com.hereliesaz.graffitixr.common.model.Op.StepShare(
                com.hereliesaz.graffitixr.common.model.StepSource.TONES, 4, 1, listOf(0), true, true,
                emptyList(), List(64) { -1 }, 1f,
            )
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertNull(viewModel.uiState.value.stepPlan)

        viewModel.setFrozen(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.uiState.value.stepPlan?.current)
        assertEquals(true, viewModel.uiState.value.stepPlan?.on)
    }
}
