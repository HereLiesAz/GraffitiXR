package com.hereliesaz.graffitixr.data.repository

import com.hereliesaz.graffitixr.common.model.GraffitiProject
import com.hereliesaz.graffitixr.common.model.OverlayLayer
import com.hereliesaz.graffitixr.common.model.WallFeatureMap
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class GraffitiProjectTest {

    private val json = Json { 
        prettyPrint = true 
        ignoreUnknownKeys = true 
        encodeDefaults = true
        allowSpecialFloatingPointValues = true
    }

    @Before
    fun setUp() {
        mockkStatic(android.net.Uri::class)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `serialization preserves all fields`() {
        // Use a mock URI that returns a valid string representation
        val mockUri = mockk<android.net.Uri>()
        every { mockUri.toString() } returns "file://test"
        every { android.net.Uri.parse("file://test") } returns mockUri

        val project = GraffitiProject(
            id = "test-id",
            name = "Test Project",
            layers = listOf(
                OverlayLayer(
                    id = "layer-1",
                    uri = mockUri,
                    isImageLocked = true
                )
            ),
            doodleDataPath = "/path/to/doodle",
            backgroundImageUri = mockUri,
            thumbnailUri = mockUri,
            doodleImageUris = listOf(mockUri),
            cleanWallUri = mockUri,
            drawingPaths = listOf(listOf(1f to 2f)),
            progressPercentage = 0.5f,
            evolutionImageUris = listOf(mockUri),
            gpsData = com.hereliesaz.graffitixr.common.model.GpsData(1.0, 2.0, 3.0, Float.NaN, 4L),
            modeAdjustments = mapOf("AR" to com.hereliesaz.graffitixr.common.model.ModeAdjustment(scale = 2f)),
            doodleIntrinsics = listOf(500f, 500f, 320f, 240f),
            doodleCaptureRotationDeg = 90,
            arDesignHalfWidthM = 1.5f,
            wallWidthMeters = 3f,
            surfaceOutline = listOf(0f, 0f, 1f, 0f, 1f, 1f),
            paintGrid = "grid",
            cloudAnchorId = "anchor",
        )

        assertEquals("test-id", project.id)
        assertEquals("Test Project", project.name)
        assertEquals(true, project.layers[0].isImageLocked)

        // Full round-trip equality against a project with a spread of non-default fields, encoded
        // the way production encodes it. The nested array types are covered separately.
        val decoded = json.decodeFromString<GraffitiProject>(json.encodeToString(project))
        assertEquals(project, decoded)
    }

    @Test
    fun `serialization preserves the wall feature map`() {
        // The persistent feature map rides in project.json (and thus the .gxr), parallel to the
        // doodle. Verify it survives the project round-trip intact (descriptor blob included).
        val map = WallFeatureMap(
            points3d = floatArrayOf(0f, 0f, 1f, 0.1f, 0.2f, 1.1f),
            descriptorsData = ByteArray(64) { (it % 251).toByte() },
            descriptorsRows = 2,
            descriptorsCols = 32,
            descriptorsType = 0,
            confidence = floatArrayOf(0.9f, 0.4f),
            obsCount = intArrayOf(4, 1),
            anchor = FloatArray(16) { it.toFloat() },
            intrinsics = floatArrayOf(500f, 500f, 320f, 240f),
        )
        val project = GraffitiProject(id = "id", name = "n", wallFeatureMap = map)

        val decoded = json.decodeFromString<GraffitiProject>(json.encodeToString(project))

        assertEquals(map, decoded.wallFeatureMap)
    }

    @Test
    fun `serialization preserves standalone wall map and frame version`() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val map = WallFeatureMap(
            points3d = floatArrayOf(-0.4f, 0.1f, 0f, 0.7f, -0.2f, 0f),
            descriptorsData = ByteArray(64) { ((it * 7) % 251).toByte() },
            descriptorsRows = 2,
            descriptorsCols = 32,
            descriptorsType = 0,
            confidence = floatArrayOf(0.8f, 0.6f),
            obsCount = intArrayOf(3, 2),
            anchor = identity,
            intrinsics = floatArrayOf(620f, 618f, 320f, 240f),
        )
        val project = GraffitiProject(
            id = "standalone-map",
            sphereSlamWallFeatureMap = map,
            sphereSlamWallFeatureMapFrameVersion =
                com.hereliesaz.graffitixr.common.model.SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
        )

        val decoded = json.decodeFromString<GraffitiProject>(json.encodeToString(project))

        assertEquals(map, decoded.sphereSlamWallFeatureMap)
        assertEquals(
            com.hereliesaz.graffitixr.common.model.SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
            decoded.sphereSlamWallFeatureMapFrameVersion,
        )
    }

    @Test
    fun `serialization preserves SphereSLAM atlas page transforms and IDs`() {
        val atlasUri = mockk<android.net.Uri>()
        every { atlasUri.toString() } returns "file://atlas-page"
        every { android.net.Uri.parse("file://atlas-page") } returns atlasUri
        val page = com.hereliesaz.graffitixr.common.model.SphereSlamAtlasPage(
            pageNo = 3,
            referenceUri = atlasUri,
            referenceWidthMeters = 0.8f,
            physicallyMetric = true,
            canonicalFromPage = listOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                1.2f, -0.3f, 0f, 1f,
            ),
        )
        val project = GraffitiProject(
            id = "atlas",
            sphereSlamAtlasPages = listOf(page),
        )

        val decoded = json.decodeFromString<GraffitiProject>(json.encodeToString(project))

        assertEquals(listOf(page), decoded.sphereSlamAtlasPages)
    }

    @Test
    fun `serialization preserves standalone anchor and placement generations`() {
        val project = GraffitiProject(
            id = "standalone-anchor",
            sphereSlamAnchorGeneration = 9L,
            sphereSlamAnchorFrameVersion =
                com.hereliesaz.graffitixr.common.model.SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
            sphereSlamPlacementAnchorGeneration = 8L,
            sphereSlamModeAdjustment = com.hereliesaz.graffitixr.common.model.ModeAdjustment(
                offsetX = 0.6f,
                offsetY = -0.2f,
                scale = 1.4f,
                rotation = 12f,
                opacity = 0.7f,
            ),
        )

        val decoded = json.decodeFromString<GraffitiProject>(json.encodeToString(project))

        assertEquals(9L, decoded.sphereSlamAnchorGeneration)
        assertEquals(
            com.hereliesaz.graffitixr.common.model.SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
            decoded.sphereSlamAnchorFrameVersion,
        )
        assertEquals(8L, decoded.sphereSlamPlacementAnchorGeneration)
        assertEquals(project.sphereSlamModeAdjustment, decoded.sphereSlamModeAdjustment)
    }

    @Test
    fun `serialization preserves per-host rail expansion`() {
        val expansion = mapOf("host.design" to true, "design.layers" to false)
        val project = GraffitiProject(id = "id", name = "n", railExpansion = expansion)

        val decoded = json.decodeFromString<GraffitiProject>(json.encodeToString(project))

        assertEquals(expansion, decoded.railExpansion)
    }
}
