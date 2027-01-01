# UI/UX Patterns & Gesture Control

GraffitiXR is designed for one-handed use while holding a spray can or a ladder. We do not use standard Android navigation (BottomNav, Drawers). Everything is driven by the **stage bar** and the **Tools** sheet at the bottom of the screen (section 1); the old navigation rail is retired.

## 0. Stages (revamp, in progress)

The editor is organised as three stages, **Picture · Place · Paint**, plus **Trace** as a separate mode. The stage is derived from state, never stored (`StageRules.stageFor`): no picture is Picture; a picture in AR is Place; a locked placement is Paint. Overlay is a silent fallback, not a stage.

* **Paint (locked):** drag up or down to change opacity. Drag inward from any screen edge (left, right, top or bottom) and the finger acts as a curtain, hiding the picture in the direction it travels; the curtain holds where the finger lifts, and a swipe from its edge continues or reveals. A vertical drag that starts away from the top and bottom edges is opacity. Touching the screen shows the four tone controls (Opacity, Light, Contrast, Color, built from convey scrub fields) with Invert, Lines and Grid; they stay usable while you paint and hide by themselves 4 s after the last touch or change.
* **Place:** chips for fit and mockup; the Paint tab locks. Undo, Redo and Reset work here; Reset shows once the design has been moved. **Last lock** puts a design that has moved back where it was last locked (position, size and angle, one undo step). **Width** shows the design's width on the wall (ARCore only) and takes a typed one.
* **Reopening:** a project saved with its placement locked opens straight in Paint (AR, still locked), not in Picture (`openingRoute`).
* **Device warning:** a pill in the top HUD stack, shown only while the battery is at 15% or less (or Android's low-battery warning) and not charging, the phone is thermally throttling, or the AR camera view has stayed under 20 fps. Hidden otherwise.
* **Leaving Paint:** tapping Place while painting asks for a second tap within 2.5 s, so one stray touch cannot unlock the design.
* **Grid (Paint):** equal squares (four across the shorter side) drawn over the design itself, for checking proportions against the wall. It is not the ARCore plane grid (Settings).
* **Gloves:** Paint and frozen controls are 56 dp; **Freeze** is one tap on the lock icon in Paint's bottom row, beside the flashlight.
* **Back:** on screens where an edge drag is the curtain, the middle 200 dp of each side edge is kept from the system Back swipe, and leaving for the Library takes two Back presses.
* **Picture:** choose or make the image and set its tone: a panel of convey scrub fields (Opacity, Light, Contrast, Color) and Invert and Lines switches, shown once a picture exists. Grid belongs to Paint.
* Palette: `BrandColors` (`core/design`), handed to convey as `GxrConvey.Palette` (`ConveyPalette`, convey 0.8.9+) so sheets, fields, notices, holds and cards draw in it too: black ground, white text, hot pink accent, cyan for AR guides, neon green for ok. The old app's scheme. Shapes: rectangles with an accent outline; chips use convey's `ConveyShapeSet.Rectangle` (0.8.8+) with `gxrOutline()`, and scrub fields are Square. Plan and phases: `tasks/ui-revamp.md`.

## 1. Stage chrome and Tools

* **Position:** the stage switch and the Tools button sit at the bottom of the screen, in thumb range. The camera or canvas fills everything else; nothing is docked to a side.
* **Rule:** a control that cannot be used right now is not shown. Stages you cannot enter, Place chips without a possible action and Tools entries that are disabled are omitted, not greyed.
* **Stage switch:** Picture · Place · Paint (see section 0). Trace, Mockup and Overlay have no stage; their mode actions remain in Tools, with Trace Freeze on the bottom lock icon.
* **Tools:** a sheet listing every mode (Design, AR, Mockup, Trace; Overlay only when AR tracking has failed or Overlay is active), each mode's own actions (Doodle, Light, Sunlight, Lock, Outline, Align, Link, wall photo, Gyro), design edits (Open, Stencil, Adjust, Balance, Invert, Blend, Outline, Isolate, Lock) and project actions (New, Save, Export, Share project, Load, Settings; **Share project** sends the editable `.gxr`, without locations, through the system share sheet — Export saves only a flat picture). The actions are registered through `ToolsScope` in `ConfigureRailItems` (MainActivity.kt); `StageChrome.kt` renders them.
* **Retired:** the AzNavRail host, its reactive guidance graph and its help overlay. The first-run walkthrough (draw a scribble, detect it) is independent of them and remains.

## 1a. One-time instructions and "?" help

Terse. Each instruction shows once (a `completedTutorials` key, so Reset tutorials replays it), as a `GxrPopup`, never over another popup or a running capture (`Instructions.kt`, `nextInstruction`):

| When | Says |
|---|---|
| First time Learning shows | "Trace the green line." |
| First time in Place with a picture | drag, pinch, twist; Paint locks it |
| First time in Paint | drag to fade; drag from an edge hides part, the eye restores; Freeze before painting |
| Then, with a Doodle | "Don't cover doodles all at once, and do it on camera." |
| First Recapture Doodle tap | what Recapture keeps and what may move; Cancel or Recapture |
| End of the first-run walkthrough | the scribble was practice; or, on timeout, the Doodle couldn't be read |

**"?" help:** a square "?" top right, on every screen (not while touch is frozen). Outlined is off; filled is on. While on, a tap shows what the control does and does **not** do it. Controls that only reveal more (stage switch, Tools, expanders, Settings, Back/Close/Next) still act. The camera view is explained and its gestures swallowed. `HelpTopic` is the list; `Modifier.helped(topic)` applies it. The app's button, chip, popup, dialog, Tools-entry and settings-row components require a topic, so a new one won't compile without help; `HelpCoverageTest` catches hand-built clickables and missing translations. Not covered: folder rows inside the Tools menu, system dialogs and pickers, and screen-reader activation (it acts as usual).

## 1b. Learning: painting one coat at a time

**Learning** is a chip in the bottom chrome's action row, offered in Paint and in Overlay and Trace (the fallbacks where painting happens). Filled while on; tapping it again leaves, keeping the progress. Not offered in Picture, Place or Mockup: those show the whole picture.

- **Coats.** Imported `.fux` sheets (the visible ones) in their paint order; otherwise 2–8 grey tones cut from the picture (4 to start), dark to light for a mostly dark picture and light to dark for a mostly light one. No colour extraction.
- **On the wall.** The current coat alone, in flat neon green (hot pink marks controls, cyan marks AR guides). It sits where the picture sits, with the picture's placement, transform and opacity, the mode's tone fields, the curtain and the grid. It replaces the picture on screen only; tracking and progress keep reading the untouched design.
- **Top of the screen** (in place of the sheet bar), for someone who has never painted: the current coat's colour as a large swatch beside one sentence ("Paint this colour" or "Paint this shade"), a dot per coat (ticked once painted; tap one to go there), and **Show the whole picture**, which becomes **Back to painting**. No layer wording and no settings. Hidden while frozen or capturing; the highlight stays.
- **Asked once, when painting begins** (a popup after the sketch, over an unpainted plan, once per run): **Colour** and the paint list. **Start** begins; Cancel leaves Learning. **Cover under** stays on and the number of shades stays at its default; neither has a control.
- **Colour** (asked before starting; only for a picture with colour, never for sheets): coats are colours instead of tones.
- **Paint list** (only in anchored AR, where the size on the wall is known): shown with the starting questions. An amount per coat with its colour code, the total, and the assumption: one layer, 10 m² per litre or 400 sq ft per US gallon, following the units setting.
- **Time-lapse marker:** while recording, each new coat holds one picture for a second with its swatch and number.
- **Base coat warning.** Part of the starting popup while Cover under applies: coat 1 covers almost everything; don't cover doodles all at once, and do it on camera.
- **Specks.** Tone areas are smoothed and areas under about 2 cm on the wall (a small fraction of the picture when its size is not known) join their neighbour. Sheets are left as drawn.
- **Kept.** The plan, current coat and ticks are saved in the project and travel in `.gxr`. A different picture, effect, sheet set or number of tones starts again. The masks are never stored.
- **Moving on.** There is no Done button and nothing to confirm. When the camera sees the coat covered it ticks it, says "Coat 1 covered." and shows the next. Tapping the next dot does the same by hand; jumping elsewhere ticks nothing. **Back** shows the coat before and unticks it; a coat gone back to is not moved on from unless it is seen mostly unpainted again.
- **When the camera can tell.** Only in AR with the surface anchored. The coat must first have been seen mostly unpainted, 85% of its grid cells must read as painted, and at least two thirds of them must be ones the engine judges (not as light as the bare wall, not off the outlined surface). Each coat is judged on its own area only, where its colour is the picture's final one (its area less what later coats go over), with **Cover under** on or off; the wall still shows the whole highlight. A coat with too little of its own to see stays for you to move on. Everywhere else (and in Overlay and Trace) the numbers are the way on.
- **No Freeze, except in Trace.** While Learning shows, Freeze is not offered in Paint, AR or Overlay, and a screen already frozen when it opens (from either phone) is unfrozen. In Trace it stays offered: a hand on paper needs the picture locked. Leaving Learning brings Freeze back. The screen still locks while the proximity sensor is covered.
- **Link.** Both phones show the same coat, and a number, Back or a setting on either moves both (also with the hand phone in view-only mode, where the strip sits over the tripod's view). Only the plan travels, never pixels. The tripod phone judges what is covered. A hand phone whose picture or sheets differ shows no coat and says so.

### Lines first

Before the coats, on the anchored screen (Paint in AR), the drawing goes onto the wall one stroke at a time.

- **Two passes.** The construction, then the additions. The count is "12 / 80 · Pass 1".
- **On the wall.** One colour. What is left of the current stroke glows; what the camera has seen drawn of it, and finished strokes, are dimmed; the rest of the pass is faint. Every visible line is the sketch's own pixels.
- **Advance.** By itself, when the camera has seen the stroke mostly drawn. No Done button.
- **By hand.** Tap a line on the wall to draw that one instead; tapping the next one in order ticks the one left. **Back** undoes.
- **End.** The sketch always comes first. The bar says "Trace the glowing line" and a line count, nothing of coats or colours. After the last stroke painting begins by itself; **Go to painting** goes there early.
- **Touch, in Trace.** With the screen frozen, contacts read through the paper are followed along the current line (`TouchFollower`): a line most of which has been gone over, by a contact that moved along it, is ticked on lift and the next shown. Contacts away from the line are ignored. What a phone reads through paper is untested.
- **Where.** Every screen Learning works on. Anchored AR moves on by the camera and frozen Trace by touch; in Overlay, and unfrozen Trace, tap the line to draw next. With no line model, Learning starts at the coats.
- **Link.** The camera phone sends its strokes as geometry (`Op.StepLines`); the hand phone shows the same stroke with its own picture's pixels, and can tap or go back. Without the model it shows no strokes, only what Learning shows otherwise.

## 1c. Lines: a drawing, not a filter

**Lines** shows two line networks' own sketches of the picture (opensketch and anime styles) laid over each other (the darker ink at each pixel), searching strokes and all, as alpha lines (`LineArtExtractor`). Nothing is thresholded, thinned or redrawn. The first time it is turned on with a model missing, a popup gives the size of what is missing (34 MB for both) and asks: **Download** or **Not now** (not asked again until the app restarts). A missing model drops its share; with neither, Lines is the old pencil effect. Once downloaded it works offline. Credit: Settings > App information.

For going through the drawing stroke by stroke: `EditorViewModel.designLineDrawing()` gives the sketch plus its strokes (`LineArt`, picture pixels, with lengths): first the long strokes of the opensketch map (the construction), then only what the anime map adds that is not already there (`LineLayers`), each pass longest first. The strokes are geometry only and are never drawn; `LineDrawing.reveal(indices)` shows the sketch's own pixels in a band around the chosen ones.

## 2. The Viewport & Gestures

The screen is divided into two layers: The **AR World** (Camera) and the **Overlay** (Image).

### AR Mode (Scan & Project)
* **Move Device:** Translates the camera in 3D space.
* **Terminology:** **Doodle** is what the artist paints on the wall for the app to find, and what GraffitiXR's own engine captures from them (formerly "target" / "fingerprint"). **Target** and **fingerprint** now belong to SphereSLAM, where they mean different things; see [SphereSLAM terminology](SPHERESLAM_ARCORE_SIDECAR.md#terminology).
* **Tap Wall:** Places the "Anchor" (Origin point). A plain tap on its own does **not** start Doodle capture — first select **Doodle** in Tools (under AR) to arm tap-to-place, then tap the Doodle to capture and lock the anchor.
* **Align (Modes ▸ AR):** matches the design against paint already on the wall, in the Doodle's capture photo (ignoring the wall's own texture when a clean-wall photo was taken) and in the Doodle itself once paint covers it, using the same design features the Doodle builder makes (the artwork's own, every design filter's target set, and the inverted design), so paint that only resembles a stencilled, posterized or sketched version of the design still aligns. It then moves, turns and scales the design onto that paint (`MobileGS::autoFitDesign`, also run once automatically after a new Doodle or design). Asked for, it takes any fit that is possible: three or more matches agreeing on one move, with no limit on how far it moves, turns or scales the design (the automatic fit, which nobody asked for, still waits for a confident one). With no possible match it moves nothing and says so; with nothing to match yet (no design, Doodle photo or placement) it says that instead. A tap while it is matching is ignored, a design still being registered is waited for, and a fit is dropped if the design, Doodle, capture photo or placement changed meanwhile (a tone edit does not count). Align and the automatic fit never run at once, and Align waits for the design's filter sets to finish building. A pinned placement is never moved (pinned during the match shows the locked notice), and Align never changes the design's tone. Align is off in standalone (its Doodle is a page frame the paint match cannot fit) and while no design is visible.
* **Doodle explainer:** the first time capture is armed outside the first-run walkthrough, a popup says what a Doodle is, once. The capture button is a round, unlabelled shutter at the bottom of the screen (filled cyan once a bare-wall photo is kept; pressing again retakes it). Leave Doodle capture with Back.
* **Standalone (no ARCore):** **Doodle** in Tools opens the shared capture flow, the same one ARCore uses; the current wall target keeps tracking until the new one is saved, so backing out changes nothing. **New Target** (while a loaded target is not yet tracking) and **Recapture** do the same. A Link guest keeps the session's wall frame and gets none of these. The tracking status and its actions (Copy Diagnostics, Recapture / New Target, the sweep hint) render on screen, never in the camera background.
* **Target width (standalone):** after rectifying, the width prompt follows Settings → Units: metres, or feet and inches (`12' 6"`, `12 ft 6 in`, or decimal feet). The accepted range is shown in the active unit and the value is stored in metres. "Continue Without Physical Scale" skips it (normalized units, not metres).
* **No ARCore:** on a device without ARCore (with *Use ARCore* on) a one-shot tap-to-advance explainer appears the first time you are in the editor with no dialog open, explaining that AR uses standalone wall tracking. It is announced as a button ("Next"/"Done") and each line is read once; it never shows on ARCore devices.
* **Photosphere:** the standalone photosphere covers the whole sphere (24 × 6 tiles of 15° × 30°), ceiling and floor included.

### Edit Mode (Image Manipulation)
When an image is selected:
* **1-Finger Drag:** Pans the active layer. Always live via gesture detection — there is no "Move" tool to select first; any transform gesture (`BeginGesture`) also auto-dismisses an open panel. Use **Lock** in Tools to freeze pan/zoom/rotate for a mode when you need to protect a reference from accidental drags.
* **2-Finger Pinch:** Scale the image.
* **2-Finger Twist:** Rotate the image.
* **3-Finger Swipe:** Not implemented — no such gesture exists in the current code. (Removed from this doc; previously described as wiping the confidence map / resetting SLAM.)

## 3. Visual Feedback

### The Confidence Cloud (removed)
This section previously described a **Heat Voxel Cubes** visualization (red/yellow/green
confidence-tinted voxels). That subsystem has been deleted — the code's own comment on the relevant
confidence computation now says "voxel/splat map deleted," and it returns a hardcoded `0.0` always.
There is currently no voxel/confidence-tinted visualization in the app.

### The Lazy Grid (removed)
This section previously described a projected grid-line overlay that snapped to the dominant plane
found in the confidence map. It was deleted along with the confidence map it depended on (see
`docs/AUDIT.md`); there is currently no grid overlay in the app.

---
*Documentation updated on 2026-08-07 to correct rail hierarchy, guidance, target-creation, gesture, and
visualization claims against current source.*

*Documentation updated on 2026-09-22: corrected the rail's default docking side (left, not right —
`isRightHanded = true` maps to `AzDockingSide.LEFT`); corrected the reactive-guide TODO, which claimed
the auto-start trigger was dormant — `GuidanceDefinitions.kt` registers `autoStartWhen` per mode and it
does auto-start on mode entry; and marked "The Lazy Grid" as a removed feature, consistent with
`docs/en/screens.md`.*

