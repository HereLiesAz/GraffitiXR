# Edges as a tracking target: built blind, awaiting a device run

Goal: a project with saved surface edges and no Doodle relocates and builds painting the way a Doodle does.

## Today

Saved edges (`GraffitiProject.surfaceOutline`) are x/y in the overlay-base frame of the ARCore anchor of the
session they were drawn in. On reopen the anchor and its frame are new. Only a Doodle relock restores the frame
(return-visit anchor, `ArRenderer.kt` ~1849-1881). The edges are a mask and a prior on top of a Doodle lock, not a target.

Doodle-only today:

- `MobileGS.cpp` `runRelocPass` returns at the empty-features check (~936-940): the relock thread idles.
- `ArViewModel.applyProjectDoodle` (~4620-4872) restores features, paint marks, paint grid, capture photo and
  clean wall only when a Doodle fingerprint exists; otherwise `dropLoadedDoodle()` clears them.
- `pushDesignPlacement` (~4380) places the design in the Doodle frame and refuses without `captureAnchorCam`.
- `MobileGS.cpp` `updatePaintGrid` (~4347-4352) needs a relock result and a design placement, and samples through
  the PnP pose from Doodle features.

## Done (gates)

- AR entry no longer forces a Doodle capture when edges exist (`MainScreen.kt`).
- Place no longer re-arms a Doodle capture when edges exist; it names them and asks (`StageChrome.kt`).
- The search and Recapture hint shows for edges-only projects (`MainActivity.kt`).

## Built (2026-12-15, no device, not compiled here; CI compiles, the artist tests)

Design: the outline's own frame `E` (overlay base frame) stands where the Doodle frame stands. Native keeps the
corners as (x, y, 0), so every Doodle-frame consumer (return-visit anchor, PoseFusion, design placement, paint
grid) works on `E` unchanged. Maths and tests: `feature/ar/.../anchor/EdgeFrame.kt`, `EdgeFrameTest`.

1. [x] Durable edge frame. `GraffitiProject.surfaceOutlineEarthFrame` (12 floats: earth <- E rotation, camera centre
   in E; the `doodleEarthFrame` format). Captured by the renderer (`latestEdgeEarthFrame`, from the overlay base
   frame, ARCore view and compass attitude) and written with the outline by `SurfaceOutlinePersistence.save`;
   cleared with it; kept by the `ProjectManager` merge; cleared by a co-op peer's outline. Empty without a compass.
2. [~] Edges-only relock. Native `runEdgesOnlyPass` (MobileGS.cpp), entered from `runRelocPass` where it used to idle
   with `kRelocNoDoodle`, and fed frames by `relocWantsFrame` / `scheduleRelocCheck`. Hunting branch: sensor prior
   from the record, `refinePriorFromOutline`, at least 3 corners, published as a relock (corner = 10 inliers).
   Kotlin: `syncEdgesOnlyNativeState` (capture pose Q, earth frame, wall normal, outline in E) on load and on
   save/delete; the existing return-visit anchor path does the rest. NOT verified, see below.
3. [x] Placement frame. `DesignFootprint.rigidModelFrameLocal` (the design's pan/spin in E) is pushed by
   `pushEdgesPlacement`; the plane basis from the corners is E itself, so no separate Newell basis is needed on the
   Kotlin side.
4. [x] Paint-sampling pose. While the anchor is trusted the renderer sends E's world pose each 2nd frame
   (`setEdgesWorldFromFrame`); native derives camFromE per frame (`Cf * relocView * worldFromE`), stores it as the
   standing pose without bumping the result seq (fusion never sees it), sets `kRelocOk`, and calls
   `updatePaintGrid`. Stale after 1.5 s: native goes back to hunting.
5. [x] Paint persistence. `applyProjectDoodle` restores paint marks, paint grid, capture photo and clean wall for an
   edges-only project instead of dropping them, and re-registers the last design composite (the clear takes the
   registered design). Saving already worked without a Doodle.

Fusion for edges-only uses `captureAnchorCam = Q = inverse(E) * A` (`EdgeFrame.liveAnchorCam`, set once per anchor)
so a relock fix, a pose of E, becomes the anchor in the anchor's own convention (+Y = wall normal) whatever way the
anchor was created.

## Not done / uncertain

- The relock's ROTATION is the compass's: `refinePriorFromOutline` corrects position only. A few degrees of compass
  error (indoors, near steel) turns the overlay about the vertical against the wall by that much. A fix would solve
  yaw from the corner rays (or use the all-corners PnP that `refinePriorFromOutline` already computes as a check
  and discards). Not written blind.
- Gates reuse PoseFusion's (20 inliers, ratio 0.7) through the "corner = 10 inliers" weight; unmeasured. The agree-twice
  rule of the return-visit anchor is the only protection from a wrong snap to a wrong corner.
- Floors and tabletops (normal within ~18 degrees of vertical): E's up axis comes from the camera at establishment,
  so E is not reproducible; edges-only relock there is not expected to work.
- No paint marks, self-grow or corroboration without a Doodle (they need wall rows). Progress is the paint grid only.
  The capture photo's bare-wall sampling needs a capture-camera frame and is skipped; the grid falls back to
  first-unpainted-sighting colours.
- Standalone SphereSLAM: unchanged; the outline there is still not a target.
- No native host test: `MobileGSRelocTest.cpp` cases for `runEdgesOnlyPass` need a synthetic image of a quad; not written.
- `captureAnchorCam` is cleared by `dropLoadedDoodle` and set again by the sync; a path that clears it later
  (session teardown) is covered only because AR entry reloads the project.

## Device checks

1. Draw edges on a wall with no Doodle, save, then leave AR, kill the app, reopen the project in front of the wall: does the overlay land (logcat tag
   MobileGS, "edges-only fix: N corners"; ARDIAG "return-visit anchor from reloc")? How far is it from the wall
   edges, and is the error a turn about the vertical (compass) or a shift?
2. Cover the camera / walk away and back with tracking lost: does it relock (FusionState COLD_SNAP) without a Doodle?
3. Place a design, paint, leave, reopen: progress and the grid come back; the placement matches before and after.
4. A Doodle project, with and without edges: behaviour identical to before (the new code is gated on no Doodle).
5. Edges saved with the phone's compass off or unavailable: no record, relock does not run, nothing crashes.

## Open questions

- Is a durable anchor (cloud or geospatial) persisted anywhere? `AnchorOrchestrator`, `AnchorLockTracker`,
  `CoopSpatialFrameFactory` were not read. A cloud anchor would replace the compass and fix the rotation problem.
- `refinePriorFromOutline` was host-tested only; its wiring (now also in `runEdgesOnlyPass`) has not been run on a device.
