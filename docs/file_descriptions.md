// FILE: docs/file_descriptions.md
# File Registry

This document lists key files in the repository and their purposes.

## Root
*   `README.md`: Project overview and setup instructions.
*   `CLAUDE.md`: Guidance for Claude Code — build commands, architecture, conventions, testing patterns.
*   `build.gradle.kts`: Root build configuration.
*   `settings.gradle.kts`: Module inclusion settings.
*   `gradle/libs.versions.toml`: Version catalog — all dependency versions are defined here.
*   `version.properties`: The app version (major.minor.patch.build), owned by the shared version contract; read verbatim as the versionName.
*   OpenCV (Java + native C++) is imported from Maven Central (`org.opencv:opencv`, native via its Prefab part); GLM headers are committed under `core/nativebridge/libs/glm`.

## Application (`:app`)
*   `MainActivity.kt`: Entry point. Holds `ArViewModel by viewModels()` for the `onResume`/`onPause` ARCore lifecycle and registers the Tools actions (`ConfigureRailItems`). Passes `arViewModel` and `onRendererCreated` into `MainScreen`.
*   `StageChrome.kt`: The bottom chrome: the Picture · Place · Paint stage switch and the Tools sheet. See `UI_UX.md`.
*   `ToolsScope.kt`: Collects the actions `ConfigureRailItems` registers, for `StageChrome` to render.
*   `TimelapsePolicy.kt`: where Tools ▸ Time-lapse is offered (AR with ARCore, Overlay), when a
    running session must end, and which message its result gets.
*   `TimelapseUi.kt`: the recording indicator, and Overlay's frame source (the preview's bitmap, drawn
    with the design layer into a Compose `GraphicsLayer`).
*   `CloudAnchorConsent.kt` / `CloudAnchorGate.kt` / `CloudAnchorPrompt.kt`: ARCore Cloud Anchors are off
    until the artist allows them. The gate wraps the GL renderer and keeps the session's Cloud Anchor mode
    disabled; the prompt shows Google's disclosure once edges are marked; Settings > Privacy has the switch.
*   `SharedProjectPolicy.kt`: a `.fux` shared in by another app is imported, and opened only when no project is open.
*   `NavReplace.kt`: navigation that replaces the current destination.
*   `CrashReportFiles.kt`: the previous run's dumps for the launch dialog; release builds skip probe-process
    and recovered (non-fatal) reports.
*   `MainScreen.kt`: `ArViewport` composable. Selects the AR backend after ARCore capability
    resolves: supported devices keep the existing ARCore `ArRenderer`; unsupported devices keep AR
    mode and layer `SphereSlamStandaloneOverlay` over CameraX. Overlay mode remains CameraX and can
    use its separate legacy homography tracker on non-ARCore devices; Mockup/Trace are static.
*   `MainViewModel.kt`: Cross-cutting state — touch lock, Overlay ▸ Gyro toggle (`isOverlayGyroActive`), `CaptureStep` wizard for target creation, and the persisted first-run flag for the AR-unavailable explainer.
*   `onboarding/ScribbleGenerator.kt`, `ScribbleFit.kt`, `ScribbleFitLoader.kt`, `ScribbleDrawScreen.kt`, `ScribbleView.kt`,
    implement the first-run "draw this on your surface" step. The characters are
    distinct ones from `GLYPH_POOL`, chosen for how much the tracker has to hold on to (corners and crossings:
    `#`, `&`, `m`, `4`, not the smooth `O`, `l`, `C`), one per look-alike group since they are drawn at random
    angles. The layout is made after the artwork is picked, **inside the subject's silhouette**
    (`ScribbleFit.subjectOf`: the opaque part of a cut-out, or what differs from a plain backdrop; specks dropped,
    small holes filled, sampled to a 24-cell-per-edge `SubjectMask`; none when the subject fills its box). With a
    mask, `ScribbleGenerator` keeps every glyph's whole footprint circle inside it: the biggest size at which
    ten to twelve overlapping glyphs fit, shrinking by a tenth until they do, and when even the smallest does not (a sliver,
    a speck) a pile on the deepest part of the subject, each as big as its spot allows. There is no layout
    outside the subject; small glyphs (`Scribble.thin`) are drawn in a thin typeface so they stay legible. Without
    a mask (no artwork, or a subject that fills its box) the old grid at the subject's aspect is used.
    `ScribbleDrawScreen` draws the marks at that aspect ratio over the live camera preview, never the artwork.
    During DRAW, `MainActivity` mounts only `CameraPreview` instead of `MainScreen` and returns before
    any library or editor UI is drawn. `loadFirstRunSubject` returns only subject geometry and releases
    its decoded bitmap. If camera permission is missing, no marks are shown; Skip remains available.

