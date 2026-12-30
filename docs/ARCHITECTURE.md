// FILE: docs/ARCHITECTURE.md
# GraffitiXR Architecture

## High-Level Overview

GraffitiXR follows a multi-module Clean Architecture pattern, optimized for high-performance native
relocalization and local-first data persistence. There is no persistent voxel or splat map, and no
in-app 3D-map renderer — see [`NATIVE_ENGINE.md`](NATIVE_ENGINE.md) for what the native engine
actually does.

~~~mermaid
graph TD
    App[":app"] --> FeatureAR[":feature:ar"]
    App --> FeatureEditor[":feature:editor"]
    App --> FeatureDash[":feature:dashboard"]
    App --> CoreNative[":core:nativebridge"]
    App --> CoreCollab[":android_collaboration_module"]

    FeatureAR --> CoreNative
    FeatureAR --> SphereSLAM["SphereSLAM (external artifacts)"]
    SphereSLAM --> CoreNative
    FeatureAR --> CoreCollab
    FeatureAR --> CoreDomain[":core:domain"]
    FeatureAR --> CoreData[":core:data"]
    FeatureAR --> CoreDesign[":core:design"]
    FeatureEditor --> CoreDomain
    FeatureEditor --> CoreData
    FeatureEditor --> CoreDesign
    FeatureDash --> CoreDomain
    FeatureDash --> CoreData
    FeatureDash --> CoreDesign

    CoreDomain --> CoreCommon[":core:common"]
    CoreData --> CoreDomain
    CoreData --> CoreCommon
    CoreDesign --> CoreCommon
    CoreNative --> OpenCV[OpenCV, Maven Central]
    FeatureAR --> CoreCommon
    FeatureEditor --> CoreCommon
    FeatureDash --> CoreCommon
~~~

**Feature modules must not depend on other feature modules.** `:core:common` is the shared model/
domain-object module every other module depends on directly or transitively — `:core:domain` is a
thin two-file repository-interface layer on top of it (`ProjectRepository`, `SettingsRepository`),
not where the domain models themselves live.

`:feature:editor` does **not** depend on `:core:nativebridge` — it owns image placement and
legibility only, and has no reason to touch the native SLAM engine. `:feature:ar` is the sole owner
of the native `SlamManager` singleton, including restoring a saved project's wall doodle on
load (`ArViewModel.loadDoodleIfExists`).

## Module Definitions

### `:feature:ar`
ARCore session lifecycle (`ArViewModel`), camera frame acquisition and rendering (`ArRenderer`), and
feeding frames to the native relocalization engine. `ArRenderer` renders the camera background and
composites the AR overlay; it does **not** render any persistent 3D map — there isn't one.

### `:feature:editor`
Placement and legibility tools for the one design image being traced: transform (pan/scale/rotate),
lock, opacity/brightness/contrast/saturation/colour-balance/invert, plus Outline and subject
isolation, and an imported StencilPack sheet-visibility interface. Stencil Artist
creates the masks; GraffitiXR stores the named sheet PNGs and composites the visible layers.
Legacy three-tone projects still render through `StencilProcessor`/`StencilTones` in
`:core:common`, but new stencil generation has no UI action. Other authoring (multi-layer compositing,
painting, warp/Liquify) does not live here — see [`FEATURE_REFERENCE.md`](FEATURE_REFERENCE.md) for what was removed and why.

### `:core:nativebridge`
C++17 `MobileGS` engine and JNI boundary (`GraffitiJNI.cpp`). Handles doodle-based
relocalization (ORB/SuperPoint descriptors, Lowe-ratio matching, `solvePnPRansac`), the
distortion-head model for painting-progress/confidence (`docs/DISTORTION_HEAD.md`), and drift
correction and the self-growing doodle (`docs/TELEOLOGICAL_SLAM.md`): on by default, each switched
off from the AR diagnostic overlay. OpenCV
is a Maven Central dependency (`org.opencv:opencv`), not a vendored/embedded copy.

### SphereSLAM (external dependency)
Not a module of this build: the `com.github.HereLiesAz.SphereSLAM` artifacts (see `gradle/libs.versions.toml`),
built around the pinned artoolkitX integration. It has two
architectural roles:

- **ARCore-capable devices:** run beside `ArCorePoseSource` as a lower-rate metric wall
  relocalization source. Accepted KPM observations can correct the artwork anchor only through
  `HybridKpmCorrection → PoseFusion`; ARCore remains the continuous camera pose.
