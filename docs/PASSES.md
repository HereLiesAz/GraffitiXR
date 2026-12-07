# Passes

A **pass** is one independent way of deciding that part of the design has been painted. Each pass
looks for a different set of things in the **same raw camera frame** and votes, per design cell, on
whether it sees paint. Passes all run, all the time, and their votes meet in one place.

## Rules

- **The live frame is never filtered, smoothed or rewritten.** It goes in exactly as the camera
  delivers it. What differs between passes is what they look for, derived from the design (never
  from the wall).
- Anything a matcher measures in the frame (a detector's keypoints, gradients inside a shape
  comparison) is internal to that comparison. No filtered copy of the live frame is stored, saved
  or handed to another pass.
- Smoothing the wall's texture out of the live frame is explicitly out.
- A pass can fail; passes should fail differently. A dissenting pass never vetoes another's evidence
  (`passes::combineVotes`: any pass seeing paint confirms the cell for that tick).

## Where it lives

`core/nativebridge/src/main/cpp/include/PassEvidence.h` defines the verdicts (`kNoData`, `kAbsent`,
`kPresent`), the stable pass ids, the vote combiner and per-pass `Stats`. `MobileGS::updatePaintGrid`
collects each pass's verdict per opaque design cell and combines them; the consecutive-ticks rule
(`kGridConfirm`) that turns a confirmation into a painted cell stays there.
`MobileGS::getPassStats(pass, out5)` returns `{ticks, observed, present, lastObserved, lastPresent}`.

## Today's passes

| id | name | looks for |
|---|---|---|
| 0 | `features` | design features confirmed on the wall: descriptors from the design composite matched near their predicted position (`tryUpdateDoodle`, gated by the lock's pose) |
| 1 | `colour` | a cell that has left the bare wall and matches the paint its design colour was painted with. Hue-free: purple in the design may be yellow on the wall. The bare wall comes from the capture photo, or the first AR sighting |

| 2 to 13 | `sketch`, `mosaic`, `posterize2`, `posterize4`, `cartoon`, `blobs`, `invert`, `warm-luma`, `stencil3`, `color8`, `saturation`, `contrast` | design features at places the matching design filter points to (below) |
| 14 | `change` | cells that changed since the clean-wall photo, in the shape of the design (optional; see Pass B below) |
| 15 | `fill` | the cell has gone dark by at least half the way from its own bare-wall level to the design's hard tone layer (see Fill below) |

### Filter passes

The `stencilN` filters are the app's old stencil tool (`StencilProcessor`, removed with the design
surface in 49710f90e), ported: median-blur the value channel, K-means it into N tones, close each
layer 5x5 as a cut sheet would be. N is 3 here: black, grey, white (the stencil tool the app offers uses the same three).

`color8` snaps each pixel to 3-3-2 bits per channel (RGB332) and reads the result as grey, so flats that
differ by a hair merge and different colours stay apart. `saturation` is the HSV S channel stretched to
the full range: paint on a grey wall, blind to brightness. `contrast` is CLAHE on the luminance, which
makes faint detail findable. They sit after `stencil3` in the enum, so ids saved with a project (target
sets are stored by index) keep their meaning.

`DesignFilters.h` holds the bank. Each filter turns the design (offscreen, once, when it is
registered) into another picture of itself, and `locations` picks up to 300 corner-like places on it.
Each place gets two descriptor rows: one on the UNFILTERED, normalised design (SuperPoint
`describe`, or ORB with the orientation ORB would give), which matches paint that looks like the
design, and one on the normalised filtered picture itself, which matches paint that looks like the
filter (a stencil, a posterised fill, a sketch). Then the filtered picture is thrown away.

**Built cheapest first, off the calling thread.** Making the targets takes time, so design
registration returns at once and a worker builds them in `designfilters::kBuildOrder`: invert,
posterize 2, posterize 4, warm-luma, color8, saturation, contrast, mosaic, sketch, cartoon, blobs, stencil3 (measured: the first
ones cost a millisecond or two, the stencil about 70 ms). Each filter's targets are installed the
moment they are ready, and a pass whose targets are not there yet has no data. Filters run on a copy
at most 800 px on the long side. With SuperPoint, ONE forward pass over the design serves every
filter (`describeField` once, `sampleField` per filter). A newer design, or a clear, makes a running
build stand down before it installs anything.

