// FILE: core/common/src/main/java/com/hereliesaz/graffitixr/common/model/EditorModels.kt
package com.hereliesaz.graffitixr.common.model

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import com.hereliesaz.graffitixr.common.gesture.Curtain
import com.hereliesaz.graffitixr.common.serialization.BlendModeSerializer
import com.hereliesaz.graffitixr.common.serialization.OffsetSerializer
import com.hereliesaz.graffitixr.common.serialization.UriSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Represents a single graphical layer in the editor with all aesthetic and spatial parameters.
 * Serializable fields cover all wire-transferable state. Bitmap is runtime-only and excluded.
 */
@Serializable
data class Layer(
    val id: String,
    val name: String,
    @Serializable(with = UriSerializer::class)
    val uri: Uri? = null,
    @Transient
    val bitmap: Bitmap? = null,
    /**
     * The imported file at its own resolution, kept when [uri] (the working copy) had to be reduced;
     * shown while the phone is steady. Null otherwise, and for projects saved before it was kept.
     */
    @Serializable(with = UriSerializer::class)
    val originalUri: Uri? = null,
    val isVisible: Boolean = true,
    val opacity: Float = 1.0f,
    val brightness: Float = 0.0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val colorBalanceR: Float = 1.0f,
    val colorBalanceG: Float = 1.0f,
    val colorBalanceB: Float = 1.0f,
    val isImageLocked: Boolean = false,
    val isLinked: Boolean = false,
    @Serializable(with = BlendModeSerializer::class)
    val blendMode: BlendMode = BlendMode.SrcOver,
    @Serializable(with = OffsetSerializer::class)
    val offset: Offset = Offset.Zero,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val rotationZ: Float = 0f,
    val scale: Float = 1.0f,
    val isInverted: Boolean = false,
    /**
     * Outline effect: the image is shown as a pencil sketch — dark lines opaque, light areas
     * transparent — which is what you actually want to trace from.
     *
     * A flag rather than a baked bitmap, because [uri] always points at the untouched import. The
     * effects are re-derived from it on load, so toggling one off gets the original back exactly
     * and no round trip degrades the source.
     */
    val isSketch: Boolean = false,
    /** Subject isolation: everything but the segmented subject is made transparent. */
    val isSubjectIsolated: Boolean = false,
    /**
     * Stencil: the image is split into three tonal sheets (black, grey, white). While on, the design
     * shows the sheets chosen by [stencilView]. Like the other effects it is a flag re-derived from
     * [uri], so turning it off gives the original back exactly. Mutually exclusive with [isSketch].
     */
    val isStencil: Boolean = false,
    val stencilView: StencilView = StencilView.ALL,
    /**
     * Independent visibility for existing stencil sheets (base, midtone and secondary).
     * Null uses the old [stencilView] selector for projects saved before this UI existed.
     * A visibility mask is display state, never a request to generate a new stencil.
     */
    val stencilVisibleLayers: Int? = null,
    /** Separate authored sheet PNGs imported from Stencil Artist, in bottom-to-top paint order. */
    val stencilSheets: List<StencilSheetSource> = emptyList(),
    /**
     * What the last stencil run decided about the image: dark (black is the base sheet) or light
     * (white is). Kept so the rail can name the cycler's options in the right order before anything
     * is re-rendered; every run overwrites it.
     */
    val stencilDark: Boolean = true,
)

/**
 * Which of the stencil's sheets are shown. They are named by ROLE, because which colour plays each
 * role depends on the image: the base sheet is black for a dark image and white for a light one,
 * the secondary the opposite end, and the midtone is grey either way.
 *
 * The rail cycler steps ALL, BASE, MIDTONE, SECONDARY: black, grey, white for a dark image; white,
 * grey, black for a light one.
 */
@Serializable
enum class StencilView {
    ALL, BASE, MIDTONE, SECONDARY;

    /** The next view after this one, wrapping from [SECONDARY] back to [ALL]. */
    fun next(): StencilView = entries[(ordinal + 1) % entries.size]
}

/**
 * The subset of the design's visual/aesthetic properties that can be changed without replacing
 * the whole design. Used by Op.DesignProps to stream property-only mutations over the wire.
 */
