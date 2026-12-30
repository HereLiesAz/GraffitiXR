# Native Engine (MobileGS) Documentation

## Overview
`MobileGS` (`core/nativebridge/src/main/cpp/MobileGS.cpp` / `include/MobileGS.h`) is a C++17 relocalizer: it doodles a wall the artist has marked, then matches that doodle against the live camera feed to snap the mural's anchor back into place after tracking loss or a pocketed phone. It is **not** a mapping engine — there is no persistent-voxel or splat layer, no scene reconstruction, and no `draw()`. Earlier drafts of this document described one; that layer was deleted from the codebase, and `MobileGS.cpp`'s own code says so at the two call sites that used to feed it (`setMappingPaused`, `getSplatCount` — both log "no gaussian-splat mapper in this engine" and return inert values).

## Key Components

### 1. The wall doodle
A doodle is ORB (`cv::ORB::create(1500)`) or SuperPoint descriptors paired with the triangulated 3D positions of the marks the artist drew, captured once when the target is confirmed (`restoreWallDoodleMetric`). It optionally carries a per-point region tag (`Footprint::Region` — INSIDE/BAND/OUTSIDE) so relocalization can exclude points under the artwork once the paint grid has them painted over: a mark is dropped only when its cell reads painted **and** more than `kCoveredStaleLocks` locks have looked for it without seeing it. A mark behind the camera or outside the frame was not looked for and does not age.

The paint grid's progress and bare-wall state carry over only when the design registered again is the same one (same shape of paint and paper, tone edits included); a different design starts unpainted, and a restored grid is used once.

Both app builders (`MetricDoodleBuilder`, `StandaloneFingerprintBuilder`) add the capture
photo's **close-ups** (`CloseUpFeatures`): crops at zooms 4× and 2× (the anticipation
half-spheres, square-on), each tiled by its grid of aim points, enlarged to about a live frame's size
and run through the base doodle's own detector. Their features map back to the photo's pixels
and onto the wall like the capture's own, so a close-up of any corner meets dense features at the
size it sees them. At most as many as the capture's own (≤ 2000), shared across the crops.
The quick set (zoom 2×, four crops) is installed early. From the Doodle button the capture is saved
there, and the finer crops (zoom 4×, which exist only when the capture distance is known) are made
afterwards by `CloseUpBackgroundBuilder`: one at a time on a low-priority thread, pausing while the
phone saves power, is hot, or another target is being built. The capture photo, selection, pose and
progress are kept in the project folder (`closeups_*`, never put in an archive), so a build cut short
finishes the next time the project is open; the features are appended to the saved Doodle only while
it is still the one they were cut for. The first run's throwaway Doodle skips them.
The 6× crops over
wall where the capture's own detection found nothing are skipped, and the rest go densest first
(`CloseUpFeatures.prioritized`). A SuperPoint crop is enlarged to 640 px, its network's input
size, not 960.
Settings → Doodle chooses what a new target's doodle is made of (`DoodleFeatures`):
**SuperPoint** (SuperPoint features of the capture only, ~1.5 MB), **Half sphere** (ORB features of
the capture and its close-ups, < 0.1 MB) or **Both** (SuperPoint and the close-ups, ~2–3 MB; the
default). It applies to the next capture; relocalization matches whichever descriptors a doodle
holds. While they build, a progress bar counts the crops down (`DoodleBuildProgress`, shown by
`MainScreen` in any mode).