## Core Modules

### `:core:common`
*   `common/model/UiState.kt`: Shared state data classes (`ArUiState`, `EditorUiState`, `GpsData`, `SensorData`).
*   `common/timelapse/`: the time-lapse recorder. `TimelapseSession.kt` paces frames (one every 2 s)
    and finalises on any stop; `TimelapseRecorder.kt` builds the app's instance;
    `Mp4TimelapseSink.kt` encodes with the hardware H.264 encoder into a 30 fps MP4 under
    Movies/GraffitiXR; `TimelapseMath.kt` (sizes, letterbox, timestamps, covered-camera test) and
    `Yuv420.kt` (ARGB to encoder planes) are pure.
*   `common/model/AnticipationSettings.kt`: Settings → Anticipation — the half-sphere resolution
    (distance, latitude, longitude, roll), aims per half-sphere, the view count, and the battery /
    heat / compute throttle weights.
*   `common/model/DoodleFeatures.kt`: Settings → Doodle — SuperPoint, Half sphere (ORB plus
    close-ups) or Both; what the next target's doodle is built from.
*   `common/util/ImageExt.kt`: target-review helpers — `isolateMarkings` (adaptive threshold, whole
    marks highlighted, specks and marks touching the photo's edge excluded via `highlightWholeMarks`;
    the map itself is `markMap`, and in a dark scene `litPatchStrength` adds dark print on a lit patch
    (black text on a white flyer), which the median rule alone loses; it stands clear of the frame's
    measured noise and is not applied in a light scene)
    and mark erasing (tap or drag removes a whole mark): `MarkEraser` holds the mask's pixels and flood
    queue for a gesture's many erases and publishes one bitmap per batch; `eraseColorBlob` is the
    one-shot form (returns the same bitmap, allocation-free, when nothing was in reach).
*   `common/util/ImageUtils.kt`: Bitmap loading/decoding helpers used across the editor and AR
    pickers. (There is no `ImageProcessingUtils.kt` — it was replaced by
    `core/nativebridge/.../YuvConverter.kt`, a direct native YUV→RGBA JNI binding, and deleted;
    `solvePnP`/doodling live in the native `MobileGS` engine, not a Kotlin wrapper.)

### `:core:domain`
*   `domain/repository/ProjectRepository.kt`: Interface for project data access.

### `:core:data`
*   `data/ProjectManager.kt`: File system I/O — project list, delete, GXRM map path, zip import.
*   `data/repository/ProjectRepositoryImpl.kt`: `ProjectRepository` implementation with GPS/layer persistence.
*   `src/test/.../ProjectManagerTest.kt`: Unit tests for `ProjectManager` (file I/O, zip import failure paths).

### `:core:nativebridge`
*   `nativebridge/SlamManager.kt`: Kotlin JNI bridge. All native calls go through here. Key methods:
    `updateCamera`, `feedYuvFrame`/`feedColorFrame` (relocalization thread input), `setWallDoodle`
    /`restoreWallDoodleMetric` (target creation / project load), `getAnchorTransform`,
    `setRelocEnabled`/`setSelfGrowEnabled`/`setMapRelocEnabled`/`setMapBuildEnabled` (diagnostic-only
    toggles), `loadDistortionHead`. There is no `draw()` and no `importModel3D` — no persistent 3D map
    is rendered by this engine.