@Serializable
data class LayerProps(
    val isVisible: Boolean = true,
    val opacity: Float = 1.0f,
    val brightness: Float = 0.0f,
    val contrast: Float = 1.0f,
    val saturation: Float = 1.0f,
    val colorBalanceR: Float = 1.0f,
    val colorBalanceG: Float = 1.0f,
    val colorBalanceB: Float = 1.0f,
    val isImageLocked: Boolean = false,
    val isInverted: Boolean = false,
    @Serializable(with = BlendModeSerializer::class)
    val blendMode: BlendMode = BlendMode.SrcOver
)

/**
 * A completed brush stroke, coarse-grained: only emitted once the user lifts their finger.
 * Points are encoded as interleaved [x0, y0, x1, y1, ...] for compact wire transfer.
 */
@Serializable
data class BrushStroke(
    val points: List<Float> = emptyList(),
    val colorArgb: Long = 0xFFFFFFFF,
    val brushSize: Float = 50f,
    val brushFeathering: Float = 0f,
    val blendModeOrdinal: Int = 3 // BlendMode.SrcOver ordinal
)

/**
 * Available operational modes for the GraffitiXR environment.
 */
enum class EditorMode {
    TRACE,
    MOCKUP,
    OVERLAY,
    AR,
    DESIGN
}

/**
 * UI panels available for interaction within the editor interface.
 */
enum class EditorPanel {
    NONE,
    LAYERS,
    ADJUSTMENTS,
    TRANSFORM,
    COLOR,
    ADJUST
}

/**
 * Transformation axes for 3D manipulation.
 */
enum class RotationAxis {
    X,
    Y,
    Z
}

/**
 * Whole-design adjustment applied per [EditorMode]. Lets the user position and tone the entire
 * mural as a single unit for one mode (e.g. line it up on a wall in MOCKUP) without altering the
 * underlying Design layers. Identity = no change. Persisted per mode; Design edits stay global.
 */
@Serializable
data class ModeAdjustment(
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val scale: Float = 1f,
    // rotation = rotation about the layer's normal (Z). rotationX/rotationY tilt the layer about its
    // own width (X) / height (Y) axes — used in AR so a double-tap can switch the active rotation axis
    // and the artwork tilts in 3D about its own axes (not just spin in-plane). Default 0 keeps old
    // projects identity on deserialize.
    val rotation: Float = 0f,
    val rotationX: Float = 0f,
    val rotationY: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val opacity: Float = 1f,
    val isInverted: Boolean = false,
    // When true, pan/zoom/rotate gestures for this mode are ignored — the user has positioned the
    // whole-design layer and locked it in place (e.g. a Trace reference that must not drift while
    // tracing). Tone/opacity edits and the lightbox touch-lock are independent of this.
    val isTransformLocked: Boolean = false,
) {
    val isIdentity: Boolean
        get() = offsetX == 0f && offsetY == 0f && scale == 1f &&
            rotation == 0f && rotationX == 0f && rotationY == 0f &&
            brightness == 0f && contrast == 1f && saturation == 1f && opacity == 1f && !isInverted
}

/**
 * The transform the Reset button put aside, so a second press can put it back.
 *
 * Reset is a toggle, not a destructive action: the first press flattens placement to identity, the
 * second returns the design to exactly where it was. Only transform is captured — tone, colour
 * balance and effects are deliberately untouched by Reset, so they must survive both presses.
 *
 * [mode] records which mode the stash was taken in, because the mode transform is per-mode: after
 * switching modes the stashed values no longer describe what is on screen, so the next press resets
 * afresh rather than restoring something the user never reset.
 */
data class TransformStash(
    val mode: EditorMode,
    val designScale: Float,
    val designOffset: Offset,
    val designRotationX: Float,
    val designRotationY: Float,
    val designRotationZ: Float,
    val modeOffsetX: Float,
    val modeOffsetY: Float,
    val modeScale: Float,
    val modeRotation: Float,
    val modeRotationX: Float,
    val modeRotationY: Float,
)

enum class LineModelState { IDLE, ASK, DOWNLOADING, FAILED }

