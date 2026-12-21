# Data Formats Specification

This document defines the on-disk and wire storage formats GraffitiXR actually produces, as
implemented by `ProjectManager` (`core/data/src/main/java/com/hereliesaz/graffitixr/data/ProjectManager.kt`).
It replaces an earlier version that described a binary voxel/splat map format and a `.gxr` file
layout that no code in this repository has ever written — see "History" at the bottom.

## 1. On-disk project layout

A project lives at `context.filesDir/projects/<projectId>/` as a plain directory, not an archive.
Its contents, all produced by `ProjectManager`:

| File | Written by | Contents |
| :--- | :--- | :--- |
| `project.json` | `ProjectManager.saveProject` | The full `GraffitiProject` (see below), kotlinx.serialization JSON, pretty-printed. |
| `thumbnail.png` | `saveProject` (when a thumbnail bitmap is passed), editor thumbnail job via `saveArtifact` | PNG. Installed atomically (see below). |
| `target_<uuid>.png` | `saveProject` / `ProjectManager.appendDoodleImage` | One PNG per captured target image (quality 100), installed atomically. Filenames are unique per file (random UUID), not sequentially numbered — nothing round-trips the filename itself, only the URI stored in `project.json`. |
| `sphereslam_reference_<uuid>.png` | `ProjectManager.saveSphereSlamReference` | Versioned canonical rectified wall page for ARCore-independent SphereSLAM/KPM tracking. `project.json` stores URI, scale, anchor generation/frame version, and placement generation; recapture installs a new file, bumps the anchor generation, invalidates old spatial placement, then deletes superseded page/atlas files best-effort. |
| `sphereslam_page_<pageNo>_<uuid>.png` | `ProjectManager.saveSphereSlamAtlasPage` | Additional rectified KPM atlas pages. Each project record stores a stable page id plus `canonicalFromPage`, so every page matches back into page 0's immutable canonical wall frame. |
| `design_<uuid>.png` | `EditorViewModel` via `ProjectRepository.saveArtifact` | The design image: one per import and per co-op pixel replacement. Only the one `project.json` references is live; superseded ones are deleted by the editor once nothing (saved project, live design, undo/redo history) points at them, and are left out of exports and co-op transfers (§2). |
| arbitrary filenames | `ProjectRepository.saveArtifact` | Other editor-written artifacts (e.g. `map.bin`, the thumbnail), written as raw bytes under the same project directory. |

There is **no separate binary map/voxel/splat file of any kind**. The persistent wall-feature map
(`WallFeatureMap` — points, ORB/SuperPoint descriptor blob, confidence, anchor, intrinsics) lives
entirely as fields inside `project.json`, alongside everything else (see §2). Likewise the marks
`Doodle`'s descriptor blob, GPS/sensor data, and `CaptureEnvironment` are all just fields of
the one JSON document — nothing is broken out into its own file format.

Writes are atomic. `project.json` goes through `ProjectManager.atomicWriteText`, which writes a
sibling `.tmp` file, fsyncs it and renames it over the target, so a crash mid-write can never leave
a truncated, unparseable manifest. The PNGs follow the same discipline: `thumbnail.png`,
`target_*.png`, the SphereSLAM reference/atlas pages and the hybrid KPM page are encoded into a
sibling temp file (a failed encode throws instead of leaving a half-written image), fsynced, then
renamed into place, and `ProjectRepository.saveArtifact` fsyncs its temp file before renaming too.

A project folder's name is its identity: `loadProjectMetadata` refuses (and logs) a folder whose
manifest `id` differs from the folder name, so it never appears in the library under one id and
saves, deletes or opens under another.

## 2. The `.gxr` archive (export / import / co-op transfer)

A `.gxr` file is a **plain ZIP archive** (`java.util.zip.ZipOutputStream`/`ZipInputStream`, no
custom container, no magic header) whose entries are exactly the files in a project directory,
zipped flat into the archive root — `ProjectManager.zipFolder` strips the project-id path segment,
so the ZIP root directly contains `project.json`, `thumbnail.png`, `target_*.png`, the currently
referenced `sphereslam_reference_<uuid>.png`, any referenced `sphereslam_page_*.png` atlas pages
(plus any orphan left by interrupted cleanup), and artifact files, with no top-level folder wrapping
them.

- **Export** (`ProjectManager.exportProjectToUri`): zips the project directory to a user-chosen URI,
  leaving out root-level `design_*` files that `project.json` no longer references (superseded
  design images), so an archive carries only the designs the project uses. The same applies to the
  co-op bulk transfer. Nothing is deleted by an export.
- **Import** (`ProjectManager.importProjectFromUri`): the archive is untrusted — it may come from
  anywhere on the user's filesystem. Each entry is size-capped (512 MiB cumulative decompressed,
  `MAX_IMPORT_BYTES`) and streamed straight to a temp file (never fully buffered in memory) so a
  zip bomb can't exhaust the heap before the cap is checked; entry names are validated against
  path traversal ("Zip-Slip") before being written into the destination project directory; and the
  decoded `project.json`'s `id` field is validated (`isSafeProjectId`) before it's used as a path
  segment. `MAX_IMPORT_BYTES` is sized as roughly 2.5x a heavily used project (a design, up to
  `MAX_TARGET_IMAGES` camera-resolution target PNGs, evolution frames and the SphereSLAM/KPM pages
  come to well under 200 MiB) and is also the most a co-op host can reasonably hold as one in-memory
  zip. Before extracting, the import checks that the cache and files directories have free space
  for the archive (`hasRoomToImport`: a 64 MiB floor plus twice the declared size, at most twice the
  cap). The extracted files are staged in `filesDir/import_staging/<uuid>/` — outside `projects/`,
  so nothing half-built is ever listed — their URIs are rewritten, the corrected manifest (new id
  when the id was already taken) is written there, and only then is the staging directory renamed
  to `projects/<id>`. A failure at any point deletes the staging directory.
