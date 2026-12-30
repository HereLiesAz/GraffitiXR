# Learning: guided painting

Phases 1–4 are built (not yet run on a device or through Gradle); 5 is not. Code identifiers still say "step". Researched 2026-12-30.

## What Da Vinci Eye does

"Breakdown Mode" (iOS) / "Step By Step" (Android) splits any photo into grey tonal layers, one per step, like paint-by-numbers.

- Setup: step count (4–6 advised), exposure, "Cut Out".
- Cut Out off: layers stack. On: separate areas, darkest first.
- A numbered strip picks the step; only that area shows, in one highlight colour (four choices).
- At the end: preview, greyscale, original.
- Not found in any source: colour steps, per-step text, auto-advance, progress check.
- Their muralist app, Mural Maker, adds value stencils, a printable palette and multi-day resume. Its reviews complain of connection, anchoring and alignment faults.

Sources: [tutorial](https://davincieyeapp.com/how-to-draw-a-realistic-portrait-da-vinci-eyes-breakdown-mode/), [manual](https://davincieyeapp.com/da-vinci-eye-app-user-manual/), [Mural Maker](https://apps.apple.com/us/app/mural-maker-by-da-vinci-eye/id1548564015). Read through summaries; the app was not run.

## Ours

Inside **Paint**, not a fourth stage. One button, **Learning**.

| | |
|---|---|
| Source | Imported `.fux` sheets, in their paint order. Otherwise 2–8 tones cut from the picture. |
| On the wall | The current coat alone, flat highlight. Finished coats off. |
| Strip | Numbered swatches in the coat's real tone or sheet colour. Tap any. |
| Advance | By itself when the camera sees the coat covered. Numbers to move by hand; **Back** undoes. No Done button. |
| Cover under | Each coat also fills what later coats will cover (default on: opaque paint). Off: exact areas. |
| Last step | Whole picture, to check. |
| Resume | Plan, current coat and done coats saved in the project. |

Where we beat them: sheet colours from Stencil Artist, mural paint order, moving on by itself when a coat is covered, and both phones in Link.

## Lines first

Before the coats, the drawing is transferred stroke by stroke (UI_UX.md 1b).

- Passes: opensketch's long strokes, then anime's additions, deduplicated by distance (`LineLayers`). No contour (owner).
- Judging (`StrokeFollower`, pure): probes across the current stroke, read by the engine from the camera frame through the paint grid's pose (`MobileGS::setStrokeProbes`), against how the wall looked when the stroke began. Errs towards not advancing. Tolerance is the picture's long side / 70 to each side.
- State: `StepPlan.line/lineDone/lineTrail/linesOver/lines/lineKey`; `lineKey` drops progress if the strokes differ.
- Link: `Op.StepLines` (geometry) and the line fields of `Op.StepShare`, protocol 15.
- Not tried on a wall or a device: the thresholds in `StrokeFollower` are from synthetic readings only.

## Rules

1. **Never touch `design.bitmap`.** It is what tracking and progress are registered against; changing it zeroes painted cells. Draw the step as a display-only layer, as the grid is.
2. Never drive steps by sheet visibility. Use the solo view path.
3. Masks are 8-bit, built off the main thread, one at a time.
4. Every control has a `HelpTopic`; every string is in 15 locales; say "Doodle".

## Risks

- **A base coat can cover the whole Doodle at once.** With "Cover under" on, warn before step 1 and keep the phone watching.
- The engine compares paint with the *finished* picture. Undercoats may not read as painted, so where the camera cannot tell, nothing moves and the numbers are the way on.
- The painted grid is coarse (24 columns), skips areas as light as the bare wall, and does not exist without ARCore.
- Cut from a photo, tone areas can be too fine to paint. Smooth and drop specks, scaled to the size on the wall.

## Build

Each phase ships alone.

### 1. Plan and masks (no UI)

- [x] `core/common`: `StepPlan` (source, count, current, done, coverUnder) and pure mask logic, reusing `StencilTones`.
- [x] Speck removal by minimum size.
- [x] Save in `GraffitiProject`; keep it through both merge-on-save paths and `.gxr` export/import.
- [x] Tests: order, cover-under union, masks cover every pixel once when off, round-trip, old projects load.

### 2. Paint screen

- [x] Display-only step layer in `MainScreen.kt`.
- [x] Strip (reuse `StencilLayerBar`), Done, Back, step count, tones, cover under.
- [x] Entry in Paint; one-line first-time instruction; help topics; strings.
- [x] Tests: the design bitmap is identical before and after; `HelpCoverageTest`; `docs/UI_UX.md`.

### 3. Camera advance

- [x] JNI getter for the painted grid.
- [x] Share of the current coat's cells painted; at 85% it is ticked and the next shown.
- [x] Nothing moves without a placement. Tests with synthetic grids.

### 4. Link

- [x] New op carrying the step index and plan, not pixels; protocol 14.
- [x] The hand phone and tripod phone show the same step.
- [x] Tests: codec, guest policy, supersession.

### 5. Later

- [x] Colour coats: **Colour** splits by colour (CIELAB k-means) instead of tone; offered only for a picture with colour, never for sheets.
- [x] **Paint list**: an amount per coat and the total, when the size on the wall is known (anchored AR). One layer at 10 m² per litre, or 400 sq ft per US gallon; follows the units setting.
- [x] **Keep Doodle**: coats go smallest first, each only where its colour is final, so the Doodle is covered gradually. Cover under is hidden.
- [x] Time-lapse markers: each new coat holds one picture for a second with its swatch and number.
- [ ] None of these is checked on a device.
  Triage 2026-12-30: needs a device.

## Decided

1. Cover under is on by default.
2. Tones by default; colour coats by the Colour switch (supersedes "no colour extraction yet").
3. The name is **Learning** ("Steps" is too close to Da Vinci Eye's name for theirs).
4. No Done button or prompt; a covered coat moves on by itself.
5. No Freeze while Learning is on.

## As built

- Offered in Paint (AR, locked), Overlay and Trace. Not in Mockup: it is a preview, and shows the whole picture.
- The highlight is neon green (`#39FF14`).
- `StepPlan.tones` is the blueprint's "count": sheet coats are counted from the picture.
- Moving on (`StepHint`, `MobileGS::paintCells`): the grid is read once a second while Learning shows in anchored AR. A coat must first read under 50% painted, so an undercoat or an earlier session moves nothing. Each coat is judged only where its colour is final (its area less later coats), with Cover under on or off; the highlight still shows the union.
- Link (`Op.StepShare`, `StepLink`, protocol 14, replacing #2231's `Op.StepPlanChange`): the tripod phone judges and moves the shared plan on. Protocol 16 adds Colour and Keep Doodle.