*   `src/main/cpp/GraffitiJNI.cpp`: JNI implementation. All entry points serialize through a single
    `gEngineMutex` guarding the native `MobileGS` singleton's lifetime.
*   `src/main/cpp/MobileGS.cpp` / `MobileGS.h`: The relocalization engine. Runs the background
    relocalization thread (`relocThreadFunc` / `runRelocPass`): ORB/SuperPoint detection, Lowe-ratio
    matching against the stored wall doodle, `solvePnPRansac`, plane-guided rectification, and an
    asynchronous optional distortion-head inference worker. The trained matchability/coverage outputs
    are diagnostics only; geometry remains authoritative. No voxel/spatial-hash map — see
    `NATIVE_ENGINE.md`.
*   `src/main/cpp/include/GpuReloc.h` / `GpuReloc.cpp`: GLES 3.1 compute for the relocalization
    thread (a pass's image warps in one batch; SuperPoint post-processing chained into its descriptor
    matching; upright-solver hypotheses and scoring), with CPU fallback. See `NATIVE_ENGINE.md`.
*   `src/main/cpp/include/DepthScaleFit.h`: Header-only transliteration of SphereSLAM's robust
    `DepthScaleFit` (least-median seed + trimmed least squares). `growMapFromReloc` uses it to
    calibrate MiDaS inverse depth against the wall and place off-wall features radially.
*   `src/main/cpp/DistortionHead.cpp`: ONNX inference wrapper for the distortion-head model —
    `docs/DISTORTION_HEAD.md`.
*   `src/main/cpp/SuperPointDetector.cpp`: ONNX SuperPoint keypoint/descriptor detector, used as an
    alternative to ORB in the relocalization and doodle-building paths.
*   `src/main/assets/superpoint.onnx` + `superpoint.LICENSE.txt`: SuperPoint weights from
    rpautrat/SuperPoint (`superpoint_v6_from_tf.pth`, MIT, © 2018 Paul-Edouard Sarlin & Rémi
    Pautrat) — not Magic Leap's. `src/main/assets/zerodce.onnx`: low-light model trained
    independently by the project author. Provenance and licenses: `docs/MODELS.md`.
*   `src/main/cpp/LowLightEnhancer.cpp`: Low-light frame enhancement for feature detection.
*   `src/main/cpp/MlasStub.cpp`: Build-time stub patching a missing ONNX Runtime symbol.

### SphereSLAM (published dependency)

SphereSLAM 0.26.4 public API baseline: GraffitiXR consumes the supported planar/coverage surface
and toolkit packages, and explicitly opts into the experimental `:reloc` and `:models` surfaces while
preserving its existing `Standalone*` aliases.

The KPM planar tracker is no longer built in this repo. It is consumed as the published
`com.github.HereLiesAz.SphereSLAM:sphereslam` artifact, which carries the Kotlin API
(`SphereSlamStandaloneSession`, `SphereSlamTracker`, `SphereSlamPoseMath`, …) and the native
`libsphereslam.so` (artoolkitX KPM + JNI bridge). GraffitiXR's own `:core:nativebridge` no longer
compiles artoolkitX; `feature/ar` depends on the artifact and the release guards in `tools/` verify
the real (non-stub) tracker is packaged.

*   The native KPM atlas/session is rebuildable state and is never persisted; projects store the
    rectified reference PNG plus scale metadata.
*   Generic SLAM code that used to live here now comes from the library (0.24.0):
    `math.RigidMath` / `math.RotationMath` (was `anchor/PoseMath`, `util/RotationDeltaMath`,
    `MetricMarks.glViewToCv`); `camera.*` (was `core/common` `CameraIntrinsicsEstimator`,
    `StandaloneCameraCalibration`, `anchor/CaptureRotation`, `LumaFrameTransform`,
    `rendering/ProjectionMatrix`, the Gyro screen intrinsics); `attitude.*` (was
    `GyroOrientationBridge` and the analyzer's bridge math); `SphereSlam.isOperational()` (was
    `pose/SphereSlamRuntimeProbe`); `sidecar.*` (was `anchor/HybridPoseHistory`,
    `HybridKpmCorrection`, `HybridPageFrame`, `HybridMetricKpmReference` and PoseFusion's
    hybrid-agreement path); `PhotosphereKeyframeStore` / `PhotosphereFingerprintFrame` /
    `PhotosphereMap.directionOfPixel` (was ArViewModel's keyframe map and placement math and
    `anchor/StandaloneDoodleFrame`); `gyro.GyroCompensationMath` (was
    `util/OverlayGyroCompensationMath`); `:overlay` `CoverageGlowRenderer` (was the app's scissor
    wash); `:models` `DepthEstimator` (was `depth/DepthEstimator`); `:reloc` `PoseBlend` for the
    standalone reloc corroboration blend.