- **Co-op bulk transfer** (`ProjectManager.serializeCurrentProject` / `loadAsSpectator`): the exact
  same ZIP format, sent as raw bytes over the co-op session instead of through a `Uri`, with the
  same streaming/cap/Zip-Slip hardening applied on the receiving (spectator) end — the wire is just
  as untrusted as an imported file.

### Graffux `.fux` (import only)

A Graffux `.fux` is the same kind of archive: a ZIP with `project.json` and the files it names. GraffitiXR imports one
(`importProjectFromUri`, the share filter `application/vnd.hereliesaz.fux+zip`, or Import) as a new project. It reads the
`design` field, which a `.fux` from Stencil Artist fills with the stencil and its sheets, and ignores Graffux's `layers`.
GraffitiXR keeps saving `.gxr`: it holds what a `.fux` does not (the wall, the Doodle, tracking state).

## 3. `project.json` — the `GraffitiProject` manifest

A `kotlinx.serialization` JSON encoding of `GraffitiProject`
(`core/common/.../model/GraffitiProject.kt`), with `ignoreUnknownKeys = true` (old files with
since-removed fields still load) and `encodeDefaults = true` (every field is always written, so
`ignoreUnknownKeys` on the READ side is what actually carries backward compatibility — a field
missing from an old file just uses its Kotlin default). Notably:

- `allowSpecialFloatingPointValues = true` is set on this `Json` instance specifically because
  several fields — `CaptureEnvironment`'s attitude/location groups in particular — use `NaN` as a
  documented "not measured" sentinel (e.g. `LocationFix.bearingDeg`, `DeviceAttitude.azimuthDeg`),
  and that sentinel is genuinely produced at runtime by an ordinary capture (GPS fix, no bearing —
  a stationary user). Without the flag, `Json.encodeToString` throws on a `NaN` field.
- URIs (`backgroundImageUri`, `doodleImageUris`, etc.) are strings via `UriSerializer`
  (`Uri.toString()` / `Uri.parse()`), always local `file://` paths under the project directory.
- `doodle: Doodle?` carries the marks-region ORB/SuperPoint descriptor blob as a
  base64-ish byte array field (kotlinx.serialization's default `ByteArray` encoding), plus
  `descriptorsRows`/`descriptorsCols`/`descriptorsType` to reconstruct an OpenCV `Mat`.
- `wallFeatureMap: WallFeatureMap?` carries the passively-built wide-area feature map the same
  way — flat `FloatArray`/`ByteArray`/`IntArray` fields, not a separate file (see §1).
- `grownDoodle: WallFeatureMap?` is the Doodle's self-grown rows (in the doodle frame), stored the
  same way and restored behind the captured `doodle`. A new capture clears it, as it clears
  `paintMarks` and `paintGrid`.
- `arCoreCaptureImageUri` names which of `doodleImageUris` is the ARCore doodle's capture photo (the
  grid's bare-wall colours, with `doodleIntrinsics`). Bound to `doodle`, and never pruned from the
  list. Older projects without it use the last photo only if no standalone capture appended since.
- An unreadable `project.json` is listed in the library as damaged (`GraffitiProject.isDamaged`,
  never serialized): it can be deleted, never opened or written, and its files stay as they are.
- `paintGrid` is `MobileGS::exportPaintGrid`: int32 cols, rows, k; cols·rows painted bytes; k×4 floats
  (paint colour sum and count per group); then a tail, int32 `0x42524F43`, the design composite's
  int32 width and height, int32 n, n confirmation counts, n promoted flags, int32 set count, and per
  filter set int32 n and n counts. Saves without the tail load as before; the counts apply only to a
  design with the same composite size and feature count.
- `sphereSlamAnchorGeneration` + `sphereSlamAnchorFrameVersion` identify the canonical standalone
  wall frame; `sphereSlamModeAdjustment` stores standalone AR's adjustment separately from
  `modeAdjustments[AR]` (ARCore), and `sphereSlamPlacementAnchorGeneration` says which standalone
  wall generation it belongs to. A mismatch invalidates standalone pan/scale/rotation while leaving
  both its tone and ARCore's independent adjustment intact.
- `sphereSlamAtlasPages` carries stable page IDs, page-image URIs, physical/normalized scale, frame
  version, and the rigid `canonicalFromPage` transform used to rebase KPM matches.
- `captureEnvironment: CaptureEnvironment?` carries device attitude, ARCore poses, frame
  orientation, and a location fix at capture time (all independently optional/nullable — see the
  KDoc on `CaptureEnvironment` for why).
- **Hybrid ARCore+KPM correction currently adds no on-disk field or file.** Its physically rectified
  KPM page, dedicated ARCore page anchor, timestamp history, and frozen `page_from_artwork`
  relation are live-renderer/session state only. Do not confuse that page with
  `sphereSlamReferenceUri`, which is the durable canonical wall object for the standalone backend.
  After process death/reopen the ARCore path uses the persisted MobileGS doodle/capture pose
  until a new hybrid KPM page is captured.

## History

An earlier version of this document (and of `docs/data_layer.md`) described a `.gxr` archive
containing a `meta.json`/`model.map`/`target.doodle`/`reference.png` split, with `model.map`
specified as a custom binary "Persistent Voxel Memory" surfel dump behind a magic header — the two
documents even disagreed with each other on what that magic number was (`"GXR1"` vs. `"GXRM"`).
No code in this repository has ever written that format; the actual, and only, persistence format
is the one described above. That speculative section has been removed rather than corrected in
place, since nothing in it was ever implemented.
