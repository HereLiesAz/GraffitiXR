# GraffitiXR — Complete Feature & Options Reference

> **Revamp note:** the AzNavRail host, rail items, reactive guidance and help overlay described below were retired in the Picture · Place · Paint revamp. Their actions live in the Tools sheet (`ToolsScope`, `StageChrome`); see [UI_UX.md](UI_UX.md). References to the rail below are historical.

> The exhaustive reference for every mode, tool, setting, and option in GraffitiXR.
> Companion to the conceptual docs (`ARCHITECTURE.md`, `NATIVE_ENGINE.md`, `TELEOLOGICAL_SLAM.md`,
> `RELOC_MAP_DESIGN.md`, `SELF_GROWING_DOODLE.md`, `STENCILS.md`). Those explain *how*;
> this explains *what every control does*.

Defaults, value ranges, and identity states below are drawn from the source models
(`core/common/.../model/*`) and the settings layer (`core/data` DataStore). Where a control
maps to a persisted key, the key is named so behaviour can be traced end to end.

---

## 0. Mental model in one paragraph

GraffitiXR is a single artifact (a **project**) viewed through five **modes**. The artwork itself
is exactly **one design** (the older multi-layer model — a stack with an active-layer id — was
removed; the design is still represented by the `Layer` type for its per-image properties, but the
editor holds at most one) chosen/replaced in **Design**; every other mode is a *lens* onto that same
design, carrying its own **mode adjustment** (position/tone applied to the whole design for that
lens only). AR mode has two backends: ARCore-supported devices keep the existing ARCore +
MobileGS/doodle path; ARCore-unavailable devices use CameraX + SphereSLAM/KPM to register the
design to a captured wall page. The standalone path uses the same centered KPM wall frame for
MobileGS, self-grow, the persistent feature map, and a bounded multi-page atlas; ARCore-only
depth/planes/anchors are replaced or explicitly unavailable rather than emulated.
ARCore and standalone AR adjustments remain separately persisted because they are different durable
backend placement slots. Hybrid KPM uses an explicit runtime page↔ARCore transform rather than
conflating those slots, and co-op protocol v3 normalizes only the isolated spectator copy through an
explicit host wall-frame descriptor. Nothing touches the network unless you explicitly start a
**co-op** session.

---

## 1. Modes (`EditorMode`)

Five operational modes. The mode is a lens; switching modes never mutates the design, only which
adjustment/anchoring lens is active.

| Mode | Purpose | Anchoring | Primary output |
|---|---|---|---|
| **AR** | Anchor the design to a real wall for painting at scale | ARCore: continuous ARCore anchor + MobileGS doodle, with optional metric KPM→PoseFusion correction; standalone: SphereSLAM/KPM canonical wall page/atlas + short IMU bridge | On-wall overlay; ARCore supports composited `glReadPixels` export, standalone preview export is currently disabled |
| **MOCKUP** | Compose the design onto a static wall photo | None (static image) | Flattened preview image |
| **OVERLAY** | Classic non-AR tracing — reference over live camera | None (screen-space) | Sensor still + composited layers (CameraX) |
| **TRACE** | Phone-as-lightbox for copying onto paper | Locked screen-space | Transparent-background PNG |
| **DESIGN** | Where the single design is chosen/replaced and edited | N/A (canvas) | The project itself |

### 1.0a AR backend capability split

| Capability | ARCore-supported AR | ARCore-unavailable standalone AR |
|---|---|---|
| Camera owner | ARCore `Session` / `ArRenderer` | CameraX |
| Camera view | full screen: ARCore's background quad is centre-cropped to the view by `Frame.transformCoordinates2d`, and its projection/hit tests share that display geometry | full screen: `PreviewView` `FILL_CENTER` (as in Overlay); the artwork projection, target-capture taps and coverage-glow lens apply the same centre crop (SphereSLAM `camera.CameraFillCenter`), while tracking keeps the full analysis frame |
| Continuous pose | ARCore | calibrated SphereSLAM/KPM page match |
| Short visual miss | ARCore tracking/fusion | rotation-only IMU bridge, max 400 ms |
| Persisted wall target | ARCore target/doodle data | versioned rectified SphereSLAM reference PNG + width/metric metadata |
| MobileGS doodle / self-grow | existing path | centered-page doodle + self-grow + separately persisted wall map |
| Wall extent | ARCore planes / hit tests / depth where available | canonical KPM page/atlas; screen hits use calibrated ray→z=0 wall intersection |
| Depth / distance | ARCore depth / proved hardware stereo / triangulated depth | unavailable; normalized KPM scale is never presented as depth |
| Anchor object | local ARCore `Anchor` + fusion | canonical centered wall frame + persisted generation/version |
| Perception debug | ARCore planes, feature points, accumulated scan cloud | KPM page/inliers/reprojection error/age/match-time/tracking-state diagnostics |
| Target rail action | ARCore tap-to-target flow | disabled; use the on-screen **Wall Target** capture |
| Co-op Host/Join | protocol-v3 host wall frame + peer doodle | protocol-v3 host wall frame; standalone↔standalone may use normalized page units, cross-backend requires metric scale + peer doodle |
| Drift correction | PoseFusion (on by default): accepted metric KPM observation first, MobileGS fallback, otherwise hold standing anchor-local correction | KPM is the primary wall pose while visible; MobileGS corroboration/self-grow use the same centered page frame, not ARCore PoseFusion |
| AR preview export | composited GL framebuffer | disabled until CameraX + transparent GL can be composited correctly |
| Pan/scale/rotation/tone/lock | `modeAdjustments[AR]` | `sphereSlamModeAdjustment`; the same controls/undo UI swap to the active backend's persisted adjustment, and standalone spatial placement is generation-bound to its canonical wall |

A normalized standalone target width gives self-consistent registration but is **not physical metres**.
Physical distance/size claims are valid only when the captured target width was explicitly measured.

The measured-width dialog (standalone, used when this overlay owns capture) follows Settings → Units:
metric asks for **metres**; imperial asks for **feet and inches** and accepts `12.5` (bare number =
decimal feet), `12'`, `12' 6"`, `12'6`, `12 ft 6 in`, `78"`. The entry is converted to metres before
the same 0.05 m – 100 m range check (shown as 2 in – 328 ft when imperial), and only metres are stored
or passed on (`StandaloneReferenceScale.parseMeters(raw, imperial)`). Its prompt, labels, error and
buttons are localized.

As of this writing, DESIGN does not have its own dedicated entry in the mode-switcher host on the
Rail; it's reached indirectly (e.g. importing an image via the top-level **Open** action switches
into DESIGN as a side effect). TODO: confirm whether a direct DESIGN rail entry is added by other
in-flight work, and update this note if so.

### 1.1 Per-mode "whole-design" adjustment (`ModeAdjustment`)

Each mode stores its own adjustment so you can, e.g., line the mural up on a wall in MOCKUP without
disturbing how it sits in AR. **Design edits stay global; mode adjustments are per-mode overlays.**

| Field | Default (identity) | Effect |
|---|---|---|
| `offsetX`, `offsetY` | `0`, `0` | Pan the whole design within this mode |
| `scale` | `1` | Uniform scale of the whole design |
| `rotation` | `0` | Spin about the design's normal (Z / in-plane) |
| `rotationX`, `rotationY` | `0`, `0` | Tilt about the design's own width (X) / height (Y) axes — used in AR so a double-tap can switch the live axis and the artwork tilts in true 3D |
| `brightness` | `0` | Additive brightness for the whole design |
| `contrast` | `1` | Contrast multiplier |
| `saturation` | `1` | Saturation multiplier |
| `opacity` | `1` | Whole-design opacity |
| `isInverted` | `false` | Invert the whole design |
| `isTransformLocked` | `false` | Freeze pan/zoom/rotate gestures for this mode (tone/opacity + lightbox lock stay independent) |

**Transform lock** is surfaced as a **Lock** rail sub-item under each non-Design mode folder
(AR / OVERLAY / MOCKUP / TRACE); it turns cyan when engaged. Use it to pin a reference that must not
drift (e.g. a Trace reference) while you still adjust tone.

### 1.2 AR mode specifics

**Scan Mode and Mural Method are removed / legacy.** `ArScanMode` (Canvas/Mural) and `MuralMethod`
(three named mapping engines) are no longer live, user-settable options — they are not exposed
anywhere in the current Settings surface. The persisted `ar_scan_mode` key is kept only as a
one-time legacy-migration read; the repository's own comment describes `MuralMethod` as naming "two
mapping engines … that no longer exist." Treat any reference elsewhere in this doc (or in the app)
to "Canvas vs Mural" scanning or "Mural v1/v2/v3" as describing a removed concept, not a current
setting. TODO: confirm what (if anything) replaced the scan-mode/mural-method distinction in the
current AR pipeline, and document that here instead.