*   Since 0.24.1 also: `camera.CameraFillCenter` (was `rendering/CameraFillCenter`); `:reloc`
    `PhotosphereTrackingSession` + `PhotosphereAtlasGrowth` + `TargetQuality` + `TrackingFailure*`
    (was the standalone analyzer's runtime, `StandaloneAtlasGrowth`, and the bodies of
    `StandaloneTargetQuality` / `StandaloneFailure`); `:reloc` `PlanarTracker` (was the native
    `HomographyTracker` + `HomographyTrackerNative` + `HomographyArTracker` stack and
    `BridgedHomographyTracker`'s bridge); `:reloc` `MetricMarks` (was `anchor/PlaneMarks`,
    `anchor/MetricMarks`, `anchor/Triangulation`).
*   Since 0.24.3 the app uses (no code moved): `attitude.AttitudeExtrapolator` /
    `DisplayPosePredictor` (display-rate glow rotation and artwork pose), `CoverageGlowRenderer`'s
    live `setRegions` / `setLens` / `rotationSource` and its `OUTLINE` / `COMPLEMENT_OUTLINED` styles,
    `camera.LumaFrameBufferPool`, and `DepthEstimator.estimateLuma` (LiteRT GPU).
*   `core/common` `sensor/CameraIntrinsics` and `model/HybridKpmDiagnostics`/`HybridKpmOutcome` are
    typealiases of the library types (`core/common` depends on `:sphereslam` with `api`).

## Feature Modules

### `:feature:ar`
*   `ArViewModel.kt`: ARCore session lifecycle for the ARCore backend plus shared flashlight/GPS
    state and crash-safe standalone SphereSLAM reference persistence.
*   `rendering/ArRenderer.kt`: ARCore `GLSurfaceView.Renderer`. Initialises `BackgroundRenderer`;
    keeps `ArCorePoseSource` as the primary camera pose, calls backend-neutral
    `setTrackingPoseValid`/`updateCamera`/`feedYuvFrame`, owns the asynchronous hybrid KPM sidecar,
    and composes only accepted timestamp-aligned corrections through `PoseFusion`.
*   Hybrid KPM sidecar math is SphereSLAM's `sidecar` package, wired here by `ArRenderer`:
    `MetricPageRectification` (physical rectangle on the ARCore wall plane, rectified to its
    physical aspect, explicit KPM DPI/page geometry), `HybridPoseHistory` (timestamp pairing with
    the raw sensor-camera ARCore view and unfused backbone), `HybridKpmCorrection` (metric/age/
    inlier/reprojection/plausibility gates + solve) and `HybridPageFrame` (`world_from_page`,
    `page_from_artwork`).
*   `HybridKpmPage.kt`: the persisted form of a hybrid KPM page (raw luma, pixel size, metric width,
    `page_from_artwork`) with validation; DPI/geometry are recomputed on restore, never stored.
*   `anchor/WallMeasure.kt`: pure wall geometry — screen ray, intersection with the drawn wall plane
    in wall-local metres, range/obliquity/rigidity gates (used by the surface outline).
*   `anchor/SurfaceOutline.kt`: pure polygon geometry for the outline — validity, area, edge lengths,
    point-in-polygon, nearest-corner pick. `anchor/OutlineEditor.kt`: its place/close/grab/move/remove/
    undo state machine. `anchor/OutlineProjection.kt`: corners to normalised screen coordinates.