- **ARCore-unavailable devices:** provide the standalone wall-tracking backend without an ARCore
  `Session`. CameraX + synchronous KPM supply wall-relative 6-DoF while a page is visible, a short
  rotation-only IMU bridge covers brief misses, MobileGS uses the same centered page frame, and a
  bounded multi-page atlas extends coverage without changing the canonical wall frame.

Both roles are implemented. Standalone still has explicit capability differences from ARCore
(depth/planes/cloud-anchor/perception APIs), and long visual loss still requires reacquisition rather
than pretending to have free-space inertial translation. See
[`SPHERESLAM_ARCORE_SIDECAR.md`](SPHERESLAM_ARCORE_SIDECAR.md).

Since SphereSLAM 0.24.0 the generic pieces of both roles are library code consumed by
`:feature:ar`: the sidecar gates/pairing/agreement fusion (`sidecar.HybridKpmCorrection`,
`HybridPoseHistory`, `HybridAnchorFusion`, `MetricPageRectification`), the attitude bridge
(`attitude.*`), camera geometry (`camera.*`), rigid/rotation math (`math.*`), photosphere keyframes
and doodle placement, the embedded coverage wash (`:overlay`) and MiDaS depth (`:models`).
Since 0.24.1 the standalone photosphere runtime itself is the library's
`reloc.PhotosphereTrackingSession` (the app's analyzer is its CameraX/MobileGS/UI adapter), the
Overlay planar tracker is `reloc.PlanarTracker`, and the `FILL_CENTER` display math and mark
geometry are `camera.CameraFillCenter` / `reloc.MetricMarks`. Since 0.24.3 standalone uses one
attitude sensor (`CameraAttitudeProvider`, `TYPE_ROTATION_VECTOR` at game rate) for keyframes, the
session's `Frame.attitude`, the display-rate coverage glow (re-projected on every GL draw from its
`AttitudeExtrapolator`) and the artwork's per-draw `DisplayPosePredictor`; the session matches on a
background-built matcher with flow tracking between KPM solves, and MiDaS depth runs on LiteRT GPU. The
app keeps the ARCore wiring, PoseFusion's ARCore backbone, MobileGS, persistence and UI. See
[`SPHERESLAM_TODO.md`](SPHERESLAM_TODO.md) for the list.

## Data Flow (AR Pipeline)

Each ARCore tracking frame, roughly:

~~~
camera.trackingState ─────────────────────────► setTrackingPoseValid(isTracking)
ArCorePoseSource.sample(view, proj, timestamp) ─► PRIMARY renderer camera pose
camera.pose.inverse() + consensus backbone ───► HybridPoseHistory[timestamp]
                                                │
frame.acquireCameraImage() [raw YUV] ──────────┼► MobileGS.feedYuvFrame(...)
                                                │      └─ ORB/SuperPoint + solvePnPRansac (EPnP, AP3P, gravity 2-point; matching and 2-point hypotheses on GLES compute)
                                                │
                                                └► SphereSlamTracker (~10 Hz, worker)
                                                       └─ metric KPM page observation
                                                                  │
                                                                  ▼
                                                     HybridKpmCorrection
                                             page frame + timestamp + quality gates
                                                                  │
                                  accepted ────────────────────────┘
                                     ▼
                      PoseFusion.currentAnchorFromHybridObservation()
                                     │
                         else MobileGS PoseFusion fallback
                                     │
                         else hold standing local correction
                                     ▼
                      artwork anchorMatrix in ARCore world
                                     │
                     ArRenderer draws ARCore camera + overlay
~~~

**MobileGS pose-validity seam:** `setTrackingPoseValid` means only that the most recent
`updateCamera` pose belongs to the current camera frame. ARCore drives it from
`camera.trackingState`; standalone drives it from same-frame accepted KPM observations. It is not a
backend identity flag. The plane-guided capture-view rectifier additionally requires a stored
doodle capture view, so it remains intentionally unavailable to centered-page standalone
doodles.

**Tracking backend selection:** on ARCore-capable devices, `ArCorePoseSource` supplies the live
renderer pose while SphereSLAM runs asynchronously beside it. On ARCore-unavailable devices,
`MainScreen` keeps AR mode reachable and switches camera ownership to CameraX; the standalone
SphereSLAM analyzer converts each successful KPM wall match directly into the OpenGL view matrix
used by the transparent overlay renderer. A short fused-gyro bridge covers brief visual misses.
The detailed contract, calibration assumptions, threading model, and remaining parity work are
documented in
[`SPHERESLAM_ARCORE_SIDECAR.md`](SPHERESLAM_ARCORE_SIDECAR.md).

