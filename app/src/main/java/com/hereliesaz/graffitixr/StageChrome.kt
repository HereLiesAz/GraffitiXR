package com.hereliesaz.graffitixr

import androidx.compose.foundation.border
import com.hereliesaz.graffitixr.design.convey.gxrOutline
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.common.model.Stage
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.convey.ChipState
import com.hereliesaz.graffitixr.design.convey.GxrConveyTheme
import com.hereliesaz.graffitixr.design.convey.PaintTray
import com.hereliesaz.graffitixr.design.convey.PaintTrayHandlers
import com.hereliesaz.graffitixr.design.convey.PaintTrayLabels
import com.hereliesaz.graffitixr.design.convey.PaintTrayValues
import com.hereliesaz.graffitixr.design.convey.PlaceChips
import com.hereliesaz.graffitixr.design.convey.StageLabels
import com.hereliesaz.graffitixr.design.convey.StageSwitch
import com.hereliesaz.graffitixr.design.theme.BrandColors

/**
 * The editor's whole chrome since the rail was removed: the stage switch and a Tools button at the
 * bottom (thumb range), the Place chips while placing, the Paint tray when a hold asks for it, and the
 * Tools sheet over everything. Stateless: the caller owns every value and action.
 *
 * [stage] is null in Trace, Mockup and Overlay, which sit outside the three stages: the switch is then
 * hidden and only Tools remains, so the way back is always one tap away.
 */
/** Tools the stage chrome already offers, by [ToolEntry.id]. Not shown again in the Tools sheet. */
private val CHROME_OWNED_TOOLS = setOf(
    "doodle.create",     // the Place chip
    "mode.ar.outline",   // the Place chip
    "mode.ar.lock",      // the Lock to wall button
    "design.invert",     // the tray's Invert
    "design.outline",    // the tray's Lines
    "design.adjust",     // the tray's tone fields
)

/** Modes the chrome enters itself: Design and AR by the stage bar, Mockup by its Place chip. */
private val CHROME_OWNED_MODES = setOf("DESIGN", "AR", "MOCKUP")

