# Teleological SLAM (Painting-Progress Correction)

Conventional relocalization treats the wall as a fixed target: capture a
doodle once, then match against it forever. That assumption breaks for a
muralist, because **the wall changes as you paint it** — the very marks the
doodle relies on get covered by the artwork, so matching gets *worse* the
further along you are.

GraffitiXR turns that around. Because the app already knows what the finished
piece is supposed to look like (the overlay you loaded), it treats the goal
state as additional information — hence *teleological* (goal-directed). The
further along the painting is, the more real-world corroboration the engine
has, and the more tightly the overlay locks to the wall.

## Mechanism

The work happens entirely in the native engine (`core/nativebridge`), layered
on top of the OpenCV relocalizer:

1. **Baseline doodle.** When the artist registers the wall, the engine
   stores ORB/feature descriptors of the clean surface (the relocalization
   doodle used by `relocThreadFunc` for snap-back).
2. **Progress measurement.** `MobileGS::tryUpdateDoodle`'s descriptor-similarity test (below,
   "What matching the image does and does not mean") is what a shipped build runs. The optional
   distortion head (`docs/DISTORTION_HEAD.md`) is not shipped: its weights were non-commercial
   (`docs/MODELS.md`). The native code still loads it if the asset is present, and otherwise leaves it
   inert.
3. **Confidence weighting.** The confidence reading is the larger of the pixel check's score
   (`PixelCheck.h`: the unpainted wall, turned by the solved pose, against the capture photo) and the
   share of predicted design features the wall answers for; with no capture photo it is the latter
   alone. It only scales how fast the overlay is smoothed towards a new fix. The pose solve has no
   weights, and painting progress does not enter it.

   Concretely: `ArRenderer` passes the CORROBORATION CONFIDENCE — not painting
   progress; `slamManager.getCorroborationConfidence()`, per the comment beside
   that call site — as `PoseFusion.currentAnchor`'s `confGlobal`, which scales
   the smoothing rate as
   `alpha = BASE_ALPHA * inlierRatio * (CONF_FLOOR + (1 - CONF_FLOOR) * confGlobal)`.
   The floor means a bare wall still corrects at half strength on the PnP inlier
   ratio alone. `PoseFusion`'s own doc is explicit that the "twice that" ceiling
   this formula implies is not reachable on any real wall — read it before citing
   the 2x figure as a property of the system rather than arithmetic at an input
   the system cannot produce.

   (Until 2026-07 this stage was **not wired**: `confGlobal` was pinned at `1f`
   with a comment about the retired voxel map, so progress reached the HUD and
   nothing else and correction strength was identical at 0% and 100% painted.)

**What a lock may teach.** A lock is published to the overlay on 6 inliers. It grows the feature map
and rewrites the compass record only if it passes `growTrusted` (or, for the map, lands within 5 cm per
metre and 5 degrees of a trusted standing pose), and never if the pixel check scores below
`kPixelAgreeScore`. A map point counts as seen again only where it reprojects. A paint mark is stored
where the camera saw it, not where the design puts it.

**Cover the marks while the phone is looking.** On synthetic scenes, paint added with looks in between
keeps the lock after every original mark is gone. A wall covered entirely while the phone was away
often does not relock.

4. **Self-grow.** Live features that pass the same corroboration test are
   promoted into the reloc doodle (`mSelfGrowEnabled`: the engine starts with it off and
   the app pushes the persisted setting, default **on**, switchable from the diagnostic overlay).
   Promoted marks are placed where they were SEEN and tagged OUTSIDE, so the reloc filter uses
   them, and relocalization survives the original marks being painted over. The grown rows
   are saved with the project (`grownDoodle`, `MobileGS::exportGrownWall`) and appended behind
   the captured Doodle on reload (`restoreGrownWall`), so what the Doodle learned outlives the
   session. The promotion
   gate is `MobileGS::growTrusted` — a strong inlier ratio qualifies at a lower
   absolute count, because a half-covered wall rarely reaches a large raw inlier
   count and the old flat `inliers >= 20` meant the doodle could only grow
   when it was already strong.

This is the inverse of the failure mode other tracing apps hit, where accuracy
degrades as the original reference marks disappear under paint.

## What "matching the image" does and does not mean

