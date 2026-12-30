# Steps: guided painting

Phases 1 and 2 are built (not yet run on a device or through Gradle); 3–5 are not. Researched 2026-12-30.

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

Inside **Paint**, not a fourth stage. One button, **Steps**.

| | |
|---|---|
| Source | Imported `.fux` sheets, in their paint order. Otherwise 2–8 tones cut from the picture. |
| On the wall | The current step alone, flat highlight. Finished steps off. |
| Strip | Numbered swatches in the step's real tone or sheet colour. Tap any. |
| Advance | **Done** and **Back**. The artist decides. |
| Cover under | Each step also fills what later coats will cover (default on: opaque paint). Off: exact areas. |
| Last step | Whole picture, to check. |
| Resume | Plan, current step and done steps saved in the project. |

Where we beat them: sheet colours from Stencil Artist, mural paint order, a hint from the camera when a step looks covered, and both phones in Link.

## Rules

1. **Never touch `design.bitmap`.** It is what tracking and progress are registered against; changing it zeroes painted cells. Draw the step as a display-only layer, as the grid is.
2. Never drive steps by sheet visibility. Use the solo view path.
3. Masks are 8-bit, built off the main thread, one at a time.
4. Every control has a `HelpTopic`; every string is in 15 locales; say "Doodle".

## Risks

- **A base coat can cover the whole Doodle at once.** With "Cover under" on, warn before step 1 and keep the phone watching.
- The engine compares paint with the *finished* picture. Undercoats may not read as painted, so camera hints can only suggest, never advance.
- The painted grid is coarse (24 columns), skips areas as light as the bare wall, and does not exist without ARCore. The hint is therefore AR-only.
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

### 3. Camera hint

- [~] JNI getter for the painted grid (dimensions + painted/paper flags only; no pixels). Implemented in draft PR #2231; pending merge.
- [~] Share of the current step's cells painted; at 85%: "Looks covered. Done?" The hint never advances. Implemented in draft PR #2231; pending merge.
- [~] No hint without a locked AR placement. Synthetic-grid tests cover the ratio, paper exclusion, threshold, stale-plan rejection and empty/malformed cases. Implemented in draft PR #2231; pending merge.

### 4. Link

- [~] New `Op.StepPlanChange` carries the plan/current index, never pixels or masks; protocol 13. Implemented in draft PR #2231; pending merge.
- [~] Local changes and first entry emit the op; remote changes persist and update the guest UI.
- [~] Guest policy bounds the plan; newer plan ops supersede stale queued ones. Codec, policy and outbox tests added.

### 5. Later

- Colour steps (not just tone), paint list with amounts for the wall's size.
- Order steps so the Doodle is covered gradually.
- Time-lapse markers per step.

## Decided

1. Cover under is on by default.
2. Tones only (plus imported sheets); no colour extraction yet.
3. The name is **Steps**.

## As built

- Implemented in draft PR #2231, not live until merge: the camera hint downsamples the current display-only mask to native grid resolution and compares it with painted/paper flags, only after the exact active plan's mask has rendered. At 85% it says "Looks covered. Done?" once for that step; no placement means no hint, and the artist still taps Done.
- Implemented in draft PR #2231, not live until merge: Link protocol v13 sends only the serializable `StepPlan`; masks and pixels stay local and are re-cut from each device's project picture.
- Offered in Paint (AR, locked), Overlay and Trace. Not in Mockup: it is a preview, and shows the whole picture.
- The highlight is neon green (`#39FF14`).
- `StepPlan.tones` is the blueprint's "count": sheet coats are counted from the picture.
- Camera-hint and Link paths are unit-tested but not yet verified on physical phones.