/** How long the Paint tray stays up after the last touch or change. */
private const val TRAY_IDLE_HIDE_MS = 2500L

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StageChrome(
    stage: Stage?,
    hasPicture: Boolean,
    canEnter: (Stage) -> Boolean,
    onStage: (Stage) -> Unit,
    tools: List<ToolEntry>,
    currentRoute: String?,
    onRoute: (String) -> Unit,
    toolsOpen: Boolean,
    onToolsOpen: (Boolean) -> Unit,
    trayOpen: Boolean,
    trayNonce: Int,
    touching: Boolean,
    onTrayDismiss: () -> Unit,
    trayValues: PaintTrayValues,
    trayHandlers: PaintTrayHandlers,
    pointsState: ChipState?,
    edgesState: ChipState?,
    mockupState: ChipState?,
    onPoints: () -> Unit,
    onEdges: () -> Unit,
    onMockup: () -> Unit,
    onLock: () -> Unit,
    curtainActive: Boolean = false,
    onShowWholePicture: () -> Unit = {},
    undoCount: Int = 0,
    redoCount: Int = 0,
    resetActive: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onReset: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // The tray is shown by any touch and hides once left alone: no finger on the screen or the tray, and
    // no value changing, for IDLE_HIDE_MS.
    var trayPressed by remember { mutableStateOf(false) }
    val showTray = (stage == Stage.PAINT && trayOpen) || (stage == Stage.PICTURE && hasPicture)
    LaunchedEffect(stage, trayOpen, trayNonce, touching, trayPressed, trayValues) {
        if (stage == Stage.PAINT && trayOpen && !touching && !trayPressed) {
            delay(TRAY_IDLE_HIDE_MS)
            onTrayDismiss()
        }
    }
    GxrConveyTheme {
        Box(modifier.fillMaxSize()) {
            Column(
                // Above the system navigation bar: the app draws edge to edge, and the stage bar sat under its buttons.
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (stage == Stage.PLACE) {
                    PlaceChips(
                        points = pointsState,
                        edges = edgesState,
                        mockup = mockupState,
                        onPoints = onPoints,
                        onEdges = onEdges,
                        onMockup = onMockup,
                        lockLabel = stringResource(DesignR.string.stage_lock_to_wall),
                        onLock = onLock,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (showTray) {
                    // Above everything beside it, and not clipped: a scrub field draws its guide outside its own
                    // bounds while it is dragged, and that must stay visible over the stage bar and the camera.
                    Box(
                        Modifier.zIndex(10f).padding(horizontal = 8.dp)
                            .background(BrandColors.Panel)
                            .border(1.5.dp, BrandColors.Accent)
                            .pointerInput(Unit) {
                                // Watch, never consume: the fields underneath still get the touch.
                                awaitPointerEventScope {
                                    while (true) {
                                        val e = awaitPointerEvent(PointerEventPass.Initial)
                                        trayPressed = e.changes.any { it.pressed }
                                    }
                                }
                            }
                    ) {
                        PaintTray(
                            showOpacity = stage == Stage.PAINT,
                            showGrid = stage == Stage.PAINT,
                            values = trayValues,
                            handlers = trayHandlers,
                            labels = PaintTrayLabels(
                                opacity = stringResource(DesignR.string.tray_opacity),
                                light = stringResource(DesignR.string.tray_light),
                                contrast = stringResource(DesignR.string.tray_contrast),
                                color = stringResource(DesignR.string.tray_color),
                                invert = stringResource(DesignR.string.tray_invert),
                                lines = stringResource(DesignR.string.tray_lines),
                                grid = stringResource(DesignR.string.tray_grid),
                            ),
                        )
                    }
                }
                if (stage == Stage.PICTURE && hasPicture) {
                    val colors = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors
                    com.hereliesaz.graffitixr.design.components.GxrChip(
                        onClick = { onStage(Stage.PLACE) },
                        selected = true,
                    ) {
                        Text(
                            text = stringResource(DesignR.string.stage_place_on_wall),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSelected,
                        )
                    }
                }
                // History, in the chrome rather than a row of its own under the stage bar. What cannot be used
                // now (nothing to undo or redo) is not shown.
                if (hasPicture && stage != Stage.PLACE && (undoCount > 0 || redoCount > 0 || resetActive)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (undoCount > 0) Pill(stringResource(DesignR.string.adj_undo), false, onUndo)
                        if (resetActive) Pill(stringResource(DesignR.string.adj_reset), true, onReset)
                        if (redoCount > 0) Pill(stringResource(DesignR.string.adj_redo), false, onRedo)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (stage != null) {
                        StageSwitch(
                            modifier = Modifier.weight(1f),
                            selected = stage,
                            enabled = canEnter,
                            onSelect = onStage,
                            labels = StageLabels(
                                picture = stringResource(DesignR.string.stage_picture),
                                place = stringResource(DesignR.string.stage_place),
                                paint = stringResource(DesignR.string.stage_paint),
                            ),
                        )
                    }
                    if (stage == Stage.PAINT && curtainActive) {
                        val colors = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors
                        com.hereliesaz.graffitixr.design.components.GxrChip(onClick = onShowWholePicture, selected = true) {
                            Icon(
                                imageVector = Icons.Outlined.Visibility,
                                contentDescription = stringResource(DesignR.string.stage_show_whole_picture),
                                tint = colors.onSelected,
                            )
                        }
                    }
                    Pill(
                        text = stringResource(DesignR.string.stage_tools),
                        selected = toolsOpen,
                        onClick = { onToolsOpen(!toolsOpen) },
                    )
                }
            }
            if (toolsOpen) {
                ToolsList(tools, currentRoute, onRoute, onDismiss = { onToolsOpen(false) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolsList(
    tools: List<ToolEntry>,
    currentRoute: String?,
    onRoute: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // What cannot be used now is not shown, and neither is what the stage chrome already offers: one function,
    // one place. The Picture/Place/Paint bar owns entering Design and AR, the Place chips own Mockup, Doodle
    // and Surface Outline, the Lock to wall button owns the AR lock, and the tray owns Invert, Lines and tone.
    val usable = tools.filter {
        !it.disabled && (it.hostId == null || it.onClick != null) && it.id !in CHROME_OWNED_TOOLS
    }
    val hosts = usable.filter { it.hostId == null }
    val childrenOf = usable.filter { it.hostId != null }.groupBy { it.hostId }
    // The sheet fills the screen and the app draws edge to edge, so it sits inside the system bars, on black.
    Box(Modifier.fillMaxSize().background(BrandColors.Ink).systemBarsPadding()) {
    compose.conveyance.foundation.ConveySheet(
        true,
        stringResource(DesignR.string.stage_tools),
        onDismiss,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            hosts.forEach { host ->
                val route = host.route
                // A folder whose own entry is a mode the stage bar or a Place chip already enters keeps its
                // tools but not a second way in.
                if (route !in CHROME_OWNED_MODES) {
                    Pill(
                        text = host.text,
                        selected = route != null && route == currentRoute,
                        onClick = {
                            if (route != null) onRoute(route)
                            onDismiss()
                        },
                    )
                }
                val kids = childrenOf[host.id].orEmpty()
                if (kids.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        kids.forEach { kid -> ToolChip(kid, childrenOf[kid.id].orEmpty(), onDismiss) }
                    }
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolChip(entry: ToolEntry, kids: List<ToolEntry>, onDismiss: () -> Unit) {
    Pill(
        text = entry.text,
        selected = entry.active,
        onClick = { entry.onClick?.invoke(); if (kids.isEmpty()) onDismiss() },
    )
    kids.forEach { ToolChip(it, emptyList(), onDismiss) }
}

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors
    com.hereliesaz.graffitixr.design.components.GxrChip(onClick = onClick, selected = selected) {
        Text(text, color = if (selected) colors.onSelected else colors.onUnselected)
    }
}

/**
 * Binds [StageChrome] to the editor: derives the stage from state, maps stage taps to the mode and lock
 * they stand for, and feeds the Paint tray and Place chips from the same state the old rail read.
 */
@Composable
internal fun StageChromeHost(
    editorViewModel: com.hereliesaz.graffitixr.feature.editor.EditorViewModel,
    editorUiState: com.hereliesaz.graffitixr.common.model.EditorUiState,
    arUiState: com.hereliesaz.graffitixr.common.model.ArUiState,
    tools: List<ToolEntry>,
    currentRoute: String?,
    toolsOpen: Boolean,
    onToolsOpen: (Boolean) -> Unit,
    onRoute: (String) -> Unit,
) {
    val mode = editorUiState.editorMode
    val ar = com.hereliesaz.graffitixr.common.model.EditorMode.AR
    val hasPicture = editorUiState.design != null
    val locked = editorUiState.modeAdjustments[ar]?.isTransformLocked == true
    val rules = com.hereliesaz.graffitixr.common.model.StageRules
    val stage = rules.stageFor(mode, hasPicture, locked)
    val design = editorUiState.design
    // Where the tone handlers write decides where the tray reads (see EditorViewModel
    // dispatchModeAdjustIfInMode): the picture itself in Design, the mode's adjustment in every other mode.
    val adj = if (mode == com.hereliesaz.graffitixr.common.model.EditorMode.DESIGN && design != null) {
        com.hereliesaz.graffitixr.common.model.ModeAdjustment(
            opacity = design.opacity,
            brightness = design.brightness,
            contrast = design.contrast,
            saturation = design.saturation,
        )
    } else {
        editorUiState.modeAdjustments[mode] ?: com.hereliesaz.graffitixr.common.model.ModeAdjustment()
    }
    fun tool(id: String) = tools.firstOrNull { it.id == id }
    fun setLocked(want: Boolean) {
        if (locked != want) editorViewModel.onToggleModeTransformLocked(ar)
    }
    StageChrome(
        stage = stage,
        hasPicture = hasPicture,
        canEnter = { rules.canEnter(it, hasPicture, locked) },
        onStage = { target ->
            when (target) {
                Stage.PICTURE -> onRoute(rules.modeFor(target).name)
                Stage.PLACE -> { if (mode != ar) onRoute(ar.name); setLocked(false) }
                Stage.PAINT -> { if (mode != ar) onRoute(ar.name); setLocked(true) }
            }
        },
        tools = tools,
        currentRoute = currentRoute,
        onRoute = onRoute,
        toolsOpen = toolsOpen,
        onToolsOpen = onToolsOpen,
        trayOpen = editorUiState.paintTrayRequested,
        trayNonce = editorUiState.paintTrayNonce,
        touching = editorUiState.paintTouching,
        onTrayDismiss = { editorViewModel.onPaintTrayConsumed() },
        trayValues = PaintTrayValues(
            opacity = adj.opacity,
            brightness = adj.brightness,
            contrast = adj.contrast,
            saturation = adj.saturation,
            invert = design?.isInverted == true,
            lines = design?.isSketch == true,
            grid = editorUiState.showPlaneGrids,
        ),
        trayHandlers = PaintTrayHandlers(
            onOpacity = { editorViewModel.onOpacityChanged(it) },
            onBrightness = { editorViewModel.onBrightnessChanged(it) },
            onContrast = { editorViewModel.onContrastChanged(it) },
            onSaturation = { editorViewModel.onSaturationChanged(it) },
            onInvert = { if (it != (design?.isInverted == true)) editorViewModel.onToggleInvert() },
            onLines = { if (it != (design?.isSketch == true)) editorViewModel.onToggleOutline() },
            onGrid = { if (it != editorUiState.showPlaneGrids) editorViewModel.togglePlaneGrids() },
        ),
        pointsState = tool("doodle.create")?.takeIf { !it.disabled }?.let {
            ChipState(it.text, arUiState.splatCount.toString(), it.active)
        },
        edgesState = tool("mode.ar.outline")?.takeIf { !it.disabled }?.let {
            ChipState(it.text, if (arUiState.outline.active) "●" else "—", arUiState.outline.active)
        },
        mockupState = tool("mode.mockup")?.takeIf { !it.disabled }?.let {
            ChipState(it.text, if (editorUiState.backgroundBitmap != null) "●" else "—", false)
        },
        onPoints = { tool("doodle.create")?.onClick?.invoke() },
        onEdges = { tool("mode.ar.outline")?.onClick?.invoke() },
        onMockup = { onRoute(com.hereliesaz.graffitixr.common.model.EditorMode.MOCKUP.name) },
        onLock = { setLocked(true) },
        curtainActive = editorUiState.paintCurtain.fraction > 0f,
        onShowWholePicture = { editorViewModel.onShowWholePicture() },
        undoCount = editorUiState.undoCount,
        redoCount = editorUiState.redoCount,
        resetActive = editorUiState.transformStash != null,
        onUndo = { editorViewModel.onUndoClicked() },
        onRedo = { editorViewModel.onRedoClicked() },
        onReset = { editorViewModel.onResetClicked() },
    )
}