*   `anchor/SurfaceOutlinePersistence.kt`: writes an outline to the project it was drawn in; reports
    unsaved on a write failure, a project switch or a cancelled session.
*   `anchor/WallWidthPersistence.kt`: legacy writer for the old Measure result; no caller left.
*   `anchor/PoseFusion.kt`: stores drift fixes as one anchor-local correction over the ARCore
    backbone. The MobileGS PnP path is its own; the timestamp-aligned hybrid KPM path delegates to
    SphereSLAM `sidecar.HybridAnchorFusion` (repeated-observation agreement before a large move)
    while keeping the shared correction and `FusionDiagnostics`. Neither path writes renderer
    camera matrices. `reset(consumedRelocSeq)` adopts the native reloc seq at a re-capture as
    already consumed, so the pre-capture fix cannot cold-snap the new anchor.
*   `anchor/CorrectionSourceArbiter.kt`: picks ONE correction source per render frame (hybrid KPM
    applied / held while fresh / MobileGS reloc after a silent window) so the two never alternate;
    see `docs/TELEOLOGICAL_SLAM.md` "Correction sources".
*   `anticipation/HalfSphere.kt`: the half-sphere of anticipated views of a KPM page (poles and cuts,
    nested half-spheres zooming in, aim points tiling the target up close, rolls), rendered as the
    matching camera would see them (OpenCV, Kotlin fallback).
*   `anticipation/AnticipationGovernor.kt`: device pressure (battery, heat) and the tracker's load
    throttle the anticipation through nested subsets — far half-spheres first, close-ups last.
*   `anticipation/AnticipationFeeder.kt`: renders the allowed views off the camera thread, farthest
    first (views from more than 45° above or below the wall's normal, which a camera at a wall rarely
    takes, last; none dropped), four at a time, into a `PhotosphereTrackingSession` (standalone) or `SphereSlamTracker`
    (ARCore), and tells it which to search.
*   `DoodleKeypointPreview.kt`: the target review's keypoint overlay — the features the doodle's detector
    (SuperPoint, else ORB) finds in the capture photo, split by the marks mask into those the doodle keeps
    (pink) and those it drops (white), by the builders' own rule. Detected by `ArViewModel.detectReviewKeypoints`.
*   `anchor/CloseUpFeatures.kt`: the doodle's close-ups — square-on crops of the capture photo
    at zooms 6×, 3×, 2× over the aim grid, detected with the base detector, mapped back to its pixels.
    The 6× crops over featureless wall are skipped and the rest go densest first; the crops past the
    quick set stop starting `FINE_BUDGET_MS` after it; a SuperPoint crop is 640 px (`SUPERPOINT_VIEW_SIDE`).
*   `RelocAttitude.kt`: the earth ← OpenCV-camera rotation MobileGS turns a lost frame by, from the
    rotation-vector quaternion and the frame's camera ← device rotation.
*   `SphereSlamStandaloneOverlay.kt`: non-ARCore AR surface. Owns rectified wall-target capture,
    CameraX analyzer lifecycle, KPM/reacquisition HUD, GL overlay, target restore, and copyable
    diagnostics.
*   `StandaloneCameraAttitude.kt`: heading, elevation and an image's roll from one attitude sample;
    what keyframes and doodle placement read (the angles only mean something together near the
    poles).
*   `DeviceStressPolicy.kt`: routes the battery / heat safeties (thermal, power-save, low battery)
    and Adaptive rate to the heavy work — the native relocalizer's back-off, standalone MiDaS cadence,
    and `AnalysisFrameGate`, which spaces the standalone and co-op analyzers' frames under stress and,
    with Adaptive rate on, keeps an overrunning analyzer under half duty.
*   `LatestValueUiPost.kt`: worker→UI handoff with at most one main-thread post outstanding,
    applying only the newest value; the standalone overlay's per-frame tracking updates go through it.
