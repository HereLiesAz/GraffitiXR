# Stencils: Stencil Artist handoff and legacy rendering

The Stencil tool is offered in every mode (the Tools menu has no Design folder). With no stencil loaded it sends the user's picture, the untouched import, to Stencil Artist (`com.hereliesaz.stencil_artist`) as an `ACTION_SEND` `image/*` through GraffitiXR's FileProvider (`StencilArtistLink.sendImage`). If Stencil Artist is not installed it opens its Google Play listing (when GraffitiXR came from the Play Store) or its GitHub project page. When the user is done, Stencil Artist's Share Graffux project sends the `.fux` back to GraffitiXR, which imports every layer as a new project.

**Layers (a `.fux`).** A stencil's sheets are its layers. A row at the top of the screen holds square swatches: **All**, then one per layer in paint order, in the layer's colour and numbered from 1 (`StencilLayerBar`). A swatch shows that layer alone, even if its switch is off; All shows every visible layer. Showing one layer alone changes only what this screen draws (`soloSheetBitmap`): saved visibility, the thumbnail, exports, co-op peers and painting progress keep reading every visible layer (the AR export, which reads the screen, shows them all for the moment of the capture). The choice also aims the adjustment controls and Invert at that layer, and those edits are saved. The row is hidden while the screen is frozen. Volume Down steps All → 1 → 2 → … → All wherever the artwork is painted or traced (Paint, Trace, Overlay), frozen or not, and says which layer is up; a Down straight after an Up is the unfreeze beat and does not step (`VolumeButtons`). Older three-tone stencils have no row. In the Stencil layers dialog each layer has a visibility switch (hide any combination) and a name to tap: tapping it points the adjustments panel (opacity, brightness, contrast, saturation, colour balance, invert) at that layer alone, and the panel names it; tapping it again goes back to the whole picture. Adjustments are stored per sheet (`StencilSheetSource`) and applied when the visible sheets are composited. Moving, scaling and rotating are never per layer: the composite is one design, so every layer moves together.

**Why `singleTask`:** the `.fux` share reaches the running instance (`onNewIntent`), and opens its project from there, instead of starting a second instance.

