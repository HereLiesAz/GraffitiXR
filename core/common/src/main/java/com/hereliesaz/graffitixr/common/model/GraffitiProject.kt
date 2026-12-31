package com.hereliesaz.graffitixr.common.model

import android.net.Uri
import android.os.Parcelable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import com.hereliesaz.graffitixr.common.serialization.BlendModeSerializer
import com.hereliesaz.graffitixr.common.serialization.OffsetSerializer
import com.hereliesaz.graffitixr.common.serialization.UriSerializer
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Persisted frame contract for [GraffitiProject.sphereSlamFingerprint].
 *
 * v1 = centered rectified KPM page: +X image-right, +Y image-up, +Z wall normal, with the exact
 * artoolkitX half-pixel page mapping. Bump this BEFORE changing point semantics.
 */
const val SPHERE_SLAM_FINGERPRINT_FRAME_VERSION: Int = 1

/**
 * One additional standalone KPM page registered into the canonical centered-wall frame.
 *
 * Page 0 remains [GraffitiProject.sphereSlamReferenceUri] for backwards compatibility. Grown pages
 * use stable positive IDs and store their rigid canonical-from-page transform explicitly, so a
 * match can always be rebased to page 0's immutable wall coordinates.
 */
@Serializable
data class SphereSlamAtlasPage(
    val pageNo: Int,
    @Serializable(with = UriSerializer::class)
    val referenceUri: Uri,
    val referenceWidthMeters: Float,
    val physicallyMetric: Boolean,
    val canonicalFromPage: List<Float>,
    val frameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
) {
    init {
        require(pageNo > 0) { "grown SphereSLAM atlas pages use positive page IDs" }
        require(referenceWidthMeters.isFinite() && referenceWidthMeters > 0f)
        require(canonicalFromPage.size == 16 && canonicalFromPage.all { it.isFinite() }) {
            "canonicalFromPage must be a finite 4x4 transform"
        }
    }
}


/**
 * Data class representing GPS coordinates and accuracy.
 */
@Serializable
@Parcelize
data class GpsData(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val accuracy: Float,
    val time: Long
) : Parcelable

/**
 * Data class representing device orientation sensor readings.
 */
@Serializable
@Parcelize
data class SensorData(
    val azimuth: Float,
    val pitch: Float,
    val roll: Float
) : Parcelable

/**
 * A snapshot of the device state during a calibration event.
 */
@Serializable
@Parcelize
data class CalibrationSnapshot(
    val gpsData: GpsData?,
    val sensorData: SensorData?,
    val poseMatrix: List<Float>?,
    val timestamp: Long
) : Parcelable

/**
 * Grouping of legacy editor fields to reduce top-level field count in GraffitiProject.
 */
@Serializable
data class LegacyVisuals(
    val opacity: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val colorBalanceR: Float = 1f,
    val colorBalanceG: Float = 1f,
    val colorBalanceB: Float = 1f,
    val scale: Float = 1f,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,

    @Serializable(with = OffsetSerializer::class)
    val offset: Offset = Offset.Zero,

    @Serializable(with = BlendModeSerializer::class)
    val blendMode: BlendMode = BlendMode.SrcOver
)

/**
 * The primary data model representing a user's graffiti project.
 */
