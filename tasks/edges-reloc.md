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

## Built (2026-12-15, second change): Doodle and edges cooperate (no device, not compiled here)

A project with BOTH. Rule: the Doodle always wins; nothing here changes Doodle-only or edges-only behaviour (the new
native pass runs only while a doodle is loaded and `setEdgeFallback` armed it; the Kotlin side runs only for a project
with both, `EdgeFrame.isCooperating`). Pure logic and tests: `anchor/EdgeDoodleCoop.kt`, `EdgeDoodleCoopTest`.

1. [~] Fallback. Native `runEdgeFallbackPass` (from `runRelocPass`, doodle loaded): compass guess from E's record,
   `refinePriorFromOutline`, at least 3 corners; result in its OWN slot (`mEdgeFix*`, JNI `nativeGetEdgeFix`), never
   `mPnp*`. Interval 400 ms while the doodle has not published for 2 s, 5 s once it has. Renderer `observeEdgeCoop` /
   `onEdgeFix`: no Doodle lock for 3 s since the search began and `anchorEstablished` false -> two agreeing fixes
   (`PoseFusion.diverged`, wall-orientation check) -> `pendingRelocAnchor` with `EdgeFrame.anchorCam()` as Q.
   Handover: any Doodle lock (cold-snap gates, 20 inliers, ratio 0.7) clears the candidate and blocks the source for 2 s;
   the existing PoseFusion correction (Doodle `captureAnchorCam`) pulls an edge-made anchor onto the Doodle.
2. [~] Cross-check. On an edge sample within 2 s of a Doodle lock: world pose of E from the Doodle lock
   (`composeCorrected` -> anchor -> overlay rule `overlayBaseFromAnchor`) vs from the edge fix (`worldFromFrameCv`);
   `poseDisagreement` (metres, degrees); flagged past 0.25 m or 10 degrees: `Timber.w("ARDIAG edge-vs-doodle ...")`,
   `onDiag("EDGECHECK ...")`, `ArRenderer.edgeDoodleCheckSummary`. `CrossCheck` carries no pose: it cannot move anything.
3. [~] Heal. At a Doodle lock with 30 inliers, ratio 0.7 (at most every 2 s): `healRecord(doodleRecord, camFromDoodle,
   camFromE)` = earth<-E = (earth<-D) R_DE, centre in E = R_DE^T (centre_D - t_DE), D<-E = inverse(camFromD) camFromE.
   Published as `ArRenderer.healedEdgeRecord`; pushed to native as the edge fallback's prior when it moved (2 degrees /
   0.25 m); the view model writes it with the outline on the autosave tick (`healEdgeRecordIfWorthIt`:
   `shouldPersistHeal` = once per lock seq, and `EarthFrameRecord.worthSaving`; `SurfaceOutlinePersistence.save(...,
   expectedOutline)` refuses if the edges were redrawn). It also fills a missing record (no compass at draw time).
   The Doodle path's `refinePriorFromOutline` prior is the Doodle's own record, which native refreshes at every lock
   with 12 or more inliers and an attitude; nothing more was needed there.

Honest limit of the heal: it replaces the ARCore-anchor and single-sample compass inputs with the Doodle's PnP pose and
the Doodle's lock-time compass sample. The compass is still the only absolute heading; a compass bias that differs
between visits is reduced (the record is refreshed at each lock), not removed.

Unverified / missing:
- No native host test for `runEdgeFallbackPass` (needs a synthetic quad image). Native thresholds (400 ms, 5 s, 2 s) are guesses.
- 0.25 m / 10 degrees, the 3 s grace and the 30-inlier heal bar are unmeasured.
- The cross-check compares E as the Doodle's lock implies it (this session's overlay rule: normal and up rebuilt) with
  E as the saved session defined it. A wall-normal difference between sessions shows as disagreement; that is true
  signal but not only compass error.
