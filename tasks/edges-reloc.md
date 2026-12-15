# Edges as a tracking target: spec (awaiting approval)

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

## To design (needs a device to verify)

1. Durable edge frame: persist the corners with a pose that survives a reopen (capture-time attitude and
   compass, world corners), not only overlay-base x/y.
2. Edges-only relock: run the existing `refinePriorFromOutline` path (~987) without a Doodle and seed the
   initial anchor from it; otherwise require a Doodle and say so in the UI.
3. Placement frame from the edges: a plane basis from the corners (~1812) and the design pose in it.
4. A paint-sampling pose that does not come from the Doodle PnP solve (the ARCore camera view while the anchor
   frame is trusted).
5. Paint persistence keyed to the edge frame: marks, grid, capture photo.

## Open questions

- Is a durable anchor (cloud or geospatial) persisted anywhere? `AnchorOrchestrator`, `AnchorLockTracker`,
  `CoopSpatialFrameFactory` were not read.
- Standalone SphereSLAM: `todo.md` says the outline is ARCore-only.
- `refinePriorFromOutline` is host-tested only; its `runRelocPass` wiring has not been run on a device.
