# Distortion-head runtime integration (2026-12-31)

## Scope
Wire the user-trained, MIT-backbone distortion head into GraffitiXR without allowing its currently
moderate synthetic validation to change geometric relocalization decisions.

- [x] Verify the supplied ONNX export loads in OpenCV DNN and returns finite fp32 `[1,13]` output.
- [x] Pin the supplied export's size and SHA-256 in the build's asset provenance guard.
- [x] Feed matched live-frame crops and the persisted canonical Doodle patch to native inference.
- [x] Run inference on a dedicated worker, cap submissions at 0.5 Hz, and replace stale queued frames.
- [x] Expose the trained matchability and coverage outputs through the native/Kotlin bridge.
- [x] Keep untrained corners/pose unused; do not gate PnP or replace cumulative painting progress.
- [ ] Add the exact ONNX binary to `core/nativebridge/src/main/assets/distortion_head.onnx` (not present in the GitHub branch yet).
- [ ] Confirm Android CI compiles the native worker/JNI changes.
- [ ] Verify inference latency and diagnostics on a physical Android device.
- [ ] Results review after the artifact is bundled and device verification is complete.

## Results review (2026-12-31)

- Runtime path is implemented on the branch: the relocalizer submits a crop and canonical patch to a dedicated worker; native diagnostics are available to Kotlin.
- The worker is shut down and joined during engine destruction. Pending frames are replaced instead of queued.
- The candidate ONNX runs under desktop OpenCV DNN, but the measured CPU median is ~301 ms; this is why inference is asynchronous and limited to 0.5 Hz.
- Draft PR #2273 is open. GitHub static-analysis checks are queued; Android compilation and device behavior remain unverified.
- This is not yet a packaged model: the binary is absent from the branch and must be added at the pinned path before the app can load it. Do not mark the feature shipped until that is done and a device run passes.

## Validation evidence
- Candidate export: 11,769,592 bytes; SHA-256 `95feba5db067328cbed1541fc5492868aba418f98a87fd8bcd68afebcbdf889f`.
- OpenCV DNN CPU load/forward: passed; output shape `(1,13)`, fp32, finite.
- Candidate metrics: matchability AUC 0.6721; coverage MAE 0.1833.
- Desktop CPU forward benchmark: median ~301 ms across five runs. Inference is asynchronous and capped at one submission every two seconds so it cannot block relocalization.

---

# Android startup VerifyError: R8 register allocation (2026-12-30)

## Evidence

