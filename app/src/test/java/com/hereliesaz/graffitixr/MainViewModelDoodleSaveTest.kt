package com.hereliesaz.graffitixr

import android.content.Context
import android.graphics.Bitmap
import com.hereliesaz.graffitixr.common.model.Doodle
import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.data.ProjectManager
import com.hereliesaz.graffitixr.domain.repository.ProjectRepository
import com.hereliesaz.graffitixr.domain.repository.SettingsRepository
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.feedback.HudMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer

/**
 * The ARCore target-save paths run on Dispatchers.IO after the confirm tap. Two failure modes:
 * the artist opens another project before the write lands (it must not be written into THAT
 * project), and the write itself throws (it must be reported, not crash the app).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelDoodleSaveTest {

    private val projectRepository: ProjectRepository = mockk(relaxed = true)
    private val slamManager: SlamManager = mockk(relaxed = true)
    private val projectManager: ProjectManager = mockk(relaxed = true)
    private val settingsRepository: SettingsRepository = mockk(relaxed = true)
    private val context: Context = mockk(relaxed = true)
    private val currentProject = MutableStateFlow<GraffitiProject?>(GraffitiProject(id = "captured"))
    // What the artist was told: HudMessages is the app's message channel (Toasts were retired).
    private val toastTexts = mutableListOf<String>()
    private var collector: Job? = null
    private lateinit var viewModel: MainViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        every { settingsRepository.completedTutorials } returns flowOf(emptySet())
        every { projectRepository.currentProject } returns currentProject
        // A relaxed Context answers every getString with "", so give the two messages under test
        // their real wording.
        every { context.getString(DesignR.string.msg_project_switched) } returns
            "Another project opened before the Doodle saved, so it wasn't saved. Capture it again."
        every { context.getString(DesignR.string.msg_doodle_save_failed) } returns
            "Couldn't save the Doodle. Try again."
        every { context.getString(DesignR.string.msg_doodle_saved) } returns "Doodle saved and locked"
        collector = CoroutineScope(Dispatchers.Unconfined).launch {
            HudMessages.messages.collect { synchronized(toastTexts) { toastTexts.add(it.text) } }
        }
        mockkStatic(Bitmap::class)
        every { Bitmap.createScaledBitmap(any(), any(), any(), any()) } returns mockk(relaxed = true)
        every { slamManager.setWallDoodle(any(), any(), any(), any(), any(), any(), any(), any()) } returns
            mockk<Doodle>(relaxed = true)
        // No anchor locked: the depth Doodle stays as built (the session-only branch).
        coEvery { slamManager.awaitAnchorTransform(any(), any(), any()) } returns null
        viewModel = MainViewModel(projectRepository, slamManager, projectManager, settingsRepository, context)
    }

    @After
    fun tearDown() {
        collector?.cancel()
        unmockkStatic(Bitmap::class)
        Dispatchers.resetMain()
    }

    private fun bitmap(): Bitmap = mockk(relaxed = true) {
        every { width } returns 64
        every { height } returns 64
    }

    /** The depth-buffer path (no wall plane); the mocked anchor wait answers at once. */
    private fun confirmDepthCapture(
        environment: com.hereliesaz.graffitixr.common.model.CaptureEnvironment? = null,
    ) {
        viewModel.onConfirmDoodleCreation(
            captureEnvironment = environment,
            bitmap = bitmap(),
            depthBuffer = ByteBuffer.allocateDirect(16),
            depthW = 2, depthH = 2, depthStride = 4,
            intrinsics = floatArrayOf(100f, 100f, 32f, 32f),
            viewMatrix = FloatArray(16),
            wallPlane = null,
            onAbandoned = { abandoned++ },
        )
    }

    private var abandoned = 0

    private fun awaitSaveFinished() {
        val deadline = System.currentTimeMillis() + 5_000
        while (viewModel.uiState.value.isConfirmingDoodle && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
        }
        assertFalse("save never finished", viewModel.uiState.value.isConfirmingDoodle)
    }

    @Test
    fun `a target confirmed in one project is not written into a project opened meanwhile`() {
        val other = GraffitiProject(id = "opened-meanwhile")
        var written: GraffitiProject? = null
        coEvery { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) } coAnswers {
            written = firstArg<(GraffitiProject) -> GraffitiProject>()(other)
        }

        confirmDepthCapture()
        awaitSaveFinished()

        assertEquals("the other project must come back untouched", other, written)
        coVerify(exactly = 0) { projectRepository.loadProject(any()) }
        synchronized(toastTexts) {
            assertTrue("no user-visible failure: $toastTexts", toastTexts.any { it.contains("wasn't saved") })
        }
    }

    @Test
    fun `an IOException while saving the target is reported instead of crashing`() {
        coEvery { projectManager.appendDoodleImage(any(), any(), any(), any(), any()) } throws IOException("disk full")

        confirmDepthCapture()
        awaitSaveFinished()

        coVerify(exactly = 0) { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) }
        synchronized(toastTexts) {
            assertTrue("no failure toast: $toastTexts", toastTexts.any { it.startsWith("Couldn't save the Doodle") })
        }
        synchronized(toastTexts) { assertFalse("success was announced", toastTexts.contains("Doodle saved and locked")) }
    }

    @Test
    fun `the depth path keeps how the capture was taken`() {
        val environment: com.hereliesaz.graffitixr.common.model.CaptureEnvironment = mockk(relaxed = true)
        var written: GraffitiProject? = null
        coEvery { projectRepository.updateProject(any<(GraffitiProject) -> GraffitiProject>()) } coAnswers {
            written = firstArg<(GraffitiProject) -> GraffitiProject>()(currentProject.value!!)
        }

        confirmDepthCapture(environment)
        awaitSaveFinished()

        assertEquals(environment, written?.captureEnvironment)
    }

    @Test
    fun `the clean wall is read from the photo's own file`() {
        val images = com.hereliesaz.graffitixr.common.util.ImageUtils
        io.mockk.mockkObject(images)
        try {
            val photo: android.net.Uri = mockk(relaxed = true)
            val decoded = bitmap()
            coEvery { images.loadBitmapAsync(context, photo, any()) } returns decoded
            every { images.bitmapToByteArray(decoded) } returns byteArrayOf(1)

            viewModel.saveCleanWallPhoto(photo)

            coVerify(timeout = 5_000) { projectRepository.saveArtifact("captured", "clean_wall.png", byteArrayOf(1)) }
        } finally {
            io.mockk.unmockkObject(images)
        }
    }

    @Test
    fun `a launch checks for an update once, and a dismissed offer stays dismissed`() {
        var checks = 0
        val offer = UpdateOffer.Play
        viewModel.checkForUpdateOnce { checks++; offer }
        assertEquals(offer, viewModel.pendingUpdate.value)
        viewModel.dismissUpdate()
        viewModel.checkForUpdateOnce { checks++; offer }
        assertEquals(1, checks)
        assertEquals(null, viewModel.pendingUpdate.value)
    }

    @Test
    fun `a build that installed no Doodle abandons what was armed for it`() {
        every { slamManager.awaitingNewDoodle } returns true
        every { slamManager.setWallDoodle(any(), any(), any(), any(), any(), any(), any(), any()) } returns null

        confirmDepthCapture()
        awaitSaveFinished()

        assertEquals(1, abandoned)
    }

    @Test
    fun `a build that installed its Doodle keeps the new anchor`() {
        every { slamManager.awaitingNewDoodle } returns false

        confirmDepthCapture()
        awaitSaveFinished()

        assertEquals(0, abandoned)
    }
}