**Stencil Artist side (Stencil Artist PR #129):** it declares an `ACTION_SEND` `image/*` filter, opens the shared picture as its source image, and, when the picture came from GraffitiXR, shares the finished Graffux project (`.fux`) straight back here. Until that is released, the send finds no receiver and GraffitiXR just launches the app.

**Current contract:** [Stencil Artist](https://github.com/HereLiesAz/stencil-artist) is the sole stencil
authoring/generation app, and a Graffux `.fux` is the **only** way stencil layers reach GraffitiXR. A `.fux` is a ZIP
of `project.json` and one transparent PNG per sheet (bottom-to-top paint order); GraffitiXR reads its `design`
(composite and `stencilSheets`) and imports it as a new project. Inbound Android `ACTION_SEND` carries
`application/vnd.hereliesaz.fux+zip` and a granted `content://` URI, or use Import. GraffitiXR no longer accepts a
StencilPack; Stencil Artist still exports one for Graffux.

A received stencil is saved as one design with independently persisted `StencilSheetSource` assets. The **Stencil
layers** dialog toggles individual sheet visibility, preserving name, order, and full PNG detail. Undo/Redo, project
saves, co-op metadata and `.gxr` archive relocation retain the sheet list and per-sheet visibility and adjustments.
Only imported sheets are used to rebuild the rendered composite; the sender performs all separation.

Older projects with `isStencil` and `stencilView` but no
`stencilSheets` continue to use `StencilProcessor`/`StencilTones` to
render their original three tonal masks. The legacy generator remains internal
for **reading existing projects**, not for producing new stencils. The
three independent view toggles use `stencilVisibleLayers`, with a fallback to
the original `stencilView` when that field is absent.

The algorithm notes below are **historical design notes**, not the current
authoring workflow. Current cutting, registration, tiling and print exports
belong to Stencil Artist.

## 1. Core Philosophy and Topology
The Stencil Creation feature in GraffitiXR is designed to generate physically reproducible stencils from digital assets. 

### Overpaint Topology
Unlike traditional single-layer stencils that require "bridges" to prevent internal "islands" from falling out, the system assumes an **OVERPAINT sequential-layering strategy**. 
- Layers are applied bottom-to-top (Base -> Detail).
- Because they are painted sequentially onto a solid substrate (e.g., wall), upper-layer cutouts (negative space) are naturally supported by the physical material. 
- Due to this, the algorithm does not need to compute artificial bridging.

## 2. Binary Tonal Stencil Pairs
In the past, stencil layer counts fluctuated based on subject contrast, leading to incomplete, "hole-filled" masks. The pipeline (`StencilProcessor.kt`) now enforces exactly **two functional layers** per stencil pair to create a complete tonal foundation.

### The Pipeline (`StencilProcessor`)
The extraction relies on evaluating the subject image and applying K-means clustering (K=2) on the HSV V-channel (luminance), running efficiently on `Dispatchers.Default`. The pipeline consists of four main stages:

#### Stage 1: Tonal Assessment
The system analyzes the pixels of the pre-isolated subject to calculate average luminance.
- **Dark-Dominant (Mean Luminance ≤ 0.5):** Base = Solid Black Silhouette; Detail = White Highlight.
- **Light-Dominant (Mean Luminance > 0.5):** Base = Solid White Silhouette; Detail = Black Shadow.
This guarantees the correct pair based purely on overall image brightness.

#### Stage 2: Subject Masking
The alpha channel of the isolated subject is directly converted into a binary ARGB_8888 mask. This mask delineates the exact absolute boundary for the Solid Base layer, entirely filling it with the designated base color from Stage 1. 

#### Stage 3: K-Means Detail Extraction
Inside the subject mask bounds, lighting features are extracted from the V-channel (brightness).
- **Detail Simplification:** A median blur is applied to reduce noise, creating more cohesive shapes rather than spotty artifacts.
- **Tonal Bias:** Brightness is shifted slightly based on a user-defined `influence` setting (0.0 to 1.0) to capture more or fewer details.
- **Clustering:** K-Means clustering (K=2) operates on the subject pixels. The cluster that contrasts the most with the Solid Base is populated as the Detail Layer.

#### Stage 4: Morphological Smoothing
To make the stencil practical for physical cutting (preventing excessively jagged edges):
- A morphological "closing" operation—dilation followed by erosion using a fixed kernel size—is applied exclusively to the **detail layer(s)**.
- The silhouette base mask is intentionally left untouched to perfectly preserve its original outer bounds.

## 3. Source-Space Compositing and Alignment
To prevent "alignment drift"—where stencil layers progressively diverge from their parent layers when scaled/rotated in the Editor—the system utilizes **Anchor-Relative Alignment**.

### Anchor-Relative Alignment (`ExportManager`)
Previously, compositing operated in *Screen Space*, tying the generated bitmap directly to the exact zoom and scroll of the editor view. The robust solution explicitly performs matrix math in the **Local Space** of the specific "Anchor" layer.

1. **Target Dimensions:** The composite canvas matches the original dimensions (width and height) of the anchor's underlying bitmap. To avoid out-of-memory (OOM) crashes on huge source images, dimensions are capped relative to 2048px while maintaining identical aspect ratios.
2. **Matrix Inversion:** The system fetches the anchor layer's screen-space matrix ($M_A$) and calculates its strict inverse ($M_A^{-1}$). 
3. **Relative Transformation:** For all linked layers ($L$), the system projects them onto the anchor canvas using the resultant relative matrix: $M_{relative} = M_A^{-1} \times M_L$ 
   *This mathematically cancels out standard screen offsets and dynamic canvas zoom/pan.*
4. **Property Synchronization:** Once processing finishes, the new Stencil Layer object inherits identical `scale`, `offset`, and `rotationZ` transform parameters as the original anchor layer. 

**Result:** Sharing identically scaled pixel grids and synchronized UI transformation properties ensures the Stencil output accurately mirrors the source element and behaves identically inside the Editor/AR space.

---
*Historical algorithm notes retained as reference. The legacy three-tone renderer is still
present only to display existing projects; new stencil authoring lives in Stencil Artist.*