/**
 * The global state for the Editor UI, including AR and Gesture feedback flags.
 */
data class EditorUiState(
    val projectId: String? = null,
    /**
     * The one overlay image being placed, or null before one is chosen.
     *
     * Singular by design: this app positions a finished image against a wall, and authoring —
     * including any compositing of several images into one — belongs to the companion design app.
     * It was a `List<Layer>` with an `activeLayerId`, which cost every consumer a lookup and a
     * null-or-empty distinction for a collection that in practice held one element. [Layer] keeps
     * its name because it still carries exactly the per-image state the adjustment knobs drive.
     */
    val design: Layer? = null,
    /**
     * A picked image awaiting confirmation because it would replace [design] rather than add
     * alongside it — there is exactly one design slot (see [design]'s doc), so a second pick is
     * destructive to the first. Null when no picker result is pending confirmation.
     */
    val pendingReplaceUri: Uri? = null,
    val backgroundBitmap: Bitmap? = null,
    val activePanel: EditorPanel = EditorPanel.NONE,
    val editorMode: EditorMode = EditorMode.AR,
    val hideUiForCapture: Boolean = false,
    /** Paint stage: the curtain across the picture (held between touches); [Curtain.NONE] shows it whole. */
    val paintCurtain: Curtain = Curtain.NONE,
    /**
     * The stencil sheet the adjustments panel is editing, or null for the whole design. Only meaningful while the
     * design has imported sheets; moving, scaling and rotating always apply to every sheet.
     */
    val selectedStencilSheet: Int? = null,
    /**
     * The selected sheet drawn alone, for this screen only. The design's own bitmap stays the full
     * composite: the AR guide, saving, the thumbnail, export and co-op read that, never this.
     */
    val soloSheetBitmap: Bitmap? = null,
    /** The design at full resolution while the phone is steady, rendered from the pixels [detailOf]. */
    val detailBitmap: Bitmap? = null,
    val detailOf: Bitmap? = null,
    /** Learning: the saved plan, null until Learning is first opened in this project. */
    val stepPlan: StepPlan? = null,
    /** Learning: one ARGB colour per coat, in paint order; empty until the picture is cut. */
    val stepSwatches: List<Long> = emptyList(),
    /** Learning: the picture has colour worth painting in colour coats. */
    val stepColourful: Boolean = false,
    /** Learning: each coat's share of the picture's area, as it is painted. */
    val stepShares: List<Float> = emptyList(),
    /** Learning: the current coat's highlight, for this screen only; see [stepLayer]. */
    val stepBitmap: Bitmap? = null,
    /** Learning: where the current coat's colour is the final one, which is what the camera judges. */
    val stepJudge: Bitmap? = null,
    /** The design bitmap [stepBitmap] was cut from. */
    val stepSourceBitmap: Bitmap? = null,
    /** Full plan the masks were cut for; a stale mask must not be read against another coat. */
    val stepRenderedPlan: StepPlan? = null,
    /** The base-coat warning has been acknowledged for this run of Learning. */
    val stepWarningSeen: Boolean = false,
    /** Learning, lines first: the strokes of [stepLineBitmap]'s drawing; null without them. */
    val stepLineArt: com.hereliesaz.graffitixr.common.util.LineArt? = null,
    /** The strokes on the wall now, the size of the picture; see [stepLayer]. */
    val stepLineLayer: Bitmap? = null,
    /** The design bitmap [stepLineArt] belongs to. */
    val stepLineBitmap: Bitmap? = null,
    /** The drawing is being made: the coats wait for it. */
    val stepLinesPending: Boolean = false,
    /** Where on the wall the camera is to look to follow the current stroke. */
    val stepProbes: com.hereliesaz.graffitixr.common.util.ProbeRequest? = null,
    /** Learning in Link, hand phone: the plan the two phones last shared. */
    val stepPeer: Op.StepShare? = null,
    /** Paint stage: a hold asked for the controls tray. An event: the tray's host consumes it. */
    val paintTrayRequested: Boolean = false,
    /** Bumped on every touch in Paint so the tray's idle timer restarts. */
    val paintTrayNonce: Int = 0,
    /** A finger is down on the Paint surface: the tray stays up. */
    val paintTouching: Boolean = false,
    val isRightHanded: Boolean = true,
    val gestureInProgress: Boolean = false,
    // A tone/opacity adjustment-slider drag is in progress. Deliberately separate from
    // [gestureInProgress] (transform gestures only): the two used to share one flag, which made
    // dragging a tone slider pop the "Axis: Z (…)" rotation-axis feedback chip — a control it has
    // nothing to do with. Also read by ArRenderer/guidance suppression via [gestureInProgress]
    // only, so an adjustment drag no longer pauses AR tracking either, which it never needed to.
    val adjustmentInProgress: Boolean = false,
    val showRotationAxisFeedback: Boolean = false,
    // Transient, self-clearing (mirrors showRotationAxisFeedback's pattern) — set true when a
    // transform gesture or Reset is silently ignored because the current mode's transform is
    // locked. Without this, a locked mode swallowed gestures and Reset with zero feedback: no
    // toast, no shake, no dimmed control, only a color highlight on a rail sub-item that may be
    // on a collapsed or folded-away host.
    val showLockedFeedback: Boolean = false,
    // Transient, self-clearing — a one-shot failure toast for editor actions that used to fail
    // silently: Isolate/Outline falling back to their unchanged input (the rail highlight for the
    // effect still lit up as "done" regardless, since it's keyed on the boolean toggle, not on
    // whether the bitmap actually changed), and a Mockup wall-photo pick the decoder rejected
    // (spinner, then nothing). Generic text rather than a sealed type since every current use is
    // "tell the user this one action didn't work," with no differing UI per cause.
    val effectFailureMessage: String? = null,
    /** Where the offer and download of the line-drawing model stand. Never saved. */
    val lineModel: LineModelState = LineModelState.IDLE,
    /** What the line models still missing would download, in MB. */
    val lineModelMegabytes: Int = 0,
    /**
     * Transient, self-clearing — a content:// Uri for the current project's `.gxr`, freshly
     * written to cache, ready for MainActivity to hand to an ACTION_SEND chooser ("share this
     * wall with a crewmate"). Cleared once the chooser has been launched.
     */
    val shareProjectUri: Uri? = null,
    val activeRotationAxis: RotationAxis = RotationAxis.Z,
    val undoCount: Int = 0,
    val redoCount: Int = 0,
    val isLoading: Boolean = false,
    val showDiagOverlay: Boolean = false,
    // In-world perception layers, each independently toggleable from Settings.
    // Distinct from showDiagOverlay, which governs the text telemetry HUD.
    // showFeaturePoints is a raw engineering/perception-debug visualization with no corresponding
    // onboarding explanation anywhere in the app, so it defaults OFF for ordinary users.
    // showPlaneGrids and showPoints default ON: the AR onboarding copy (onboarding_ar[1], "Coloured
    // shapes appear as the engine maps the surface") explicitly promises scanning feedback, and the
    // accumulated point cloud is the visible result of that scan, so leaving both on is intentional,
    // not an oversight.
    val showFeaturePoints: Boolean = false,  // ARCore sparse feature dots (tracker landmarks)
    val showPlaneGrids: Boolean = true,      // detected planes as metric grids
    /** Paint's "Grid": equal squares drawn over the design, for checking proportions against the wall. */
    val showDesignGrid: Boolean = false,
    /**
     * The AR placement as last locked to the wall, so one knocked loose can be put back even after Undo
     * has nothing left. Runtime only.
     */
    val lastLockedPlacement: ModeAdjustment? = null,
    val showPoints: Boolean = true,          // accumulated sparse point cloud
    val canvasBackground: Color = Color.Black,
    // Per-mode whole-design adjustments (transform + tone). Applied to the composited design in
    // that mode only; Design-mode layer edits stay global across all modes.
    val modeAdjustments: Map<EditorMode, ModeAdjustment> = emptyMap(),
    /**
     * Non-null while a Reset is in effect: the placement the next Reset press restores. Cleared by
     * any transform the user makes afterwards, so Reset never puts back a position they have since
     * moved away from. Runtime-only — a Reset does not survive reopening the project.
     */
    val transformStash: TransformStash? = null,
)