`MobileGS::tryUpdateDoodle` runs on every relocalization pass. A live feature corroborates the design
when it lies near where the current pose puts a design feature and passes a Lowe ratio of
`kCorrobLoweRatio` (0.85) among its neighbours. This is descriptor similarity: nothing compares the
brushwork with the design geometrically, and the thresholds are not validated on real painted walls.

Relocalization matches the live camera against the Doodle captured from the wall, plus what was added
since from the live camera: grown marks and paint marks (features that corroborated the design) and the
feature map.

## Diagnosing it

Every failure in this chain used to be silent. `RelocDiagnostics` (surfaced by
the Diagnostic Overlay, in release as well as debug) reports which gate the last
attempt missed:

| State | Meaning |
|---|---|
| `NO_DOODLE` | no target created, or one with no 3D points — nothing to match |
| `NO_FEATURES` | live frame had no usable texture (light, focus, blur) |
| `FEW_MATCHES` | fewer than 8 correspondences survived the ratio test |
| `PNP_FAILED` | matches found, none geometrically consistent |
| `FEW_INLIERS` | PnP solved but fewer than 6 inliers agreed |
| `OK` | pose published; PoseFusion applies it if the inlier ratio ≥ 0.5 **and** reloc is the active correction source for that frame (see [Correction sources](#correction-sources)) |

### Correction sources

Two estimators can correct the anchor: this document's MobileGS PnP reloc, and — on a project with a
physically metric KPM page — SphereSLAM's timestamp-aligned hybrid KPM observation. Both write the one
standing anchor-local correction, so exactly one drives it on any frame
(`CorrectionSourceArbiter`, applied in `ArRenderer`):

1. a hybrid observation accepted this frame is applied;
2. otherwise, **while hybrid is fresh** (accepted within the last 3 s) the correction is **held** —
   reloc is not consulted, even when it has a new result, and even if the KPM page was just unloaded
   (the window, not the page, decides when reloc may take over);
3. otherwise reloc drives (when a capture pose exists and reloc is not gated, below): before hybrid
   has ever accepted, or after it has been silent for the whole 3 s window. With only a hybrid page and no capture pose the
   correction is held; with neither, the raw ARCore backbone is used.

The handover is one-way and timed — reloc until hybrid first accepts, hybrid while it keeps
accepting, reloc again only after a full silent window — so the correction never flips between the two
estimators frame by frame (they differ in latency and bias).

**Paint goes through.** The KPM page is a photo of the wall before the paint, so it degrades as the
wall is painted, while a reloc lock that stands on paint gets better. A lock with at least
`PAINT_BACKED_MIN_INLIERS` (8) inliers on paint marks or grown rows (`SlamManager.getRelocPaintInliers`,
fresh within `kRelocPriorMaxAgeMs`) drives whenever hybrid is not holding well: silent past the window,
or its last accepted observation below `HYBRID_DEGRADED_CONF` (0.5). Once paint has driven it keeps the
anchor the way hybrid does (held through frames without a paint-backed lock for the window; a hybrid
acceptance meanwhile does not take it back). Both constants are unmeasured. A re-capture resets the history. The 3 s
window is unmeasured; it belongs to the same eval sweep as the other fusion constants.

On a re-capture `PoseFusion.reset(seq)` also adopts the native reloc seq current at that instant as
already consumed, and every doodle replacement zeroes the latched result's counts, so the
pre-capture fix cannot cold-snap the new anchor.

That alone left a window: between the anchor being re-established and the NEW doodle being
installed, native keeps solving against the OLD doodle (the seq advances) while Kotlin holds the
old (or no) capture pose, so a later seq would cold-snap the new anchor onto the old wall. An explicit
**awaiting-new-doodle gate** closes it. `ArViewModel.setInitialAnchorFromCapture` raises it
(`SlamManager.beginDoodleReplacement`, which also drops `captureAnchorCam`); it is lowered only by
`completeDoodleReplacement`, which `MetricDoodleBuilder` calls after the new doodle is
installed natively and the new `captureAnchorCam` is computed (or a project load does after restoring
both), or by `clearWallDoodle`. While it is up `ArRenderer` ignores reloc results, the arbiter
never returns `RELOC` (`relocGated`), and fusion reports `NO_DOODLE`. Native independently drops
any solve that was in flight when the doodle changed (doodle generation, see
NATIVE_ENGINE.md), so a result computed against the old doodle can never be published after the
swap.

The overlay also shows how many features the live frame yielded *before* matching.
That disambiguates `FEW_MATCHES`, which means opposite things depending on it: a
handful of features in frame is a capture problem (light, focus, a blank wall),
while a thousand features that don't match is an aiming problem.

The reloc thread runs at 5 Hz once locked and ~16 Hz while hunting, since the
cost of an extra attempt is far smaller than the cost of the overlay staying
adrift. Once the anchor exists, the renderer offers every camera frame and
assembles only the ones the worker is ready for (`relocWantsFrame`), so the
worker's own pace is the real rate. Frames keep coming while ARCore has lost
tracking (out of a pocket, after screen-off), which is when the Doodle has to
find the wall.

**After a pocket the map and the compass still work.** A lock records the wall's orientation in the earth
frame (earth <- doodle) and where the camera stood. With no fresh pose (pocket, long loss) the next solve
builds a sensor guess of camera_from_doodle from the phone's attitude now and that record: rotation from
the sensors, position assumed near the last look. The guess only gates which persistent-map points are
tried (frame-sized margin all round); every correspondence still has to survive the ratio test and PnP.
With no attitude or no earlier lock the eligible map is tried whole (capped at `kMapUngatedMax`). Before
this the map was skipped whenever the pose was stale, which is exactly when the original marks are least
likely to be enough. Host test: `MapCarriesTheLockWhenTheDoodleIsCoveredAndThePoseIsStale`.

**The overlay follows the compass while ARCore is lost.** ARCore's camera pose freezes on a loss, which
glued the overlay to the screen. With an anchor and a fresh attitude, `ArRenderer` keeps the view and attitude
of the last TRACKED frame (rolling, because the attitude sensor stops with the screen and the
north-referenced attitude is absolute across any gap) and draws `view_now = D · view_ref`, `D` the camera's rotation since (`LostTrackingDeadReckoning`).
Rotation only: the camera centre is held, so it is exact for turning in place and a guess after the phone has
been carried. It is a stand-in; a relock (made against this same view) or ARCore regaining tracking replaces it.

**SphereSLAM's KPM sidecar corrects while ARCore is lost.** Its frames were already fed during a loss, but
its decision needed `isTracking` and its pose history only recorded tracked frames, so a match made while ARCore
was blind was thrown away. While the view is dead-reckoned, the history now records the dead-reckoned RAW-camera
pose (`mapping_dr = mapping_ref · view_ref⁻¹ · view_dr`, from the last tracked frame's pair of views) and the
decision may run, so a page match drives the anchor through the same agreement-gated fusion as when tracked.
SphereSLAM 0.28.0's `SphereSlamTracker.submitFrame` takes the camera's `earthFromCamera` attitude (here: the raw
sensor buffer's, via `DeviceCameraRotation.cameraFromDevice(sensorOrientation)`). Each direct match teaches the
tracker the wall's attitude in the earth frame; while lost, only the anticipated views nearest the compass's
prediction are searched.

The compass guess survives the app being killed. The last good lock's earth←doodle rotation and camera centre (the
"earth frame", `MobileGS::getEarthFrame` / `setEarthFrame`) are saved with the project beside the wall normal
(`GraffitiProject.doodleEarthFrame`, 12 floats; rewritten only when the rotation moves more than ~2° or the centre
more than 0.25 — `EarthFrameRecord.worthSaving`) and seeded back when the project loads, so even the first solve of
a session, with no lock yet, can ask which map points the compass says are in view. A record that is not a rotation
is refused; a new target clears it.

The same record serves a project whose tracking target is its surface edges and that has no Doodle
(`GraffitiProject.surfaceOutlineEarthFrame`, in the edges' own frame `E`, written with the outline). With no wall
features to match, `MobileGS::runEdgesOnlyPass` replaces the feature pass: with the record and the attitude it
guesses the camera in `E`, snaps that onto the corners it finds (`refinePriorFromOutline`, at least 3), and
publishes the result like a PnP solve; while the renderer's anchor is trusted it instead derives the camera pose
from `E`'s world pose (`setEdgesWorldFromFrame`) for the paint grid. Self-grow, corroboration and paint marks need a
Doodle and do not run. See `tasks/edges-reloc.md`.

**Cloud anchor for `E`.** The compass is the only absolute heading the edges relock has, and its error is a turn about the vertical. A
hosted ARCore Cloud Anchor at `E` replaces it when it resolves: ARCore localizes against the wall's own visual features and returns `E`'s
world pose, which seeds the same return-visit anchor a two-fix relock does (confidence equal to a cold snap; ARCore applies its own
checks). The compass record stays: it is the fallback on expiry, failure or no network, and it is healed from every resolve
(`EdgeFrame.earthFrameRecord` from the resolved `E`). Doodle lock keeps priority (`EdgeCloudAnchor.mayApplyResolved`). See `tasks/edges-reloc.md`.

With a Doodle and edges both, the edges are a second, weaker witness measured beside the Doodle and never mixed
into its solve. `MobileGS::runEdgeFallbackPass` (called from `runRelocPass` only while a doodle is loaded and
`setEdgeFallback` has armed it) runs the same compass-guess-then-corner-snap as above into separate slots
(`mEdgeFix*`, read with `getEdgeFix`), every 400 ms while the Doodle has not published within 2 s, every 5 s as a
cross-check once it has. Kotlin arbitrates (`EdgeDoodleCoop`): the Doodle's lock always wins; an edge fix is an
anchor source only after 3 s without one, needs two agreeing fixes, and is dropped when the Doodle locks; against a
Doodle lock it is only compared (pose of `E`, distance and angle, flagged past 0.25 m or 10 degrees). A strong
Doodle lock also rewrites `surfaceOutlineEarthFrame` from the Doodle's record and `E`'s pose in the Doodle frame, so
the edge record is as good as the Doodle's. Not run on a device. See `tasks/edges-reloc.md`.

The map also grows from frames that did not lock. When tracking has held since the last lock (the standing pose is
fresh, never a sensor guess) and the known marks in view — the doodle's and the map's own — vouch for that pose (at
least 6 reproject within 4 px, and at least 60% of those in front of the camera: `poseAgreesWithCorrespondences`),
the pose places the frame's other features on the wall plane and they enter the map. Looking along the wall at fresh
surroundings therefore teaches the map something even when nothing locks. `mapGrowthsFromPose()` counts such frames.

A display rotation between the last tracked frame and the return needs no special case in dead-reckoning: the delta
is a rotation between two camera frames, so a quarter-turn of the display with the phone still is a pure roll about
the optical axis and leaves what is dead ahead dead ahead (pinned by `LostTrackingDeadReckoningTest`).

The diagnostic overlay's **Wall map** row reads `N tried → M matched · compass guess | pose | whole map`:
how many persistent-map points the last solve tried, how many correspondences they added, and what gated them
(`RelocDiagnostics.mapVisible`, `mapCorrespondences`, `sensorPrior`).

After a loss, PoseFusion snaps to a spread-gated relock with at least
`COLD_SNAP_MIN_INLIERS` inliers instead of easing in. A weak fix that disagrees
with the standing correction still needs `DIVERGED_AGREEMENT` agreeing fixes
first; only the very first lock is exempt.

## Open question: the display-rotation convention

**Unresolved, and the leading suspect if relocalization matches but places the
overlay wrong.** Recorded here so the analysis isn't redone from scratch.

At capture, `ArRenderer` rotates the intrinsics to display orientation (the
`when (rotationNeeded)` block: swap `fx`/`fy`, remap `cx`/`cy`) and `ArViewModel`
rotates the bitmap by the same angle. The **view matrix is not rotated** — it is
`camera.pose.inverse()` in ARCore's own camera frame.

`PlaneMarks.backProject` builds each ray from the rotated pixel and rotated `K`,
then intersects it with the plane transformed into the camera frame by that
unrotated view. Working the algebra for a 90° turn: a pixel's ray in the rotated
frame is `d' = (-d_y, d_x, 1)`, i.e. `d' = R·d` with `R = [[0,-1,0],[1,0,0],[0,0,1]]`.
So the rays live in a frame rotated about the optical axis relative to the plane
they are being intersected with, and the resulting depths are skewed — the
doodle's 3D structure is not the real wall, and no consistent PnP pose
exists over it.

Two details make this fit the observed "never locks" behaviour:

- The error **vanishes for a head-on wall** — a plane normal of `(0,0,±1)` is
  invariant under rotation about Z — and grows with obliquity. That matches a
  failure that feels intermittent rather than absolute.
- The onboarding doodle path (`buildDoodle`) uses the identical
  convention, so it would fail the same way.

**RESOLVED — Phase 0 (PR #1797).** The description above is of the pre-fix code;
the algebra in it is correct and matches the fix's independently-derived direction
(`d' = R_z(+90)·d`). `MetricMarks.glViewToCvDisplay` now rotates the capture view
to match the pixels and intrinsics, and `MetricDoodleBuilder.buildSingle`
routes through it.

The reason given here for not simply fixing it was wrong on its central point.
It claimed `V_current` is in ARCore's *unrotated* frame; it is not —
`Camera.getViewMatrix` is documented as incorporating display orientation. The
live side was already display-oriented, so the composition needed no rotation
change, and the fix was one matrix at one site rather than the system-wide
rotation change feared here.

`composeCorrected` does still have frame defects, but they are GL-vs-CV
convention and a missing capture-view factor, not rotation — see
`docs/research/IMPLEMENTATION.md` 0.6/0.9.

**How to tell:** with the Diagnostic Overlay on, a healthy match count and a
**low inlier ratio** points here. `NO TARGET` / `NO FEATURES` / a low in-frame
feature count point at capture problems instead, which are covered above.

## Anticipation: the wall as it will be seen

The doodle's KPM page is matched not only as captured but as the artist will see it: the
app renders the page from a half-sphere of viewpoints (Settings → Anticipation) and SphereSLAM learns
each as another image of the page, in every AR mode. Close-ups get the most: nearer half-spheres
repeat over a grid of aim points across the wall, since the artist is up close most of the time and
always when it matters, and throttling for battery, heat and load takes the far views first and the
close-ups last. See `feature/ar/.../anticipation/` and [SPHERESLAM_TODO.md](SPHERESLAM_TODO.md).

The ORB/SuperPoint doodle meets the view from the other side: a lost frame is turned by the
phone's sensors square-on to the wall before it is matched (the sensor turn, NATIVE_ENGINE.md §2b),
using the wall's normal learned at earlier locks and saved with the project.

## Relationship to the rest of the engine

- **Relocalization** (snap-back after tracking loss / screen-off) is the
  `relocThreadFunc` background thread — see [NATIVE_ENGINE.md](NATIVE_ENGINE.md)
  and [SLAM_SETUP.md](SLAM_SETUP.md).
- **Pose tracking** itself is provided by ARCore; the native engine layers
  relocalization and this teleological correction on top of ARCore's poses.
  There is no persistent voxel or splat map — see `NATIVE_ENGINE.md`.
- Pose smoothing/fusion lives in the Kotlin `PoseFusion` layer, not in C++.
- **Drift correction, self-grow and the feature map ship on by default**; each can be
  switched off from the diagnostic overlay (Settings > diagnostic overlay).

---
*Documentation updated on 2026-10-19: self-grow, drift correction and the wall feature map are on by default (the app's settings; the native engine starts off until they are applied), switched from the AR diagnostic overlay. Earlier: 2026-10-12: added Anticipation (half-sphere views of the KPM page, close-ups first). Earlier: 2026-09-04 (later pass): corrected the mechanism section — the bundled ONNX distortion head, not the descriptor-similarity test, is the producer of `mPaintingProgress`/`mCorroborationConfidence` in a normal (asset-present) install; the descriptor test only runs as a fallback when that asset is stripped. Earlier same-day pass corrected the confGlobal formula's input (corroboration confidence, not painting progress), self-grow's actual default (off, not on), the corroboration Lowe ratio (0.85, not 0.75), and removed a stale reference to the deleted voxel/splat map. Prior update: 2026-06-22, SLAM right-size and documentation-accuracy pass.*

## The reference marks and the design (current flow)

The artist taps their painted reference marks and the capture is masked to them, as before. Those
tapped marks are recorded per point as `Doodle.pinned`. When the design is placed,
`DoodlePartition` forces the pinned marks OUTSIDE (the backbone the relocalizer matches against)
wherever the design falls, instead of classifying them INSIDE just because the design is laid over
them. Any point that is not pinned is classified by where the design falls. A mark under the design
(INSIDE or BAND) stays in the relocalizer's solve until the paint grid has its cell painted over; only
then is it dropped, because only then is it no longer the doodle the artist drew. (The old rule
dropped every non-OUTSIDE mark as soon as a dozen OUTSIDE rows existed, and self-grow tags every grown
row OUTSIDE, so a few promotions threw away every mark inside the work area.)

Paint marks are matched in every reloc pass (plain, scaled, rectified, sensor-turned), never from a
live keypoint the Doodle already took, and, when a fresh prior pose exists, only near where that pose
predicts them. The persistent map joins a solve only with a fresh prior (published in the last
`kRelocPriorMaxAgeMs` with tracking in between) and only through points re-observed or carrying real
confidence.

Other behaviour worth knowing:
- A repartition (design nudged) keeps marks self-grow appended and the distortion head's patch: the
  Kotlin copy it re-pushes is only the base, and native treats "base is a prefix of what I hold" as
  the same doodle. The staged Doodle build (photo features, then close-ups) is treated the same way:
  each stage is the previous plus rows, and keeps the grown tail and the partition.
- Grown rows are capped at `kMaxGrownRows` behind the captured Doodle; past it, the grown rows no lock
  has seen for longest make room, so self-grow never stops. The captured rows are never evicted.
- If the design was registered in another descriptor type than the Doodle (`GrowOutcome.TYPE_MISMATCH`),
  the app registers it again; paint marks of the old type are dropped then.
- Corroboration needs `kCorrobConfirmations` CONSECUTIVE hits for a feature predicted in view;
  an observed miss resets an unconfirmed feature. Moving the design re-projects corroboration: a
  feature whose wall spot moved less than `kRho` of the design's extent keeps its count (and promoted
  flag); one that moved further starts over. Paint marks already on the wall are kept. The counts are
  saved in the paint-grid blob and resume on reload of the same design.
- Tone and opacity are how the overlay looks, not what the artwork is: the painting guide is the
  design at full opacity and neutral tone, and a tone edit never re-registers it (only the source
  bitmap, scale or rotation do). Paint marks store the LIVE descriptor that corroborated them.
- While no ARCore anchor tracks, the backbone holds its last good pose. A relock in that time is a
  correction against the held pose; when the anchor resumes, that correction is re-based
  (`PoseFusion.rebase`) so the overlay stays where it was drawn. A correction untouched during the
  hold carries over as it is.
- `PoseFusion` believes a diverged, not-high-confidence fix only after three consecutive agreeing
  fixes, and a cold snap needs the inliers spread across the frame (`reloc[35]`, published with the
  pose).
- Return-visit anchors are refused when the solved wall's orientation disagrees with the saved wall
  normal (`WallOrientationCheck`).


## Link: views from the hand phone

A second phone's camera is evidence about the same wall, from closer. `MobileGS::observeGuestFrame`
takes a frame and its intrinsics, and nothing else: the pose is solved here, against this device's own
doodle and paint marks, and accepted only with at least 20 RANSAC inliers at 4 px, half the matches,
and the same spread and depth checks that let the host's own pose teach it anything.

A guest view never moves the host's pose, anchor, wall points or feature counts, and never writes the
paint colour or a bare-wall baseline. It can do two things:

- **Add painted cells.** Three sightings in a row, by new features or by colour against bare wall seen
  in the same view, and only on a cell for which this device holds a bare-wall colour, so that its own
  camera can still take the claim back. No fill or change pass, no learned filters. A guest never
  removes paint; a cell the host's camera then finds unpainted stays off whatever the guest says.
- **Recognise design marks.** A design feature matched in three consecutive guest views joins the paint
  marks at the design's placement, under the same self-grow switch as the host's.

## The surface outline mask

The artist may outline the wall or canvas (Surface outline, replacing Measure). The outline is stored in
the overlay base frame and converted to the doodle frame by the renderer; native holds it as
`setSurfaceOutline`. It does three things, in this order of use:

- **Feature mask.** Map points on the wall plane (+/-15 cm) and outside the shape (+5 cm margin) are refused
  in `growMapFromReloc` and pruned by `applyOutlineMask` every 120 frames. Off-plane surroundings, the
  Doodle's own marks and the corroboration sets are deliberately unmasked. Clearing the outline does
  not restore pruned points.
- **Progress area.** `updatePaintGrid` excludes cells outside the outline like paper; if every cell is
  excluded, the last progress value stands.
- **Overlay clip.** The artwork is clipped to the outline in the overlay fragment shader (`OutlineClip` is its CPU twin); outlines of fewer than 3 or more than 64 corners draw unclipped.
- **Requirement.** A project needs a doodle, an outline, or both (`hasTrackingTarget`).

The overlay-base vs anchor rotation residual is covered only by the 5 cm margin; it needs a device check.

### Position from the outline's corners (pocket)

Out of a pocket the sensor prior has the camera's rotation (compass, gravity) but only a guess at its position.
With a saved outline, `refinePriorFromOutline` projects each corner through that prior, snaps to the nearest image
corner (`snapToCorner`), turns each into a doodle-frame ray, and `positionFromRays` calculates the camera
position by linear least squares. It is accepted only with at least two corners, an RMS under 10 cm, a centre within
15 m of the guess and, with all of four or more corners in frame, agreement with a quad PnP within 0.5 m. Otherwise
the prior stays as it was. The diagnostics line reads "compass + outline" when it fired. A corner has no descriptor:
this proposes and validates a position, and the ratio test and PnP still decide the lock. Unproven on a device.

### The outline as a constraint, and the distance it gives

All of this applies only where there is a wall plane (ARCore): with no outline nothing changes, and it is
off unless the outline's plane agrees with the Doodle's own points (median within 25 cm) and the capture
camera stood at least 30 cm off it (`wallFrontNormal`).

- **Wall extent on the solve.** `wallPoseVerdict` rejects a PnP pose whose camera is more than 25 cm behind
  the wall, or under which the whole outline projects into less than 64 px². An IPPE solution that fits may
  replace one that does not at up to 1.5x the reprojection error; if none fits, the pose is not published
  (`WALL_INCONSISTENT`, "OFF THE WALL" in the diagnostics, reason in logcat as `ARDIAG outline wall`). After
  8 refusals in a row it lets the pose through: the outline is then more likely wrong than every solve.
- **Scale seed.** When the corners fix the position, the camera's distance from the wall against the capture's
  gives the scale the marks appear at; one extra matching pass runs at it (`seededScalePass`) when the plain,
  0.5x and 2x passes do not come within 1.25x.
- **SphereSLAM view window.** The same distance (`getOutlineStandoffM`, valid 3 s) narrows the anticipated
  views searched to those standing off within 2x of it (`OutlineViewWindow`), never below 8 views, for at most
  10 s at a stretch with 10 s of full search after. The compass already narrows direction.

## The ARCore image target

ARCore's Augmented Images tracks a picture. The engine keeps no changing picture of its own (the map is
3D points, descriptors, corroboration counts and the paint grid), so one is composed from pixels
(`TargetComposer.h`, held by `MobileGS`):

- **Original.** The capture photo warped onto the wall plane fitted to the Doodle's captured points, over
  the box of those points and the design (10 % margin, cut to the photo's footprint). Its physical width
  is known from the metric Doodle. Capture-camera Doodle frame only, and only the photo given beside the
  stored Doodle.
- **Latest.** The original with painted cells replaced by live pixels. Written only from a relock that
  passes `growTrusted` itself, warped by that solve's PnP pose, never by a pose from ARCore's image
  tracking. A cell is taken only while the paint grid holds it painted, this frame's passes saw paint in
  it, it lies wholly in view, and two sightings at least 1 s apart agree (a moving hand does not). Exposure
  is matched over the unpainted wall. A cell that stops reading painted goes back to the photo.
  **Limit:** something that stays still over the wall and that the grid reads as paint (a leaning ladder,
  a flat patch of another colour) is copied until the grid reads the cell unpainted again. The original
  stays in the database beside it.
- **Database.** `ImageTargetFeeder` (`feature/ar/.../anchor/ImageTarget.kt`) polls the revision every 2 s
  while an anchor is established, builds a database holding the original and, when it differs, the latest
  off the GL thread, and configures it into the running session between frames. A standing database is
  rebuilt at most every 15 s. If ARCore rejects either picture for too few features, a standing database
  stays. Pictures are added under the renderer's session lock. When only the design moves, refreshed wall
  pixels are carried to the new rectangle.
- **Pose.** `AugmentedImage.centerPose` is at the picture's centre with the picture in its local X-Z plane
  (+X right, +Z down, +Y out of the wall). `fpFromImage` maps that frame into the Doodle frame, so the
  anchor is `centerPose · inverse(fpFromImage) · captureAnchorCam`. Only `FULL_TRACKING` counts.
- **Fusion.** `PoseFusion.currentAnchorFromImage` takes the reloc path's turn while a picture is tracked
  (the sidecar's turns stay its own): fixes 200 ms apart, eased in at `BASE_ALPHA`, a diverged one only
  after three agree. The image pose writes nothing into native. When the picture is lost, relocalization
  drives as before; with no database nothing changes.

Unmeasured on a device: the time to lock, the cost of a database swap, and every threshold above.