- The disagreement is logged and kept in a field and an `onDiag` line; it is not in `FusionDiagnostics` or the eval CSV.
- `edgeFallbackKey` re-arming on the autosave tick covers a Doodle captured mid-session; not exercised.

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
4. A Doodle project WITHOUT edges: identical to before. A Doodle project with edges: see checks 6 to 9.
5. Edges saved with the phone's compass off or unavailable: no record, relock does not run, nothing crashes.

6. Doodle + edges, dim light or the Doodle covered: logcat "edge fallback fix" then "ARDIAG return-visit anchor from EDGE
   fallback" after about 3 s; overlay roughly on the wall. Then light it: "ARDIAG return-visit anchor" / FusionState
   COLD_SNAP from the Doodle and the overlay moves onto the wall, never away from it.
7. Doodle + edges, normal light: "ARDIAG edge-vs-doodle dist=.. angle=.." every few seconds. Record the numbers on a
   good lock (what is the real compass error: does 10 degrees / 0.25 m flag too often or never?). Cover half the wall
   or aim at another wall: the Doodle lock must not move whatever the line says.
8. Doodle + edges: "ARDIAG edge record healed from Doodle lock" once per visit, not per lock; project.json's
   `surfaceOutlineEarthFrame` changes then and stays still for the rest of the session.
9. Turn the compass off or hold the phone near steel at reopen of a healed project: edges-only fallback guess still
   finds the corners (this is the case the heal is for); compare the angle with an unhealed project.

## Built (2026-12-20): ARCore Cloud Anchor replaces the compass guess (no device, not compiled here)

Open question answered: before this change no durable anchor was persisted anywhere (no cloud / geospatial anchor hosted or
resolved, no `cloudAnchorMode`, no API key; `GraffitiProject.cloudAnchorId` "Neural Scan ID" is a vestige nothing reads or
writes, left alone). Now: pure logic `anchor/EdgeCloudAnchor.kt` (+ `EdgeCloudAnchorTest`), renderer `observeEdgeCloud`,
view model wiring (`persistHostedCloudAnchor`, `arCoreApiKeyPresent`), project fields `surfaceOutlineCloudAnchorId` /
`surfaceOutlineCloudHostedAtMillis` / `surfaceOutlineCloudTtlDays` (defaults = none, so old projects load unchanged).

Flow and thresholds:
- Session: `CloudAnchorMode.ENABLED` (DISABLED when `Session.isSupported` says no). INTERNET was already declared.
- Host (GL thread): edges saved + `E` trusted + TRACKING + no Doodle capture + no resolve in flight + (no stored anchor, or known gone, or
  within 10% of its lifetime of expiry). Quality gate `estimateFeatureMapQualityForHosting(camera pose)`: SUFFICIENT or GOOD hosts;
  INSUFFICIENT shows the HUD hint (`ar_hud_cloud_more_angles`, English only) at the first check and every 10th, re-checks every 2 s, gives up after 30 checks
  (this session; re-armed when the outline changes). `session.createAnchor(E)` then `hostCloudAnchorAsync(anchor, ttl)` once the local anchor is
  TRACKING (5 s limit); ttl 1 keyless, 365 with a manifest key. Callback runs on ARCore's thread, posts to a field the GL thread drains;
  the view model stores id + time + ttl (`saveCloudAnchor`, refused if the outline changed). A failed host retries after 10 s, 3 times.
- Resolve: project has edges + a stored non-expired record, no anchor yet, first TRACKING frame: `resolveCloudAnchorAsync`. The edges-only
  compass anchor (`return-visit anchor` block, `onEdgeFix`) waits while it is in flight (15 s timeout). SUCCESS and nothing else owns the
  wall: pending return-visit anchor `A = worldFromE * Q` (`Q = EdgeFrame.anchorCam()`), `ARDIAG return-visit anchor from CLOUD anchor`, and the
  earth record is healed from the resolved frame (`healedEdgeRecord`, written by `healEdgeRecordIfWorthIt`, now also for edges-only projects,
  `keepCloudAnchor = true`). Anything else (expired, not found, no match, unavailable, not authorised, timeout, wall already owned): silent
  fallback to the compass pass, `ARDIAG cloud anchor ...` in logcat; not found / expired also marks it for re-hosting.