### 2. Relocalization ("snap-back")
A background thread (`relocThreadFunc`) continuously matches the live camera frame's descriptors against the stored doodle (Lowe ratio test: `kRelocLoweRatio = 0.75` for ORB descriptors, `kRelocLoweRatioSuperPoint = 0.9` for SuperPoint's, chosen by `relocLoweRatioFor`) and solves the resulting 2D↔3D correspondences with `cv::solvePnPRansac` (100 iterations, 8px reprojection threshold, 0.99 confidence). Every solve that clears PnP's own floors (at least 6 inliers, `FEW_INLIERS` otherwise) is published (pose, inlier/match counts, and a monotonically increasing `seq` — all under `mMutex` in one critical section, so a reader never sees a torn result); native applies no further accept/reject policy to the *anchor*. `kBigLockInliers = 20` only gates `growTrusted` — whether a relock is trusted enough to promote new marks into the doodle (a big lock still has to pass the inlier-spread gate); it does not accept a lock "outright". The anchor correction itself is **Kotlin-side**: `PoseFusion` reads the published result (`getRelocResult`), applies its inlier-ratio gate (`MIN_INLIER_RATIO = 0.5`) and cold-snap / blend policy, and keeps the standing anchor-local correction. Every path that **replaces or clears** the stored doodle (`restoreWallDoodle`, `restoreWallDoodleMetric` with different content or a different anchor/intrinsics, `alignToDoodle`, `generateDoodle`, `clearWallDoodle`) calls `invalidateRelocResultLocked()` under `mMutex`: it resets the published result's pose and counts to "no relock" and the reject code to `NO_DOODLE`, never rewinds the seq (so a consumer holding an old seq can't mistake a later result for one it has seen), and advances a **doodle generation** counter (`mDoodleGeneration`). `runRelocPass` snapshots the generation together with the doodle at the start of a pass and re-checks it in the same critical section that publishes: a solve that was in flight while the doodle was replaced or cleared is **dropped**, never latched into the new wall's result. A re-push of the identical frame (the repartition path) neither advances the generation nor drops the standing result. The worker waits between attempts (`mRelocLockedBackoffMs`, default 200 ms once locked; `mRelocHuntBackoffMs`, default 60 ms while hunting; both clamped to 10–2000 ms and raised under thermal / power-save / low-battery pressure via `setRelocBackoffMs`). All passes feed one correspondence list, in which a live feature and a stored point each count once; a later source (another scale, the map) does not repeat an image point already matched. Saved doodles are accepted only as ORB (CV_8U, 32 columns) or SuperPoint (CV_32F, 256) descriptors with three coordinates per row (the plain restore also accepts none); anything else clears the stored doodle. This — not a mapping/rendering layer — is the actual mechanism behind the "Pocket-Ready" pitch: it needs no persistent map, just the one doodle.

**Pose hypotheses (`include/GravityPnP.h`).** The live solve runs up to three solvers over the same correspondences and keeps the one whose pose reprojects the most of them within 8 px (tie: lower mean error): `cv::solvePnPRansac` with its default sampling (5-point EPnP samples), the same with `SOLVEPNP_AP3P` (4-point samples), and a two-point "upright" RANSAC that takes gravity as known, so only yaw and translation are solved from a sample, followed by a 6-DoF refinement on the inliers to absorb a small gravity error. Gravity in the live camera is the sensor attitude, else the tracking view (ARCore, +Y up). Gravity in the doodle frame is the capture view's (when the doodle frame is the capture camera), else the earth-frame record from the last trusted lock; with neither, the two-point solver is skipped. The winner goes through the IPPE refinement, wall check and gates as before. Each attempt logs `ARDIAG pnp: winner=...` with each solver's count (-1 = no result or not run), each solver's time in ms, and `path=gpu|cpu|none` for the upright solver. The Link guest solve uses the first two solvers only.

**GPU work (`include/GpuReloc.h`, `GpuReloc.cpp`).** The pinned OpenCV 5.1.0 is built without OpenCL (`cvconfig.h`: `HAVE_OPENCL` undefined), so this is OpenGL ES 3.1 compute on an EGL context owned by the relocalization thread (low priority where the driver offers `EGL_IMG_context_priority`); the renderer's context is not touched. Four things run there:

* **Warps.** The pass's derived images (rectified or turned view, scaled and seeded crops) are made from one upload of the frame, in one submission and one readback, since the features are then found on the CPU. Only when a perspective warp is among them: resizes alone are cheaper left on the CPU. Log: `ARDIAG warp: path=gpu|cpu images= ms=`.
* **SuperPoint post-processing.** `cv::dnn` inference stays on the CPU (`ARDIAG infer: images= superpoint= ms=`). Every image's raw outputs are uploaded and, in the same submission as matching: softmax, 9x9 NMS, ranking (strongest first, ties by pixel index) and bilinear descriptor sampling, which writes straight into the matcher's query rows. Keypoints, descriptors and matches come back in one readback. The unused masked detection stays on the CPU.

* **Matching.** A pass queues each wall, paint and map `knnMatch` for every image (plain, scaled, seeded, rectified, turned), then runs them all in that submission. The results are what `cv::BFMatcher` returns: Hamming is exact integer arithmetic with the same (distance, train row) order; L2 candidates are recomputed with OpenCV's own `normL2Sqr_` and re-ordered, and a query whose outcome float error could change is solved on the CPU. Log: `ARDIAG match: path=gpu|cpu post=gpu|cpu|none jobs= queries= ms=` (the time covers post-processing and matching).
* **Upright hypotheses.** All 1000 pairs the CPU generator would draw are solved in closed form (`kernelPair`, no SVD) and scored, while the CPU runs the default and AP3P solvers. The winning pair is re-solved in double on the CPU and refined and accepted by the same code as the CPU path. Unlike the CPU path there is no early stop, so it can pick a different (no worse supported) pair.

**Differences from OpenCV.** Warps and resizes are not bit-exact: single-precision coordinates and weights (the self-test allows a mean difference of 1.5 grey levels and at most 2% of pixels off by more than 4). Post-processing uses the driver's `exp()`, so a score within rounding of the threshold or of a neighbour can fall the other way, and descriptors differ in the last bits. Matching is exact for the descriptors it is given.

A new context must reproduce the CPU on known inputs before it is used; the warps and the SuperPoint chain are each optional, so a device that fails either keeps GPU matching. A failed chain is post-processed on the CPU from the same network outputs, without a second inference. Any GL error, a one-second timeout or a disagreement with the CPU turns the GPU off for that thread and the pass is done on the CPU. A pass run inline (eval sync mode) is always CPU. `adb shell setprop debug.graffitixr.gpu 0` forces the CPU for comparison. Warps, post-processing with matching, and hypotheses are three submissions: correspondence assembly between them (dedup across passes, paint gate, `perspectiveTransform` in double) stays on the CPU.

### 2a. Relationship to hybrid SphereSLAM/KPM

On ARCore-capable devices, MobileGS is no longer the only optional drift-correction observation.
A target capture with a real ARCore wall plane can also seed a **physically metric, rectified KPM
page** in the separate `:sphereslam` module.

The ownership boundary is strict:

- ARCore remains the continuous camera pose;
- KPM matching runs asynchronously outside this native engine;
- `HybridKpmCorrection` pairs a KPM observation with the ARCore sensor-view/backbone from the same
  timestamp and applies metric/quality gates;
- an accepted KPM correction enters `PoseFusion` first;
- while a KPM correction is *fresh* (accepted within `CorrectionSourceArbiter.HYBRID_FRESH_WINDOW_NS`,
  3 s), frames with no new observation HOLD the standing correction — the MobileGS PnP result is not
  consulted, so the two estimators never alternate frame by frame;
- the MobileGS PnP correction drives only before KPM has first accepted, or once KPM has been silent
  for the whole window (and a capture pose exists, and no re-capture is awaiting its new
  doodle — `SlamManager.awaitingNewDoodle`). Unloading the KPM page does not end the
  window early: the correction is held until it elapses;
- except that a fresh reloc lock standing on paint (`getRelocPaintInliers` ≥ 8) drives when KPM is
  silent or its last accepted confidence is below 0.5, and then keeps the anchor for its own window;
- if neither source is available, PoseFusion only re-applies its standing anchor-local correction.
See `TELEOLOGICAL_SLAM.md` ("Correction sources").

MobileGS does not consume the hybrid KPM page frame and KPM does not mutate MobileGS doodle
coordinates. The only shared downstream object is PoseFusion's **anchor-local correction**, which is
frame-invariant under ARCore global world rebases. The correction switch (drift correction) is on by
default and remembered; it can be switched off from the AR diagnostics panel.

### 2a'. Frames, worlds and light
- Every doodle native holds is in the display-oriented capture camera's CV frame, with display
  intrinsics and a display-oriented view, like every live frame. The depth path builds in the sensor
  frame (the depth buffer's) and is then re-expressed in the display frame (`p = R_z(+deg) · p_sensor`)
  with the anchor's capture pose, so it is corrected, re-anchored on reopen and hosted like the plane
  path. Without an anchor it stays as built, for that session only, and says so.
- A capture view is in the tracking world it was recorded in. A reopened project, or a new AR session
  (`SlamManager.clearAnchorEstablished`), is another world: the view is stale
  (`markDoodleViewStale`) and the rectifying pass waits until a lock re-derives it in the current world
  (`C · inv(camFromFp) · C · V_solve`). A re-push of the same doodle keeps the derived view.
- A project saved before the capture pose was recorded gets it derived on load:
  `captureAnchorCam = cv(doodleViewMatrix) · doodleAnchor`.
- The low-light enhancer (Zero-DCE, when bundled) runs under `kLowLightThreshold` in every detect
  path, ORB builds included (`SlamManager.enhanceIfDark`). Standalone has no ARCore light estimate;
  its analyzer publishes the frame's mean luma as the light level instead.
- A Link guest drops this device's last wall normal at `alignToDoodle` and takes the host project's.

### 2b. The sensor turn (lost frames)
When no tracking pose is current, the pose-based rectifying pass cannot run. The phone's sensors still
say which way the camera faces (`setCameraAttitude`: earth ← camera from the north-referenced rotation
vector, fed with every frame in both AR modes), and the wall's normal says which way the wall faces.
The live frame is then turned about its own centre into a camera square-on to the wall and upright
(`sensorTurnHomography`: focal × cos(obliquity), principal point where the frame's centre lands),
matched there, and the matches mapped back for the one PnP. A pure turn needs no position, so this
works from the first lost frame. The normal is learned at every well-supported lock
(`wallNormalFromLock`: the doodle's plane through the PnP pose and that frame's attitude),
averaged in, saved with the project (`doodleWallNormalEnu`) and restored on load, so it is
there for the first relocalization of the next session; a new target forgets it. Diagnostics:
`lastRelocTurnDeg`, `lastRelocTurnCorr`.

### 3. Teleological corroboration and self-grow
Two mechanisms sit on top of relocalization:
- **Corroboration**: compares descriptors from the design composite against the live wall to produce a confidence signal (Lowe ratio `kCorrobLoweRatio = 0.85`) — see `docs/TELEOLOGICAL_SLAM.md` for what it does and does not measure.
- **Self-grow** (`mSelfGrowEnabled`, `setSelfGrowEnabled`; the engine starts off and the app turns it on from its setting, default **on**): lets validated new marks extend the doodle as the artist paints, so relocalization can survive the original reference being covered. Grown rows are capped at `kMaxGrownRows = 5000` behind the captured Doodle, and past it the least recently seen grown rows are evicted, so growth never stops. Two further, independent 5000 caps exist: `kMaxPaintMarks = 5000` (painted-design reference marks) and `kMapCap = 5000` (the persistent feature map, which confidence-prunes when full).

Self-grow's switch is in the AR diagnostics panel, not the artist-facing UI; corroboration always runs once a design is registered. See that doc for the open questions around self-grow's promotion gate.

### 4. Optional persistent wall feature map
`WallFeatureMap` (`setMapRelocEnabled`/`setMapBuildEnabled`, `IMPLEMENTATION.md` phases 2b/3) is a second, longer-lived relocalization source that can be built and matched against across sessions. On by default (the AR diagnostics panel switches it off, remembered); the engine starts off until the app applies the setting. The **map path** of the reloc pass is additive: it appends map correspondences to the doodle's before the single PnP solve. It offers only points seen at least twice (or carrying real confidence). With a fresh tracking pose it matches just the points that pose puts in view; with only a sensor guess, those within a frame's width of view; with neither, the whole eligible map, capped at `kMapUngatedMax`. Growth skips a feature that lands where the map already holds a point.

For standalone SphereSLAM, both self-grown doodle points and feature-map growth are written
directly in the centered KPM-page fingerprint frame (+X right, +Y up, +Z wall normal). The
standalone map is persisted separately from the ARCore-frame map and must carry an identity
doodle-anchor transform on save and restore; incompatible anchors are refused rather than
implicitly converted.

## Memory Management
- The doodle itself is small (a few thousand descriptor+point pairs at most); there is no fixed-size point-cloud or voxel budget to speak of beyond `kMaxGrownRows`.

## JNI Interface (`GraffitiJNI.cpp` → `SlamManager.kt`)

A representative subset of the real, currently-exported surface (see `SlamManager.kt` for the complete list):

| Kotlin method | Description |
|---|---|
| `restoreWallDoodleMetric(...)` | Ingests a captured doodle (descriptors + 3D points + capture pose/intrinsics). |
| `updateAnchorTransform(mat)` | Hands the engine the current ARCore anchor pose. (The relocalization correction itself is computed Kotlin-side by `PoseFusion` from `getRelocResult`.) |
| `getRelocDiagnostics()` | Structured relocalization state (inliers, reprojection error, reject reason). |
| `getCorroborationConfidence()` | Teleological corroboration's confidence signal (see `TELEOLOGICAL_SLAM.md`). |
| `setSelfGrowEnabled(enabled)` | Toggles self-grow (engine starts off; the app applies its setting, default on). |
| `feedYuvFrame(...)` | Per-frame camera feed into the reloc thread. |
| `setCameraAttitude(earthFromCamera)` | The frame's north-referenced camera attitude, for the sensor turn. |
| `getWallNormalEnu()` / `setWallNormalEnu(n)` | The wall's normal learned at locks; saved with and restored from the project. |
| `clearWallDoodle()` | Drops the current doodle (new project / re-target). |