@Serializable
data class GraffitiProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "Untitled",
    val created: Long = System.currentTimeMillis(),
    val lastModified: Long = System.currentTimeMillis(),

    /**
     * Track this project with the standalone (KPM) tracker even on an ARCore phone: set when its
     * Doodle capture started up close (under [com.hereliesaz.graffitixr.common.model.CLOSE_RANGE_METERS])
     * or looking down at a table, where ARCore's world tracking is weakest. Decided before capture,
     * because switching tracker afterwards would discard the capture.
     */
    val closeRangeStandalone: Boolean = false,

    /**
     * A library placeholder for a project whose project.json could not be read: listed so it is not
     * lost from sight, never opened, never written (its files stay exactly as they are). Not saved.
     */
    @kotlinx.serialization.Transient
    val isDamaged: Boolean = false,

    /**
     * Set to a new value each time the whole project is replaced from outside the editor under the
     * same id (a co-op host's snapshot written over the guest's shared copy), so whoever holds the
     * old contents reloads instead of showing them and saving them back. Not saved.
     */
    @kotlinx.serialization.Transient
    val snapshotId: String? = null,

    /** A guest's edited shared copy, set aside as its own project when they joined that mural again. */
    val keptSharedCopy: Boolean = false,

    @Serializable(with = UriSerializer::class)
    val backgroundImageUri: Uri? = null,

    @Serializable(with = UriSerializer::class)
    val overlayImageUri: Uri? = null,

    @Serializable(with = UriSerializer::class)
    val originalOverlayImageUri: Uri? = null,

    @Serializable(with = UriSerializer::class)
    val thumbnailUri: Uri? = null,

    @SerialName("targetImageUris")

    val doodleImageUris: List<@Serializable(with = UriSerializer::class) Uri> = emptyList(),

    /**
     * The ARCore doodle's capture photo, one of [doodleImageUris]: the picture the paint grid takes
     * bare-wall colours from, with [doodleIntrinsics]. Standalone captures append to the same list,
     * so the last entry is not necessarily this one. Kept through pruning; bound to [doodle].
     */
    @Serializable(with = UriSerializer::class)
    val arCoreCaptureImageUri: Uri? = null,

    /**
     * The clean-wall photo: the bare wall BEFORE it was marked or painted (pass B compares the live
     * wall against it). Optional; only one is kept, and a new one replaces it.
     */
    @Serializable(with = UriSerializer::class)
    val cleanWallUri: Uri? = null,

    /**
     * Rectified wall reference used by the ARCore-independent SphereSLAM/KPM tracker.
     *
     * Kept separate from [doodleImageUris]: this is the canonical page that must be restored on a
     * later visit, not capture-history UI. The width may be a real measurement or a normalized
     * renderer unit; [sphereSlamReferencePhysicallyMetric] tells consumers which.
     */
    @Serializable(with = UriSerializer::class)
    val sphereSlamReferenceUri: Uri? = null,
    val sphereSlamReferenceWidthMeters: Float = 1f,
    val sphereSlamReferencePhysicallyMetric: Boolean = false,

    /**
     * Backend-neutral standalone wall anchor identity.
     *
     * The standalone "anchor" is the canonical centered SphereSLAM page frame itself, not an
     * ARCore Anchor object. [sphereSlamAnchorGeneration] increments whenever canonical page 0 is
     * replaced or invalidated, so any cached pose/placement tied to an older wall can be rejected
     * deterministically. [sphereSlamAnchorFrameVersion] declares the coordinate semantics.
     */
    val sphereSlamAnchorGeneration: Long = 0L,
    val sphereSlamAnchorFrameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
    /**
     * Anchor generation the persisted AR-mode design adjustment was authored against.
     * A mismatch means the adjustment belongs to an older standalone wall frame and must not render.
     */
    val sphereSlamPlacementAnchorGeneration: Long = 0L,
    /**
     * Standalone AR's whole-design adjustment. Kept separate from modeAdjustments[AR] because an
     * ARCore anchor frame and a centered SphereSLAM page frame are not interchangeable until the
     * explicit cross-backend calibration work exists.
     *
     * Null is the migration value for projects created before the split; standalone initially copies
     * the legacy AR adjustment, then persists its own value on the first edit/save.
     */
    val sphereSlamModeAdjustment: ModeAdjustment? = null,

    /**
     * MobileGS reloc seed built from the SAME rectified page as [sphereSlamReferenceUri].
     *
     * Kept separate from [doodle]: the legacy/ARCore doodle stores object points in a
     * capture-camera CV frame, while this seed stores points in the centered durable SphereSLAM wall
     * frame. Mixing those two fields would make an ARCore loader interpret valid page points using
     * the wrong frame semantics.
     */
    @SerialName("sphereSlamFingerprint")
    val sphereSlamFingerprint: Doodle? = null,
    @SerialName("sphereSlamFingerprintFrameVersion")
    val sphereSlamFingerprintFrameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,

    /**
     * Column-major GL 4x4 `map_from_doodle` transform for standalone SphereSLAM.
     *
     * The photosphere/map is the base tracking frame and exists before the doodle. The later
     * doodle is therefore NOT the map origin; this transform places its local page coordinates
     * into the already-running SphereSLAM map. Empty means legacy/unknown and must fail closed rather
     * than being silently treated as identity.
     */
    @SerialName("sphereSlamMapFromFingerprint")
    val sphereSlamMapFromFingerprint: List<Float> = emptyList(),

    /**
     * Wide-area MobileGS feature map for the standalone SphereSLAM backend.
     *
     * Kept separate from [wallFeatureMap], whose points are in the legacy ARCore doodle frame.
     * These points are in the exact same centred KPM-page frame as [sphereSlamFingerprint]. A new
     * standalone reference therefore invalidates both together.
     */
    val sphereSlamWallFeatureMap: WallFeatureMap? = null,
    val sphereSlamWallFeatureMapFrameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,

    /**
     * Per-keyframe device orientation samples recorded during standalone tracking — the angular glue
     * for the planned spherical-coverage map (`docs/SPHERESLAM_SPHERE_MAP.md`, Phase 1). Storage only:
     * nothing consumes it for relocalization yet. Null for every project that predates the feature.
     */
    val sphereSlamKeyframeOrientations: KeyframeOrientations? = null,

    /**
     * Additional KPM pages beyond canonical page 0. Every transform targets page 0's exact centered
     * wall frame; changing page 0 invalidates this entire list.
     */
    val sphereSlamAtlasPages: List<SphereSlamAtlasPage> = emptyList(),

    /**
     * Hybrid (ARCore-primary) KPM sidecar page: the metric, perspective-rectified wall image the
     * sidecar matched against, stored as gzip'd raw 8-bit luma (`hybrid_kpm_page_<uuid>.y8.gz`,
     * exact round trip — no colour conversion). Null when no metric ARCore wall plane was available
     * at capture, or before any capture. Unrelated to [sphereSlamReferenceUri] (standalone page 0).
     */
    @Serializable(with = UriSerializer::class)
    val hybridKpmPageUri: Uri? = null,
    /** Pixel width of [hybridKpmPageUri]'s luma image. */
    val hybridKpmPageWidthPx: Int = 0,
    /** Pixel height of [hybridKpmPageUri]'s luma image. */
    val hybridKpmPageHeightPx: Int = 0,
    /** Measured physical width of the page in metres (from the ARCore wall plane at capture). */
    val hybridKpmPageWidthMeters: Float = 0f,
    /**
     * Column-major 4x4 `page_from_artwork`: the centred KPM page frame relative to the ARCore artwork
     * anchor, frozen while both tracked together. Rigid, ARCore-world-independent, so it stays valid
     * across sessions once the artwork anchor is re-established on the same wall. Empty unless all
     * four fields above are set.
     */
    val hybridKpmPageFromArtwork: List<Float> = emptyList(),
    /**
     * `doodle.captureAnchorCam` of the ARCore target this page's relation was frozen against.
     * The page is restored only while [doodle] still carries this exact value: a later target,
     * or a capture whose doodle never committed, leaves the page inert rather than wrong.
     */
    @SerialName("hybridKpmFingerprintKey")
    val hybridKpmDoodleKey: List<Float> = emptyList(),

    val refinementPaths: List<RefinementPath> = emptyList(),

    // Legacy visual state grouped to fix binary compatibility issues with large data classes.
    val legacyVisuals: LegacyVisuals = LegacyVisuals(),

    @SerialName("fingerprint")

    val doodle: Doodle? = null,

    // Teleological Doodling
    @SerialName("targetFingerprintPath")
    val doodleDataPath: String? = null,

    val drawingPaths: List<List<Pair<Float, Float>>> = emptyList(),

    val progressPercentage: Float = 0f,
    val evolutionImageUris: List<@Serializable(with = UriSerializer::class) Uri> = emptyList(),

    val gpsData: GpsData? = null,
    val sensorData: SensorData? = null,
    val calibrationSnapshots: List<CalibrationSnapshot> = emptyList(),

    /** The single overlay image this project places. Null before one has been chosen. */
    val design: OverlayLayer? = null,

    /**
     * Read-only migration path for projects saved when this app still held a layer LIST.
     *
     * Multilayer editing moved to the companion design app; a project now carries one image. Old
     * `.gxr` files still have the array, so it is kept for reading and collapsed to [design] on
     * load (see ProjectManager.migrateInMemory). Nothing writes it any more, so it disappears from
     * a file the first time that project is saved.
     */
    val layers: List<OverlayLayer> = emptyList(),

    // Neural Scan ID
    val cloudAnchorId: String? = null,

    @SerialName("targetFingerprint")

    val doodleData: String? = null,
    // Per-mode whole-design adjustments, keyed by EditorMode.name. Defaulted for back-compat with
    // projects saved before this field existed.
    val modeAdjustments: Map<String, ModeAdjustment> = emptyMap(),

    // Camera intrinsics (fx,fy,cx,cy) and the anchor pose (column-major 4x4, 16 floats) captured
    // alongside a metric doodle. Persisted so relocalization on reload replays the TRUE capture
    // intrinsics + anchor through SlamManager.restoreWallDoodleMetric instead of falling back to
    // a default guess. Kept here rather than on Doodle because Doodle is constructed in
    // native JNI with a fixed constructor signature (changing it would break depth-path capture).
    // Both empty on depth-path or pre-existing projects, which keep the legacy descriptors-only restore.
    @SerialName("fingerprintIntrinsics")
    val doodleIntrinsics: List<Float> = emptyList(),
    @SerialName("fingerprintAnchor")
    val doodleAnchor: List<Float> = emptyList(),

    // The camera view (column-major 4x4, GL convention world→camera) at doodle capture. This is
    // what lets the reloc thread pre-cancel oblique-vs-frontal distortion: the marks lie on a known
    // plane, so with the capture view and the live view it can warp the live frame into the
    // doodle's frontal frame, match there, and map the correspondences back.
    // Without it MobileGS::computeRectifyHomography returns false and that whole pass is skipped —
    // which is what happened to every metric doodle, since only the (dead, depth-API) capture
    // path ever set it. An artist working a wall at arm's length is oblique most of the time, so this
    // is exactly the case it exists for. Empty on projects saved before this field.
    @SerialName("fingerprintViewMatrix")
    val doodleViewMatrix: List<Float> = emptyList(),

    // rotationNeeded at doodle capture (0/90/180/270), or -1 when unknown — IMPLEMENTATION.md
    // 0.11. Persisted alongside the view matrix because the two only mean anything together: the
    // stored points, the stored view and the intrinsics are all in the DISPLAY frame as of Phase 0,
    // and this records which display frame that was.
    //
    // Without it, a project captured AFTER Phase 0 — a correct one — is indistinguishable on disk
    // from one captured before, so the legacy check in 0.7 would reject both. -1 therefore has to
    // mean "genuinely unknown" and not "not written yet", which is why it is defaulted rather than
    // inferred at load time.
    @SerialName("fingerprintCaptureRotationDeg")
    val doodleCaptureRotationDeg: Int = -1,

    // The wall's normal in East-North-Up (out of the wall), learned by MobileGS at trusted locks in
    // either AR mode. With the phone's north-referenced attitude it lets relocalization turn a lost
    // frame square-on to the wall, from the first attempt of a session. Empty until learned; cleared
    // with a new target, which may be another wall.
    @SerialName("fingerprintWallNormalEnu")
    val doodleWallNormalEnu: List<Float> = emptyList(),

    // The last good lock's earth<-doodle rotation (9, row-major) then the camera's centre in the
    // doodle frame (3), learned by MobileGS. With the phone's attitude it gives a sensor-only guess of
    // where the wall is, so a cold start (app killed, phone pocketed for hours) still has a compass
    // guess before the first lock. Empty until learned; cleared with a new target.
    @SerialName("fingerprintEarthFrame")
    val doodleEarthFrame: List<Float> = emptyList(),

    // The AR design quad's half-width in metres, fixed at its first placement in this project. The
    // first placement fits the quad to the screen at the anchor's distance; persisting the result
    // keeps the mural the same real-world size on every later visit instead of re-fitting to wherever
    // the artist happens to stand. Height follows the design's aspect. -1 = never placed.
    val arDesignHalfWidthM: Float = -1f,

    /**
     * Real wall width in metres, measured by the artist with AR Measure (two taps on the plane the
     * design is drawn on). Null = never measured. The input every later scale-dependent feature
     * (grid, sections, paintable area — BACKLOG Phase 6) reads; nothing derives it automatically.
     */
    val wallWidthMeters: Float? = null,

    /**
     * The artist's outline of the surface being painted (wall or canvas): corners on the plane the design
     * is drawn on, in that frame's local metres, flat `[x0, y0, x1, y1, ...]`, closed implicitly. Empty =
     * none drawn (a project needs a doodle, an outline, or both). Validated by `SurfaceOutline.validate`.
     * See tasks/todo.md "Surface outline".
     */
    val surfaceOutline: List<Float> = emptyList(),
    /** The wall's place on Earth from ARCore Geospatial (feature/ar `anchor/GeoAnchor`); empty = none. */
    val geoAnchor: List<Double> = emptyList(),

    /**
     * Where [surfaceOutline]'s frame sits relative to the earth, so the edges can be found again in a new
     * AR session when the project has no Doodle: 12 floats, the rotation earth (East-North-Up) <- the
     * outline's frame (9, row-major) then the camera's centre in that frame (3), captured from the compass
     * attitude and ARCore's camera pose when the edges were saved. The same record `doodleEarthFrame` is
     * for the Doodle frame. Empty = none (saved before this field, or no compass at the time), in which case
     * the edges still draw and mask but cannot relocate a fresh session. Cleared with the outline.
     */
    val surfaceOutlineEarthFrame: List<Float> = emptyList(),

    /**
     * ARCore Cloud Anchor hosted at [surfaceOutline]'s frame `E`, so a later session can resolve `E`'s pose
     * directly instead of guessing it from the compass ([surfaceOutlineEarthFrame] stays as the fallback).
     * Null = none hosted (or it was cleared). Not the vestigial [cloudAnchorId] ("Neural Scan ID"), which
     * nothing writes. Written by `SurfaceOutlinePersistence.saveCloudAnchor`; cleared with the outline;
     * kept by the `ProjectManager` merge across stale whole-project saves.
     */
    val surfaceOutlineCloudAnchorId: String? = null,

    /** Epoch milliseconds when [surfaceOutlineCloudAnchorId] was hosted; 0 = unknown / none. */
    val surfaceOutlineCloudHostedAtMillis: Long = 0L,

    /** Lifetime in days [surfaceOutlineCloudAnchorId] was hosted with (1 keyless, up to 365 with an API key); 0 = none. */
    val surfaceOutlineCloudTtlDays: Int = 0,

    // How and where the device was held when this project's target was captured — attitude,
    // ARCore's three poses, the frame rotations, and a location fix. Null on projects saved before
    // the app collected any of it. See CaptureEnvironment for why each group is independently
    // optional.
    val captureEnvironment: CaptureEnvironment? = null,

    // Persistent confidence-weighted feature map of the wall around the marks doodle — the
    // lean spatial backbone for wide-area relocalization (see docs/RELOC_MAP_DESIGN.md). Null on
    // projects without one; built passively during normal use. Defaulted for back-compat.
    val wallFeatureMap: WallFeatureMap? = null,
    // Teleological reference set: design features the wall has confirmed as painted, in the
    // doodle frame (points + descriptors only). Relocalization matches these alongside the
    // original marks, so a return visit locks onto the paint once the marks are painted over.
    // Valid only with the doodle it was built against; a new target capture clears it.
    val paintMarks: WallFeatureMap? = null,
    // Area-progress state (painted grid cells + learned paint colours), Base64 of the native blob.
    // Tied to the doodle like paintMarks: a new target capture clears it.
    val paintGrid: String? = null,
    // The Doodle's grown rows: what self-grow appended behind the captured marks, in the doodle frame.
    // Restored after the Doodle so a return visit keeps what it learned instead of reverting to marks
    // that may be painted over by now. Tied to the doodle like paintMarks: a new capture clears it.
    val grownDoodle: WallFeatureMap? = null,
    // The same three for the standalone (no-ARCore) backend, in the SphereSLAM page frame its MobileGS
    // seed lives in: paint marks, area progress (Base64 grid blob) and grown Doodle rows. Saved under
    // the same map_from_doodle guard as sphereSlamWallFeatureMap; a new standalone capture clears them.
    val sphereSlamPaintMarks: WallFeatureMap? = null,
    val sphereSlamPaintGrid: String? = null,
    val sphereSlamGrownDoodle: WallFeatureMap? = null,

    // Per-host expansion of the removed navigation rail (host id -> expanded). Nothing reads or writes
    // it now; kept so projects saved by older builds round-trip.
    val railExpansion: Map<String, Boolean> = emptyMap(),
    /** Learning: how the picture is being painted coat by coat, and how far it got. */
    val stepPlan: StepPlan? = null,
)

/** Below this capture distance (metres) an ARCore phone tracks the project with the standalone tracker. */
const val CLOSE_RANGE_METERS = 1.0f

/** Looking down at least this steeply (cosine of the angle from straight down) counts as a tabletop capture. */
const val LOOKING_DOWN_COS = 0.85f
