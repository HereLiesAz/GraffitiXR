// FILE: core/common/src/main/java/com/hereliesaz/graffitixr/common/model/UiState.kt
package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import java.nio.ByteBuffer

/** Live eval metrics snapshot rendered by the dev overlay (Sub-project A). */
data class EvalLiveMetrics(
    val errMm: Float = -1f,
    val errDeg: Float = -1f,
    val jitterMm: Float = 0f,
    val availability: Float = 0f,
    val recoveryMs: Long? = null,
    // -1 = "not measured" (the native sentinel), not 0: before the first sample a zero-filled
    // array rendered as a measured 0.0 ms reloc cost.
    val stageMs: FloatArray = FloatArray(5) { -1f },
    val batteryMa: Float = 0f,
    val wallCount: Int = 0, // live wall-doodle point count (reloc health / self-grow watch)
)

/** A tapped wall mark: normalized screen coords (0..1) plus the camera→point range in meters
 *  (-1 when depth was unavailable/out of range at that pixel). */
data class TapMark(val nx: Float, val ny: Float, val distanceMeters: Float)

/**
 * Surface outline session (replaces Measure). [points] are the corners in the overlay base frame's
 * local x/y (flat [x0, y0, ...], metres); [screen] is the same corners projected to normalised screen
 * coordinates (flat [nx0, ny0, ...], NaN where a corner is behind the camera). [grabbed] is the corner
 * picked up for moving, or -1. [failed] flags the last press as unresolvable or refused.
 */
data class OutlineUi(
    val active: Boolean = false,
    val points: List<Float> = emptyList(),
    val screen: List<Float> = emptyList(),
    val closed: Boolean = false,
    val grabbed: Int = -1,
    val areaM2: Float = 0f,
    val edgeLengthsM: List<Float> = emptyList(),
    val canSave: Boolean = false,
    val failed: Boolean = false,
)