### Saved-target search status
In AR with a saved target that is not matched yet, the top-right pill says "Looking for your target...";
after 6 s it adds a turn/tilt hint from the compass attitude saved with the target (coarse prior only,
cannot place the overlay; omitted when the heading is unreliable), and after 20 s a "Recapture target"
button. See FEATURE_REFERENCE.md, "Saved-target search status and direction hint".

## Project dialogs (2026-09-06)

Settings uses a modal window so its covered rail cannot open another action. Project creation
navigates only after persistence succeeds. Save waits for the wall map and editable manifest,
keeps its dialog open on failure, and does not export an image or archive. Export saves an image;
Share Wall produces a portable `.gxr`. Importing an existing id creates a separate library copy.

## Settings accessibility and language (2026-10)

The Language picker is a radio group: the current language shows a radio button and is announced as
selected, not just tinted. Selected canvas-colour/glow swatches and the Developer section's
expanded/collapsed state are announced in the active language, and every Settings string (including
the crash-report token dialog) is localized — 15 `values*` directories, now including Russian
(`Русский`) in the picker. The Anticipation sliders are labelled by geography: **Longitude** is the
number of meridians (the stored `latitude` field), **Latitude** the number of circles (the stored
`longitude` field); the stored names are unchanged. A Knob adjusted through an accessibility action
(TalkBack set-progress) is recorded for undo and saved exactly like a drag or double-tap.

