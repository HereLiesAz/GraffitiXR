package com.hereliesaz.graffitixr.common.serialization

import com.hereliesaz.graffitixr.common.model.Doodle
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.opencv.core.KeyPoint

/**
 * Round-trip coverage for the relocalization doodle — the load-bearing payload of a saved
 * `.gxr` (descriptors + 3D points + distortion-head patch). This is the data the PnP relocalizer
 * restores on project open, so it must survive serialization byte-for-byte. The reloc *math*
 * (PoseFusion; SphereSLAM MetricMarks) is already covered by their own suites; this fills the
 * remaining gap and guards the format against the upcoming `.gxr` reshape.
 */
class DoodleSerializationTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `KeyPointSerializer round-trips every field`() {
        // Values chosen to be exactly float-representable so the double<->float hop is lossless.
        val kp = KeyPoint(12.5f, -3.25f, 7f, 45f, 0.75f, 2, 9)
        val decoded = json.decodeFromString(
            KeyPointSerializer,
            json.encodeToString(KeyPointSerializer, kp),
        )
        assertEquals(12.5, decoded.pt.x, 1e-4)
        assertEquals(-3.25, decoded.pt.y, 1e-4)
        assertEquals(7f, decoded.size, 1e-4f)
        assertEquals(45f, decoded.angle, 1e-4f)
        assertEquals(0.75f, decoded.response, 1e-4f)
        assertEquals(2, decoded.octave)
        assertEquals(9, decoded.class_id)
    }

    @Test
    fun `Doodle survives a full serialization round-trip`() {
        val original = Doodle(
            keypoints = listOf(
                KeyPoint(1f, 2f, 3f, 10f, 0.5f, 0, 1),
                KeyPoint(4.5f, 6.25f, 8f, 90f, 0.875f, 3, 7),
            ),
            points3d = listOf(0.5f, 0.25f, 0.75f, -1.5f, 2.0f, 3.5f),
            descriptorsData = byteArrayOf(1, 2, 3, 4, -5, -6, 127, -128),
            descriptorsRows = 2,
            descriptorsCols = 4,
            descriptorsType = 0,
            patchData = ByteArray(16) { (it * 7).toByte() },
        )

        val decoded = json.decodeFromString(
            Doodle.serializer(),
            json.encodeToString(Doodle.serializer(), original),
        )

        // Raw byte payloads — descriptors (for matching) and the distortion-head patch — must be intact.
        assertArrayEquals(original.descriptorsData, decoded.descriptorsData)
        assertArrayEquals(original.patchData, decoded.patchData)
        // Mat-reconstruction metadata + the metric 3D points used by PnP.
        assertEquals(original.descriptorsRows, decoded.descriptorsRows)
        assertEquals(original.descriptorsCols, decoded.descriptorsCols)
        assertEquals(original.descriptorsType, decoded.descriptorsType)
        assertEquals(original.points3d, decoded.points3d)
        // Keypoints compared field-wise: OpenCV's KeyPoint has no value-based equals().
        assertEquals(original.keypoints.size, decoded.keypoints.size)
        original.keypoints.forEachIndexed { i, kp ->
            val d = decoded.keypoints[i]
            assertEquals(kp.pt.x, d.pt.x, 1e-4)
            assertEquals(kp.pt.y, d.pt.y, 1e-4)
            assertEquals(kp.size, d.size, 1e-4f)
            assertEquals(kp.angle, d.angle, 1e-4f)
            assertEquals(kp.response, d.response, 1e-4f)
            assertEquals(kp.octave, d.octave)
            assertEquals(kp.class_id, d.class_id)
        }
    }

    @Test
    fun `legacy doodle without points3d or patch deserializes with defaults`() {
        // Pre-existing projects predate points3d/patchData. They must still load (defaulted), so the
        // format stays backward-compatible across the `.gxr` reshape. Older saves hold byte arrays as
        // JSON number arrays.
        val legacyJson =
            """{"keypoints":[],"descriptorsData":[1,2,3],"descriptorsRows":1,"descriptorsCols":3,"descriptorsType":0}"""
        val decoded = json.decodeFromString(Doodle.serializer(), legacyJson)

        assertEquals(0, decoded.points3d.size)
        assertEquals(0, decoded.patchData.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), decoded.descriptorsData)
        assertEquals(1, decoded.descriptorsRows)
    }

    @Test
    fun `Doodle equals and hashCode are value-based across distinct KeyPoint instances`() {
        // Two doodles with separately-constructed but value-identical KeyPoints. OpenCV's
        // KeyPoint compares by reference, so without the field-wise fix in Doodle.equals these
        // would be unequal — silently breaking any state-diffing/caching that relies on equality.
        fun make() = Doodle(
            keypoints = listOf(KeyPoint(1f, 2f, 3f, 10f, 0.5f, 0, 1)),
            points3d = listOf(0.5f, 0.25f, 0.75f),
            descriptorsData = byteArrayOf(9, 8, 7),
            descriptorsRows = 1,
            descriptorsCols = 3,
            descriptorsType = 0,
        )
        val a = make()
        val b = make()
        assertEquals(a, b)
        assertEquals(a.hashCode().toLong(), b.hashCode().toLong())
    }

    @Test
    fun `Doodle rejects a descriptor blob that disagrees with its declared dims`() {
        // A corrupt/truncated .gxr must not construct a Doodle whose byte blob doesn't match its
        // rows — the native restore wraps this in a cv::Mat and would read out of bounds.
        assertThrows(IllegalArgumentException::class.java) {
            Doodle(
                keypoints = emptyList(),
                points3d = emptyList(),
                descriptorsData = byteArrayOf(1, 2, 3), // 3 bytes …
                descriptorsRows = 2,                    // … doesn't divide evenly into 2 rows
                descriptorsCols = 4,
                descriptorsType = 0,
            )
        }
    }

    @Test
    fun `Doodle rejects a points3d list that is not whole triplets`() {
        assertThrows(IllegalArgumentException::class.java) {
            Doodle(
                keypoints = emptyList(),
                points3d = listOf(0.5f, 0.25f), // 2 floats — not a whole [x,y,z]
                descriptorsData = ByteArray(0),
                descriptorsRows = 0,
                descriptorsCols = 0,
                descriptorsType = 0,
            )
        }
    }

    /**
     * The reloc PnP subscripts the 3D point list by DESCRIPTOR ROW (`wallKps3d[match.trainIdx]`), so
     * a file declaring more rows than it carries points reads past the end of the vector and feeds
     * garbage 3D into solvePnPRansac. The blob-vs-rows guard above did not cover this second array.
     */
    @Test
    fun `Doodle rejects a points3d count that disagrees with the descriptor row count`() {
        assertThrows(IllegalArgumentException::class.java) {
            Doodle(
                keypoints = emptyList(),
                points3d = listOf(0.5f, 0.25f, 0.75f), // 1 point …
                descriptorsData = byteArrayOf(1, 2, 3, 4), // … but 2 rows of 2 declared below
                descriptorsRows = 2,
                descriptorsCols = 2,
                descriptorsType = 0,
            )
        }
    }

    /** Points-free doodles (keypoint-only, older projects) stay legal at any row count. */
    @Test
    fun `Doodle allows an empty points3d list alongside descriptor rows`() {
        val fp = Doodle(
            keypoints = emptyList(),
            points3d = emptyList(),
            descriptorsData = byteArrayOf(1, 2, 3, 4),
            descriptorsRows = 2,
            descriptorsCols = 2,
            descriptorsType = 0,
        )
        assertEquals(2, fp.descriptorsRows)
        assertEquals(0, fp.points3d.size)
    }

    @Test
    fun `large arrays are written packed and the number lists of older saves still read`() {
        val original = Doodle(
            keypoints = emptyList(),
            points3d = listOf(0.5f, -0.25f, Float.NaN),
            descriptorsData = byteArrayOf(1, -2, 127, -128),
            descriptorsRows = 1,
            descriptorsCols = 4,
            descriptorsType = 0,
            patchData = byteArrayOf(5, 6),
            regions = byteArrayOf(1),
            pinned = byteArrayOf(0),
        )
        val tolerant = Json { allowSpecialFloatingPointValues = true }

        val packed = tolerant.encodeToString(Doodle.serializer(), original)
        assertEquals(false, packed.contains("-128"))
        assertEquals(original, tolerant.decodeFromString(Doodle.serializer(), packed))

        val legacy = """{"keypoints":[],"points3d":[0.5,-0.25,NaN],"descriptorsData":[1,-2,127,-128],""" +
            """"descriptorsRows":1,"descriptorsCols":4,"descriptorsType":0,"patchData":[5,6],""" +
            """"regions":[1],"pinned":[0]}"""
        assertEquals(original, tolerant.decodeFromString(Doodle.serializer(), legacy))
    }
}