**Camera ownership:**
- `EditorMode.AR`, hybrid mode → ARCore `Session` owns the camera and SphereSLAM consumes frames
  acquired from that session.
- `EditorMode.AR`, standalone mode → CameraX owns the camera; calibrated KPM supplies the
  wall-relative pose while the page is visible and a short fused-gyro bridge covers brief visual
  misses. The remaining parity work is tracked in `docs/SPHERESLAM_TODO.md`.
- `EditorMode.OVERLAY` → CameraX owns the camera; the image is fixed to the screen on every device
  (tracking a marked wall without ARCore is AR mode's standalone path, above).

**Standalone AR capability boundary:** the centered KPM page/atlas is the wall anchor. Core placement
does not construct an ARCore `Anchor` or depend on `Frame.hitTest`; when a screen-space wall query
is needed, `StandaloneWallHitTest` intersects the calibrated CameraX ray with canonical z=0 and
accepts only registered page coverage while visually locked. ARCore Depth/stereo probes and
planes/point-cloud debug renderers stay behind the ARCore branch. Standalone exposes KPM
page/inlier/error/age diagnostics instead. ARCore and standalone persist separate AR adjustments:
`modeAdjustments[AR]` remains ARCore's coordinate state, while `sphereSlamModeAdjustment` is
generation-bound to the canonical KPM wall. Recapture therefore cannot reuse standalone transforms
from the superseded wall or erase a still-valid ARCore placement.

## Relocalization and Drift Correction

There are now two explicit correction sources behind the same drift-correction switch (on by
default):

1. **Metric hybrid KPM** — a target capture with a real ARCore wall plane is rectified into a
   physically-scaled KPM page. Each worker observation is paired with the nearest raw sensor-camera
   ARCore view + unfused consensus backbone from the same timestamp (40 ms maximum mismatch), then
   gated for metric frame, age (≤500 ms), inliers (≥12), and reprojection error (≤4 px).
   `HybridKpmCorrection` converts it into a corrected artwork anchor at the observation timestamp;
   `PoseFusion` stores only the resulting anchor-local correction.
2. **MobileGS** — the existing doodle background thread (`relocThreadFunc`) continuously
   matches ORB/SuperPoint descriptors and solves PnP. Its existing `captureAnchorCam` correction
   path remains the fallback when no fresh accepted KPM observation exists.

If neither source supplies a fresh correction, the standing anchor-local correction is carried by
the live ARCore consensus backbone; with no standing correction the raw consensus is used. KPM is
never allowed to replace ARCore's camera view/projection or continue as primary tracking while
ARCore is paused.

See [`SPHERESLAM_ARCORE_SIDECAR.md`](SPHERESLAM_ARCORE_SIDECAR.md) for KPM frame/scale contracts
and [`TELEOLOGICAL_SLAM.md`](TELEOLOGICAL_SLAM.md) for MobileGS corroboration/self-grow behavior.

**Eased corrections (drawn pose only).** `anchor/CorrectionEaser` eases the anchor-local correction
(`backbone⁻¹ ∘ fused`) into what is drawn over about 250 ms, time-based, so a fix or a change in
which anchors vote (`AnchorOrchestrator.takeMembershipStep`) is not a visible step. A deadband of
3 mm / 0.2° holds the drawing still at rest. It snaps on the first pose, a new or restored anchor, a
hard snap (`PoseFusion.snapSeq`), the fusion toggle, lost tracking and the frame after it, and gaps of
relock size (`PoseFusion.diverged`). ARCore world rebases are not eased, since the live backbone
carries them. The artist's pan, rotation and scale are applied on top and are immediate. Fusion, the
gates, the arbiter, measurement, the outline editor, the design footprint and diagnostics all keep the
true pose; only the artwork and CV-preview draws (and so what a frame grab or time-lapse shows) use the
eased one. Not yet validated on device.

**Return-visit anchoring.** When a project with a saved capture pose (`captureAnchorCam`) is
reopened and no anchor exists yet, the renderer turns two consecutive agreeing high-confidence
reloc solves (`PoseFusion.COLD_SNAP_*` gates, `PoseFusion.diverged` agreement) into the primary
ARCore anchor (`ArRenderer.pendingRelocAnchor`). This runs regardless of the drift-correction
toggle and without re-capturing, so the saved target is preserved. Pre-Phase-2 doodles
(no capture pose) cannot use it. Not yet validated on device.

---
*Documentation updated on 2026-10-01: documented standalone atlas/MobileGS/co-op frame ownership and
the metric hybrid KPM→PoseFusion correction seam, including timestamp pairing and ARCore-primary
camera ownership. Earlier 2026-09-04 update removed the fictional Persistent Voxel Memory /
`slamManager.draw()` architecture and corrected the module graph against source.*


## Cross-backend co-op wall frame

Co-op protocol v3 introduced, and later versions keep, one **host wall-local coordinate object**, not either device's transient
ARCore/SphereSLAM world origin. The wire descriptor is
`core/common/.../CoopSpatialFrame.kt`:

- `hostBackend` says whether the host wall came from ARCore or standalone SphereSLAM.
- `scale` says whether translations are metric metres or normalized page units.
- `doodleFromWall` is the durable transform from host wall-local coordinates into the
  MobileGS doodle object frame.
- `anchorRevision` identifies the exact host target. A recapture is a new coordinate object and
  ends the running co-op session; reconnect never silently rebases it.

For an ARCore host, `doodleFromWall` is the persisted
`Doodle.captureAnchorCam = V_cv(capture) * anchorModel`. For a standalone host it is identity,
because standalone fingerprint points already live directly in the centered canonical KPM wall
frame.

A peer MobileGS solve is therefore backend-neutral:

```
cameraGL_from_hostWall =
    CV_TO_GL * pnpCV_camera_from_doodle * doodleFromWall
```

That same equation drives ARCore guest anchoring and the CameraX-only
`CoopPeerDoodleAnalyzer` used by an ARCore-host -> standalone-guest session. A standalone
host -> standalone guest normally uses the shared KPM page/atlas directly; its project ZIP already
contains page 0, atlas images, scale metadata, and canonical page transforms.

Scale compatibility fails closed. A normalized standalone page may be shared with another
standalone peer because both consume the same page-relative coordinate object. It may **not** be
injected into ARCore's metre world. Protocol v3 rejects that pairing as `SpatialIncompatible`
before bulk transfer. Protocol-v2 peers are rejected as `VersionMismatch`; retaining compatibility
would recreate the frame ambiguity v3 exists to remove.

The feature is called **Link** in the app (one person with two devices is as likely as two people); the
code, protocol and these docs still say co-op/host/guest.

The current protocol is **v15** (`wire/ProtocolVersion.kt`; v15 adds `Op.StepLines`, Learning's strokes; v14 replaces v13's `Op.StepPlanChange` with `Op.StepShare`,
Learning on both phones, v12 adds the guest camera stream, and v11 adds `Op.DesignCleared` plus multi-address QR); v14 and older peers are rejected as
`VersionMismatch`. v4 added guest→host edits (`GUEST_OP`/`GUEST_OP_ACK`: queued until acknowledged,
deduped and applied by the host as undoable persisted edits); v5 added `Op.WallWidth` so Measure
results are shared both ways; v6 added the shared `Layer` fields `isStencil`, `stencilView` and
`stencilDark`, because an older peer drops them and would show the artwork unstencilled while the host
shows the stencil; v7 added the tripod stream (`VIDEO` host→guest, `VIDEO_WANT` guest→host); v8 writes the wall feature map's arrays as Base64; v9 added `Op.SurfaceOutline` (the artist's surface outline, metric and plane-local, so it crosses backends unconverted); v10 derives a separate HMAC key for each handshake proof, splits a large host edit (up to 64 MB) into `DELTA_CHUNK` frames, and has the host send `PING`s while it builds the bulk snapshot (the guest installs a snapshot off its socket read loop). See
`docs/FEATURE_REFERENCE.md` §8.

## AR camera ownership

**Off unless the Shared camera setting is on**; ARCore uses its own camera. When on, ARCore runs on the shared camera (`SharedCameraHost`): the app opens the camera, waits for auto exposure to settle, then `Session.resume()` takes over. Its exposure and torch-strength controls: docs/UI_UX.md. The call order (texture, open, repeating request, `onActive`, resume, capture callback) follows Google's shared camera sample. ARCore's own camera is used instead when dual-lens depth is on, in camera safe mode, or after the shared camera fails to open. In shared mode ARCore cannot use a hardware depth sensor.
