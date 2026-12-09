# AzNavRail DSL Configuration (v10.18)

> **Revamp note:** the AzNavRail host, rail items, reactive guidance and help overlay described below were retired in the Picture · Place · Paint revamp. Their actions live in the Tools sheet (`ToolsScope`, `StageChrome`); see [UI_UX.md](UI_UX.md). References to the rail below are historical.

GraffitiXR configures the rail in `MainActivity.kt` using the DSL split across three config functions.

## IMPORTANT: AzNavRail MUST be used within an AzHostActivityLayout container. The library enforces strict layout rules (safe zones, padding, z-ordering) and will throw a runtime error if AzNavRail is instantiated directly without a host wrapper (except when running as a system overlay service).

## Configuration Functions

The API splits settings across three dedicated functions:

| Function | Purpose |
|---|---|
| `azTheme(...)` | Visual appearance — active color, button shapes |
| `azConfig(...)` | Layout behavior — button packing, docking side |
| `azAdvanced(...)` | Feature flags — dragging, help screen |

## GraffitiXR Rail Pattern (from `MainActivity.kt`)

```kotlin
AzHostActivityLayout(navController = navController) {

    // Visual theme
    azTheme(
        activeColor = activeHighlightColor,
        defaultShape = AzButtonShape.RECTANGLE,
        headerIconShape = AzHeaderIconShape.ROUNDED
    )

    // Layout config
    azConfig(
        packButtons = true,
        dockingSide = if (isRightHanded) AzDockingSide.LEFT else AzDockingSide.RIGHT
    )

    // Feature flags
    azAdvanced(helpEnabled = true)

    // Mode host with sub-items (accordion hierarchy)
    azRailHostItem(id = "mode_host", text = "Modes")
    azRailSubItem(id = "ar",      hostId = "mode_host", text = "AR",      route = "AR",      shape = AzButtonShape.NONE)
    azRailSubItem(id = "overlay", hostId = "mode_host", text = "Overlay", route = "Overlay", shape = AzButtonShape.NONE)
    azRailSubItem(id = "mockup",  hostId = "mode_host", text = "Mockup",  route = "Mockup",  shape = AzButtonShape.NONE)
    azRailSubItem(id = "trace",   hostId = "mode_host", text = "Trace",   route = "Trace",   shape = AzButtonShape.NONE)

    // Dedicated help button (v7.60+)
    azHelpRailItem(id = "help", text = "Help")

    // App content — full-screen camera/canvas behind the rail
    background(weight = 0) { ArViewport(...) }
}
```

## `azHelpRailItem(id, text)`

Added in v7.60. Places a dedicated help button directly on the rail as a permanent item. When tapped, it activates the Info Screen overlay (the same overlay triggered by `azAdvanced(helpEnabled = true)`). Use this instead of relying on the auto-generated Help menu item when you want the help button always visible on the rail.

```kotlin
azHelpRailItem(id = "help", text = "Help")
```

## AzHostActivityLayout Layout Rules
AzHostActivityLayout enforces a "Strict Mode" layout system:

Rail Avoidance: No content in the onscreen block will overlap the rail. Padding is automatically applied based on the docking side.
Vertical Safe Zones: Content is restricted from the top 20% and bottom 10% of the screen.
Automatic Flipping: Alignments passed to onscreen (e.g., TopStart) are automatically mirrored if the rail is docked to the right.
Backgrounds: Use the background(weight) DSL to place full-screen content behind the UI (e.g., maps, camera feeds). Backgrounds ignore safe zones.

## Custom Components
We extend the Rail with Content {} blocks to render the Vertical Slider directly inside the flyout. This is crucial for opacity control without leaving the context of the rail.

## Reactive Guidance (the in-app tutorial)

As of AzNavRail 10.18 the onboarding tutorial is a **reactive, status-driven guidance graph**, not a scripted walkthrough and not a hand-built coach overlay. GraffitiXR declares the graph in `app/.../GuidanceDefinitions.kt` (`ConfigureGuidance`), called inside the same `AzHostActivityLayout { }` lambda as the rail items:

* `azStatus(id) { predicate }` — milestone nodes derived from app state (`gx.hasLayers`, `gx.hasActiveLayer`, `gx.hasWallPhoto`, `gx.hasDoodle`, …).
* `azEdge(from, to, …)` — transitions carrying the existing localized onboarding text; multi-line steps use `AzInstructionStep` with `advanceWhen`, and `AZ_ITEM_ACTIVE` / `highlightSelector` to point at the active layer.
* `azGoal(id, target, label, autoStartWhen = "az.screen.<MODE>")` — per-mode goals that self-activate on mode entry and complete (persisted by the library under `az_navrail_completed_goals`) once their milestone is reached.
* `azSuppressGuide(700) { gestureInProgress }` keeps callouts hidden during gestures.

The instruction overlay is mounted automatically by `AzHostActivityLayout`. The Help rail item (`item.help`) reads the host's controller via `LocalAzGuidanceController.current` to enable / replay the tour. *(An earlier version of this document pointed to `docs/AZNAVRAIL_COMPLETE_GUIDE.md` §9 for the full API — that file does not exist anywhere in this repository; the AzNavRail library's own upstream documentation is the authoritative source for its full API surface.)*

---
*Documentation updated on 2026-06-28 for AzNavRail 10.18 and the reactive guidance framework.*

### One tutorial surface at a time

The guidance graph is the tutorial. Everything else that explains something yields or is gone:

* **Capture step:** `DoodleCreationUi`'s own card is the only instruction while a target is being captured; the guidance graph is suppressed (`azSuppressGuide { isCapturingDoodle || ownTutorialActive }`). There is no separate in-capture hint.
* **After the anchor lands:** the `gx.hasDoodle -> gx.arReady` edge ("open a design via Design") is the only instruction. The old "Design your mural" dialog and "Target established" card were removed. The AR goal ends at `gx.arReady` (target AND design), not at `gx.hasDoodle`, so the controller does not complete it before that edge has run.
* **First launch:** the photo explainer, the DRAW/DETECT walkthrough and the no-ARCore explainer are the app's own first-run surfaces; `MainActivity` reports them as `ownTutorialActive`, so the graph waits until they are done.

`DoodleIncompleteOverlay` ("Target not locked") is an error state, not a tutorial, and stays.

### Where app UI goes (AzNavRail layout layers)

Per the AzNavRail library's upstream documentation ("Layout Layers"; the guide that used to be cited here does not exist in this repository): `background()` is the camera feed and sits beneath the entire `onscreen` book; app UI such as the close-up progress bar lives in `onscreen { }`, which the host pads to the safe zones and the rail. GraffitiXR's close-up progress bar ("Learning the wall up close: n of m") is top-centre in `MainActivity`'s `onscreen` block.