- Doodle wins: no resolve is applied over an established or pending anchor, a capture, `awaitingNewDoodle`, or a Doodle lock in the last 2 s.
- Key: `ARCORE_API_KEY` (Gradle property or env) -> generated manifest overlay only when non-blank; see `docs/RELEASE.md`.

Unverified (written against ARCore 1.57 signatures, checked with `javap` on the AAR: `hostCloudAnchorAsync(Anchor,int,BiConsumer)`,
`resolveCloudAnchorAsync(String,BiConsumer)`, `estimateFeatureMapQualityForHosting(Pose)`, `Config.CloudAnchorMode`,
`Anchor.CloudAnchorState`, `Session.isSupported`):
- Nothing compiled or run. Whether ARCore hosts an anchor created the same frame (a TRACKING wait is built in), whether the callbacks
  arrive on the main thread, and whether `estimateFeatureMapQualityForHosting` is meaningful with `camera.pose` as written.
- That `E` (overlay base frame) of a re-established session equals `E` at drawing time; a drift of `E` would host an anchor that is
  consistent with where the overlay is drawn now, not where the edges were first drawn.
- The central CI passing `ARCORE_API_KEY` to Gradle; keyless auth working at all on the test phone (needs network and Play services).
- Heal for edges-only projects goes through the autosave tick (`healEdgeRecordIfWorthIt`); the tick's early-outs were not re-read for edges-only.
- Other-language strings for the HUD hint; the hint is not in `docs/UI_UX.md` (a transient HUD line only).

Device checks (cloud anchor):
C1. Edges-only project, in front of a textured wall with a few seconds of movement: draw edges, Save. Within ~30 s logcat `ARDIAG cloud anchor host
    started ttl=1d keyed=false` then `hosted` then `stored`; project.json holds the id, `hostedAtMillis`, `ttlDays`.
C2. Kill the app, reopen the project in front of the wall: `ARDIAG cloud anchor resolve started`, then `return-visit anchor from CLOUD anchor`
    within a few seconds, and the overlay lands on the wall with no compass-style turn about the vertical. `edge record healed from cloud
    anchor resolve` appears once.
C3. Same, with airplane mode on: resolve fails or times out (15 s), `ARDIAG cloud anchor resolve failed/timed out`, then the compass pass
    ("edges-only fix: N corners") relocks as before. Overlay works as it did before this change.
C4. Keyless expiry: set the phone clock +25 h (or wait a day), reopen: `cloud anchor expired`, compass relock, and once the frame is established it re-hosts
    (a new id in project.json). With an ARCORE_API_KEY build: `ttl=365d keyed=true`.
C5. Low-texture wall (blank painted wall, dim light): Save edges; the HUD asks for more angles, no host happens; after ~60 s `gave up` is not
    logged as an error and nothing else is affected. Look at a textured area from several angles: it hosts.
C6. Redraw the edges: the stored id is cleared, a new host follows. Delete the edges: id cleared, no host.
C7. Doodle + edges: a Doodle lock still wins; a resolve must not move an established or Doodle-locked overlay (log `resolved but not applied`).
C8. Doodle-only and edges-without-cloud (e.g. no network at save time): behave as before; no HUD noise except the angles hint.

## Open questions

- `refinePriorFromOutline` was host-tested only; its wiring (now also in `runEdgesOnlyPass`) has not been run on a device.
- Does a cloud anchor resolve reliably after repainting the wall (the wall's look changes; ARCore needs the old features)? Check C2 again after painting.
- Cloud anchor privacy: hosting uploads feature data; consider a Settings switch if testers object.