- Last successful Google Play AAB publication: central run [52868059313](https://github.com/HereLiesAz/workflows/actions/runs/52868059313), app version `1.61.3.54`, source commit `6432671d73f665b90177cd3f583110290e0470eb`.
- Its mapping artifact is `GraffitiXR-1.61.3.54-mapping` (artifact `18290467855`). R8 identifies itself as `9.5.29`; AGP is `9.5.3`.
- Mapping resolves the crashing method to `MainActivity.onCreate$lambda$2$0$1` in `MainActivity.kt`, the large Compose content lambda beginning at line 623 (mapping line 1578).
- The shipped DEX method has 271 registers. At DEX code-unit offset `0x13`, it executes `and-int/lit8 v7, v14, 0x3`; earlier, `v14` was loaded from `androidx.compose.ui.Alignment.Companion.a`, whose type maps to `androidx.compose.ui.BiasAlignment`. The verifier's Reference-versus-Integer complaint is therefore a real register-type collision in generated DEX, not an ordinary Kotlin exception.
- The method's DEX instructions are byte-for-byte identical in the 1.61.2.53 and 1.61.3.54 Play AABs. The app source diff between those two release commits does not touch `MainActivity.kt`. Do not attribute this to a recent MainActivity source edit.
- R8's register allocator has a later fix for stale rematerializability/argument unsplitting that can push 8-bit-constrained registers out of range (R8 commit `05a38dbc`, Nov 5). The published R8 9.5.29 predates that change. Upgrade only R8 to 9.5.39 first; do not rewrite MainActivity or change Kotlin/AGP at the same time.

## Plan

- [x] Recover the published AAB and matching mapping artifact.
- [x] Retrace `MainActivity.J` and inspect the failing DEX instruction/register type.
- [x] Compare the exact method bytecode across the two latest successful Play AABs.
- [x] Confirm the R8 version embedded in the published mapping.
- [x] Override only R8 to 9.5.39 in `settings.gradle.kts`.
- [ ] Confirm GitHub CI resolves R8 9.5.39 and completes the minified release bundle.
- [ ] Inspect the new mapping and DEX: confirm the bad `and-int/lit8` no longer consumes a BiasAlignment reference as an integer.
- [ ] Install the newly published build on the affected physical device and confirm startup. No emulator work.
- [ ] Results review: record build/run IDs, new R8 version, DEX verification evidence, and device result.

## Scope guard

- Work from current `main`; do not start Branch 5.
- Do not edit `MainActivity.kt` unless the R8-updated DEX proves a remaining source-level defect.
- Do not disable minification or add broad keep rules as a substitute for fixing the register allocator output.
- Do not change AGP, Kotlin, Compose, or unrelated dependencies in this correction.

---

# Doodle: tilted views, and close-ups safe from out-of-date saves (2026-12-30)

- [x] Tilted views (`TiltedViews`): the capture photo warped as seen at ±30° and ±45° yaw and ±30° pitch, detected
      with the Doodle's detector in `CloseUpBackgroundBuilder`, mapped back to the same wall. Copies of existing rows
      are dropped; a different look at a known spot takes that row's exact 3D point, and MobileGS treats rows at one
      point as one (ratio test, one correspondence, backbone count, design fit, guest match).
  - At most 150 per view (900, about 0.9 MB of SuperPoint rows). Only with close-ups on and a wall plane; the
    standalone SphereSLAM builder has no camera pose and makes none.
  - The close-up crops are all square-on; the relocalizer already turns an oblique live frame square-on when it has a
    pose or the sensors. Whether the tilted rows add locks on top of that needs a device.
- [x] Out-of-date saves: a writer still holding the quick Doodle no longer puts it back, and an outgoing AR session
      holding it keeps its paint, map and grown rows (`Doodle.isExtendedBy`). The repository's `lastModified` check
      already blocked the overwrite in ordinary use; the merge behind it did not.
- Not compiled or run here (CI's job). On a device: background time for the six views, relock from the side.

# Doodle build: 5-10 min wait

## Problem

The doodle builder's close-up detection (`CloseUpFeatures.detect`) takes 5-10 minutes. There is no
foreground service, so the user must keep the app open and the target in view for the whole build.
Not measured on device; the cost model below is from reading the code.

## Findings (source, not measured)

- One SuperPoint (OpenCV DNN, CPU) inference per crop, sequential, on one thread. `SuperPointDetector`
  holds a mutex over one net, so more threads only queue.
- Crop count: 13 when the wall is unmeasured, 49 when the capture distance is known
  (`maxZoomFor` lifts the zoom cap from 3 to 6; the zoom-6 grid is 36 crops). Measuring the wall
  makes the build ~4x heavier.
- Crops are scaled to 960 px (`MAX_VIEW_SIDE`); `SuperPointDetector::kMaxInputSide` is 640, so the
  extra pixels are discarded before inference.
- Each crop contributes at most `perViewBudget` features (~30 at 49 crops). Crops over blank wall
  contribute ~none but cost a full inference.
- `buildSingle` works from snapshot inputs only (bitmap, glView, intr, plane, anchorModel); nothing
  live is read during the close-up phase. Results are held in memory (`parts`) until the end:
  an interruption (backgrounded, killed) loses everything.
- `onQuickSet` already installs base + zoom-2 crops (4) early.

## Open questions

- [x] Progress pill total: 13 or 49 (measured vs unmeasured wall)?
  Triage 2026-12-30: obsolete. `CloseUpFeatures.DISTANCE` is 4: 4 crops unmeasured, up to 20 measured, plus the base step.
- [x] "Useless if the fingerprint leaves view": is this the ARCore world frame resetting or drifting
      during the build (final `ingestSingle` places points in the capture-time world frame)?
      Confirm before designing the re-mapping.
  Triage 2026-12-30: answered by the code. The tail reads nothing live: points are in the capture camera frame, tied to the anchor by `Doodle.captureAnchorCam`, both from the capture instant.
- [x] Is the user blocked until the whole pill finishes, or only until the quick set?
  Triage 2026-12-30: answered by the code. A capture from the Doodle button holds `isConfirmingDoodle` until the whole build; the first run now moves on at the first install.

## Plan (check in before implementing)

Goal: usable in seconds, finished within the user's attention, safe to interrupt.

1. [x] Skip crops over wall where the capture's own detection found nothing (6x crops only); densest first. `CloseUpFeatures.prioritized`.
2. [x] SuperPoint crops at most 640 px (`SUPERPOINT_VIEW_SIDE`); ORB keeps 960. Housekeeping: SuperPoint already downsized inside, so the DNN cost is unchanged.
3. [~] Zoom-6 grid: bounded by a 45 s clock after the quick set (`FineBudget`), not made lazy. Crops cut by the clock are dropped, not deferred: a lazy aim-driven step has to re-install the doodle from the capture-time snapshot (ARCore world frame), which is the open world-frame question. Do with item 6.
4. [x] Checkpoint per-crop features to disk; resume instead of restart after an interruption.
   2026-12-30: `PendingCloseUps` (photo, selection, pose, progress), resumed when the project is open. Unbuilt; needs a device.
5. [x] Treat the quick set as "done" for the UI; the tail runs while the app is in use, never as a
      blocking wait. 2026-12-30: `CloseUpBackgroundBuilder` appends the tail to the saved Doodle. Unbuilt; needs a device.
6. [x] Decouple the tail from the capture-time world frame: attach close-ups in the page/photo frame
      through the doodle's own placement, so tracking loss or a world reset does not strand them.
   Triage 2026-12-30: holds already. Every install uses the capture-time view, plane and anchor, and `captureAnchorCam = cvView * anchorModel` has no live world pose in it.
7. [ ] Longer shot, only after 1-6: int8/fp16 SuperPoint or another DNN backend.
   Triage 2026-12-30: needs a phone timing (Settings > Developer > SuperPoint speed test).

## Verification

- JVM tests for `CloseUpFeatures` selection (coverage skip, size cap, view count by zoom).
- On-device: `DoodleBuildProgress` timings before/after for a measured and an unmeasured wall; the
  `ARDIAG` lines. Needs a device; not possible in this container (no Android SDK).

## Review (items 1-3)

- 49 crops (measured wall) -> quick set (4) + zoom 3 (9) + only the zoom-6 crops that hold marks, all
  inside a 45 s clock after the quick set. Default call (no base positions, no clock) still runs 49.
- Verified on the JVM against the real `CloseUpFeatures.kt` and `CloseUpFeaturesTest.kt` (11 tests, the
  5 new ones fail when blank crops are kept), plus an ad-hoc run of `detect` with a fake clock and
  stubbed `Bitmap`: 18 detections with 5 marked cells, 7 with a 25 ms clock at 10 ms per crop,
  quick set handed off after 4, progress cleared, every crop 640 px.
- Not verified: Android build (no SDK here), `MetricDoodleBuilder` / `StandaloneFingerprintBuilder`
  call sites compile, any timing on a device. The clock (45 s) is a guess to tune on a device.
- Trade: a measured wall on a slow phone loses the tail of the zoom-6 crops. Mark-dense crops go
  first, so what is cut is the least dense.

# Marks: black text on white not highlighted (dark scene)

Report (screenshot, AR target review): white text on red is highlighted, black text on white is not.

- Cause: `markMap` picks one polarity for the whole frame. Median luma < 96 means "marks are light";
  a dark mark then also has to be darker than the frame's median minus 25. Black print on a white flyer
  in a dark bar is lighter than the bar, so it fails that test. Only the paper's edge band (where the
  w/16 window puts it above its local average) lights up.
- Fix: `litPatchStrength` (dark scenes only): print is a pixel well below the "patch layer" it sits on,
  the closing of luma by a stroke-sized window then the opening by a letter-exceeding window, where
  that layer is lighter than the surface. Halo, thick-letter counter and the gaps between bright
  letters are 0 by construction. It must stand clear of the frame's noise (4 sigma): without that,
  uniform dark noise added ~105k false marks (found by comparing against the original loop).
- Verified on the JVM (real `ImageExt.kt`, stubbed `Bitmap`): 25 tests (existing 15 + 10 new); the
  flyer test finds 0 of 7680 print pixels with the rule off; markMap equals the original loop exactly
  on a light scene, a dark chalk scene, dark noise and light noise; 116 ms for 1633x1224 on a desktop JVM.
- Not verified: the real photo (only a synthetic flyer and coaster), the Android build, speed on a phone.
- Not changed: the paper's own edge band is still highlighted (pre-existing, the same in the screenshot);
  the mirror case (white print on a dark patch in a light scene) is untouched.

# Target review: show the CV's keypoints, and the cap-before-mask question

- Done: the review draws the detector's keypoints over the photo, pink where the marks mask keeps them,
  white where it drops them, with both counts (no words, so no new strings). `detectReviewKeypoints`
  (ArViewModel) runs the builder's own detector once per capture, off the main thread. The classification is
  `DoodleKeypointPreview.split` (4 JVM tests). The Compose and view-model wiring is unbuilt (no Android SDK here).
- Finding, for "should relocalization use ALL SuperPoint and ORB keypoints?": the builders detect over the
  whole photo with the detector's default cap (SuperPoint `maxKps` 500, ORB 1500), THEN drop what falls
  outside the marks mask (`filterByMask` / `applyMask`). `SuperPointDetector::detect` documents this exact
  trap for its own masked overload ("the top-K is chosen from the WHOLE FRAME, and the mask then keeps
  only whichever of those survive") and avoids it there; the Kotlin builders go through the unmasked
  `nativeDetectSuperPoint` and reintroduce it. So the marks keep only the share of the top 500/1500 that
  happens to land on them. The overlay's two counts measure it on a real capture.
- Not "all": the live matcher is brute-force knnMatch, cost ~ doodle rows x live rows (256-float rows for
  SuperPoint), and low-score keypoints repeat worst across viewpoint (see `kDefaultScoreThresh`). The change
  to consider is "mask first, cap after" (uncapped candidates, mask, then the budget), not removing the cap.
  Not done: it changes relocalization behaviour and wants a device measurement first.

# First-run scribble: curated glyphs, fitted to the artwork

- Measured (not guessed): per-character keypoints with the app's own SuperPoint/ORB reproduction, black marks
  on a pale wall, two glyph sizes, three rotations. SuperPoint 2-32 per glyph (median 10), ORB repeatability under
  tilt 0.08 (`O`) to 0.54 (`#`). A random scribble: median ~50 SuperPoint keypoints, p5 ~33; from the pool: ~74, min 46.
  Never below the app's own 16-20 floor either way, so this is quality, not a fix for failures.
- Pool `#&m%t4f8@RaHX?`, one per look-alike group (rotation equivalents: M/W, +/x, 6/9...), `*` left out
  (small and raised in the app font, which the glyph is not centred for). Not used: the hint sentence about corners
  (needs 14 translations).
- Layout: `generate(aspect)`: grid chosen for the biggest cells on the canvas (a row for a wide box, a column for a
  tall one); `ScribbleFit` reads the subject's bounding box from a 96 px decode (opaque pixels of a cut-out, else
  what differs from the border colour; specks trimmed; 0.4..2.5). The scribble is generated after the pick and the
  draw screen waits for it; the seed is saved so rotating the phone keeps it.
- Verified on the JVM (real sources, 24 tests; 3 mutations each fail the test meant for them). Unbuilt: the Android
  wiring (`MainActivity` produceState, `ScribbleDrawScreen` layout, `ScribbleFitLoader`).
- Known limits: the subject is a bounding box, not a silhouette; on API 26-27 an EXIF-rotated photo can have its
  sides swapped; measured on DejaVu Bold, not the app's font, and on synthetic marks, not hand-painted ones.

# First-run scribble over the artwork (historical; superseded)

Superseded by the camera-only DRAW requirement of 2026-12-09. The artwork-compositing renderer is removed.

- Request: show the suggested doodle over the user's image as a mask that inverts whatever is behind it, with the
  picture's opacity adjustable while the doodle's stays fixed.
- Done: `ScribbleOverArtwork` draws black, the subject's crop of the picture at the slider's opacity, a dark halo, then
  the backdrop again through a glyph-shaped bitmap mask (`DST_IN`) and inverted by a colour matrix as the layer is
  composited. Only PorterDuff modes and a colour filter, so it works on API 26+ (Compose/Android `BlendMode.Difference`
  would not before API 29). The glyph pass never changes opacity; at 0 it is the old white on black. The slider reuses
  `adj_opacity` (already translated). `ScribbleFit.subjectOf` returns the region as well as the aspect, so the crop
  and the glyph layout share one canvas. Default opacity 0.5.
- Simulated (not run on Android): the same steps on a test painting with every tone, a real generated scribble.
  Glyph pixels with contrast < 0.15 against the backdrop: 0% at opacity 0, 5% at 0.5, 19% at 1.0 (median contrast
  1.00 / 0.70 / 0.47). An inversion of a mid-tone is a mid-tone, so the weak spots are where the backdrop is near
  50% grey; the halo gives those glyphs an edge but not contrast. If that matters: binarise the inverted luma (white or
  black, whichever is farther from the backdrop) instead of a per-channel inversion; it loses the colour inversion.
- Verified on the JVM: the region logic (29 tests). Unbuilt: `ScribbleOverArtwork`, `ScribbleDrawScreen`, the loader,
  the `MainActivity` wiring, and the drawing itself (`saveLayer` + colour filter + `DST_IN` on a hardware canvas).

# First-run scribble: inside the subject, vivid over the picture (historical)

Subject geometry remains in use; displaying the picture behind the glyphs is superseded by camera-only DRAW.

- Request: the doodles must be contained within the subject of the image (not just its aspect ratio), glyphs over
  grey must be full-blown saturation, not more grey, and no layout fallback outside the subject: thin glyphs,
  stacked in a pile, smaller, but in bounds.
- Done: `SubjectMask` (24 cells per edge, specks dropped, small holes filled) from `ScribbleFit.subjectOf`;
  `ScribbleGenerator.generate(subject = mask)` keeps every glyph's footprint circle inside the mask, shrinking
  then piling on the deepest part, and sets `Scribble.thin` when any glyph is under the usual size (drawn in the
  thin typeface). `GlyphColor.opposite` colours each glyph pixel; `ScribbleOverArtwork` recolours on slider steps.
  The old `DST_IN` + colour-matrix inversion layer is gone. At opacity 0 the glyphs are vivid cyan on black.
- Verified on the JVM (real sources): 52 tests (ScribbleGenerator 24, ScribbleFit 19, GlyphColor 8 +1 shared);
  containment over disc, ellipses, L, ring, two blobs, bar, column, speck, 150 seeds each; two mutations
  (no clean-up; depth ignoring outside cells) each fail the tests meant for them. Simulated the overlay in Python:
  0 glyph pixels outside the subject, vivid colours over greys.
- Not verified: any Android compile or draw (`ScribbleOverArtwork`, `ScribbleView` typeface, `MainActivity`
  wiring), `sans-serif-thin` on a real device, recolour cost on a phone (per glyph pixel, 32 steps).
- Known limits: the thin face is not the face the glyph pool was measured in (DejaVu Bold); a one-cell-wide
  subject holds the glyph centre and a 0.3-cell footprint only.

# Close-ups: distance 4 (20 crops, not 49)

- Request: lower the default for the zoom crops; "change the distance to 4".
- Done: `CloseUpFeatures.DISTANCE` is 4 (its own number, no longer `AnticipationSettings.DEFAULT_DISTANCE`, so the
  anticipated half-spheres are untouched): zoom 4 (4 x 4 = 16 crops) and zoom 2 (2 x 2 = 4), 20 crops on a measured
  wall, down from 49 (zoom 6: 36, zoom 3: 9, zoom 2: 4); about 2.5x fewer SuperPoint inferences.
- Consequence to know: `NON_METRIC_MAX_ZOOM` (3) is unchanged, so a wall without a metric capture distance now
  gets only the zoom-2 quick set (4 crops), where it used to get zoom 3 as well (13). Raising that cap to 4 would give
  such a wall all 20.
- `perViewBudget` shares the same extra features over fewer crops: about 75 per crop at 20 (was 30 at 49).
- Verified on the JVM (real `CloseUpFeatures.kt` + `CloseUpFeaturesTest.kt`, stubbed `Bitmap`/`HalfSphere`): 11 tests;
  restoring distance 6 fails 4 of them. Not verified: Android build, any timing on a device.

# SuperPoint relocalization: its own Lowe ratio

- Finding (host, synthetic wall, 48 live frames per scenario, close-ups on): at the shared ratio 0.75 SuperPoint
  localised 23 of 48 in normal light, 0 of 48 with a dark live frame and a bright capture, 1 of 24 at 45 deg tilt;
  at 0.90 it localised 47, 23 and 23 (ORB at 0.75: 48, 38, 8). Accepted-but-wrong poses: 0 for SuperPoint at 0.90
  (ORB at 0.75: 3-4 in dim and dark). Queries of a different wall were never accepted by either.
- Done: `MobileGS::kRelocLoweRatioSuperPoint = 0.9f` and `relocLoweRatioFor(descs)` (float descriptors = SuperPoint);
  the wall, paint and map reloc matches use it. The map-association match and the pre-Phase-4 corroboration
  match keep `kRelocLoweRatio`. `CorroborationTranslitTest` pins it.
- Verified: see the review note below. Not verified: any device run; PnP/`PoseFusion` gates against false locks at
  the looser ratio; repetitive walls (brick, tile), where a high ratio admits more false matches.
- Consequence: `kCorrobLoweRatio` (0.85) is now tighter than the SuperPoint reloc ratio, so "corroboration is looser than
  reloc" holds for ORB only (see `docs/research/PARAMETERS.md`).
- Review: native host tests (real `MobileGS.cpp`/`MobileGS.h` against OpenCV 4.6 + GoogleTest, `tools/run_native_host_tests.sh`):
  98 pass, so the change compiles and the ORB reloc paths are unchanged. `CorroborationTranslitTest`: 10 pass; reverting
  the map call site to `kRelocLoweRatio` fails the new test. No native test drives SuperPoint (float) descriptors
  through a reloc, so the 0.9 path itself is covered by the source pin and the host measurement only.

# Close-ups: pre-build the key crops, build the rest on demand (plan, not started)

Measured (host, synthetic): SuperPoint (ratio 0.9) localises as well from "zoom-2 quick set + the zoom-4 crops the frame overlaps" as from the full 20-crop grid (a zoom-4 frame overlaps 3.2 of 16 on average); the quick set alone gets 0 of 16 at zoom 4.

## Design
- Pre-build (today's order): quick set (4 zoom-2 crops), then the densest zoom-4 crops (`prioritized`) until the 45 s `FineBudget`.
- Today the crops the clock cuts are dropped. Instead `CloseUpFeatures.detect` returns them (`deferred: List<View>`).
- On demand: when a relocalization result gives the camera pose, project the frame's corners onto the photo, pick deferred views overlapping >= 5% of the footprint, build one at a time in the background, append, persist.

## Findings that shape it (code survey; nothing run)
- No append API. `restoreWallDoodleMetric` extension path (MobileGS.cpp `extensionOfSame`): resend old rows unchanged and in order, then new rows, same anchor and intrinsics -> pose and generation survive. Call it directly, not `ingestSingle` (its `carryDoodleFrameState` can re-carry marks with an identity pose).
- The extended doodle must be written to `liveDoodle`, `loadedDoodle` and `project.doodle` (or `sphereSlamFingerprint`) together via `updateProject`, or a design-move re-push (`growthOfSame`) demotes the new rows to evictable "grown" rows and a reload replaces them.
- Native `mWallLastSeen` is resized, not reordered, on extension: grown-row eviction order skews. Fix with a reorder in `restoreWallDoodleMetric`, or accept.
- The SuperPoint model lock is shared with live relocalization: on-demand inference contends with it. Build one crop at a time, only while tracking is stable.
- Photo: not held after build. Standalone: `sphereSlamReferenceUri` (already decoded in `SphereSlamStandaloneOverlay`). ARCore: `arCoreCaptureImageUri`; the wall plane is not saved (refit from `points3d`).
- No code projects the live frame onto the photo: new, pure and JVM-testable (corners -> photo rect, `CloseUpFeatures.View` overlap).

## Steps
1. [x] `detect` reports deferred views (`onDeferred`); behaviour otherwise unchanged (JVM tests).
2. [x] Pure `AimedCloseUps.select(footprint, deferred)` + 6 tests. `detect`'s `onDeferred` checked ad hoc in the JVM harness with a stub Bitmap and a fake clock (not a repo test: no Bitmap off-device); callers do not use either yet.
3. [ ] Standalone flow: background builder (loads reference image, `detectSuperPoint`, `mapBack`, merge, `restoreWallDoodleMetric` extension, project update); trigger from `fuseWithReloc` pose.
   Triage 2026-12-30: needs a decision. Crops are only deferred when the 45 s clock cuts them, rare since the grid went to 20.
4. [x] Native: reorder `mWallLastSeen` on extension; host test.
   Triage 2026-12-30: fixed; `MobileGSDoodleState.AStagedExtensionKeepsEachGrownRowsSighting` (not run here).
5. [ ] ARCore flow after 1-4 hold on a device.
   Triage 2026-12-30: needs a device.

## Model speed (measured on host, not on a phone)
- ONNX Runtime fp32 is 1.7x faster than OpenCV DNN (436 vs 729 ms, 1 thread, 640x480); int8 1.2x more on a VNNI Xeon and slower at 4 threads; fp16 no speed change on x86 but lossless and half the size. int8 vs fp32: keypoint repeatability 0.93, descriptor cosine 0.99, localisation within 2 of 48.
- Open: time `superpoint.fp16.onnx` / `superpoint.int8.onnx` on the phone before any runtime change. Files: scratchpad `qm/`.
- Built: Settings > Developer > "SuperPoint speed test" (`SuperPointBench`) loads fp32/fp16/int8 on ORT CPU, XNNPACK, NNAPI. Android code, never compiled here. Compare its fp32 CPU line with the app's existing SuperPoint timing to see the runtime gain.
- Step 3a done: `PhotoFootprint` (pure): camera_from_doodle + pinhole -> wall corners -> photo pixels, the footprint `AimedCloseUps.select` takes. The inverse of the library's `referencePixelToWall` was read from SphereSLAM's source and tested against the real library code in a JVM harness (6 tests). Still to do: project field for deferred crops, the background builder, the analyzer hook, native `mWallLastSeen` reorder.


# Device session 2026-12-07: painting-session audit (16 screenshots)

Source: one real painting session (5:00-5:32) on a wall, AR mode. Findings are from screenshots plus
reading source; nothing here was measured on a device, and the container has no Android SDK.

## Ranking (most to least damaging to a painter)

1. [x] Tracking-loss handling. Frames 14-15: overlay quad has identical screen coordinates while the
       camera moved (stale, screen-locked); "Looking for your Doodle" + "You're facing it" while an
       off-screen arrow says "BEHIND" (frame 16); Recapture only after 20 s (`RECAPTURE_AFTER_MS`);
       no low-light diagnosis (frames 9, 14, 15 are mostly black).
   Triage 2026-12-30: dead reckoning turns the overlay while tracking is lost; low-light pill exists; the Doodle arrow is now hidden while lost, so it cannot argue with the search card. The 20 s recapture was ruled not an issue.
2. [x] Overlay hides the work. Opaque, hard-edged, hazed sheet (frames 1-13); real paint under it looks
       faded; full-brightness overlay before the surface is learned (frame 1).
   Triage 2026-12-30: needs a decision. Paint has drag opacity, edge curtain and the Eye button; whether to start below full opacity on lock is a design choice.
   2026-12-30, owner: the issue was the lock/freeze naming and the extra Freeze button, not opacity; both done in #2248.
3. [x] "% PAINTED" is not paint. `paintingProgress` is realized-descriptor coverage
       (MobileGS `tryUpdateDoodle`), read 0 -> 4 % over 25 min on a mostly painted figure.
   Triage 2026-12-30: progress is now the painted-area grid (paper excluded, `fill` pass, un-counts), see the correction below. Device gap tracked separately.
4. [ ] Overlay pose jitter (frames 4-6: roll/shear changes of ~10 deg in seconds).
   Triage 2026-12-30: needs a device.
5. [x] Align flow: ambiguous "first edge of the surface", no cancel, overlay moves while tapping,
       bare marker (frames 8-10).
   Triage 2026-12-30: obsolete: the two-tap surface flow was replaced by Outline, and Align is one tap (`applyArFit`), undoable.
6. [x] Scan pill: stage/step counters disagree (3 -> 8 jump), no instruction, pills collide (1-3).
   Triage 2026-12-30: ruled not an issue by the user; the HUD is one stacked column (`MainActivity`).
7. [x] Undo count moves with no user edit (6 -> . -> 16 -> 20 -> 11).
   Triage 2026-12-30: fixed: a gesture or slider that changes nothing no longer leaves an undo step (`EditHistory.dropIfUnchanged`).
8. [x] Layout collisions: progress pill over the redo button (4-10), clipped "DESIGN" label.
   Triage 2026-12-30: 8a removed the second pill; the DESIGN label was ruled not an issue and the rail is gone.
9. [x] Rail state: magenta/cyan outlines unexplained, PROJECT has no expanded state, scroll hidden,
       controls vanish in frames 11-15 with no cue.
   Triage 2026-12-30: obsolete: the rail was removed (#2145).
10. [x] Microtype (~9 px dial labels, undo count, "DOODLE/BEHIND"), unlabeled distance chip.
   Triage 2026-12-30: rail dials are gone; arrow labels now use the theme label sizes and are translated; the distance chip shows its unit.

## Working notes

- 8 first (smallest, safest, JVM-checkable): `PaintingProgressIndicator` is `BottomEnd` +16 dp and the
  Adjustments panel's `UndoRedoRow` fills the width, so the pill sits on redo.
- [x] 8a. Two pills showed the same `paintingProgress`: the TopEnd "n% painted" `RelocStatusBadge` and a
      "PROGRESS n%" bar at BottomEnd on top of redo. Removed the bar (`PaintingProgressIndicator`); the badge is
      the one readout. Guard: `ProgressPillPlacementSourceTest`. Verified only by an equivalent Python string
      check; Gradle cannot run here (no Android SDK). Trade: while the doodle search card replaces the badge
      (tracking lost) no percent is shown. `hud_progress` strings are now unused.
- [x] 8b. "DESIGN" label clipped on the left: needs the rail font/inset source (AzNavRail library); not touched.
  Triage 2026-12-30: obsolete: ruled not an issue, and the rail is gone.

## Device session 2026-12-07 — correction (supersedes the ranking above)

Not issues (user): Measure, the DESIGN label, the stage/step pill, the 20 s recapture offer. Done: duplicate
progress pill removed; low-light warning pill added (`LowLightWarningPolicy`).

The real problem: progress read 4% on a painted figure. Host repro
(`MobileGSTeleological.ASoftDesignPaintedInBlackSprayRegistersAsProgress`, run `tools/run_native_host_tests.sh`):
- Feature test: 2 of 13 matched. Soft gradients and flat black give no corners.
- Filter passes: sketch, mosaic, invert, warm-luma find 0 target rows on a soft design; the rest see ~0-8.
- Cell (colour) pass sees most of the paint, but progress was measured over the whole design incl. pale fog.
- [x] Paper cells (design as light as bare wall) excluded from the measure. Progress 9.5% -> 24% in the repro.
- [x] Direct per-cell `fill` pass (id 12) against the design's 4-tone posterize, independent of keypoints; progress is live
      (un-counts when paint goes). Repro: sim 9.5% -> 44%, back to 7% when the paint is removed.
- [x] More filters on the design side: hard-edged colour layers (8-bit palette), saturation/contrast boosts.
  Triage 2026-12-30: done below: `color8`, `saturation`, `contrast` (`DesignFilters`).
- [ ] Device cut still unexplained: sim reads ~75% of painted area, device read far less. Needs the corroboration
      counts (predicted/matched, margin result) surfaced in the overlay.
  Triage 2026-12-30: needs a device reading of the Corrob row (already on the diagnostics overlay).

## Pocket / persistence follow-ups (2026-12-07)

- [x] SphereSLAM 0.28.0: `submitFrame(…, earthFromCamera)` ranks anticipated views by the compass while lost;
      GraffitiXR passes the raw-sensor-buffer attitude (`DeviceCameraRotation.cameraFromDevice(sensorOrientation)`).
- [x] (b) Earth-frame record saved with the project (`doodleEarthFrame`, 12 floats) and seeded on load;
      `MobileGS::getEarthFrame/setEarthFrame` (refuses non-rotations); `EarthFrameRecord.worthSaving`.
      Guards: `MobileGSEarthFrame.RoundTripsAndRefusesCorruptRecords`, `EarthFrameRecordTest`.
- [x] (c) Map growth from frames that did not lock, when known marks in view vouch for the standing pose
      (`poseAgreesWithCorrespondences`; `MobileGSMapGrowth.*`). Only the agreement test is pinned; the growth
      itself rides the existing `growMapFromReloc`. `MobileGSMapGrowth.AFrameGrowsTheMapOnlyWhereKnownMarksAreInView`
      pins growth end to end (marks in view extend the map, none do not); a synthetic wall cannot make marks that
      match yet fail to lock, so the pose-only path stays covered by the predicate. Unproven on a device: watch `mapGrowthsFromPose()`.
- [x] Display rotation between last tracked frame and return: a pure roll, already correct; pinned by
      `LostTrackingDeadReckoningTest.aDisplayRotationWithoutMovingThePhoneKeepsWhatIsAheadAhead`.
- [ ] Overlay jump when ARCore regains tracking after KPM-corrected dead reckoning: no evidence it happens, and a
      blend would touch the fused/mapping views the fusion reads. Needs a device log of the first tracked frame.
  Triage 2026-12-30: needs a device log.
- [ ] Progress residual (sim ~7%, device cut 4%): the Corrob row (matched/predicted, gate, radius) is already on the diagnostics overlay; needs a device reading.
  Triage 2026-12-30: needs a device reading.
- [x] More design-side filters: `color8`, `saturation`, `contrast` (ids 9-11, appended; `DesignFilters.*` tests). Pass ids for `change`/`fill` moved to 14/15.

## Surface outline (2026-12-07) — replaces Measure

Decided with Az: crosshair at screen centre, tap to drop a vertex (room-area-tool style); closing the shape
makes corners movable; optional; first use is the feature mask + progress area; Measure goes away (edge lengths
come from the outline).

Vertices are points on the wall plane (the overlay base frame, z = 0) in that frame's local x/y, taken with the
existing `WallMeasure` ray/plane code, stored relative to the unfused anchor like Measure's points.

- [x] 1. Pure geometry + tests (`anchor/SurfaceOutline.kt`): polygon validity (≥3 vertices, simple/non-self-
      intersecting, area bounds), point-in-polygon, edge lengths, area, nearest-vertex pick (for grab/delete).
- [x] 2. Persistence (field, merge, op, protocol v9, policy, supersession; emitting the op comes with the UI in step 3): `GraffitiProject.surfaceOutline` (list of x,y floats in the design base frame, empty = none),
      `ProjectManager` merge (keep existing when incoming is empty), co-op `Op.SurfaceOutline` (protocol bump) like
      `Op.WallWidth`; round-trip tests.
- [x] 3a. (done, additive) `OutlineEditor` state machine, `SurfaceOutlinePersistence`, `OutlineProjection`
      (corners → screen), renderer `setOutlineOverlay`/`onOutlineScreen`, `OutlineUi`, ArViewModel session
      (`startOutline`/`onOutlineShutter`/undo/clear/remove/`saveOutline`/`deleteOutline`/`cancelOutline`, emits
      `Op.SurfaceOutline`). Measure untouched.
  Triage 2026-12-30: built and wired; `MainActivity` calls `undoOutline`/`clearOutline`/`removeOutlineCorner`.
- [x] 3b. (done) Replace Measure in the UI: capture button = `ShutterButton` from the doodle capture (made public),
      rail id `mode.ar.outline`, panel with edge lengths/area, remove `MeasurePanel`/`MeasureUi`/VM measure flow.
- [x] 3. (spec) UI: crosshair + "Outline" rail item replacing Measure (same availability gate: ARCore, anchor, real
      vertical plane). Tap adds a vertex; tap near the first vertex closes; after closing, tap a corner to grab
      (crosshair carries it, next tap drops), long-press/Delete removes; Undo last vertex; Clear; edge lengths shown
      in Settings units. `MeasureUi`/`WallMeasure` two-tap flow and `wallWidthMeters` read paths removed or derived
      from the outline's longest edge (keep the saved field readable for old projects).
  Triage 2026-12-30: done by 3b: Outline replaced Measure (`MeasurePanel`/`MeasureUi` are gone).
- [x] 4. Native mask: `MobileGS::setSurfaceOutline(xyz, n)` (doodle-frame vertices; Newell plane, 5 cm margin,
      15 cm plane slack). While set, the persistent map drops existing and refuses new features that lie ON the wall
      plane outside the shape; off-plane surroundings are untouched; none/clear = today's behaviour. Renderer re-sends
      the project's outline every 120 frames while the wall frame is trustworthy (`OutlineProjection.toFrameXyz`).
      Host tests: refusals, prune/keep, clear, growth stays inside. NOT masked (deliberately): the Doodle's own marks
      (`generateDoodle`, `mWallKeypoints3D`) and corroboration sets - they are the artwork, not discovered features.
      Known residual: overlay-base vs anchor rotation (see ArRenderer footprint note) is covered by the margin only.
- [x] 5. Progress area: design cells whose centre is on the wall outside the outline are excluded from judging and
      from the progress denominator, like paper (`updatePaintGrid`). Test: outline round the figure raises progress,
      outline round bare wall gives 0. With every cell excluded the last value stands (total == 0 publishes nothing).
- [x] 6a. Overlay clip to the outline: fragment-shader even-odd test (`OutlineClip`, `OverlayRenderer.setClip`); no outline or <3 / >64 corners draws unclipped.
- [~] 6b. Corner homography + one real edge length: pure geometry done (`OutlineRectify`: rectified size, 4-corner homography, scale from one edge; 5 tests). NOT wired: no rectified-view consumer exists, and applying a real length to the world (not just the outline) needs a decision (persisted scale field vs rescaling the map).
- [x] 7. Docs: FEATURE_REFERENCE (Measure section → Outline), ARCHITECTURE (op, v9), TELEOLOGICAL_SLAM (mask).

Requirement (Az): a project needs a doodle, an outline, or both; neither alone is optional. Gate fingerprint
creation / "ready to paint" on `doodle != null || surfaceOutline.size >= 3`, with a clear prompt when neither exists.
DONE: `hasTrackingTarget` (MainActivity) hides the "not locked" overlay when either exists; test `HasTrackingTargetTest`.

- [x] 8a. (native, host-tested; device unproven) PRIMARY (Az): position is CALCULATED, not integrated. Attitude (compass/gyro/gravity, earth-frame record)
      fixes rotation; each outline corner/edge seen at a pixel is a world ray; >=2 corners give camera position by
      linear least squares (1 corner + the wall plane also constrains it). Find each corner by searching a small
      window around its sensor-predicted pixel. Cross-check with quad PnP when all corners are in frame. Fallback
      when the outline is out of frame: wall-feature matching as today. Device report: lock rate in-frame vs not.
      DONE: `MobileGS::positionFromRays` (linear LS), `snapToCorner`, `refinePriorFromOutline` (>=2 corners, RMS<=10 cm, shift<=15 m,
      quad-PnP cross-check at >=4 corners); wired in `runRelocPass` over the sensor prior; diagnostics `sensorPrior == 2`
      ("compass + outline"). Not covered by a test: the `runRelocPass` wiring itself. STILL NEEDED: a device run to read
      lock rate with the outline in frame vs out, and how often the nearest-corner snap lands on the wrong corner.
- [x] 8. (done, device unproven) Pocket reloc from the outline: corners are metric points on the wall plane (ARCore plane hit), so with the
      earth-frame record (compass/gyro attitude) and the last lock's camera centre the sensor prior can project the
      outline into the live view, giving (a) a much tighter anticipated-view window for SphereSLAM, (b) a wall-extent
      constraint on the PnP/plane solve, (c) depth from the known plane + corner geometry (triangulation across the
      taps) to seed scale. Caveat to verify on a device: a corner is a geometric landmark, not a descriptor, so it
      narrows and validates the guess (and can be refined by edge/corner detection near the projected corner) but does
      not replace feature matching for the final lock.
      DONE: (a) 8a's tighter prior only reached the native map gate, so the SphereSLAM search is now also narrowed
      by the wall distance the corners give (`OutlineViewWindow`, `AnticipationFeeder.setStandoffMeters`).
      (b) `wallFrontNormal`/`wallPoseVerdict` in `runRelocPass`: behind-the-wall or sliver poses are penalised in
      IPPE selection and refused (`WALL_INCONSISTENT`), yielding after 8 in a row. (c) `seededScalePass`: one more
      matching pass at the scale the wall distance predicts. Host tests cover the pure functions and the Kotlin
      window; the `runRelocPass` and renderer wiring are untested. STILL NEEDED: a device run.

Open: standalone SphereSLAM has no wall plane, so the outline is ARCore-only until it can use the page plane.

# Audit remediation (2026-12-25)

Fix every audit finding, each with a regression test where testable. Three agents at a time, disjoint file ownership.

- [x] Wave 1: native engine + JNI; collab; core common/data/domain
- [x] Wave 2: AR view model; AR rendering/anchoring; editor/dashboard/design
- [x] Wave 3: app; build/scripts/docs; cross-module leftovers
- [x] Unit tests, native host tests, release compile
- [x] Owner actions and decisions listed in the PR

## Review

All audit findings addressed except the owner decisions in the PR. `testDebugUnitTest`, `:app:assembleRelease` and the native host tests pass. Nothing run on a device.

# Shared camera: settle auto exposure before ARCore (2026-12-27)
- [x] `SharedCameraHost`: open camera, AE on, wait for convergence, then resume ARCore
- [x] Off when dual-lens depth is on, in camera safe mode, or after a failure (plain ARCore)
- [x] Release on pause and teardown; policy test; docs
- [ ] Device check: exposure, torch, focus, fps change, background/return
  Triage 2026-12-30: needs a device.

# Stencil layer selector (2026-12-27)
- [x] Square swatch row (All + numbered layers), view-only isolation, tests, docs, 15 locales
- [ ] Device check: row placement against rail/readout, scrolling, co-op guest sees all layers
  Triage 2026-12-30: needs a device.

# Full audit (2026-12-28)
- [x] Wave 1: Glee on AR paths; Glee on teleological SLAM; research on AR projection apps
- [x] Wave 2: Glee on artist needs vs promises; Glee on editor/data/co-op; Glee on security/release/tests/docs
- [x] Verify the severe findings myself
- [x] Report; no fixes until asked
- [ ] Side-by-side with other AR apps: waiting on screen recordings
  Triage 2026-12-30: needs the owner's screen recordings.

Review: report and six audits delivered in chat, not committed. No code changed.

# ARCore image tracking fed by the teleological SLAM (2026-12-28, approved)

The engine keeps no changing image: the map is 3D points + descriptors (Doodle, grown rows, paint marks),
corroboration counts and the paint grid. So the target is composed from pixels:

- Base: the capture photo, flattened onto the wall plane (doodle frame), known physical width.
- Update: only the paint-grid cells that read painted take pixels from the live frame, warped by the
  SLAM's own PnP pose, and only on a lock that passes `growTrusted`. Never register from ARCore's image
  pose (feedback loop, drift). Unpainted cells, hands and ladders never overwrite the base.
- Capture-camera doodle frame only (not the standalone page frame).

- [x] Native target composer + host tests
- [x] Engine state, revision number, JNI export
- [x] ARCore Augmented Images database (original + latest), built off the GL thread; low quality keeps the old one
- [x] Image pose into PoseFusion as a second source; SLAM relocalizes when the image is lost
- [ ] Device measurement: time to lock, hiccup on database swap
  Triage 2026-12-30: needs a device.

# Fix every 2026-12-28 audit finding (2026-12-29)

Max 3 agents. Each works in its own worktree; merged, built and tested here before a PR.

- [~] Wave 1: editor, data, Link
  - [x] Main audit implementation: PR #2220 (12 findings fixed, 3 partly addressed).
  - [x] Follow-up Link tracking and synchronization: PRs #2225, #2231 and #2235.
  - [x] Additional project-path and inbound-queue hardening: PR #2236.
  - [~] Original audit follow-up (#2220):
    - [x] 12, fragile sessions: the host keeps listening on the same token (`HostSession.waitForGuest`, `HostReconnectTest`). A guest still gives up after the reconnect window; no foreground service exists, and whether a pocketed phone drops is unmeasured.
    - [~] 13, imports reduced to 2048 px: the artist is now told; the original is still not kept (product decision).
    - [~] 15, stencil row: docs and AR export are closed; the row is still hidden while frozen (product decision).
    - [ ] The original audit report is not present in the repository, so exact wording-to-number mapping remains unverified.
  - [x] PixelCheck is integrated into `MobileGS::runRelocPass`; it compares the solved pose against unpainted capture pixels and feeds corroboration confidence independently of descriptors.
  - [~] Distortion-head training now uses the same MIT rpautrat backbone/checkpoint as the shipped detector (PR #2241); no replacement head is trained or device-validated yet.
  - [ ] SharedCameraHost lifecycle still requires a physical-phone test; JVM gating tests are not evidence that camera ownership is safe.
  - [x] Bound editor-side `heldOps` and `heldGuestEdits`: PR #2240 coalesces superseded held operations and preserves guest-edit persistence; at most one of each supersedable kind is held.
- [~] Wave 1: security, privacy, release, docs, tests
  - [x] Security, Cloud Anchor consent, release dependency and documentation fixes: PR #2220.
  - [x] Privacy policy and one-day Cloud Anchor retention updates: PRs #2233 and #2234.
  - [~] After workflows PR #416 merged, rerun APK/AAB on current main. The first release test gate ran 909 tests and exposed one stale source-pinning assertion (PR #2244); the target release wrappers still use the retired gateway proxy (PR #2245), and the Pruna evaluation APK install used the nonexistent `platforms;android-37` package (PR #2243). Close #2196/#2082 only after clean builds and tests actually execute.
   2026-12-30: the bot issues #2196 and #2082 are closed.
- [~] Wave 2: AR paths
  - [x] SLAM-fed image tracking and AR lifecycle fixes: PRs #2219, #2220 and #2228.
  - [ ] Device validation: shared-camera lifecycle and image-database swaps.
   Triage 2026-12-30: needs a device.
- [~] Wave 2: teleological SLAM
  - [x] Trusted pixel-consistent learning and map/paint observation fixes: PR #2227.
  - [ ] Device validation of relocalization and paint-progress behavior.
   Triage 2026-12-30: needs a device.
- [~] Wave 3: artist needs and broken promises in the UI
  - [x] Main artist-promise/UI audit fixes: PR #2221 and follow-ups #2223–#2226, #2235.
  - [x] Resolve remaining product decisions recorded in the audit.
   Triage 2026-12-30: the three named ones are decided: stencil row stays hidden while frozen (Volume Down cycles layers), originals are kept (#2246), pocketed Link is paused.
- [x] Needs the owner: rotate credentials found in git history; gate releases on tests (central workflows repo).
  Triage 2026-12-30: owner says the keystore/passwords were handled and the old APK token is dead; release builds already run unit tests and fail on them.

## Coaching animations

- [x] Line drawing of the phone only, in motion (MotionCoach.kt); triggers, tests, docs.
- [ ] Look at it on a phone.
  Triage 2026-12-30: needs a phone.


# PrunaSuperPoint evaluation

- [x] Pin PrunaAI/P-SuperPoint source revision and the `16_16_24_32_64.ckpt` checkpoint.
- [x] Export a debug-only 640×480 ONNX model with the dense 65-channel detector and 256-channel descriptor outputs expected by the native detector.
- [x] Add the model to the developer ONNX Runtime benchmark (CPU, XNNPACK, NNAPI).
- [x] Load Pruna through the real native detector in debug builds, with baseline fallback; release builds remain unchanged.
- [x] Generate and validate the ONNX asset in GitHub Actions.
- [ ] Measure fp32 vs Pruna latency on the target Android device.
  Triage 2026-12-30: needs the target phone.
- [ ] Compare Doodle feature yield, descriptor repeatability, relocalization and false-lock rates on the same real captures before considering a production switch.

# Distortion-head license-safe retraining

- [x] Replace the training backbone with the exact MIT rpautrat SuperPoint v6 implementation/checkpoint used by the shipped app; pin source commit and checkpoint SHA-256.
- [x] Remove the legacy arbitrary `--weights` override so Magic Leap's non-commercial checkpoint cannot be selected accidentally.
- [x] Update the Kaggle notebook generator and checked-in notebook to use the same pinned MIT backbone.
- [x] Add a GitHub CPU smoke workflow that trains one batch, exports the head, and requires OpenCV DNN/PyTorch output parity.
- [x] Validate all checked-in Kaggle code cells compile and reject legacy-weight/public-upload references in CI.
- [x] Confirm the GitHub CPU smoke workflow passes.
- [ ] Run a GPU training/validation pass; inspect corner error, pose MAE and matchability AUC.
- [ ] Export the trained head and compare PyTorch vs ONNX/OpenCV outputs.
- [ ] Only after validation, review the forbidden-asset gate and wire the model into device evaluation. Keep the release model unchanged until device results justify it.
  Triage 2026-12-30: needs real captures on a device.

## Paused at the owner's request

- [ ] Link with the phone pocketed: needs a foreground service and a Play Console declaration. The owner intends to add the declaration later; do not start until asked.
  Triage 2026-12-30: paused by the owner; not started.

# Release test failure: guest-frame ratio assertion

- [x] Confirm the fifth `relocLoweRatioFor` call is correct: `observeGuestFrame` matches guest camera descriptors against the shared wall map and must use the descriptor-specific ratio.
- [x] Update the source-pinned test to assert the guest-frame callsite instead of expecting only four uses.
- [x] Re-run the release test gate on GitHub after merging the test correction.
  Triage 2026-12-30: central release runs succeeded on e2044de8, which holds the correction (runs 52840101664, 52840113231).

# Audit cleanup follow-up

- [x] Remove unreferenced `MainViewModel.confirmTapCapture`, `ArViewModel.setVisualizationHidden`, and `ImageUtils.rotateBitmap`; remove the now-unused Matrix import.
- [x] Correct `docs/AUDIT.md`: `saveBitmapToCache` and `resizeBitmapForArCore` are not present in the current tree; retain the live native diagnostics and the SmartGlass provider registration extension point pending explicit product decisions.
- [x] Close the stage-timing sentinel follow-up: HUD formatting and CSV handling already preserve the not-measured contract.
- [x] GitHub CI verification for this cleanup PR.
  Triage 2026-12-30: e2044de8, after e41bc190, built green (runs 52840101664, 52840113231).

# Central APK/AAB workflow hand-off

- [x] Replace the legacy gateway-dispatch proxies with inert trackers for APK and AAB, preserving the registered push and manual-dispatch inputs.
- [ ] Verify the repository webhook starts the central APK/AAB workflows and the target commit receives terminal status/check results.

# Android 17 API 37 CI package resolution

- [x] Replace the nonexistent `platforms;android-37` SDK package with the published `platforms;android-37.0` ID and assert the platform directory exists.
- [x] Use JDK 21; the first build passed SDK installation, ONNX export, and `:app:assembleDebug` (`BUILD SUCCESSFUL` in 4m34s).
- [x] Match artifact upload to the app's custom `GraffitiXR-debug-*.apk` filename and assert the file exists before upload; the previous upload path incorrectly expected `app-debug.apk`.
- [x] Re-run the PrunaSuperPoint evaluation APK workflow (run `52842126207`): ONNX export, Android debug build, APK verification, and artifact upload all succeeded.
- [ ] Verify the `ci-report` OIDC step on run `52844493635` and confirm central sync registers this workflow as target-local CI.
- [ ] Confirm current-main APK/AAB test and release workflows complete successfully.
  Triage 2026-12-30: the recorded green runs were manual dispatches; no push-triggered run after 232d20cc is recorded yet.

# Relocalization: more pose hypotheses (owner approved, added beside the existing solve)

- [x] Run `SOLVEPNP_AP3P` (4-point samples) beside the default solve, live and Link guest paths; more explained correspondences wins.
- [x] Gravity-aware two-point solver (`include/GravityPnP.h`) competing on the live path; host tests in `GravityPnPTest.cpp`.
- [ ] Compile and run: nothing was built or run when this was written (release build on GitHub; `tools/run_native_host_tests.sh` by hand).
- [ ] Device check: in `ARDIAG pnp:` lines, gravity should explain a similar or larger count than the default. A count that is always near zero means a frame convention is wrong.

# Ease anchor corrections into the drawn overlay

- [x] `CorrectionEaser`: time-based ease (about 250 ms), 3 mm / 0.2 degree deadband, snaps on real relocks; unit tests.
- [x] Consensus membership changes reported as a backbone step (`AnchorOrchestrator.takeMembershipStep`) and eased.
- [x] Wired into the artwork and CV-preview draws only; everything else keeps the true pose.
- [ ] CI: compile and unit tests (nothing was built or run when this was written).
- [ ] On device: check that fixes glide, nothing swims at rest, and a relock still snaps.

# Relocalization GPU work (owner asked: off the busy CPU, one batch)

- [x] Confirm the OpenCV SDK has no OpenCL; use GLES 3.1 compute on the reloc thread's own EGL context.
- [x] All of a pass's knnMatch jobs (wall, paint, map; every scale / rectified / turned pass) in one submission, results identical to BFMatcher.
- [x] Upright-solver hypotheses and scoring on the GPU, overlapping the CPU's default and AP3P solves.
- [x] Host tests for the pure parts (`GpuRelocTest.cpp`).
- [ ] Compile and run: nothing was built or run when this was written, including the shaders.
- [ ] Device check: `ARDIAG gpu: ready`, then compare `ARDIAG match:` / `ARDIAG pnp:` ms with `debug.graffitixr.gpu` 0 and unset, and watch renderer frame time.
- [x] Rectify / turn warps (with the pass's scaled resizes) in one GPU round; SuperPoint softmax, NMS and descriptor sampling chained into matching.
- [ ] Compile and run the warp and SuperPoint shaders and their host tests: none of it has been built.
- [ ] Device check: `ARDIAG gpu: ready ... warp=1 superpoint=1`, then compare `ARDIAG warp:` / `ARDIAG match: post=` ms with `debug.graffitixr.gpu` 0 and unset. The descriptor map upload (~5 MB per image) and the warp readback may cost more than they save; turn off whichever does.
- [ ] Option: own 4-point minimal solver in the hypothesis kernel (beside OpenCV's AP3P, not replacing it).
- [ ] Option: one matching-to-scoring chain (needs correspondence assembly ported to a shader; float instead of double projection).
- [ ] Option: SphereSLAM takes an injectable knn matcher so its BFMatcher calls can use the same GPU code.


## SphereSLAM 0.29.1 dependency verification (2026-12-31)

- [x] Resolve the app runtime graph with Gradle `--write-verification-metadata sha256` on JDK 21; dependency verification remained enabled.
- [x] Record all six SphereSLAM 0.29.1 modules and their AAR/module SHA-256 values in `gradle/verification-metadata.xml`.
- [x] Confirm the six 0.29.1 AAR hashes match the corresponding 0.29.0 binaries; the version-specific Gradle module metadata hashes differ.
- [x] Verify `:app:checkDebugAarMetadata` and `:app:testDebugUnitTest` on GitHub Actions with the committed metadata; both passed on JDK 21.


## Distortion-head smoke trigger maintenance (2026-12-31)

- [x] Retarget the smoke tracker from deleted `distortion/pruna-backbone` to maintained `main`; matching central registry/profile update is in [workflows PR #418](https://github.com/HereLiesAz/workflows/pull/418).
- [x] Merge the main-branch tracker after central PR #418; the routed smoke reached `Prepare` but failed because the PyTorch CPU index no longer serves `torch==2.8.0`.
- [x] Refresh the tracker digest to the new registered source in [workflows PR #420](https://github.com/HereLiesAz/workflows/pull/420).
- [x] Merge the smoke/release-trigger tracker update PR #2268 after central PR #420.
- [x] Rerun #52930715281 reached `Prepare`; the source snapshot used `torch==2.9.1+cpu`, but the effective semantic profile still overrode it with `torch==2.8.0`.
- [x] Document the current CI CPU wheel pin in `scripts/distortion_head/README.md`.
- [ ] After central PR #422 fixes the effective profile command, trigger the smoke again and verify the ONNX artifact upload.

- [x] Restrict Play/APK release tracker push filters to app and Gradle source paths so smoke-workflow tracker changes do not trigger another app release.


## Distortion-head CPU smoke checkpoint (2026-12-31)

- [x] Point the central smoke source digest at the workflow that exports `head_last.pth` for the one-batch validation/export smoke.
- [x] Document why `head_best.pth` is not guaranteed for a tiny single-class validation sample; full training still uses best-checkpoint selection.
- [x] Update the target tracker to re-dispatch the central smoke after the registered source switched to the guaranteed `head_last.pth` checkpoint.
- [ ] Verify the central smoke run uploads the ONNX artifact and passes OpenCV DNN parity after this tracker update merges.

# DA3 second search (2026-12-31)

- [x] Pinned download (`PinnedFile`, `Da3Model`), ONNX Runtime back in release builds, telemetry off
- [x] Pose guess (`Da3Prior`), trigger (`Da3RelocFallback`), guided native pass
- [x] Tests written for the schedule, scaling and preprocessing
- [ ] Not compiled or run. On the phone: DA3 run time and memory; camera convention of the export
      (`ARDIAG da3` / `ARDIAG pnp` log lines); whether it finds a repainted wall
- [ ] Follow-up: audit ARCore anchors and trackables in use against what ARCore offers

# Outdoor anchoring and instant placement (2026-12-31)

- [x] Geospatial + Streetscape Geometry under the Cloud Anchor consent; place saved per Doodle
- [x] Instant placement when the centre hit test finds nothing
- [ ] Not compiled or run. Outdoors: does Earth authorize (API key / OAuth client), restore error in metres
- [ ] Check: Augmented Images fed by the painted work as it progresses; Cloud Anchors for Doodle projects

# Stabilization and scene semantics (2026-12-31)

- [x] EIS where supported (not with the shared camera)
- [x] Person/vehicle/tree in front of the wall skipped by the paint grid and stroke follower
- [ ] Not compiled or run. On a phone: EIS picture and tap placement; semantic image aligns in landscape

# Permissions guide (2026-12-31)

- [x] Camera, location and Google consent walked through on first launch; reopened from Settings
- [ ] Not compiled or run

## Portrait with controls that turn in place
- [x] Lock MainActivity to portrait; touch lock returns to portrait
- [x] `UiTurn` turns chips, knobs, tray, stage switch, popups, messages, Settings, library
- [x] `UiTurnTest`
- [ ] Release build compiles it; check on a phone held sideways

## Sideways layout, square buttons, Tools menu, Stencil handoff
- [x] Icon buttons and layer swatches square
- [x] Overlay stacks share the free area; none drawn over another
- [x] Tools menu: one list, current mode's tools only
- [x] Stencil Artist: StencilPack removed; Send to GraffitiXR
- [ ] Release builds compile both; check on a phone, both ways up

## Promo code server (2027-01-01)

- [x] Worker, schema, code loader, tests, README in `server/promo-codes/`
- [x] D1 database `promo-codes` created with its schema
- [ ] Set the SERVICE_ACCOUNT secret and `wrangler deploy` (owner); tests not run
- [x] App side in both apps (hidden until `PROMO_SERVER_URL` and `PROMO_CLOUD_PROJECT` are set)
- [ ] Not compiled or run; try a claim from a Play testing track
- [ ] Declare the device ID in each app's Play Data safety form