data class ArUiState(
    val isScanning: Boolean = false,
    val splatCount: Int = 0,
    val isTargetDetected: Boolean = false,
    // True once a target doodle has been saved to the current project.
    // Controls whether artwork is rendered in AR space (via OverlayRenderer).
    val isAnchorEstablished: Boolean = false,
    /**
     * The anchor's drawn frame is a real wall plane (plane-sourced normal, rotation correction
     * applied), so the surface outline can be offered. False on depth/feature-point/fallback anchors.
     */
    val measureAvailable: Boolean = false,
    /** Surface outline session state; see [OutlineUi]. */
    val outline: OutlineUi = OutlineUi(),
    /** The project's saved surface outline (flat x/y, metres), mirrored for display; empty = none. */
    val surfaceOutline: List<Float> = emptyList(),
    /** The project's saved wall width (m), mirrored for display; null = never measured. */
    val wallWidthMeters: Float? = null,
    // First-run onboarding signals. isArReady flips true the first frame ARCore reports TRACKING
    // (ARCore has finished initializing); planeDetected flips true the first time a tracking plane
    // is found. Both are latching (never reset within a session) and drive the onboarding overlay's
    // stage transitions (show movement guidance until a surface appears, etc.).
    val isArReady: Boolean = false,
    val planeDetected: Boolean = false,
    // First-run walkthrough only: latches true once the marks the user drew have been detected (or the
    // phase timed out), which is what ends the walkthrough and places the artwork.
    val doodleLocked: Boolean = false,
    /** Set with [doodleLocked]: the Doodle was read. False when the walkthrough gave up on a timeout. */
    val doodleRead: Boolean = false,
    // Wall stats from the doodle capture, used to auto-tune the artwork's adjustments on the swap.
    val doodleWallStats: com.hereliesaz.graffitixr.common.util.ImageStats? = null,
    val isFlashlightOn: Boolean = false,
    val lightLevel: Float = 1.0f,
    val tempCaptureBitmap: Bitmap? = null,
    /** A clean-wall photo just taken, waiting for the app layer to save it to the project (then cleared). */
    val cleanWallBitmap: Bitmap? = null,
    /** Whether this project has a clean-wall photo (just taken, or loaded with the project). */
    val hasCleanWall: Boolean = false,
    /** The CV preview is on: everything the passes look for, drawn over the design, with a legend. */
    val cvPreviewOn: Boolean = false,
    val cvPassLegend: List<CvPassLegendRow> = emptyList(),
    // Grayscale + ORB keypoint overlay computed after capture so the artist can
    // judge whether the surface has enough visual texture before confirming.
    val annotatedCaptureBitmap: Bitmap? = null,
    val doodleDepthBuffer: ByteBuffer? = null,
    val doodleDepthWidth: Int = 0,
    val doodleDepthHeight: Int = 0,
    val doodleCaptureIntrinsics: FloatArray? = null,
    // The green (parallel, in-range) ARCore wall plane under the capture tap, as 6 floats
    // [pointX,pointY,pointZ, normalX,normalY,normalZ] in world space. Null when the tap wasn't on a
    // qualifying (MATCH/green) plane — single-capture target creation requires one (back-projection).
    val doodleCaptureWallPlane: FloatArray? = null,
    val capturedDoodleUris: List<Uri> = emptyList(),
    val capturedDoodleImages: List<Bitmap> = emptyList(),
    val gpsData: GpsData? = null,
    val sensorData: SensorData? = null,
    val pendingKeyframePath: String? = null,
    val unwarpPoints: List<Offset> = emptyList(),
    val isCaptureRequested: Boolean = false,
    val isAnchorEstablishmentRequested: Boolean = false,

    val undoCount: Int = 0,

    val gestureInProgress: Boolean = false,

    // Live diagnostic log lines for in-app debugging (newest entry replaces old)
    val diagLog: String? = null,

    // Contextual scan coaching hint. Non-null only during the scanning phase
    // (splatCount < 50000). Computed by ArViewModel based on what the user is
    // actually failing to do — low light, not moving, not pointing at surfaces.
    val scanHint: String? = null,

    // ── Anchor overlay data (populated when target is captured) ──────────────

    // Actual depth image dimensions (not color image dimensions).
    val doodleDepthBufferWidth: Int = 0,
    val doodleDepthBufferHeight: Int = 0,
    val doodleDepthStride: Int = 0,

    // Column-major 4×4 view matrix captured at the moment the target was photographed.
    // Used to unproject depth pixels to 3D world positions for layer feature baking.
    val doodleCaptureViewMatrix: FloatArray? = null,

    // Store the raw sensor-aligned bitmap for addLayerFeatures mapping
    val doodleRawBitmap: Bitmap? = null,
    // Store the rotation applied to the display bitmap
    val doodleDisplayRotation: Int = 0,
    /**
     * How and where the device was held when the active target was captured.
     *
     * Null until a capture happens this session. Persisted onto the project at save, because the
     * conditions a doodle was built under are not recoverable from the doodle.
     */
    val doodleCaptureEnvironment: CaptureEnvironment? = null,
    /**
     * Set when a saved wall doodle was refused at load because it predates Phase 0 and its 3D
     * points are in the sensor frame with no recorded capture rotation (IMPLEMENTATION.md 0.7).
     *
     * Surfaced so the artist is told to re-capture rather than left wondering why the overlay never
     * locks onto a target the app appears to have loaded.
     */
    val legacyDoodleRefused: Boolean = false,
    /**
     * Set when the artwork's footprint leaves too little bare wall around it for the reloc PnP to
     * localize against (`IMPLEMENTATION.md` 2.8, `PARAMETERS.md` §4 `MIN_BACKBONE`).
     *
     * Raised when the partition is computed — i.e. when the artwork is placed or resized — and not
     * at capture, because a capture is what *establishes* the anchor the artwork sits on and so has
     * no footprint to measure. Cleared the moment a resize brings the backbone back above the floor,
     * which is why it is recomputed on every partition rather than latched.
     */
    val backboneTooSmall: Boolean = false,


    // Which 3-D mapping mode is active. Defaults to MURAL.
    /**
     * Whether the 360-degree ambient sweep is required before the wall scan begins. Default on.
     *
     * Replaces the Canvas/Mural `arScanMode`. Those modes named two mapping engines — splatting and
     * surface mesh — that were deleted, and natively the mode was inert (`mScanMode` was stored and
     * read nowhere). The only behaviour that still genuinely differed between them was this sweep,
     * so that is what the setting now says.
     */
    val ambientScanEnabled: Boolean = true,
    /** Settings switch for pass B (change against the clean-wall photo). Off unless the user turned it on. */
    val changePassEnabled: Boolean = false,
    // The specific engine used when MURAL is active.

    // Phase 3 — True once the renderer has confirmed ARCore Depth API is available on this device.
    val isDepthApiSupported: Boolean = false,

    // Phase 4 — Tap-to-target: marks the user tapped on their painted reference, each with the
    // camera→point distance measured at that pixel. Rendered as a chip on the live camera view.
    val tapMarks: List<TapMark> = emptyList(),

    // Phase 5 — When true, OverlayRenderer draws an orange line-loop around the anchor quad boundary.
    val showAnchorBoundary: Boolean = false,
    /**
     * ARCore camera target frame rate. One of [com.hereliesaz.graffitixr.common.model.CameraTargetFps]'s
     * four values: `DEVICE_DEFAULT` (0, no filtering — the default), 30, 60, or `DEVICE_MAX` (-1, the
     * device's highest-fps config). Applied immediately: a live ARCore session's camera config is
     * re-selected in place (a camera-config swap restarts ARCore tracking).
     *
     * Defaults to DEVICE_DEFAULT: no filter, so ARCore selects the camera config itself. Per ARCore's
     * docs it "prioritize[s] camera configs that support [60 fps]" on capable devices and lowers the
     * actual capture rate under low light to keep exposure — so the right default is to let ARCore
     * choose, not to have the app pin a rate. The fixed 30 and 60 options exist as deliberate opt-ins to
     * cap the rate and save power (ARCore: TARGET_FPS_60 "increases power consumption and may increase
     * app memory usage"); they are an artist choice, never an app-imposed default.
     */
    val cameraTargetFps: Int = CameraTargetFps.DEVICE_DEFAULT,
    /**
     * Use ARCore when the device supports it (default true). When false, the AR session runs the
     * standalone SphereSLAM/KPM path even on an ARCore-capable device — the same path ARCore-less
     * phones use. Gates [isArCoreAvailable], re-derived on every toggle, so the backend switches
     * immediately — mid-AR the ARCore session is torn down and CameraX + SphereSLAM takes over, or back.
     */
    val arCoreEnabled: Boolean = true,
    /**
     * Enable ARCore's Depth API (DepthMode.AUTOMATIC) where the device supports it (default true).
     * AUTOMATIC is ARCore's monocular/ML depth — built for single-camera phones with no depth
     * sensor — and it feeds plane finding and stabilizes the sparse feature cloud. Applied
     * immediately (a live session is reconfigured); off is the escape hatch for hardware whose ML
     * depth graph destabilizes VIO.
     */
    val arCoreDepthEnabled: Boolean = true,
    /**
     * Monocular depth (MiDaS Small via SphereSLAM :models — LiteRT GPU since 0.24.3, CPU fallback),
     * default true. Used only on the standalone (non-ARCore) backend, where it calibrates the sphere
     * map's map-point radii while the feature map is building. The ARCore path has no monocular
     * consumer — MiDaS depth is relative, not metric — so with ARCore selected (its depth on or off)
     * the model is never loaded. Applied immediately: the model is loaded + self-tested, or released,
     * and native depth placement switched, as soon as this or "Use ARCore" changes.
     *
     * (Back on by default after the startup-crash root cause was fixed: the old Depth Anything model
     * used an 8-bit MatMulNBits op ORT rejects, and R8 had stripped ai.onnxruntime.OrtException so the
     * failure aborted instead of being caught. MiDaS Small avoids that op and the ORT keep rule makes
     * any load error fail soft. Since SphereSLAM 0.24.3 depth runs on LiteRT, not ORT; the :models
     * AAR ships its own keep rules.)
     */
    val monocularDepthEnabled: Boolean = true,
    /**
     * Perception-throttle triggers. When enabled and active, each drops the world-locked perception
     * redraw rate from 60 to 30 fps to save power; camera + overlay + gestures stay full-rate.
     */
    val throttleOnThermal: Boolean = true,
    val throttleOnPowerSave: Boolean = true,
    val throttleOnLowBattery: Boolean = true,
    val throttleOnLag: Boolean = true,
    /** Derived: any enabled thermal/power-save/low-battery trigger is currently active. */
    val perceptionSystemThrottle: Boolean = false,
    /**
     * Master toggle for the adaptive AR frame-rate coach. When on (default), the renderer gates the
     * heavy native SLAM/VIO work while the projection is locked and the phone is held still, snapping
     * back to full rate instantly on motion — a still scene looks identical, so it's imperceptible.
     */
    val adaptiveRateEnabled: Boolean = true,
    val sharedCameraEnabled: Boolean = false,
    // What the running AR camera lets the artist change (shared camera only; all 0 otherwise).
    val exposureMin: Int = 0,
    val exposureMax: Int = 0,
    val exposure: Int = 0,
    val torchLevelMax: Int = 0,
    /** 0 until set: the torch's own default. */
    val torchLevel: Int = 0,
    /** Heavy-work cadence (fps) while idle. Tightened under battery/thermal pressure. */
    val idleRateCeilingFps: Int = 30,
    /** Heavy-work cadence cap (fps) while active; 0 = uncapped. Set >0 only under battery pressure. */
    val activeRateCeilingFps: Int = 0,
    /** Battery pressure tier: 0 = normal, 1 = medium (≤30%), 2 = low (≤15%). Drives degradation. */
    val batteryTier: Int = 0,
    /** Battery percent while it is low and not charging, otherwise null. */
    val batteryLowPercent: Int? = null,
    /** Android reports thermal throttling (moderate or worse). */
    val deviceHot: Boolean = false,
    /** The AR camera view's frame rate has dropped badly and stayed there. */
    val frameRateLow: Boolean = false,

    // Teleological SLAM — fraction [0,1] of locked artwork guide features currently visible
    // on the wall.  0 until addLayerFeaturesToSLAM has been called (layers locked as guide).
    // Updated after every PnP relocalisation pass inside the native engine (~1–2 Hz).
    val paintingProgress: Float = 0f,
    // Detail channel: fraction of the design's distinctive features confirmed on the wall. -1 = not
    // measured. paintingProgress is the area measure; this is shown beside it in diagnostics.
    val featureProgress: Float = -1f,

    // Guided scan phase: AMBIENT (rotate 360°) → WALL (scan the target) → COMPLETE.
    val scanPhase: ScanPhase = ScanPhase.AMBIENT,
    // How many 30° sectors (0..12) the user has swept during the AMBIENT phase.
    val ambientSectorsCovered: Int = 0,
    // 360° angular coverage progress [0,1].
    val worldMappingProgress: Float = 0f,

    // Bitmask of visited 10° sectors (bit N = sector N, 36 bits total, 0 = north/up).
    // Used to render the per-sector coverage ring in the scan coaching overlay.
    val visitedSectorsMask: Long = 0L,

    // Erase history — whether undo/redo are available during the REVIEW mark-removal step.
    val canUndoErase: Boolean = false,
    val canRedoErase: Boolean = false,

    // distance from camera to anchor in metres, or -1f when not in front of camera / not established.
    val distanceToAnchorMeters: Float = -1f,
    // Whether the user is right-handed (UI orientation)
    val isRightHanded: Boolean = true,
    // Whether to display distances in imperial units (feet) rather than metric.
    val isImperialUnits: Boolean = false,
    /**
     * Colour, intensity and style of the standalone SphereSLAM photosphere coverage glow. Applied
     * immediately: the live glow renderer picks up a change on its next GL frame.
     */
    val coverageGlow: CoverageGlowAppearance = CoverageGlowAppearance.DEFAULT,
    /** Settings → Anticipation: the half-sphere of views the trackers relock from, and its throttle. */
    val anticipation: AnticipationSettings = AnticipationSettings.DEFAULT,
    /** Settings → Doodle: what the next target's doodle is made of. */
    val doodleFeatures: DoodleFeatures = DoodleFeatures.DEFAULT,

    // True once ARCore has been confirmed installed and supported on this device and the artist has
    // "Use ARCore" on (re-derived the moment that setting changes).
    // False while unverified, when ARCore is missing / not supported, or when "Use ARCore" is off.
    val isArCoreAvailable: Boolean = true,

    // False until ArAvailabilityChecker.check() returns a final (non-UNKNOWN) result.
    // This selects the AR backend; it no longer controls whether AR mode exists. Before resolution
    // the screen can show CameraX safely, then chooses ARCore+SphereSLAM or standalone SphereSLAM.
    val isArCoreAvailabilityResolved: Boolean = false,

    // Native SphereSLAM/KPM runtime capability is resolved independently from ARCore. A non-ARCore
    // phone may enter standalone AR only after this probe has proved the packaged KPM JNI path can
    // actually create/match a calibrated session. Keeping the two resolution flags separate avoids
    // treating "ARCore unsupported" as proof that the fallback binary exists.
    val isSphereSlamAvailable: Boolean = false,
    val isSphereSlamAvailabilityResolved: Boolean = false,
    /** Live mode/activity snapshot surfaced by the diagnostics setting and exported report. */
    val sphereSlamRuntimeStatus: SphereSlamRuntimeStatus = SphereSlamRuntimeStatus(),

    // Persisted canonical wall page for the ARCore-independent SphereSLAM path. Null means this
    // project has not captured a standalone target yet. Width is only a physical measurement when
    // the accompanying flag is true; the initial implementation stores a normalized 1.0-unit page.
    val sphereSlamReferenceUri: Uri? = null,
    val sphereSlamReferenceWidthMeters: Float = 1f,
    val sphereSlamReferencePhysicallyMetric: Boolean = false,
    /**
     * Runtime-only proof that the CURRENT page-0 reference completed native KPM registration.
     * A persisted URI alone is not readiness: it may be corrupt, still decoding, or superseded by
     * an in-flight recapture. Co-op Host uses this latch so it cannot freeze stale peer geometry.
     */
    val isSphereSlamReferenceRegistered: Boolean = false,
    val sphereSlamAnchorGeneration: Long = 0L,
    val sphereSlamAnchorFrameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
    val sphereSlamPlacementAnchorGeneration: Long = 0L,
    // Separate from the ARCore/capture-camera doodle; see GraffitiProject.sphereSlamFingerprint.
    val sphereSlamFingerprint: Doodle? = null,
    val sphereSlamFingerprintFrameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
    /** Column-major GL map_from_doodle; empty until the precision target is localized in-map. */
    val sphereSlamMapFromFingerprint: List<Float> = emptyList(),
    val sphereSlamWallFeatureMap: WallFeatureMap? = null,
    val sphereSlamWallFeatureMapFrameVersion: Int = SPHERE_SLAM_FINGERPRINT_FRAME_VERSION,
    val sphereSlamAtlasPages: List<SphereSlamAtlasPage> = emptyList(),

    // Mirrors the runtime camera permission state so AR overlays can react without
    // threading the raw permission flag all the way into every composable.
    val hasCameraPermission: Boolean = false,

    // Relative direction to the anchor in camera-local space (for offscreen indicators).
    // X > 0 is right, Y > 0 is up, Z < 0 is in front.
    val anchorRelativeDirection: Triple<Float, Float, Float>? = null,

    val coopRole: CoopRole = CoopRole.NONE,
    val coopSessionState: CoopSessionState = CoopSessionState.Idle,
    /** Guest only: showing the tripod's streamed view instead of this device's own AR view. */
    val tripodView: Boolean = false,
    /** Guest only: the latest frame the tripod streamed; null until the first arrives. */
    val tripodFrame: Bitmap? = null,
    /** Link hand phone setting: its camera also feeds the tripod phone (default). Off is view-only. */
    val linkContributeEnabled: Boolean = true,
    /** Guest only: the host used one of this phone's camera frames just now. */
    val linkContributing: Boolean = false,
    /**
     * Transient v3 co-op geometry for a guest. Never persisted into the local project: the project
     * archive contains the host's durable assets, while these bytes/metadata describe the active
     * network session and are cleared on leave.
     */
    val coopPeerSpatialFrame: CoopSpatialFrame? = null,
    val coopPeerDoodle: ByteArray? = null,
    val showCoopNotFoundDialog: Boolean = false,

    // ── Enhanced Diagnostics ──────────────
    val isHardwareStereoActive: Boolean = false,
    val currentCenterDepth: Float = -1f,
    val fpsAr: Float = 0f,
    val rawSensorReadings: String? = null,

    // Flipped to true after ARCore has failed to acquire a TRACKING state for
    // ~10 s after AR mode entry. Drives the "AR can't initialize" escape
    // overlay, which gives the user a guaranteed exit even when the VIO/depth
    // pipelines are stuck and the main thread is starved.
    val trackingFailed: Boolean = false,

    /** Anchored, but ARCore has not tracked for a long while: Overlay is worth offering. */
    val anchoredTrackingLost: Boolean = false,

    /**
     * Sticky for the session once a guest edit has been dropped — the co-op protocol is
     * host-broadcast, so a guest's own edits never reach anyone. The one-shot toast
     * ([ArViewModel.observeDroppedGuestEdits]) explains this the first time it happens; this field
     * keeps a NOTICE badge on the co-op rail item after the toast is gone, since a toast is easy to
     * miss mid-gesture and the badge is the durable record that it happened this session.
     */
    val guestEditWasDropped: Boolean = false,

    val evalLiveMetrics: EvalLiveMetrics = EvalLiveMetrics(),

    // Live relocalization state: locked, or which gate the last attempt missed. Surfaced by the
    // Diagnostic Overlay in release as well as debug — every one of these failures is otherwise
    // silent, which is why "it never works" was so hard to pin down.
    val relocDiagnostics: RelocDiagnostics = RelocDiagnostics(),
    /**
     * `IMPLEMENTATION.md` **4.6** — the corroboration path's pixel-valued readings, carried apart
     * from [relocDiagnostics] only because that record is filled from an `int[]` channel.
     *
     * Both fields are -1 until measured. The search radius in particular is the number that tells an
     * artist's bug report apart from a tuning problem: a radius pinned at its ceiling means the
     * design's on-screen scale is being read wrongly, and one pinned at its floor means
     * corroboration is being starved — two opposite faults that look identical from the outside.
     */
    val corroborationDiagnostics: CorroborationDiagnostics = CorroborationDiagnostics(),
    /**
     * What pose fusion decided this frame — and, when it did not run, why.
     *
     * The other diagnostics report measurements; this reports a decision. Six quite different causes
     * produce the same artist-visible symptom (the overlay sits on the backbone and drifts), and
     * until this existed nothing on screen distinguished them. See [FusionDiagnostics].
     */
    val fusionDiagnostics: FusionDiagnostics = FusionDiagnostics(),
    /**
     * The hybrid KPM sidecar's verdict on its latest observation: outcome plus age, inliers,
     * reprojection error and implied correction. Why a KPM observation did or did not reach
     * [fusionDiagnostics]. See [HybridKpmDiagnostics].
     */
    val hybridKpmDiagnostics: HybridKpmDiagnostics = HybridKpmDiagnostics(),
    /**
     * How many 3D points the live wall doodle holds — 0 when there is none.
     *
     * The direct answer to "did the target actually get built", read straight from the engine
     * rather than inferred from [relocDiagnostics], which is stale until the reloc thread has run at
     * least once and therefore cannot be trusted in the seconds right after a capture.
     *
     * Exists because "TARGET ESTABLISHED" was gated on [isAnchorEstablished] — an ARCore anchor,
     * which says nothing about the doodle. A capture whose back-projection produced no usable
     * points still lit the success banner, and the artist was told to go ahead and paint against an
     * overlay that could only ever drift. The failure was fully diagnosable in the engine and the UI
     * asserted the opposite.
     */
    val wallDoodlePoints: Int = 0,
) {
    /** AR cannot do its job here, so Overlay is offered as the fallback. */
    val offersOverlay: Boolean get() = trackingFailed || anchoredTrackingLost
}

enum class CoopRole { NONE, HOST, GUEST }


enum class CaptureStep {
    NONE, CAPTURE, RECTIFY, MASK, REVIEW
}



enum class ScanPhase { AMBIENT, WALL, COMPLETE }

/**
 * Derived state for the teleological SLAM relocalization loop.
 * Computed in the UI from [ArUiState.isAnchorEstablished] + [ArUiState.paintingProgress].
 */
enum class RelocState {
    /** No doodle loaded — target not yet confirmed. */
    IDLE,
    /** Doodle active, PnP running, but no features matched yet. */
    SEARCHING,
    /** At least some artwork features are visible and matched. */
    TRACKING
}

enum class BlendMode {
    SrcOver, Multiply, Screen, Overlay, Darken, Lighten, ColorDodge, ColorBurn,
    HardLight, SoftLight, Difference, Exclusion, Hue, Saturation, Color, Luminosity,
    Clear, Src, Dst, DstOver, SrcIn, DstIn, SrcOut, DstOut, SrcAtop, DstAtop,
    Xor, Plus, Modulate
}