*   `SphereSlamStandaloneTrackingAnalyzer.kt`: the CameraX adapter around SphereSLAM `:reloc`
    `PhotosphereTrackingSession`, which runs the synchronous calibrated KPM pose pipeline (quality
    gates, observation-age checks, pose-jump rejection, tracking-state hysteresis, the short
    rotation-only IMU bridge, base photosphere keyframes, `map_from_doodle`, atlas growth).
    The adapter supplies pooled display-upright luma (`LumaFrameBufferPool`), intrinsics, the
    host's `CameraAttitudeProvider` attitude (own `GameRotationAttitudeSource` only as a fallback)
    and body→camera `DeviceCameraRotation.cameraFromDevice(SENSOR_ORIENTATION, rotationDegrees)`,
    wires the session's `displayPosePredictor`, loads OpenCV for flow tracking;
    seeds/feeds native MobileGS and corroborates its reloc with `:reloc` `PoseBlend` (the session's
    `correctAcceptedPose` hook); pushes optional MiDaS depth; maps results to the UI. Tracks the full
    luma buffer (not the preview viewport's cropRect) and publishes each frame's display-upright
    intrinsics for the renderer's `FILL_CENTER` projection.
*   `StandaloneWallHitTest.kt`: ARCore-independent screen-pixel → canonical wall intersection.
*   `StandalonePhotosphereCapture.kt`: names why a standalone fingerprint cannot be bound to the
    base photosphere (no rotation sensor / attitude not ready / no keyframe yet) and the
    artist-facing message. The capture view and placement are SphereSLAM's
    (`PhotosphereKeyframeStore.view`, `PhotosphereFingerprintFrame.placement`, roll-aware); the
    screen tap reaches the placement through `ArViewModel`'s `standaloneTapInFrame`, which undoes the
    preview's `FILL_CENTER` crop.
    Back-projects calibrated CameraX rays onto SphereSLAM z=0 and accepts only visually locked,
    registered page/atlas coverage; no synthetic depth or ARCore `Frame.hitTest`.
*   `StandaloneFailure.kt` / `StandaloneTargetQuality.kt`: aliases of SphereSLAM's failure taxonomy
    and target-quality gate, plus the artist-facing messages for them (the library has no UI text).
*   `StandaloneDiagnostics.kt`: the compact diagnostic dump contract.
*   `rendering/HomographyOverlayRenderer.kt`: transparent CameraX GL overlay renderer for
    standalone SphereSLAM AR (the name predates the removed homography Overlay tracker); its
    attitude wiring is the GL-free `rendering/StandaloneAttitudeWiring.kt` (+ `GlowLensCache`). Takes each pose with the
    full tracked frame's intrinsics and draws on the full surface with the `FILL_CENTER`
    projection (SphereSLAM `camera.CameraFillCenter.projection`, cached per intrinsics/surface size). In standalone
    it embeds SphereSLAM `:overlay` `CoverageGlowRenderer` (wash / missing tiles / edge glow / wash +
    edge; regions re-projected every draw from the attitude extrapolator through the `FILL_CENTER`
    lens) before the design, and re-poses the design every draw from the session's
    `DisplayPosePredictor` (`rendering/ArtworkPosePrediction.kt`).
*   `CoverageGlowStyleMapping.kt`: persisted glow style → renderer fill mode and region list, and the
    intensity → edge-glow alpha / density → edge width mapping.
*   `rendering/BackgroundRenderer.kt`: OpenGL ES shader that renders ARCore's `EXTERNAL_OES`
    camera texture full-screen.
*   `rendering/TimelapseCapture.kt`: AR's time-lapse readback. Copies the framebuffer after the
    camera and design are drawn, before the anchor border and debug layers, into a pixel buffer
    object that is mapped on a later frame, so the GL thread does not wait on the GPU.
*   `CameraPreview.kt`: shared CameraX preview for Overlay and standalone SphereSLAM AR, full
    screen (`FILL_CENTER`). CameraController hands that viewport to ImageAnalysis as a cropRect; the
    tracking analyzers ignore it and solve on the full frame, applying the crop only where the frame
    meets the screen (SphereSLAM `camera.CameraFillCenter`: on-screen projection, tap → frame
    point, shown field of view, Gyro screen intrinsics).
*   `OverlayGyroStabilizer.kt`: Overlay ▸ Gyro (tripod stabilisation) Compose wiring.
    `rememberOverlayGyroCompensation` captures a game-rotation reference (SphereSLAM
    `GameRotationAttitudeSource`), publishes the per-frame pure-rotation screen homography
    (SphereSLAM `gyro.GyroCompensationMath`; screen intrinsics for the `FILL_CENTER` preview from
    SphereSLAM `camera.CameraFillCenter`) MainScreen draws the Overlay
    design through, and auto-releases past 3°. The display rotation is tracked with a
    `DisplayManager.DisplayListener` (a 90°<->270° flip is not a configuration change). No depth model
    runs (translation is not measured, so depth would change nothing on screen).
*   `NativeStateOwner.kt`: which project the process-global native MobileGS state belongs to; set
    only after the project loader finishes swapping it, cleared at a project switch, and checked by
    `ArViewModel.saveProjectWallMap` so an autosave never writes one project's wall map into another.
*   `StandaloneAnalyzerRecovery.kt`: what the standalone overlay does after a fatal analyzer
    (restore the previous target and recreate the analyzer, or report) and the status-pill text.
*   `StandaloneFrameAttitude.kt`: the capture-time `Frame.attitude` for the tracking session.
*   `src/test/.../ArViewModelTest.kt` plus standalone/hybrid tests: lifecycle/persistence,
    tracking-state/failure, the gyro-bridge wiring, and PoseFusion world-rebase/agreement behavior
    (including an `Observation.forTesting` → `HybridKpmCorrection` → `PoseFusion` wiring test). The
    moved math (metric page geometry, page↔ARCore frame invariance, timestamp pairing, correction
    gates, camera geometry, rotation math) is tested in SphereSLAM.

### `:feature:editor`
*   `EditorViewModel.kt`: Placement and legibility for the single design image (there is no
    multi-layer stack — see `FEATURE_REFERENCE.md`), undo/redo, project save/load. Does not own
    native SLAM state — `:feature:ar`'s `ArViewModel` restores a project's wall doodle.
*   `src/test/.../EditorViewModelTest.kt`: Unit tests for layer ops and bitmap dimensions.

### `:feature:dashboard`
*   `DashboardViewModel.kt`: Project library, settings navigation, new/open/delete project.
*   `ProjectLibraryScreen.kt`: Full-screen project list UI.

*   `feature/dashboard/src/debug/.../SuperPointBench.kt` (release builds carry an empty stand-in and no ONNX Runtime): Developer-only measurement behind Settings > Developer > "SuperPoint speed test" (English only). Times one 640 x 480 SuperPoint pass for three model files (the shipped fp32, `src/debug/assets/superpoint_bench/superpoint.fp16.onnx`, `superpoint.int8.onnx`) on ONNX Runtime CPU, XNNPACK and NNAPI; lines go to the screen and to logcat (`SPBench`). Does not touch the app's OpenCV-DNN SuperPoint.
---
*Documentation updated on 2026-10-11: SphereSLAM 0.24.3 — display-rate full-rotation glow (two new
outline styles), display-rate artwork pose prediction, one rotation-vector attitude sensor, pooled
luma, LiteRT GPU depth. Earlier: SphereSLAM 0.24.1 — `CameraFillCenter`, the standalone
photosphere runtime, the planar Overlay tracker and the plane/two-view mark math moved into the
library (see the SphereSLAM section). Earlier 2026-10-10 update: generic SLAM code moved into
SphereSLAM 0.24.0. Earlier 2026-10-01 update: added the dual ARCore/SphereSLAM backend ownership,
standalone CameraX/KPM files, co-op frame calibration, and metric hybrid KPM→PoseFusion files. Earlier 2026-09-04 update removed the Persistent Voxel Memory /
`slamManager.draw()` /
`VoxelHash.*` / `StereoProcessor.cpp` claims (none of those files or methods exist), corrected the
`:core:nativebridge` and `:feature:ar` sections against the current native/Kotlin source. Prior
update: 2026-03-17, website redesign and Stencil generation integration phase.*