Each filter's places form a target set (`MobileGS::TargetSet`) that corroborates like the artwork's:
the same pose-gated match (`gatedMatchSet`), consecutive confirmations, reset when the design moves
or is replaced. A cell's vote is "present" when at least half of that filter's rows inside it are
confirmed (one of a place's two rows confirming is half that place), "absent" when some are not, and no data when it has none. Filter targets never become
reloc marks: they judge progress, and Align uses them too. `MobileGS::autoFitDesign` matches the artwork's
features, every installed target set (both rows of each place) and the inverted design against the capture photo (rays onto
the wall plane) and against the Doodle (its rows are on the wall plane already), and keeps the
pairing whose similarity fit has the most inliers; either source alone is enough. The Doodle starts
as marks drawn for reloc, but once paint covers them (rows grown from live frames that matched the
design, or a Doodle captured over paint) its rows are paint. With a clean-wall photo, the photo's unchanged
bare wall (a feature the clean-wall photo has at the same place, uniquely) is dropped before
matching, so the wall's own texture can neither answer for the design nor make real paint look
ambiguous.

## Fill (`fill`, id 12): is the square filled?

The direct test. The design's four-tone posterize (flat fills, no gradients) gives each cell an expected tone,
as a ratio to the paper's (`PaintGrid::expect`; cells with under `kFillMinContrast` of contrast are not
judged). Each tick, every visible cell's luma is read from five points across it (median) through the lock's
pose and compared with that cell's OWN bare wall from the capture photo (`baseLuma`), scaled by the lighting
now (the visible paper cells' level now over their level in the photo). Filled when it has gone at least
`kFillShare` of the way to the expected tone. No keypoints are involved, so flat black counts. Without a photo
baseline it falls back to the wall's general level (the paper cells now).

**Progress is live.** A cell counts while it is seen painted and stops counting when it is seen not to be.
A verdict takes `kGridConfirm` agreeing ticks either way, and a tick that judges nothing (out of view, no
reference, no lock) changes nothing. Confirmed feature corroborations step down one level on an observed miss
for the same reason. A shadow or a hand counts only while it is there; paint that is covered stops counting.
Host test: `ProgressFollowsWhatTheWallShowsNowNotWhatItOnceShowed`.

## Paper: what progress is measured against

Progress is painted cells over the cells that have something to paint. A cell whose design tone is as
light as bare wall (within `kPaperBand` of the design's 90th-percentile cell, and at least
`kPaperMinDesignLuma`) is **paper**: the pale fog around a dark figure. It needs no paint, so it is outside
both numerator and denominator (`PaintGrid::paper`, set in `buildPaintGridLocked`). Before this, a design
that was mostly pale could not read above its own dark share however well it was painted (device session
2026-12-07: a painted figure read 4%). Paper is only assumed on a light wall (capture-photo mean luma at least
`kPaperMinWallLuma`, or no photo); on a dark wall nothing is paper, because there the light cells are the work.
The three thresholds are unmeasured. Host test: `ASoftDesignPaintedInBlackSprayRegistersAsProgress`.

## Guards on every set

- **Wall exclusion list**: the bare wall, which is the **clean-wall photo** only (the wall before
  any doodle or paint). Its features are detected when it registers to the capture photo, placed
  on the wall plane through the capture camera, and projected into the live frame through the
  lock's pose. The wall's own texture is there from start to finish, so this list holds for the
  whole job. The Doodle (base features and close-ups) is never bare wall: it is for reloc, placing,
  sizing and transforming the overlay. Without a clean-wall photo
  there is no exclusion list. A design feature's live match is not
  counted when a bare-wall feature near it describes that live keypoint at least as well as the
  design does: that is the wall's own texture. The row stays observed, so its confirmation count
  resets.
- **Baseline margin**: the same set is matched again at four displaced placements of the design
  (shifted by at least 30% of the half-extent and three search radii). The true placement counts
  only when its matches exceed twice the displaced average. Chance-level agreement drops that
  tick's hits for the set (and the primary artwork's self-grow candidates from it).

## Pass B: change against the clean wall (`change`, id 11)

Optional. It compares the live wall with the **clean-wall photo**: the bare wall photographed before
anything was marked or painted. It asks which cells of the wall have changed, and whether the changed
region has the shape of the design. Colour plays no part in the second question.

- **The photo**: the round shutter on the Doodle grid screen (`ArViewModel.requestCleanWallPhoto`), saved to the
  project as `cleanWallUri`, and registered to the capture photo by feature matching and a RANSAC
  homography (`MobileGS::setCleanWallImage`; status none, pending, registered or failed). A photo
  given before the capture photo waits for it.
- **The instructions always carry the step**, whatever the switch says: the DOODLE GRID card says
  to photograph the bare wall with the shutter if the grid isn't painted yet, otherwise press
  Cancel. Cancel only puts the card and shutter away; tapping the marks works throughout.
- **The switch** is in **Settings** (not the diagnostics overlay), **off by default**, and nothing
  but the user turns it on (`SettingsRepository.changePassEnabled`). Even on, the pass judges
  nothing without a registered clean-wall photo.
- **Where it can run**: it needs the capture photo and a doodle whose frame is the capture
  camera's (an ARCore target made by the metric/plane path, or a project reloaded with its capture
  photo). A standalone SphereSLAM target, or an ARCore target made by a path that never installs the
  capture photo, has neither, so the pass judges nothing there; the clean-wall photo is still kept.
  A photo that cannot be registered (too few features, too different a view) is reported at once so
  it can be retaken. The part of the capture photo the registered clean-wall photo does not reach is
  no-data, never a repeat of its edge colour.
- **Shape rule** (`ShapeMatch.h`, unit-tested): a connected region of changed cells is paint when it
  lies inside the design (at most a quarter of its cells outside) and the design patches it touches
  are complete (nearly all seen cells changed), untouched, or few: at most two partial, or less than
  40% of the region in partial ones. A shadow or a hand cuts across many patches and spills outside
  the design, so it is not paint. Whatever colour the paint is.

## The CV view

`Settings ▸ CV view` (applies in AR) draws everything the passes are looking for over the design, so the
artist can see it. `MobileGS::renderCvPreview` composites it in the design's own pixel space: each
pass's targets as dots in that pass's colour (`passes::passRgb`), a ring while the wall has not yet
answered and a filled dot once it has, and the design cells already judged painted tinted green. A
second overlay quad in `ArRenderer`, with the design's placement and warp, textures it; a legend
(name, colour, found / looking for) sits at the top right. It is re-composited about once a second
while on. Passes whose targets are still being built simply have no dots yet.

## Planned

1. **More filters**: watercolor, Kuwahara, halftone, Voronoi, colour
   shifts. (The first twelve are in; see above.)
2. Per-pass diagnostics in the overlay.

Passes judge progress and how much to trust a lock. They do not localize until one has earned trust
against real locks.
