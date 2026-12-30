# UI revamp: Picture · Place · Paint

Source of truth for the design: the concept canvas (artifact 8FmSRDoJKThaAQxt3myqEv). Rules: Conveyance
(no instruction copy, elements report state, one Heroic Act per screen, reversible destruction).
Library: `com.github.HereLiesAz.convey:convey:0.8.16` (scrub fields, chips, switches).

## Target

- Modes: AR mural (stages Picture, Place, Paint) and Trace. Overlay is a silent fallback when AR cannot run.
- Picture: choose and adjust the image (tone, color, lines, subject). Heroic: Place on wall.
- Place: capture points (doodle), edges (outline), optional Mockup, fit the picture. Heroic: Lock to wall.
- Paint (locked): vertical drag = opacity; drag from the screen edge = curtain that holds on release;
  swipe from the curtain edge continues or reveals; hold = tray of convey scrub fields
  (Opacity, Light, Contrast, Color) plus Invert, Lines, Grid. Eye button restores the whole picture.
- The AzNavRail is removed. A tools sheet holds mode (AR, Trace), Projects, Export, Settings.

## Facts that shape the work (from reading the code, not measured)

- `EditorMode` is TRACE, MOCKUP, OVERLAY, AR, DESIGN and is also the nav route. Stages are a new layer
  above AR, not a replacement of the enum.
- Rail wiring is checked by `RailWiringSourceTest`, `RailIdUniquenessTest`, `RailIntegrityCheckTest`,
  `HelpItemsBuilderTest`, `ArRailBackendPolicyTest` and a debug-only `RailIntegrityCheck`. Removing the rail
  means retiring or replacing these in the same change.
- Three different locks exist: layer `isImageLocked`, `ModeAdjustment.isTransformLocked`, and touch lock
  `isTouchLocked` (freeze). Paint stage maps to transform-lock + proximity/pocket handling, not to freeze.
- Gestures live in `MainScreen.kt:1001-1083` (two stacked pointerInput blocks).
- Tone setters exist in `EditorViewModel` (`onOpacityChanged`, brightness, contrast, saturation, invert, outline).
- convey brings JetBrains Compose 1.12.2 and Material3 1.9.0 against the app's androidx ui 1.11.4 and
  material3 1.4.0. Gradle will take the higher versions. Unknown until resolved: what changes in `core:design`.
- No instrumented tests exist. Nothing here has been run on a device.

## Phases (each its own PR, each leaves main green)

- [x] P0 Spike: add convey, run `dependencyInsight` for compose ui, runtime, material3; `:app:compileDebugKotlin`.
      Gate: stop and report if material3 or ui bumps break `core:design` or the rail.
  Triage 2026-12-30: convey is in `libs.versions.toml` and `app/build.gradle.kts`; releases build.
- [x] P1 Foundation: brand tokens (ink, bone, accent), convey style, `Stage` model (pure, tested), stage switch.
  Triage 2026-12-30: merged (#2144), see Status.
- [x] P2 Paint gestures: pure gesture reducer (axis lock, edge curtain, hold) with unit tests; curtain clip in
      the overlay renderer; hold tray with `ConveyScrubField`; wire to existing tone setters.
  Triage 2026-12-30: merged and Eye button added (#2162).
- [x] P3 Place: chips (Points, Edges, Mockup), Lock to wall, Mockup inside Place.
  Triage 2026-12-30: merged (#2145). Mockup still routes to `EditorMode.MOCKUP`.
- [x] P4 Picture: new stage screen, tone fields, Place on wall.
  Triage 2026-12-30: tone tray and Place on wall (#2162).
- [x] P5 Remove the rail: tools sheet, mode switch, Projects/Export/Settings, retire rail tests and
      `RailIntegrityCheck`, replace with stage/tool tests. Largest risk; do last of the structural phases.
  Triage 2026-12-30: rail removed (#2145); the AzNavRail dependency stays for `AzButton`.
- [x] P6 Library, Settings, Trace restyle; silent Overlay fallback; first-run flow reduced to the app opening
      on a floating picture.
  Triage 2026-12-30: tokens and Overlay fallback (#2145). Library/Settings/Trace layouts were kept; the first run has since followed the later camera-only DRAW requirement.
- [x] P7 Strings in 15 locales, `docs/UI_UX.md` rewrite, `tasks/lessons.md`.
  Triage 2026-12-30: done (#2145).

## Decisions I am assuming (change any of these)

- Link/co-op (host, join, view, leave) has no home in the concept. Default: a "Link" tile in the tools sheet.
- Stencil, Align, flashlight (Light): Stencil moves into Picture tools; Align and Light go to Place chips' overflow.
- Onboarding: drop the scribble tutorial; the app opens on a floating sample picture.
- Step 3 of the concept (Hold to peek) is replaced by the curtain; there is no peek.

## Not verifiable here

Gesture feel, the scrub field's spring, bright-wall legibility and one-handed reach need a device.

## Status (2026-12-10)
~~~
P1 stage rules + palette ........ merged (#2144)
P2 paint gestures + curtain ..... merged + Eye button added (#2162)
P3 Place chips / lock ........... merged (#2145); Mockup still routes to EditorMode.MOCKUP
P4 Picture tone + CTA ........... tray (tone/color/lines, no opacity) + Place on wall CTA (#2162)
P5 rail removed ................. merged (#2145); AzNavRail dep kept for AzButton in Settings/Doodle
P6 tokens, Overlay fallback ..... merged (#2145); Library/Settings/Trace layouts & first-run scribble kept
P7 strings (15 locales), docs ... done (#2145)
~~~
Rule: nothing unusable is shown. GitHub compiles; fix what it reports.