**Scan phases** (`ScanPhase`): `AMBIENT` → `WALL` → `COMPLETE`. The guide surfaces only the actions
relevant to the current phase.

**Relocalization state** (`RelocState`, derived in UI from `isAnchorEstablished` + `paintingProgress`):
the further along the painting, the tighter the teleological lock — see §6.

**Rotation axis** (`RotationAxis`: `X` / `Y` / `Z`): double-tap in AR cycles the active axis; the
`CycleRotationAxis` intent advances it. A `RotationAxisFeedback` overlay shows the current axis.

**Tap-to-distance:** the reticle + distance chips light up when `(isHardwareStereoActive || currentCenterDepth > 0f)`
on the ARCore backend — i.e. on devices exposing proved hardware stereo depth or a valid
triangulated centre depth. Standalone SphereSLAM explicitly clears these flags and does not turn KPM
page scale into a distance. (Renamed from
`isDualLensActive`: the old flag lit as soon as the software-stereo path's buffers allocated, advertising
depth on devices that had none; `StereoDepthProvider`/`StereoProcessor` were removed and the flag collapsed
into `isHardwareStereoActive`, the only one that was ever real.)

**Surface outline (replaces Measure):** AR rail ▸ Surface outline, shown once an anchor is established on
the ARCore backend. A crosshair sits at the screen centre; aim it at each corner of the wall or canvas and
press the capture button (the doodle capture's `ShutterButton`). Each press casts the centre ray onto the
plane the design is drawn on (the overlay base frame's local z = 0, `anchor/WallMeasure.kt`); the first
press freezes that plane anchor-locally and later presses reuse it, so a fusion re-orientation between
presses cannot tilt it. A corner is stored as the plane frame's local x/y. Pressing near the first corner
(with at least three) closes the shape; after that, press near a corner to grab it and press again to
drop it, Remove deletes the grabbed corner, Undo steps back, Clear starts over. A shape is accepted only
when `SurfaceOutline.validate` says so (3+ corners, simple, 0.0025–10 000 m²), checked on every press and
again on save. `anchor/OutlineEditor.kt` is the state machine; the renderer re-projects the corners to the
screen every frame (`anchor/OutlineProjection.kt`), so they stay on the wall as the phone moves. Edge
lengths and area (Settings units) come from the shape — there is no separate width reading. Offered under
the same gate Measure had: the anchor's normal came from a VERTICAL ARCore plane and the overlay rotation
correction was applied (`ArUiState.measureAvailable`); a press while ARCore is not tracking, a ray steeper
than 75° to the wall, or a hit outside 0.1–10 m is refused with a re-aim prompt. Save writes
`GraffitiProject.surfaceOutline` (`anchor/SurfaceOutlinePersistence.kt`; empty = none) and leaves the
session only once the write lands in the right project — otherwise the shape stays and an error asks to
save again. In co-op the saved outline is published as `Op.SurfaceOutline` (protocol v9; guests' goes to
the host, which persists and rebroadcasts). The outline is optional, but a project needs a doodle, an
outline, or both. When the phone comes back out of a pocket the outline also places the camera, rejects
poses that cannot be of the outlined wall and narrows the SphereSLAM search by distance
(`docs/TELEOLOGICAL_SLAM.md`, "The surface outline mask"). `wallWidthMeters` and `Op.WallWidth` remain readable for old projects and peers; nothing
writes them any more. Not offered on standalone SphereSLAM (no wall-plane path yet).

**Edges as the tracking target (no Doodle).** A project with saved edges and no Doodle relocates and builds
painting progress the way a Doodle project does; with a Doodle, the paragraph after this one applies and the
Doodle path is unchanged. The edges' own frame `E` (the overlay base frame the corners were drawn in: origin at the anchor, +Z
the wall normal, +Y world-up projected onto the wall) stands where the Doodle frame stands. `anchor/EdgeFrame.kt`
holds the maths. **Save** also writes `GraffitiProject.surfaceOutlineEarthFrame` (12 floats, the same record
`doodleEarthFrame` is: earth <- `E` rotation and the camera centre in `E`, from the compass attitude and ARCore's
pose; empty when there was no compass). **Reopen / tracking loss:** native (`MobileGS::runEdgesOnlyPass`) builds a
sensor guess of the camera in `E` from that record, snaps it onto the corners seen in the image
(`refinePriorFromOutline`, at least 3 corners), and publishes it as an ordinary relock (a corner counts as 10
inliers so PoseFusion's feature-count gates read it); the existing return-visit anchor and PoseFusion then build
or correct the anchor from it with `captureAnchorCam = Q` (`EdgeFrame.anchorCam`, or the live anchor's own
`EdgeFrame.liveAnchorCam`). **Placement:** the design is pushed to native by its pose in `E`
(`DesignFootprint.rigidModelFrameLocal`). **Paint sampling:** while the anchor is trusted the renderer sends `E`'s
world pose (`SlamManager.setEdgesWorldFromFrame`) and native derives each frame's camera pose from it, without
a PnP solve, for the paint grid. **Persistence:** the paint grid, paint marks, capture photo and clean wall are
restored on load for an edges-only project (`applyProjectDoodle`), keyed to `E`. Limits: the rotation of a
relock comes from the compass, so it is only as good as the compass (only position is refined from the
corners); no paint marks or self-grow are produced without a Doodle; floors and tabletops (a near-vertical
normal) have no reproducible `E`. Written without a device run: see `tasks/edges-reloc.md`.

**Cloud anchor for the edges (replaces the compass guess when it resolves).** `anchor/EdgeCloudAnchor.kt` (pure logic) and
`ArRenderer.observeEdgeCloud`. The session runs with `Config.CloudAnchorMode.ENABLED` (kept DISABLED when the device does not
support it). *Host:* with edges saved and `E` trusted and tracking (and no Doodle capture running), the renderer asks
`estimateFeatureMapQualityForHosting`; below SUFFICIENT it shows "look at the wall from a few more angles" (first check, then every
10th) and re-checks every 2 s, at most 30 times; at SUFFICIENT or GOOD it creates an anchor at `E`'s pose and calls
`hostCloudAnchorAsync` (ttl 1 day). The id, the time and the ttl are stored with the outline
(`GraffitiProject.surfaceOutlineCloudAnchorId` / `...HostedAtMillis` / `...TtlDays`; `SurfaceOutlinePersistence.saveCloudAnchor`
refuses if the edges changed meanwhile; cleared with the outline; kept by the `ProjectManager` merge). A stored anchor inside the
last tenth of its lifetime, expired, or reported not found is re-hosted once `E` is established again. *Resolve:* on a project open with
edges and a stored non-expired id, at the first TRACKING frame `resolveCloudAnchorAsync`; on SUCCESS the anchor's pose is `E`'s world
pose and becomes the same pending return-visit anchor as a relock (`A = worldFromE * Q`), and the stored earth record is healed from it.
While a resolve is in flight (15 s at most) the edges-only compass anchor waits; failure, expiry, no match, no network or timeout leave the compass
pass to carry on (logcat `ARDIAG cloud anchor ...`). A locked Doodle always wins: a resolve never displaces an established or pending anchor, a
capture, or a fresh Doodle lock. Hosting uploads ARCore's feature data of the wall to Google's Cloud Anchor service. Not run on a device:
see `tasks/edges-reloc.md`.

**Doodle and edges together.** A project with both lets the two methods cooperate, and the Doodle always wins
(`anchor/EdgeDoodleCoop.kt`). *Fallback:* native also measures the edges while the Doodle is loaded
(`MobileGS::runEdgeFallbackPass`: the compass guess from `surfaceOutlineEarthFrame`, snapped onto the corners seen),
into a slot of its own (`SlamManager.getEdgeFixInto`), never the Doodle's result. If the Doodle has not locked 3 s
after the search began (dim light), two agreeing edge fixes make a rough return-visit anchor; the moment the Doodle
locks, that source is dropped and PoseFusion's normal correction pulls the anchor onto the Doodle's pose.
*Cross-check:* while the Doodle is locked, native takes an edge sample about every 5 s; the renderer compares the
world pose of `E` that the Doodle's lock implies with the edge fix's, logs `ARDIAG edge-vs-doodle dist=... angle=...`
and sets `edgeDoodleCheckSummary`; past 0.25 m or 10 degrees it is flagged (log warning and an `EDGECHECK` diagnostic
line). It is only ever a comparison: it carries no pose and cannot move a lock. *Heal:* at a strong Doodle lock (30
inliers, ratio 0.7, at most every 2 s) the record of `E` is recomputed from the Doodle's own record and `E`'s pose
relative to the Doodle frame (`EdgeDoodleCoop.healRecord`), so it comes from the Doodle's PnP-precise pose and that
lock's compass sample rather than the one compass sample taken while the edges were drawn; it also refreshes native's
prior for the edge fallback. It is written to the project with the outline (`SurfaceOutlinePersistence.save`, only
for the outline it was made for) at most once per lock and only when it differs from the saved record by more than
about 2 degrees or 0.25 m. The compass is still the only absolute heading, so a compass bias that differs between
visits is reduced, not removed. The Doodle path's own use of the outline (`refinePriorFromOutline` on the Doodle's
sensor prior) already takes its prior from the latest lock's record; nothing changed there. Written without a device
run: see `tasks/edges-reloc.md`.

### 1.2a OVERLAY ▸ Gyro (tripod stabilisation)

**Gyro** is a toggle sub-item under the Overlay rail folder (cyan while engaged). It is for a phone
mounted on a tripod: very small vibrations make the camera image shimmy under the screen-fixed
design, and Gyro moves the drawn design with the wall instead.

- **On:** captures the current device orientation (`TYPE_GAME_ROTATION_VECTOR`, via SphereSLAM's
  `GameRotationAttitudeSource`) as the reference. Every frame the orientation delta since then becomes
  the pure-rotation screen homography `H = K·R·K⁻¹` (SphereSLAM `GyroCompensationMath`), with K from
  `CameraIntrinsicsEstimator` scaled to the full-screen `FILL_CENTER` preview
  (SphereSLAM `CameraFillCenter.screenIntrinsics`, the fill counterpart of `ScreenIntrinsics`; a
  nominal 68° field of view if Camera2 reports nothing). `H` is drawn as an extra screen-space transform around Overlay's whole-design
  draw, so the design's edits and Overlay's `ModeAdjustment` are unchanged.
- **Release:** rotation beyond **3°** since the reference (tripod bumped, phone picked up)
  releases Gyro with a short toast; so does a device with no rotation-vector sensor. Turning it off,
  leaving Overlay, or opening the library releases the sensor listener; the design
  returns to its normal Overlay placement. A display-rotation change re-captures the reference.
- **No depth:** depth would feed only the plane-induced parallax term `t·nᵀ/d`, and **translation is
  not measured**, so the term is off. Gyro therefore takes no stills and runs no depth model (an
  earlier build ran MiDaS every 15 s and discarded the result). Pure rotation is exact without depth.
- Overlay **Export** composites the design at its uncompensated position (sub-degree difference).

### 1.3 MOCKUP wall-capture flow (`CaptureStep`)

`NONE → CAPTURE → RECTIFY → MASK → REVIEW` — grab a wall photo, rectify perspective, mask the paintable
region, review. The result becomes the static backdrop the design composes onto.

### 1.4 TRACE (lightbox) behaviour

Full-brightness surface for copying onto paper. Locks the image in place, **keeps the screen on with
brightness maxed**, **retracts the nav rail automatically**, and **blocks all touches until a
deliberate Volume Up-Down-Up-Down exit** — a physical-button sequence, not a touch gesture, so a
resting hand or the paper itself can't trigger it by accident. Exports a transparent-background PNG
(not a solid fill).

**Freeze** (Trace ▸ Freeze, and AR ▸ Freeze) is that lock. While frozen the orientation is held as it
was, Link edits from the peer wait and land in order on unlock, and an image shared into the app
waits too (its replace prompt would take touches). In AR the screen also locks by itself while the
proximity sensor is covered (a pocket, the phone face-down) and unlocks when it is uncovered.
Outside Trace, Freeze is not offered while Learning shows (UI_UX.md 1b), and opening Learning unfreezes; the proximity
lock is unchanged.

---

## 2. The design (`Layer`)

Per §0/§1, the editor now holds exactly **one** design, not an ordered list of layers with an
active-layer id — the older multi-layer model was removed (see the KDoc on `EditorUiState.design` in
`core/common/.../model/EditorModels.kt`: *"Singular by design... It was a `List<Layer>` with an
`activeLayerId`, which cost every consumer a lookup..."*). The `Layer` type keeps its name because it
still carries exactly the per-image state the adjustment knobs drive, but there is no layer list, no
active-layer id, and no per-layer add/remove/reorder/rename operations — those, and any compositing of
several images into one design, are the companion design app's job now, not this app's. `EditorActions.kt`
(the current UI-facing surface) documents this directly: *"Placement is driven entirely by gestures...
not per-field setters: the sliders that scale/offset/per-axis-rotation setters existed for were removed,
and the setters outlived them with no caller."*

Every layer carries the full property set below; all except the runtime `bitmap` are serializable
(wire-transferable for co-op and project save).

### 2.1 Full layer property table

| Property | Default | Range / type | Effect |
|---|---|---|---|
| `id` | — | String | Stable identity (co-op ops, undo) |
| `name` | — | String | Display name |
| `uri` | `null` | Uri | Source image location (serialized) |
| `bitmap` | `null` | Bitmap (`@Transient`) | Runtime pixels; never serialized |
| `isVisible` | `true` | Bool | Show/hide |
| `opacity` | `1.0` | `0.0–1.0` | Alpha |
| `brightness` | `0.0` | additive | Lighten (+) / darken (−) |
| `contrast` | `1.0` | multiplier | Contrast |
| `saturation` | `1.0` | multiplier | Colour intensity; `0` = greyscale |
| `colorBalanceR` | `1.0` | multiplier | Red channel gain |
| `colorBalanceG` | `1.0` | multiplier | Green channel gain |
| `colorBalanceB` | `1.0` | multiplier | Blue channel gain |
| `isImageLocked` | `false` | Bool | Lock transforms on the design |
| `isLinked` | `false` | Bool | Link with the active layer so gestures move them together |
| `blendMode` | `SrcOver` | `BlendMode` | Compositing mode (see §2.3) |
| `offset` | `(0,0)` | Offset | Pan within the canvas |
| `rotationX` | `0` | degrees | Tilt about width axis |
| `rotationY` | `0` | degrees | Tilt about height axis |
| `rotationZ` | `0` | degrees | In-plane spin |
| `scale` | `1.0` | multiplier | Uniform scale |
| `isInverted` | `false` | Bool | Colour invert |
| `isSketch` | `false` | Bool | **Outline** effect — render as a traceable pencil sketch (dark lines opaque, light areas transparent); re-derived from `uri` each time, not baked in |
| `isSubjectIsolated` | `false` | Bool | **Subject isolation** — the bundled U²-Net segmenter drops everything but the subject to transparent (see §4) |
| `isStencil` | `false` | Bool | Saved stencil state for imported sheets or older three-tone projects (§5) |
| `stencilView` | `ALL` | `ALL`/`BASE`/`MIDTONE`/`SECONDARY` | Original view selector, retained for older three-tone projects |
| `stencilVisibleLayers` | `null` | nullable bitmask | Independently visible legacy Base, Midtone and Secondary sheets; null uses `stencilView` |
| `stencilSheets` | empty list | `List<StencilSheetSource>` | Imported sheet name, project-owned PNG URI, colour and independent visibility in paint order |
| `stencilDark` | `true` | Bool | The last run's dark-or-light call, which names the cycler's options |

`warpMesh`, `stencilType`, `stencilSourceId`, and `textParams` do not exist on `Layer` — Liquify and
rasterized text layers have no implementing code (see §3.3, §2.4). Imported StencilPack
sheets are nested **display assets** of the one placed design; this does not restore arbitrary
multiple independent artboards or the removed painting/editor authoring system (§5).

### 2.2 Setting/replacing the design

There is no layer list to operate on, so there are no `AddLayer` / `RemoveLayer` / `ReorderLayers` /
`ActivateLayer` intents. The design is instead set or replaced wholesale (`EditorIntent`, in
`feature/editor/.../EditorIntent.kt`):

| Intent | Behaviour |
|---|---|
| `SetDesign(layer, resetActivePanel)` | Replace the design with `layer` |
| `SetPendingReplaceUri(uri)` | Stage a picker result that would replace an existing design, pending user confirmation (`confirmReplaceDesign` / `cancelReplaceDesign`); `onAddLayer(uri)` on `EditorActions` is the entry point despite the name |
| `SetDesignTransform(scale, offset, rx, ry, rz)` | Spectator/remote-op application — no panel or gesture side effects |
| `SetDesignProps(props)` | Property-only mutation (opacity, tone, blend mode, etc.), same no-side-effect path |
| `RestoreDesign(design)` | Replace the design outright (undo restore); `null` clears it |
| `LoadedProject(projectId, design)` | A project finished loading |
| `ClearProject` | Drop the current project |

Co-op propagates design mutations as `Op`s (`core/common/.../model/Op.kt`): `DesignReplace`,
`DesignTransform`, `ModeTransform`, `DesignProps`, `DesignBitmapReplace` (PNG-encoded, used for
undo/redo and any pixel effect). `Op.StrokeComplete` and `Op.TextContentChange` still exist in the
sealed class but are received as a no-op (`is Op.StrokeComplete -> Unit`) — nothing in the current UI
emits either, since there is no brush tool and no text-layer authoring (see §3.3, §2.4).

### 2.3 Blend modes (`BlendMode`)

Standard Compose/Skia blend modes are supported and serialized (`BlendModeSerializer`), default
`SrcOver`. The set includes the normal, darken (Multiply, Darken), lighten (Screen, Lighten, Plus),
contrast (Overlay, HardLight, SoftLight), and comparative (Difference, Exclusion) families, plus the
Porter-Duff compositing operators.

### 2.4 Text layers — removed

No text-layer feature exists in the current app. There is no `TextLayerParams`, no `TextRasterizer`,
and no `RenderTextLayer` intent; `Op.TextContentChange` exists on the wire protocol but nothing sends
it (see §2.2). Treat "text layers" as a removed/never-shipped concept, not a current feature.

---

## 3. Design controls (Adjust / Color balance panels)

These act on the design (contrast with §1.1, which acts on the whole design **per mode** via
`ModeAdjustment`; these act on the design layer itself, in DESIGN mode).

### 3.1 Visual adjustments (`ADJUST` panel)

| Control (intent) | Default | Range | Notes |
|---|---|---|---|
| `SetOpacity` | `1.0` | `0–1` | |
| `SetBrightness` | `0.0` | additive | |
| `SetContrast` | `1.0` | multiplier | |
| `SetSaturation` | `1.0` | multiplier | |
| `SetColorBalanceR/G/B` | `1.0` each | multiplier | Surfaced in the `COLOR` panel (`onColorBalance{R,G,B}Changed`) |
| `ToggleInvert` | `false` | — | |
| `onToggleOutline` | `isSketch = false` | — | The traceable-sketch effect (§2.1) |
| `onToggleSubjectIsolation` | `isSubjectIsolated = false` | — | Drop everything but the segmented subject (§4) |
| `onToggleStencilSheet` | saved stencil | sheet role | Toggles one legacy mask without new generation (§5) |
| `onToggleImportedStencilSheet` | imported StencilPack | sheet index | Toggles one imported PNG sheet (§5) |

Colour maths run through `ColorMatrixUtils`.

There is no dedicated curves dialog (`CurvesAdjustment`/`CurvesDialog`/`CurvesUtil` do not exist) and
no `ColorBalanceDialog` class — colour balance is three sliders in the `COLOR` panel, not a dialog.

### 3.2 Transform — gesture-only

**There is no numeric transform panel.** `SetScale`, `AddOffset`, `SetRotationX/Y/Z`, and
`SetLayerTransform` do not exist as intents — placement is driven entirely by gestures
(`ApplyModeTransformGesture`, `SetDesignTransform`) and by `CycleRotationAxis` for the double-tap
rotation-axis switch (§1.2). `EditorActions.kt` states this directly: *"the sliders that
scale/offset/per-axis-rotation setters existed for were removed, and the setters outlived them with no
caller."* `ToggleImageLock` remains, to lock the design's transform against gestures.

### 3.3 Tools — removed

**There is no `Tool` enum, no `SetActiveTool` intent, and no raster paint tools in the current app.**
`BRUSH`, `ERASER`, `BLUR`, `HEAL`, `BURN`, `DODGE`, `LIQUIFY`, and `COLOR`-as-a-tool do not exist
anywhere in the source. `BrushStroke` and `Op.StrokeComplete` still exist as data types (co-op wire
protocol), but nothing in the current UI creates a `BrushStroke` or dispatches `SetActiveTool` — a
received `StrokeComplete` op is a no-op on the receiving end (see §2.2). Treat freehand painting,
erasing, blur/heal/burn/dodge, and Liquify as removed/never-shipped, not current features. What
remains, editing-wise, is the Outline and Subject-isolation toggles (§3.1) plus the legibility
adjustments — see `EditorActions.kt`'s own framing: *"Scoped to this app's job: getting one image into
place for tracing... Authoring belongs to the companion design app."*

### 3.4 Panels (`EditorPanel`)

The enum still declares `NONE`, `LAYERS`, `ADJUSTMENTS`, `TRANSFORM`, `COLOR`, `ADJUST`, but only
`ADJUST` and `COLOR` are ever set by the reducer or read by the UI — `LAYERS`, `ADJUSTMENTS`, and
`TRANSFORM` are vestigial values with no live path to or from them. Managed by `ToggleAdjustPanel`,
`DismissPanel`, `ToggleColorPanel`. Any transform gesture (`BeginGesture`) auto-dismisses an open panel.

---

## 4. Subject isolation & Outline effects

`SubjectIsolator` (`feature/editor/.../SubjectIsolator.kt`) runs U²-Net (small, `assets/u2netp.onnx`,
bundled; see `docs/MODELS.md`) through OpenCV's DNN module, on the device and offline, to cut the
design's subject out, making everything else transparent. A model that fails to load or run is
reported as unavailable, never as a fault of the image, and no failure is cached. There is no
`BackgroundRemover` class, and no stencil pipeline to feed (§5) — isolation exists solely as one of
the design's two toggleable rendering effects.

- Toggled via `isSubjectIsolated` on `Layer` (`onToggleSubjectIsolation` / rail id `design.isolate`),
  applied together with the Outline sketch effect (`isSketch`, `onToggleOutline` / `design.outline`) in
  `EditorViewModel.applyDesignEffects`: isolation runs first, Outline second, each falling back to its
  input on failure so one effect failing doesn't cost the whole image.
- With the line models downloaded (on consent; `LineModel`, `docs/MODELS.md`), Outline is the two line
  networks' own sketches laid over each other as alpha lines (`LineArtExtractor`); with neither, or if they
  fail, `SketchProcessor`'s dodge-blend effect. Invisible stroke geometry and band reveal:
  `EditorViewModel.designLineDrawing()`, `LineArtRenderer`. Learning uses them for lines first (UI_UX.md 1b).
- Effects are re-derived from the untouched source bitmap on every toggle (not baked in), so turning
  one off restores the original exactly.
- The bitmap fed to the segmenter is always downsampled to ≤2048 px on its longest side, not the
  full-res original; confidence mask is thresholded at `0.5` with a `0.1` feather band.
- There is no `BeginSegmentation`/`EndSegmentation`/`SetSegmentationInfluence`/`SetSegmentationPreview`
  intent, and no per-effect influence slider — each effect is a boolean, on or off.
- `SetBackgroundBitmap(bitmap)` is a separate, real intent: it sets the active backdrop (the MOCKUP
  wall photo), unrelated to subject isolation.

---

## 5. Stencil import and layer visibility

Stencil generation and cut-ready output belong to
[Stencil Artist](https://github.com/HereLiesAz/stencil-artist), not GraffitiXR.
The Stencil entry opens Stencil Artist with the user's picture (from a Play
install without it, its Play listing; from a GitHub build, its project page).
Stencil Artist sends back a Graffux project (`.fux`) through Android
`ACTION_SEND`; it opens as a new project, every sheet a project-owned PNG in
`Layer.stencilSheets` (serialised through `OverlayLayer`).

**Rail and display:** `design.stencil` opens the **Stencil layers** dialog
for a loaded stencil; otherwise it links to Stencil Artist. Each imported
sheet has its own visibility checkbox. The visible sheets are composited
in paint order without regeneration, source replacement, or resampling.
`onToggleImportedStencilSheet` pushes history and rebuilds the composite;
Undo/Redo compare sheet metadata as well as classic effect flags.

**Legacy projects:** Old `isStencil`, `stencilView`, and `stencilDark`
fields remain in project and wire models. A stored stencil without imported
sheets continues to render the original three tonal masks through
`StencilProcessor`. The dialog exposes independent Base, Midtone, Secondary
visibility via `stencilVisibleLayers`, falling back to the original selector.
No new in-app stencil generation action remains.

Archive import/rekey relocates each stored sheet URI alongside the design URI;
all sheets remain associated with the same canvas, placement and project.

Details: [STENCILS.md](STENCILS.md). The portable archive schema is
[StencilPack v1](https://github.com/HereLiesAz/stencil-artist/blob/main/docs/STENCILPACK_V1.md).

---

## 6. Relocalization & Teleological SLAM (ARCore/MobileGS path)

**Image tracking.** ARCore Augmented Images holds up to two pictures of the Doodle's wall (as captured, and
as painted so far) with their physical width. A fully tracked one anchors a return visit and corrects a
standing anchor. ARCore needs the picture to fill about a quarter of the frame to first detect it.

**Size on the wall.** The width pill opens Height and Width sliders. The picture, a stencil included, keeps
its proportions, so either slider sets both.

**Portrait.** The app is locked to portrait. Held sideways:
- Warnings, badges, cards, diagnostic panels, messages and the help card are laid out for landscape, so
  they take new places.
- A button turns in place only if it is as wide as it is tall (icon buttons and layer swatches are).
- Popups, Settings and the library turn whole. Tray fields turn in place.
The keyboard and drop-down menus stay upright to the screen. Android 16 ignores the lock on large screens.

**No overlap.** The top stack ends where the bottom stack begins, and both stay between the screen's own
bars, either way up. What does not fit is scrolled to. Messages sit above the bottom stack.

**Permissions guide.** On first launch, one step each for what is still unanswered: camera, location
(optional), Google's ARCore processing. Each says why and offers Allow or Not now; a camera refusal Android
will no longer prompt for leads to system settings. Settings reopens it.

**Steadier view (ARCore EIS).** On phones that support it, the camera picture and artwork are
electronically stabilised. Off with the shared camera.

**People in the way (ARCore Scene Semantics).** A person, vehicle or tree standing in front of the wall is
left out of paint progress and the Learning follower. It takes both the label and ARCore depth, so a painted
figure on the wall still counts. The model is meant for outdoors.

**Outdoors (ARCore Geospatial).** With the artist's Google consent (the Cloud Anchors prompt), precise
location and a Street View grade fix, each Doodle lock records where the wall stands on Earth
(`anchor/GeoAnchor`). A later visit puts the design there before the Doodle is found, and the Doodle then
corrects it. Building surfaces (Streetscape Geometry) can be anchored on when no plane or depth point is hit.
Instant placement covers a centre hit test that finds nothing (never during a capture). Geospatial needs
the ARCore API enabled for the app's Google Cloud project.

**Second search (Depth Anything 3).** After 5 s of unbroken relocalization failure while ARCore is tracking,
`Da3RelocFallback` runs DA3 Small on the capture photo and one live frame, scales the camera movement by the
Doodle's metric points (`Da3Prior`), and `SlamManager.submitRelocPrior` searches that frame again near the
guessed pose. It needs 12 inliers, teaches nothing, and runs at most every 20 s. The model (~105 MB) is
downloaded on consent the first time it is needed.

This section describes relocalization/corroboration around the wall target. On ARCore-capable
devices, MobileGS remains the durable doodle/return-visit path and optional PoseFusion fallback,
while a physically metric rectified KPM page can provide a timestamp-aligned correction through
`HybridKpmCorrection → PoseFusion`. On standalone devices, KPM supplies the canonical wall pose and
MobileGS doodle/self-grow/feature-map data live directly in that same centered page frame.
Detailed math in `RELOC_MAP_DESIGN.md`, `SELF_GROWING_DOODLE.md`,
`TELEOLOGICAL_SLAM.md`, `NATIVE_ENGINE.md`, and `SPHERESLAM_ARCORE_SIDECAR.md`.

- **Doodle capture.** When you lock onto a wall, the native engine (`MobileGS`, C++17) captures an
  OpenCV feature **doodle** of your marks: ORB/SuperPoint descriptors plus a handful of
  triangulated 3D points (`WallFeatureMap` / `Doodle`). No cloud, no room pre-scan.
- **Snap-back.** After tracking loss or a screen-off (pocket) event, the engine matches the live camera
  against the doodle and solves the pose via **PnP/RANSAC** to realign the overlay in milliseconds.
- **Teleological self-grow.** Because the intended result is known, OpenCV can watch your progress and
  **extend the doodle from validated new marks** as you paint — so snap-back survives the original
  reference marks being painted over, tightening the lock instead of degrading it.
- **These are A/B switches.** `ArViewModel.evalSetFusionEnabled`
  (drift correction, default **on**) and `evalSetSelfGrowEnabled` (teleological self-grow, default
  **on**) are both persisted (`SettingsRepository.driftCorrectionEnabled` /
  `.selfGrowEnabled`), and are surfaced as "Drift correction: ON/OFF" and "Self-grow: ON/OFF"
  toggles in the AR diagnostics overlay — see §7.4a. With drift correction enabled, a fresh accepted
  physically-metric KPM observation has first priority; MobileGS PnP is the fallback correction
  source; otherwise PoseFusion carries the existing anchor-local correction on the live ARCore
  consensus. KPM never replaces ARCore camera view/projection. A third switch, **feature map** (`featureMapEnabled`, also
  default `false`), gates the persistent wall feature map (build + match); before it existed the
  underlying native flags (`SlamManager.setMapRelocEnabled`/`setMapBuildEnabled`) had no caller at all,
  so the map — and the `.gxr` project field for it — could never do anything. All three now
  default on; switch any off from the diagnostics overlay.
- **Depth sources on the ARCore path.** The ARCore Depth API (`DepthMode.AUTOMATIC`) is the
  Settings **ARCore depth** switch (default on, dropped in camera safe mode, still gated by
  `isDepthModeSupported`). The hardware-stereo camera config is adopted only after the one-time
  `StereoProbeService` probe confirms the forced dual-lens config is actually in force
  (`stereoCameraUsage == REQUIRE_AND_USE`) and, under it, tracks and returns a populated depth map.
  ARCore exposes no per-frame depth-source signal, so the probe cannot prove the depth was
  triangulated from disparity rather than inferred; it proves the configuration works. The probe
  runs after the camera-free gate, and a probe that cannot open the camera persists nothing and
  retries on the next AR entry. Monocular (MiDaS) depth is never used on the ARCore path. Metric
  scale for the doodle comes from `MetricDoodleBuilder`'s two-keyframe triangulation.
- **Thread safety.** `mWallDescriptors` / `mWallKeypoints3D` are mutex-guarded against races between JNI
  updates and the background PnP thread. The JNI ABI is frozen via `Doodle.fromNative` and locked by
  `DoodleJniContractTest`.

**JNI contract note (maintainers):** adding fields to `Doodle` without updating the frozen factory
descriptor will silently return null from `nativeSetWallDoodle`. The contract test exists to catch this.

---

### Saved-target search status and direction hint

When the project already has a saved ARCore target (`project.doodle != null`) but the live view is
not matched yet (anchor established, `paintingProgress == 0`), the top-right pill reads **"Looking for
your target..."** instead of the generic "Scanning...". Once the target locks it becomes "Matched n%".

- **After 6 s** a second line gives a coarse direction hint, e.g. "Turn right 40", "Turn left 25 . Tilt up
  10", or "You're facing it - move slowly side to side".
- **After 20 s** a **Recapture target** button appears (same effect as the rail's Target item; disabled
  while a target is saving or a capture is in progress).
- The timer resets when the target locks or the project changes.

The hint compares the rear-camera look direction saved with the target
(`CaptureEnvironment.attitude.rotationVector`, a `TYPE_ROTATION_VECTOR` quaternion, body to
East-North-Up) with the live one (a rotation-vector listener registered only while this status is
visible, ~5 Hz, hint rounded to 5 degrees). Within 20 degrees on both axes it counts as "facing it".
If either the saved or live magnetometer accuracy is UNRELIABLE or LOW, or no attitude was saved, no
hint is shown (a wrong "turn right 90" is worse than none). It is a coarse compass/gravity prior
only: it cannot place the overlay and does not influence relocalization or tracking. ARCore's world
frame resets every session, so the ARCore poses saved at capture cannot be reused; only the
compass/attitude survives between sessions. Logic: `feature/ar/.../DoodleSearchHint.kt`.

## 7. Settings (persisted — `core/data` DataStore)

Every persisted key, its default, and effect. Adaptive-throttle keys default **on**.

**Settings screen layout:** General (language, hand, units, canvas background, reset tutorials) · AR
(ARCore, ARCore depth, monocular depth, ambient scan, anchor boundary, camera fps — "Device default" /
"Device max" are localized) · Coverage glow ·
Power (Power saving, Adaptive rate) · Privacy (crash reports, token) · App information (version,
releases page, camera permission) · Developer (the §7.4 overlays; starts collapsed). On/off settings
are switches.

### 7.1 Performance / perception throttle

| Setting | Key | Default | Effect |
|---|---|---|---|
| Adaptive rate | `adaptive_rate_enabled` | on | Master switch for the adaptive perception throttle; caps the camera to 30 fps at battery ≤ 30%; standalone tracking skips frames to stay under half duty once its work exceeds a camera frame |
| Throttle on thermal | `throttle_on_thermal` | on | When the device is thermally stressed: perception floor 30 fps, standalone analysis ≤ 15 fps, slower relocalizer and MiDaS |
| Throttle on power-save | `throttle_on_power_save` | on | The same in OS power-save mode |
| Throttle on low battery | `throttle_on_low_battery` | on | The same on the low-battery warning or at ≤ 15%; at ≤ 30%: analysis ≤ 20 fps, relocalizer and MiDaS at half rate |
| Throttle on lag | `throttle_on_lag` | on | Perception floor 30 fps when frame lag is detected |

The four `throttle_on_*` keys share one switch in Settings, **Power saving**: it reads on only while all
four are on, and toggling it sets all four.
| Camera target FPS | `camera_target_fps` | `60` | ARCore camera capture target; a change re-selects the live session's camera config immediately |

**Perception model:** world-locked perception layers render into an offscreen FBO that refreshes only on
meaningful camera-pose change or SLAM-map growth, and is composited every frame while camera passthrough,
artwork, and gestures stay at full display rate. With no throttle condition active, perception runs 60 fps;
any active condition (per the toggles above) floors it to 30 fps.

### 7.2 Depth / tracking

| Setting | Key | Default | Effect |
|---|---|---|---|
| Depth capability | `depth_triangulation_capability` | device-detected | Device's depth-triangulation tier |
| Force stereo (unstable) | `forced_stereo_unstable` | off | Force hardware stereo depth even when flagged unstable |
| Show anchor boundary | `show_anchor_boundary` | — | Draw the anchor's boundary in AR |

There is no `parallax_min_degrees` key — no code anywhere defines or reads a minimum-parallax setting.

### 7.2a Relocalization experiment switches (AR diagnostics overlay)

Three persisted, default-**off** switches gate the teleological-SLAM behaviour described in §6. All
three are surfaced as toggle rows in the AR diagnostics overlay (`MainActivity.kt`), not in the main
Settings screen:

| Setting | Key | Default | Effect |
|---|---|---|---|
| Drift correction | `drift_correction_enabled` | on | "Fusion" — pulls the overlay back onto each accepted relocalization instead of riding the raw ARCore anchor |
| Self-grow | `self_grow_enabled` | on | Promotes newly validated marks into the reloc doodle as you paint; writes the map, so is colour-coded amber rather than green |
| Feature map | `feature_map_enabled` | on | Builds and matches against the persistent wall feature map (`WallFeatureMap`); also writes, also amber |

### 7.3 Interface / locale / canvas

| Setting | Key | Default | Effect |
|---|---|---|---|
| Handedness | `is_right_handed` | — | Which side the AzNavRail sits (one-handed use). Also `ToggleHandedness` |
| Units | `is_imperial_units` | — | Imperial vs metric for sizes/distances, including the standalone target-width entry |
| Canvas background | `background_color` | — | `SetCanvasBackground` — colour behind the design in Design/editor |
| Language | `language` | System | One of the 16 options (§9). Applied only after the stored value has been read, so the locale AppCompat restored on a cold start is never overwritten by a placeholder |
| Scan mode (removed/legacy) | `ar_scan_mode` | — | No longer a live setting; key is read once for legacy migration only (§1.2) |
| Mural method (removed/legacy) | `mural_method` | — | No longer a live setting; named engines no longer exist (§1.2) |

### 7.3a `ARDIAG overlayBasis` (logcat)

While an anchor is established, `ArRenderer.logOverlayBasisDiag` writes one line a second (and one straight
after each new anchor). It changes nothing; it exists to answer "is the design mirrored, and why".

~~~
ARDIAG overlayBasis path=capturedPlane det=1.00 xRight=0.98 yUp=0.97 zToCam=0.99 nToCam=0.99 corrApplied=true corrPending=false
~~~

- `path`: which anchor branch placed it: `hit` (screen-centre hit), `capturedPlane` (the wall the target was
  created against), `reloc` (return visit), `fallback` (no surface).
- `det`: sign of the overlay axes' determinant. Negative means a reflection is in the basis.
- `xRight`, `yUp`: cosine of the overlay's +X with camera-right and +Y with camera-up. The AR drag handler
  passes the finger's x straight through as local +X, so a negative `xRight` makes horizontal drags run backwards.
- `zToCam`, `nToCam`: cosine of the overlay's +Z and of the stored wall normal with the direction to the camera.
  The renderer assumes both are positive.
- `corrApplied` / `corrPending`: whether the one-time orientation correction has been accepted yet.

### 7.3b `ARDIAG perf` (logcat)

Two log-only lines, once a minute, for tracing a battery or heat complaint. They change nothing. They print in release builds too, tagged `graffitixr` (Kotlin) and `graffitixr.MobileGS` (native), so a capture filtered on `graffitixr` includes them; release builds print no other Timber output.

~~~
ARDIAG perf reloc: passes=292 avgPassMs=41.3 avgMatchMs=6.2 busy=20% locked=1 backoffMs=200 corrobGate=0 predicted=212 matched=57 relocReject=0
ARDIAG perf anticipation: frames=1760 avgWorkMs=11.4 searchable=246 builtThisMinute=0 renderMs=0
~~~

- `reloc` (native, the relocalization thread): `passes` per minute, `avgPassMs` for a whole pass (detect, solve,
  match), `avgMatchMs` for the progress matching inside it (the passes' gated matching and the paint grid),
  `busy` the share of the minute the thread spent inside a pass, and whether it is locked (the longer back-off) with
  the back-off in use. `corrobGate`, `predicted`, `matched` and `relocReject` are the last pass's answer to "why is
  there no painting progress": `corrobGate` 0 = the gated match ran (then `predicted` design features were in view
  and `matched` of them were found), 1 = no design registered, 2 = no design placement pushed, 3 = relocalization did
  not lock, 4 = design 2D positions do not index the descriptors, 5 = the doodle has no intrinsics, 6 = no
  attempt reached the decision. `relocReject` 0 = a pose was published, 1 = no doodle yet, 2 = relocalization
  off, 3 = nothing detected in the live frame, 4 = under 8 matches, 5 = PnP found no pose, 6 = under 6 inliers.
- `anticipation` (Kotlin, the tracking thread): `frames` seen, `avgWorkMs` the tracking work per frame, `searchable`
  the anticipated views the tracker is searching, `builtThisMinute` and `renderMs` the views rendered this minute and
  the time that took (non-zero only while the build is running).

### 7.3c One-time instructions and "?" help

See [UI_UX.md](UI_UX.md) section 1a: instructions on first reaching Place and Paint, before the first Recapture, and after the first-run practice scribble; a square "?" at the top right that explains whatever is tapped while it is on.

### 7.4 Diagnostic overlays (editor toggles)

Runtime visualization toggles for debugging tracking, each independently settable from Settings ▸ Developer.
`showFeaturePoints` defaults **off** — it is a raw perception-debug visualization with no onboarding
explanation. `showPlaneGrids` and `showPoints` default **on**, matching the onboarding copy that
promises "coloured shapes appear as the engine maps the surface" as user-facing scanning feedback —
the accumulated point cloud is the visible result of that scan.

The previous text here described "method-appropriate defaults" applied via an
`ApplyMethodLayerDefaults(activeMethod)` function tied to the now-removed Mural Method setting (§1.2);
no such function exists in the current reducer. `ToggleVoxels` and `ToggleMesh` — and the underlying
confidence-voxel/splat-map and surface-mesh subsystems they would show — do not exist anywhere in the
source either (see the removed "Heat Voxel Cubes" note in `UI_UX.md`); both rows are removed below.

| Toggle | Intent | Shows |
|---|---|---|
| Diagnostics | `ToggleDiagOverlay` | Master diagnostic overlay |
| Feature points | `ToggleFeaturePoints` | Tracked feature-point cloud |
| Plane grids | `TogglePlaneGrids` | Detected plane grids |
| Points | `TogglePoints` | Raw point cloud |

See §7.2a for the separate drift-correction / self-grow / feature-map experiment switches, which live
in the same AR diagnostics overlay but are not `Toggle*` diagnostic-visibility intents — they change
relocalization behaviour, not what's drawn.

---

## 8. Co-op (peer-to-peer collaboration)

Robust LAN peer-to-peer sync for collaborative painting — **no cloud, no accounts**. Module: `collab/`
(`CollaborationManager`, `HostSession`, `GuestSession`).

- **Pairing:** host advertises a LAN endpoint; guests join by scanning a **QR code** (ZXing scanner in
  `MainActivity`; the search button launches it). The QR lists every local IPv4 `LocalIp.discover()`
  finds (Wi-Fi/hotspot first; mobile-data and VPN interfaces left out) and the guest tries each, because
  the default route is mobile data on a hotspot or an offline Wi-Fi network.
- **Transport security:** protocol v2 introduced token-derived **AES-256-GCM per frame**, nonce/proof
  handshake, **no token ever on the wire**, and HKDF key derivation. Protocol **v3** keeps that
  transport and adds an explicit host wall-frame/backend/scale descriptor so cross-backend peers
  cannot silently treat unrelated coordinates as equivalent. Protocol **v10** derives a separate HMAC key
  for each handshake proof. **v11** adds `Op.DesignCleared` (an undone first import leaves the guest's
  screen too) and the multi-address QR. **v12** adds `GUEST_VIEW` / `GUEST_VIEW_RESULT`, the hand phone's
  camera. **v13** added `Op.StepPlanChange`; **v14** replaces
  it with `Op.StepShare`: Learning on both phones. **v15** (the current version; older peers are rejected)
  adds `Op.StepLines`, Learning's strokes, and the line fields of `Op.StepShare`.
- **Sharing lasts until the artist stops it:** a guest who leaves, or misses the 30 s reconnect window,
  puts the host back to waiting on the same QR/token. Only the artist (or a change of project or wall
  frame) ends it. There is no foreground service or Wi-Fi lock, so a pocketed host phone can still drop.
- **The guest's copy:** ops apply only to the shared copy they arrived for. Each bulk replaces the copy
  and the editor reloads it. A copy the guest changed (an offline edit, a capture, a wall photo, paint
  progress) is first set aside as a project of its own. The library labels both.
- **Large edits and slow joins (protocol v10):** a host edit whose encoding is large is split into
  `DELTA_CHUNK` frames, up to 64 MB per edit; the host sends `PING`s while it builds the bulk snapshot;
  the guest installs a snapshot off its socket read loop.
- **Robustness:** accept-loop survives bad handshakes; ops are lossless across reconnects (seq + encode +
  buffer at enqueue); 15 s socket read timeouts; guests re-sync on host `sessionId` change; bounded
  pre-handler spectator-op buffering. Import/spectator load is hardened against Zip-Slip.
- **Ops:** design replace/transform/props/bitmap, per-mode adjustments and the measured wall width
  (`Op.WallWidth`, protocol v5; `Op.SurfaceOutline`, protocol v9) stream as `Op`s and apply with no active-layer side effects.
- **Two modes, chosen on the hand phone (Settings ▸ "Link: use this phone's camera too"):** by
  default both phones contribute. The hand phone works as it does outside Link, a one-finger swipe left
  or right switches between its view and the tripod's, and its camera also helps the tripod phone,
  including while the tripod view is showing. Off is view-only: the hand phone shows the tripod's view,
  sends nothing from its camera, and has no swipe or view cycler.
- **The swipe:** it must start in a band a quarter of the screen tall at the top (below the stencil
  layer bar when shown) and be clearly horizontal (`ui/coop/LinkViewSwipe.kt`); everything else
  reaches the design.
- **Hand phone camera (protocol v12):** sent only while the default mode, a live connection, this
  phone's tracking and a lock onto the shared marks in the last 5 s all hold (the single function
  `handPhoneContributes`, `feature/ar/link/LinkViewFeed.kt`). At most one frame a second and one in
  flight: a raw camera image (no overlays), upright, at most 960 px, JPEG q70 and 256 KiB, with its
  intrinsics and **no pose**. The host bounds-checks every field, solves the pose itself against its own
  wall (`MobileGS::observeGuestFrame`, see `docs/TELEOLOGICAL_SLAM.md`) and answers whether it used
  the frame; the hand phone's banner says whether its camera is helping.
- **Tripod stream (protocol v7):** the host is the camera device (tripod). The guest can show its view
  (the swipe above, or Link ▸ view, the rail cycler). Choosing the tripod sends `VIDEO_WANT(true)`; the
  host's renderer then reads its composited framebuffer back about five times a second
  (`ArRenderer.streamSink`), `ArViewModel` downscales it to 960 px and JPEG-encodes it (q70) on a worker
  (one frame in flight, latest wins) and `HostSession.offerVideo` sends it as a `VIDEO` frame. Nothing
  is read back, encoded or sent while no guest wants it, and a new connection forgets the request (the
  guest re-sends it on reconnect). Transport is the same encrypted LAN link as everything else.
- **Bidirectional (protocol v4):** a guest's edits go to the host as `GUEST_OP` frames (own
  sequence, queued in `GuestOutbox` until `GUEST_OP_ACK`, resent once after a reconnect, deduped by
  the host per GuestSession instance). The host applies each as an undoable, persisted edit and
  emits it at apply time on the main thread, alongside its own edits, so its DELTA order is its
  apply order — the single total order both peers converge on when they edit concurrently (last
  write in host order wins). Refused, on both ends (`GuestOpPolicy`): choosing/replacing the design
  image (a `Layer` from a guest names a guest-side file), an AR placement between peers on
  different tracking backends (each expresses it in its own wall frame), rendered pixels
  (`DesignBitmapReplace` — the host persists source + Outline/isolation flags, so a guest's Outline
  or isolation toggle stays local), an implausible wall width (non-finite or outside (0, 100] m),
  and the authoring ops this app ignores; the guest is told once
  that such a change stays on its device. After a guest replaces its design locally, all its design
  edits stay local until the host's design returns (a host `DesignReplace` or a bulk). Edits made
  before the host's snapshot is installed are refused, not queued. Target capture is host-only (a
  guest re-target would split the spatial frames). A guest AR placement on a standalone-hosted
  session is written to the standalone slot even while the host is in another mode. A new host
  session (host restarted) clears the guest's unsent edits — the fresh bulk is the baseline. v3
  peers are rejected at the handshake.
  **Learning:** `Op.StepShare` carries the plan (tones or sheet colours, coat, ticks, Cover under, on)
  and an 8×8 brightness fingerprint and aspect of the picture, never pixels or file names. Either phone
  sends it; the host saves it without an undo step and re-emits it. A phone whose picture or sheets do
  not match keeps its progress and shows no coat. Only the host may mark the plan as moved on by its camera.
  The host alone sends `Op.StepLines` (stroke polylines quantized to the picture, never pixels), when its
  strokes are ready and when a peer joins; the hand phone reveals its own line sketch along them.
  **Known limit:** an incoming op (the echo of the guest's previous gesture, or a host edit)
  arriving mid-gesture overrides the guest's in-progress drag.
  **Size limit:** one bulk transfer is held in memory on both ends, so Link carries projects up to
  256 MiB (`Limits.MAX_BULK_BYTES`); export streams and takes up to 512 MiB. Hosting a larger
  project says so, with both sizes, and points to export.

**Known/deferred (see `BACKLOG.md`):** a mid-bulk stall in `GuestSession` under investigation;
`LocalLoopTest.kt` real-socket timeouts are a latent CI-gate risk.

---

## 9. Languages (`AppLanguage`)

Persisted `language`. 16 options: **System Default**, English, Nederlands, Norsk, Français, Svenska,
Deutsch, Italiano, 日本語, Português, Magyar, Español, 简体中文, 繁體中文, Русский, Tagalog.
The picker is a radio group (selected row = radio button + selected semantics). Every user-facing
string in Settings, the first-run flow, the standalone overlay and target creation is a string
resource present in all 15 `values*` directories.

**ARCore-unavailable explainer.** A device without ARCore (with *Use ARCore* left on) sees a one-shot,
tap-to-advance explainer the first time it is in the editor with no modal open: AR mode runs on
standalone wall tracking (capture a textured wall patch and mark four corners), and Trace / Mockup /
Overlay are unchanged. It persists the `ar_unavailable_explainer` tutorial key on dismissal and is
never shown on ARCore devices, whose first-run walkthrough is unaffected.

---

## 10. Wearables / AI glasses (WIP)

Provider-based abstraction (`GlassesSessionState`, `Xreal*Provider`) targeting **Meta Ray-Bans** and
**Xreal Air/Ultra**. ~640 LOC of overlays + calibration exist.

**Status (deferred):** on ARCore, `glassesWorldHitForTimestamp` currently hit-tests the same
phone-screen point for source and destination, so Procrustes alignment returns identity. A real fix
needs a glasses-side world lookup (substantial native/SDK integration). Standalone refuses wearable
calibration before entering the ARCore hit-test path. Phone↔phone ARCore/SphereSLAM wall calibration
now exists in co-op protocol v3, but that does **not** provide a glasses-side world lookup or make a
KPM page frame equivalent to a glasses coordinate frame.

---

## 11. Export

Mode-aware; the Export rail item dispatches per mode.

| Mode | Method | Result |
|---|---|---|
| AR (ARCore) | `glReadPixels` on the composited GL framebuffer | Camera + wall-anchored overlay (what you see, minus Compose UI). With no AR renderer attached (e.g. no camera permission) nothing is exported and a localized message says so; it never falls back to a layers-only export, whose AR-space placement would be misapplied |
| AR (standalone SphereSLAM) | Not available yet | CameraX + transparent-GL compositing is not implemented yet. Export stays on the rail; tapping it shows a localized explanation (`ArRailBackendPolicy.exportDisabledReason`) rather than exporting layers-only |
| OVERLAY | CameraX `ImageCapture.takePicture` + composite layers at screen positions | Sensor still with layers on top |
| MOCKUP | Standard composite | Flattened mockup |
| TRACE | Transparent-background PNG | Line art with no backdrop fill |
| Stencil | Tiled PDF with registration marks | Print-ready multi-sheet stencil |

Every mode saves through MediaStore to Pictures/GraffitiXR (`saveBitmapToGallery`). On API 26-28 that
needs `WRITE_EXTERNAL_STORAGE` (declared with `maxSdkVersion="28"`), which is requested right before
the export starts; from API 29 nothing is asked. A refused write reports a permission-specific
message, any other failure a generic one, and a gallery row whose image could not be written is
deleted again.

### Time-lapse

Tools ▸ AR ▸ Time-lapse and Tools ▸ Overlay ▸ Time-lapse start and stop it; it is off until started.
One frame is taken every 2 s and encoded by the hardware H.264 encoder into a 30 fps MP4 (a minute of
work is one second of video), at most 1080p, saved to Movies/GraffitiXR. The video holds the camera and
the design (with its grid in AR when the grid is on), with the placement, curtain and opacity on
screen. No controls, cards, point cloud, planes, anchor border or debug layers are in it; the screen
still shows them. A dot and frame count show while recording.

- The video's size and orientation are set by the first frame; a rotated screen is letterboxed.
- Frames are skipped while the camera is covered or the proximity sensor is, while the camera delivers
  no new picture, and while the previous frame is still encoding.
- The file is finalised on stop, mode change, leaving for the Library, backgrounding, low storage
  (under 200 MB free) and encoder errors. A session with no frames leaves no file. A process killed
  outright (crash, force stop) loses the running session: an MP4 is only playable once finalised.
- Not offered where it cannot work: standalone SphereSLAM AR, the co-op tripod view, without camera
  permission or a hardware H.264 encoder.
- On API 26-28 it asks for the storage permission first, as export does.

YUV→RGBA conversion for AR capture uses the native `nativebridge.YuvConverter` (OpenCV
`cvtColor(COLOR_YUV2RGBA_NV21)` on ARM NEON, written into a caller-owned bitmap); the JNI descriptor is
locked by a contract test.

---

## 12. Projects & data

- **Model:** `GraffitiProject` / `LoadedProject`; managed by `ProjectManager` (`core/data`).
- **Persistence:** layers serialize with all wire-transferable fields (bitmaps excluded); custom
  serializers for `Uri`, `Offset`, `BlendMode`.
- **Import safety:** archive import and spectator load are hardened against Zip-Slip.
- **Privacy:** offline-first — no accounts and no server of our own. The network is used by co-op sessions, the
  launch update check, the line-drawing model downloads (on consent, once), and ARCore Cloud Anchors (visual feature data of the marked wall goes to Google); see
  `docs/en/PRIVACY_POLICY.md`.

---

## 13. Architecture map (for maintainers)

Strictly decoupled multi-module Clean Architecture (`settings.gradle.kts`):

| Module | Responsibility |
|---|---|
| `:app` | Navigation, camera orchestration, Hilt DI, `MainActivity` |
| `:feature:ar` | ARCore session/`ArRenderer` plus standalone CameraX + SphereSLAM/KPM AR orchestration, tracking HUD/diagnostics, and glasses session |
| `:sphereslam` | Shared calibrated artoolkitX KPM engine: asynchronous ARCore sidecar and synchronous standalone wall-page session |
| `:feature:editor` | Multi-layer manipulation, tools, GPU Liquify, stencil UI, export |
| `:feature:dashboard` | Project library, onboarding, settings screens |
| `:core:nativebridge` | Native C++ engine (`MobileGS`), JNI bridge, relocalization threads, `YuvConverter` |
| `:core:common` | Shared models (this doc's source of truth), `Op`, events |
| `:core:domain` | Use cases / domain layer |
| `:core:data` | `ProjectManager`, DataStore settings, unified data layer |
| `:core:design` | Shared Compose design system (reusable controls, overlays, `AzNavRail`) |
| `:android_collaboration_module` (`collab/`) | Peer-to-peer networking, encrypted transport, project sync |
| `:opencv` | Static OpenCV SDK |

---

## Saved projects
- A `project.json` with an unreadable optional value loads without that value; the original is kept as
  `project.json.damaged`. Failing that, the previous manifest (`project.json.bak`) is used. A project
  that still cannot be read is listed as damaged, with **Save files** to get its images out as a zip.
- Designs and wall photos are worked on at most 2048 px on the long side; an import larger than that says so.
  A larger design's original is also kept in the project (camera metadata removed) and is shown in place of
  the reduced copy while the phone is steady: 4 s of no motion on the gyroscope and accelerometer, or being
  the Link host (tripod phone). It goes back after 0.4 s of clear movement. It is capped by the GPU's largest
  texture, 90 MB and a quarter of free memory (the AR wall texture at 4096 px), and falls back to the reduced
  copy. Outline, Stencil, imported stencil sheets and Learning use the reduced copy; subject isolation keeps
  the same cut-out. Wall photos, and projects saved before this, stay at 2048 px.

## Appendix A — Every user-adjustable option at a glance

**Per active layer:** opacity · brightness · contrast · saturation · colour balance R/G/B · invert ·
image-lock · blend mode · scale · offset (pan) · rotation X/Y/Z · warp mesh · visibility · name · link.

**Per mode (whole design):** offset X/Y · scale · rotation · rotation X/Y · brightness · contrast ·
saturation · opacity · invert · transform-lock.

**Tools:** brush (size, feathering, colour, blend) · eraser · blur · heal · burn · dodge · liquify ·
colour · sketch thickness.

**Stencil:** layer count (1–3) · layer roles · tonal polarity · output size (mm) · locked dimension ·
tiled PDF.

**AR:** rotation axis · anchor boundary · tap-to-distance. (Scan mode / mural method removed — see
§1.2.)

**Settings:** adaptive rate · throttle on thermal / power-save / low-battery / lag · camera target FPS ·
depth capability · force stereo · min parallax · handedness · units · canvas background · language.

**Diagnostics:** diag overlay · feature points · plane grids · voxels · points · mesh.

**Co-op:** host/join (QR) · encrypted transport · spectator load.

---

*Source of truth for defaults/ranges: `core/common/src/main/java/com/hereliesaz/graffitixr/common/model/`
and the `core/data` DataStore. When a control's behaviour and this table disagree, the code wins — file an
issue against this doc.*

## The free second app

A Google Play install without Stencil Artist shows **Get Stencil Artist free** in Settings. It opens Google Play's redeem screen with a one-off code (`PromoClaim.kt`, `server/promo-codes/`). The row is hidden until `PROMO_SERVER_URL` and `PROMO_CLOUD_PROJECT` are set in `gradle.properties`.

The Stencil tool shows the same sheet in place of the store listing while the free app is on offer. The library screen opens with a bottom sheet (`LibraryNag.kt`) offering the free app and/or asking for a review. The offer shows to anyone the Settings row would, sold out or not, since codes get added; the ask shows to a Play install with at least one project, until **Rate it** is tapped. **Rate it** asks Play for its own rating card (stars and review box). Play decides whether to show it and tells the app nothing about what happened; the store listing opens only if the card cannot be requested. When the card closes (at once, if it never showed) the sheet comes back (unless Stencil Artist is installed): *Did you get to rate and review GraffitiXR?*, and below it *Because we want to give you Stencil Artist for FREE.* with **Get it** and a sunset star, **Go back and rate it!**. Both sheets are styled like Play's rating card (`SheetStyle`), not like the app, and carry no **?** button (help already on still explains a tap). The two are independent, and the wording must never make one depend on the other: Play forbids giving anything for a rating.