## Convey first

Every UI component is a convey composable unless convey has nothing for the need. In use: `ConveyChip` (buttons, stage pills, Place chips, Lock, Tools entries), `ConveySegmentedControl` (stage switch), `ConveySheet` (Tools), `ConveyScrubField` (tone controls), `ConveySwitch` and `ConveySlider` (Settings, tray), `ConveyCard` (project cards). Migrated: confirmations and forms (`GxrDialog` is now a `ConveySheet`; deleting a project is a `ConveyHold` on the project card itself (an X, held, no popup); sheets confirm with a plain button; an action that cannot be taken yet is not shown), the save-project name and the crash token (`ConveyField`, the token masked), progress (`GxrYieldBar`, a `ConveyYield`), and HUD messages (`ConveyNotice`). One `ConveySystem` sits at the root (`GraffitiXRTheme`) in the app's palette and shapes. The standalone reference-width field is a `ConveyField`, the Stencil layers sheet a `GxrDialog` of `ConveySwitch`es, and every button a `GxrButton`. Still not convey: the HUD text pills drawn over the camera, icons, plain text.

## Buttons share one height; icon buttons keep their box

Every text chip and button is `GxrConvey.ControlHeight` (44 dp, the stage switch's height). ConveyChip draws at its label's natural height, so `GxrChip` gives the label a fixed minimum height, centres it and sets one text style (`labelLarge`); a label's own style or a count suffix no longer changes the chip's height. Icon-only buttons are `GxrIconButton`: a `GxrChip` holding the icon, so they keep the outlined box and the same 44 dp height (selected fills with the accent, like any chip). Decision: the box stays; borderless icons were only a passing thought. The Tools gear is convey's `ConveyMenu` trigger and keeps convey's own look.

## One function, one place

The Tools menu is a convey `ConveyMenu` drop-up (gear icon trigger, `iconOnly`; folders are nested options). It does not repeat what the stage chrome offers. Not listed there: Design and AR entries (the Picture/Place/Paint bar), Mockup, Doodle and Surface Outline (the Place chips), the AR lock (Lock to wall), and Invert, Lines and tone adjustment (the tray). They still exist as registered tools, because the chips and buttons call them; `CHROME_OWNED_TOOLS` and `CHROME_OWNED_MODES` in `StageChrome.kt` are the list. The "Place on wall" and "Lock to wall" buttons are gone: the Place tab and the Paint tab do that (tapping Paint from Place locks the placement). A new control goes in one place only.

## Overlay

Overlay is a fallback (offered only when AR cannot track) and has no stage, but it has AR's adjustment tools: the tone tray with opacity is always up when there is a picture, and a drag that starts at a screen edge pulls the curtain along that axis, with the eye button to show the whole picture again. A drag that starts anywhere else still moves the design. The curtain is drawn in Compose here (`MainScreen.kt`), not in the AR renderer's shader.

## Place: Doodle first, then Edges

Place has two ways to capture: Doodle, and Edges (outlining the wall or canvas edges). They are independent and can be combined: on a new project both are offered at once, and starting Edges places the wall anchor itself. Once a Doodle exists and Edges can be marked (the wall is found), the Edges chip takes the Doodle chip's place and Edges starts by itself, including right after the capture (once per visit, and not on a placement already locked); the Doodle is then made again from Tools. A Doodle and an outline can both be made, one after the other (an outline's saved shape and a Doodle live side by side; switching drops only an unsaved outline in progress). The Doodle always starts first on entering Place; Edges starts by itself only once a Doodle exists, or where no Doodle can be made (when a Doodle or the surface edges already exist, which of them is named and the user is asked: use it, or capture again (unless a placement is already kept: then the Doodle and that progress are shown instead, and nothing is asked); Place never skips ahead to Paint on its own). It waits until its mode is ready, fires once per visit, and never overrides a capture already running. In Mockup both chips show too. The stage chrome stays up while Doodle capture runs (the flashlight chip, the stage bar and the Doodle/Edges chips are all still there; the capture's own controls sit above it) through the whole capture, review included (Retake and Confirm sit above it). There is no second flashlight chip on the capture screen: one function, one place.

A project with saved Edges and no Doodle is tracked by the Edges: on reopen, and after tracking is lost, the app finds the wall again from the corners it saved and the compass, with no Doodle capture, and the design, paint progress and capture photo come back the way a Doodle project's do. Point the phone at the outlined wall (at least three corners in view helps most). The compass sets the turn of the wall, so if the outline looks turned against the wall, outline the Edges again. With a Doodle present, the Doodle finds the wall as before; if it cannot (dim light), the Edges give a rough placement until it can, and the Doodle takes over the moment it does.

## Circle the Doodle

Doodle capture is a lasso, not a tap: the hint reads "Circle your Doodle to capture it." and the artist draws a closed loop with a finger around the marks. The stroke shows live as a thick hot-pink line, and clears on release (`CircleGesture.kt`, `detectCircleOrTap` and `CircleLassoOverlay`; the maths is pure, in `core/common` `CircleCapture.kt`).

* The stroke is classified by its LOOP, not its raw shape (`classifyLasso`). Every self-intersection of the stroke (segment against segment, on the unthinned points) closes a loop: the crossing point and the path to the crossing's second visit. The tails before and after are dropped, so a stroke that starts a little away from the Doodle, or overshoots and crosses itself, takes just the circle. Of several loops (a figure-eight, a re-trace) the one with the largest area that passes the thresholds wins. With no usable crossing the stroke must close instead: its end lands within 25% of the loop's bounding-box diagonal of an earlier point (the start, or, when the start is a stray tail, the nearest earlier vertex), and the largest such closed sub-path wins. An open stroke is a plain tap.
* The thresholds apply to the loop's own bounding box: its longer side at least 15% of the shorter screen side (the shorter side at least 7.5%), and it encloses at least 20% of the box. The loop's centroid is the capture "tap" (depth, support anchor, wall-plane hit-test and standalone placement are unchanged) and its polygon (at most 64 vertices) limits the marks. The tails never reach the mask or the centroid.
* On release the whole stroke stays faintly hot pink and the taken loop is drawn thick in hot pink, fading out over about 400 ms (`CircleLoopHighlight`), so the artist sees what was taken.
* A short touch, or a drag that is not a circle, behaves exactly as the old tap did: the tap point, the whole frame.
* After the mark mask is built, everything outside the circle is cleared. The polygon goes from the screen into the upright capture photo with the camera view's `FILL_CENTER` crop (`mapPolygonToFrame`), the same for ARCore (the capture is rotated upright first) and standalone. The confirm path keeps features where mask alpha is above zero, so only features inside the circle are kept; the erase tools work on the restricted mask. The review's keypoint overlay still scans the whole photo.
* While a capture waits for its gesture the stage chrome draws "Circle your Doodle, or mark the surface's" directly above its Edges chip, so the sentence reads into the chip and the word is not repeated. The Edges tool stays available during that wait (its action cancels the tap mode first); where the chip is not on screen, the capture screen draws "Circle your Doodle to capture it." above its own buttons at the bottom instead. The review screen draws no HUD over itself; its hint sits under the counts and the "?", and Retake and Confirm sit on the stage chrome.
* How the app judges what the circle meant (pure rules in `CircleIntent.kt`, constants `INTENT_*`, tested in `CircleCaptureTest`):
  * Whole marks: marks are connected components of the mask. A mark stays whole when at least 50% of its area is inside the circle or its centroid is; otherwise it is dropped whole. A circle never keeps half a mark.
  * C-shapes: a stroke that sweeps at least 280 degrees about its own centre and is roughly round (radius varies by at most 30% of the mean) is a circle even if it ends well short of its start; the chord closes it. Short arcs, lines and zigzags are still rejected.
  * Spirals and double laps: a stroke winding 1.5 turns or more uses its outermost lap (the largest area), never an inner one.
  * Loose circles: with no mark inside, the circle is grown once by 12% of the shorter frame side and tried again.
  * Stray marks: a selected mark under 10% of the median selected area and farther than 10% of the shorter side from every other selected mark is dropped as wall texture; something always remains.
  * Big loops: a loop enclosing more than 85% of the frame means "take everything": no clipping and no hint.

~~~
// the same rules, as code: restrictMaskByIntent(mask, w, h, polygon) -> LassoRestriction(mask?, outcome)
~~~

* A circle with no marks inside keeps the whole-frame mask and shows "No marks inside your circle. Using the whole photo." instead of failing.

## One wall photo

The blank-wall photo and the Mockup wall photo are the same idea, so they are shared. A blank-wall shot taken in Doodle capture becomes the Mockup background automatically when there is none. Entering Mockup with no background fills it from the blank-wall photo, else the Doodle's capture photo, once per project per session (so Clear stays cleared). Both only ever fill an empty background. The other way is asked, not assumed: a photo taken in Mockup is offered as the blank-wall reference only while none exists, because it changes what the painted-area check compares against and was not taken through the AR view. A gallery file is never offered; a Doodle cannot be made from a photo, because it needs the live camera pose and wall plane.


## New project: photo first

New project opens the photo picker straight away: there is no name screen in front of it. Once a photo is picked, a small popup asks for the project name, filled with the photo's own file name (no extension) so Save alone is enough. Cancelling the picker cancels the new project. The pick waits until Save has created the project and it is live, then becomes its design (it can never land on a project that was open before).

## Top HUD is one stack

The read-only items at the top of the AR screen are rows of ONE Column in `MainActivity`, never pinned one by one with their own `Alignment` and fixed padding (they overprinted when two were up together). Top to bottom:

~~~
[ distance (start) ........ reloc badge (end) ]
[ close-up build progress (centred, wraps)    ]
[ low-light pill (centred)                    ]
[ CV legend (end)                             ]
[ diagnostic stats (start, opt-in)            ]
~~~

The camera-permission banner and Link's syncing badge are rows of it too, and the standalone tracker's status starts below the stack's measured height (never under the "?" button).

There is one rotation-axis read-out (`GestureFeedback`, up during a gesture and after the axis is cycled), in a fixed-height slot below the HUD; the colour-balance knobs sit under that slot.

Add a new top item as another row there, with its own condition; do not give it an `align`. The outline's readout chip is a full-screen overlay, so it starts below the stack's measured height. Capture hints (`DoodleHint`) use the same `HudScrim` pill as the rest of the HUD. While Doodle capture is up the stage chrome is not drawn, so the capture screen carries its own flashlight chip (same chip as the stage chrome, shown only where the light tool is available, on the same side, mirrored for left-handed), because the dark-wall pill tells the user to turn the light on.

## Bottom is one stack

What is pinned to the bottom of the screen (the "no Doodle" card, the saved-target search, the Link and glasses banners) is one Column in `MainActivity` sitting on the stage chrome's measured height, never at fixed offsets of its own. It stands aside while a capture has its own controls there. The standalone tracker's capture button and corner screen, and the AR explainer, keep above the chrome too; the motion coach is centred between the HUD and the chrome (smaller where that is short). Transient messages (`HudMessageHost`) take the same height and show above the chrome.

**Short screens** (window under 520 dp tall: a phone in landscape, split screen) get a compact stack (`stageChromeLayout`): tighter spacing, the Place chips and history chips in one row, and, from 560 dp wide, the tray's switches beside its fields. Under 340 dp the part above the stage bar scrolls.

The **off-screen arrow** orbits the middle of the area between the top HUD and the bottom chrome, 150 dp out, drawn closer where that area is too small (`offscreenArrowRadius`).

## Sheets cover the chrome

The stage chrome stays up through capture, but not under a confirmation sheet (first-run photo, replace design, stencil layers, clean-wall ask, save, new project, crash report, the Link host code, glasses pairing and calibration): those are full-screen layers with their own buttons, and the chrome would draw over them.

A tap, or a release before the hold completes, on a project's delete control says "Hold ✕ to delete" (a HUD message), so the control explains itself without a popup.

## Popups and sheets

`GxrPopup` is a real popup: a small black panel with the accent outline floating over a dimmed screen, actions at its foot, tap outside or Back to dismiss. It is for quick questions (the project name). `GxrDialog` stays the full-screen convey sheet for longer content (first-run photo, replace design, stencil layers). The project-name entry is a popup, not a screen.

Capture belongs to Place. Because the chrome stays up during capture, moving to Picture or Paint ends a running Doodle or Edges capture. A capture *started* in Picture or Paint (**Recapture Doodle** on a returning project, which opens in Paint) runs there, and the placement stays locked.

## Library intro

The library shows only the title above New, Import and Settings: no description paragraph. With no projects it says 'No projects yet' and lists the three modes that need no surface (Overlay, Mockup, Trace); the walkthrough lines about New, the editor, the Design menu and AR are gone (the stage bar and Place already say it). English only; other locales still carry their old text.

## Settings: only what can be used

Diagnostics layer switches (feature points, plane grids, point cloud) show only while the Diagnostics overlay switch is on. Change detection shows only when the project has a clean-wall photo (`hasCleanWall`); its label no longer carries the "(needs a clean-surface photo)" note. The SuperPoint speed test is a developer benchmark and shows only in debug builds (the `developerCrashUpload` gate). The Developer section's other rows (ARCore depth, monocular depth, ambient scan, CV view, camera FPS, doodle features) stay behind the collapsed Developer header. Coverage glow style cycles on tap (a `SettingsItem`: label left, value right, no chevron).

Rule: any screen set up like a popup (a title, a sentence or short form, one or two actions) is a popup window. `GxrDialog` is now a `GxrPopup`, so the first-run photo prompt, replace design, stencil layers, the clean-wall ask, language and token dialogs and the rest are all popups; the full-screen Settings panel and the Tools menu are screens/menus, not popups.

History: Undo and Redo are icon buttons, hidden until one of them has something to do; then both show together (the idle one dimmed and inert). Reset stays a text pill that appears only when there is something to reset.

Settings swatches: the canvas background offers greys from black to white plus a grey checkerboard (stored as a transparent-grey sentinel, drawn as a pattern); the coverage glow colour offers six very bright neon colours sampled from the app icon (lime A3F33F, cyan 03D3FA, orange FD690A, hot pink FB2799, violet A246E5, periwinkle 6C7CFC). English labels only.
- Library screen: no explanatory text; with no projects it shows only the title, New, Import and Settings.
- Frozen: three finger-downs within 1.5 s bring the unfreeze hint back for 3 s (TouchLockOverlay.onTouchDown).
- Frozen AR: the Paint stage's own gesture reducer (`PaintGestureReducer`) runs under the lock, so frozen and Paint cannot drift apart: one finger from a screen edge pulls or moves the curtain from any of the four sides; two fingers dragged vertically anywhere change opacity (300dp = 1.0). Every other touch is blocked. Frozen Trace blocks everything: a hand resting on the paper must not move the curtain or the opacity.
- Unfreeze: Volume Up, Down, Up, Down within 3.5 s; each accepted press is felt.
- Stencil layers: in Paint, Trace and Overlay with an imported stencil, Volume Down steps All → 1 → 2 → … → All and says which is up, frozen or not (the layer row stays hidden while frozen). A Down within 3.5 s of an Up is an unlock starting and does not step. Elsewhere, and with no stencil, the buttons are unchanged.
- Screen: stays on in AR, Overlay and Trace (and while frozen), not in the Library. Covered for 3 s in AR Paint or AR (pocket), it dims to minimum until uncovered. **Tools ▸ AR ▸ Sunlight** holds full brightness in AR and Overlay (85% on a low battery) and is remembered.
- Felt: freeze, unfreeze, the overlay finding the wall, and losing it for more than 1.5 s. These follow the phone's touch-feedback setting.
- Frozen: when the image goes off screen (the same test the direction arrow uses) the curtain resets and the chosen opacity is remembered; turned back, the artwork fades in to that opacity from full over 600 ms.
- Anticipation: latitude, longitude and roll all start at 2 and go no higher than 5.
- Settings: every option carries a one-line plain explanation under it (`settings_help_*` strings; `SettingsItem`/`SettingsSwitch` `description`, `SettingNote` for sliders and swatches). English only. A new option ships with its explanation.
- Tools menu: Settings is its own top-level entry registered last, so it sits at the bottom of the drop-up (it used to be inside Project).
- Frozen: the stage chrome collapses to the flashlight (still visible and usable in AR and Overlay) and a lock icon beside it; tapping the lock shows the unfreeze key-combo hint (unfreezing stays on the volume keys). The blanket touch blocker no longer covers the frozen state, so the curtain, opacity and rapid-touch gestures reach TouchLockOverlay.
- Tools menu: no folder per mode. Open, Stencil and Edit (Balance, Blend, Isolate, Lock) stand on their own, then the current mode's own tools (with Link as one group), the ways into Overlay and Trace, Project and Settings. Stencil sends the user's picture to Stencil Artist and imports every sheet back from its `.fux`.
- Stencil layer row (top of screen, imported stencils): All, then numbered colour swatches; a swatch shows that layer alone. Hidden while the screen is locked or capturing.
- Stencil layers: hide any combination of a stencil's layers; tap a layer's name to adjust it alone in the tray (the tray names it), tap again for the whole picture. Moving, scaling and rotating apply to all layers at once.

## Flashlight brightness

With the flashlight on in Overlay, or in AR on a phone without ARCore, a scrub field above the stage bar (on the flashlight's side) sets how bright it is (`TorchStrength.kt`). It is shown only on phones whose torch has more than one level. ARCore AR has no such control: ARCore holds the camera and offers the torch on or off.

## Shared camera (experimental setting, off by default)

Settings > Shared camera runs ARCore AR on its shared camera (`SharedCameraHost.kt`). Scrub fields then set exposure and, with the flashlight on (Android 15+ phones whose torch has levels), its brightness. Toggling it saves the project and restarts the app. It costs the depth sensor, and is skipped with dual-lens depth or in camera safe mode. Both controls replace the camera's repeating request while ARCore is running, which Google's docs say an app must not do: if tracking suffers, turn the setting off. Turning the flashlight on or off, or leaving and returning, resets both controls.

## Motion coaching in AR

A drawing of the phone and the path it should take moves the way the artist should (`MotionCoach.kt`): turn all the way round while looking up and down (ambient scan), rock the top of the phone from the wrist while the arm moves it side to side, and toward and away, (one-lens phones, nothing mapped yet), side-to-side arcs then a wide tilted orbit (little of the wall mapped), move closer, rise and dip, or point back (tracking lost, or the saved target not found yet). Each carries one line of instruction. In Link, a guest is shown finding the host's marks, a host's code screen turns the phone to the partner, a dropped link walks it back to the other phone, and the code scanner carries the instruction alone (it is a separate screen). It sits mid-screen, takes no touches, and hides while capturing, outlining, once the wall is anchored and found, and with the HUD hidden.

## Link tutorial

The first Host or Join shows four steps before the code or scanner (`LinkIntro.kt`): the two-phone setup; a zoom onto the tripod phone; a swing to the hand phone while it has not found the tripod phone's marks; and once it has. Next steps through, Skip or back ends it, and Settings' tutorial reset brings it back. Lines only: the two phones and the tripod. The hand phone never adds its camera to the tripod's picture; it sends design changes.
