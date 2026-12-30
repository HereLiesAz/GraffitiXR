# Steps: guided painting

Blueprint only. Nothing here is built. Researched 2026-12-30.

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
- The painted grid is coarse (24 columns), skips areas as light as the bare wall, and does not exist without ARCore.
- Cut from a photo, tone areas can be too fine to paint. Smooth and drop specks, scaled to the size on the wall.

## Build

Each phase ships alone.

### 1. Plan and masks (no UI)

- [ ] `core/common`: `StepPlan` (source, count, current, done, coverUnder) and pure mask logic, reusing `StencilTones`.
- [ ] Speck removal by minimum size.
- [ ] Save in `GraffitiProject`; keep it through both merge-on-save paths and `.gxr` export/import.
- [ ] Tests: order, cover-under union, masks cover every pixel once when off, round-trip, old projects load.

### 2. Paint screen

- [ ] Display-only step layer in `MainScreen.kt`.
- [ ] Strip (reuse `StencilLayerBar`), Done, Back, step count, tones, cover under.
- [ ] Entry in Paint; one-line first-time instruction; help topics; strings.
- [ ] Tests: the design bitmap is identical before and after; `HelpCoverageTest`; `docs/UI_UX.md`.

### 3. Camera hint

- [ ] JNI getter for the painted grid.
- [ ] Share of the current step's cells painted; at 85%: "Looks covered. Done?"
- [ ] No hint without a placement. Tests with synthetic grids.

### 4. Link

- [ ] New op carrying the step index and plan, not pixels; protocol 13.
- [ ] The hand phone and tripod phone show the same step.
- [ ] Tests: codec, guest policy, supersession.

### 5. Later

- Colour steps (not just tone), paint list with amounts for the wall's size.
- Order steps so the Doodle is covered gradually.
- Time-lapse markers per step.

## To decide

1. Cover under on by default?
2. Tones only first, or colour steps in phase 1?
3. Name: **Steps**?
