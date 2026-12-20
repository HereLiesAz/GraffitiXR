package com.hereliesaz.graffitixr.common.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The outline's earth-frame record goes to disk inside `GraffitiProject`: it survives a round trip, and a
 * project written before the field existed still loads with none (edges-only relocation then simply has no
 * compass guess to start from).
 */
class SurfaceOutlineEarthFrameSerializationTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val frame = listOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f, 0.25f, 1.5f, -2f)
    private val square = listOf(0f, 0f, 2f, 0f, 2f, 1f, 0f, 1f)

    @Test
    fun `the record round-trips with the outline`() {
        val p = GraffitiProject(id = "p", name = "Wall", surfaceOutline = square, surfaceOutlineEarthFrame = frame)
        val back = json.decodeFromString<GraffitiProject>(json.encodeToString(p))
        assertEquals(square, back.surfaceOutline)
        assertEquals(frame, back.surfaceOutlineEarthFrame)
    }

    @Test
    fun `a project saved before the field existed decodes with none`() {
        val old = """{"id":"old","name":"Old","surfaceOutline":[0.0,0.0,2.0,0.0,2.0,1.0,0.0,1.0]}"""
        val back = json.decodeFromString<GraffitiProject>(old)
        assertEquals(square, back.surfaceOutline)
        assertTrue(back.surfaceOutlineEarthFrame.isEmpty())
    }

    @Test
    fun `the cloud anchor triple round-trips`() {
        val p = GraffitiProject(
            id = "p", name = "Wall", surfaceOutline = square,
            surfaceOutlineCloudAnchorId = "ua-1", surfaceOutlineCloudHostedAtMillis = 1_700_000_000_000L, surfaceOutlineCloudTtlDays = 365,
        )
        val back = json.decodeFromString<GraffitiProject>(json.encodeToString(p))
        assertEquals("ua-1", back.surfaceOutlineCloudAnchorId)
        assertEquals(1_700_000_000_000L, back.surfaceOutlineCloudHostedAtMillis)
        assertEquals(365, back.surfaceOutlineCloudTtlDays)
    }

    @Test
    fun `a project saved before the cloud anchor existed decodes with none`() {
        val old = """{"id":"old","name":"Old","surfaceOutline":[0.0,0.0,2.0,0.0,2.0,1.0,0.0,1.0],"surfaceOutlineEarthFrame":[1.0,0.0,0.0,0.0,0.0,1.0,0.0,-1.0,0.0,0.25,1.5,-2.0]}"""
        val back = json.decodeFromString<GraffitiProject>(old)
        assertNull(back.surfaceOutlineCloudAnchorId)
        assertEquals(0L, back.surfaceOutlineCloudHostedAtMillis)
        assertEquals(0, back.surfaceOutlineCloudTtlDays)
        assertEquals(frame, back.surfaceOutlineEarthFrame)
    }
}
