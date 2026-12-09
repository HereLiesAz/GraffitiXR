package com.hereliesaz.graffitixr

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StageChrome(
    stage: Stage?,
    canEnter: (Stage) -> Boolean,
    onStage: (Stage) -> Unit,
    tools: List<ToolEntry>,
    currentRoute: String?,
    onRoute: (String) -> Unit,
    toolsOpen: Boolean,
    onToolsOpen: (Boolean) -> Unit,
    trayOpen: Boolean,
    onTrayDismiss: () -> Unit,
    trayValues: PaintTrayValues,
    trayHandlers: PaintTrayHandlers,
    pointsState: ChipState?,
    edgesState: ChipState?,
    mockupState: ChipState?,
    onPoints: () -> Unit,
    onEdges: () -> Unit,
    onMockup: () -> Unit,
    placementLocked: Boolean,
    onLock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GxrConveyTheme {
        Box(modifier.fillMaxSize()) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 12.dp),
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
                if (stage == Stage.PAINT && trayOpen) {
                    Box(
                        Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(24.dp))
                            .background(BrandColors.Panel).clickable(onClick = onTrayDismiss)
                    ) {
                        PaintTray(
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (stage != null) {
                        StageSwitch(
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
    // What cannot be used now is not shown.
    val usable = tools.filter { !it.disabled && (it.hostId == null || it.onClick != null) }
    val hosts = usable.filter { it.hostId == null }
    val childrenOf = usable.filter { it.hostId != null }.groupBy { it.hostId }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(onClick = onDismiss)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(BrandColors.Panel)
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            hosts.forEach { host ->
                val route = host.route
                Pill(
                    text = host.text,
                    selected = route != null && route == currentRoute,
                    enabled = !host.disabled,
                    onClick = {
                        if (route != null) onRoute(route)
                        onDismiss()
                    },
                )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolChip(entry: ToolEntry, kids: List<ToolEntry>, onDismiss: () -> Unit) {
    Pill(
        text = entry.text,
        selected = entry.active,
        enabled = !entry.disabled && entry.onClick != null,
        onClick = { entry.onClick?.invoke(); if (kids.isEmpty()) onDismiss() },
    )
    kids.forEach { ToolChip(it, emptyList(), onDismiss) }
}

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val bg = if (selected) BrandColors.Accent else BrandColors.Raised
    val fg = if (selected) BrandColors.Ink else BrandColors.Bone
    Box(
        Modifier.heightIn(min = 44.dp).clip(CircleShape).background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) fg else BrandColors.Mute)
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
    val adj = editorUiState.modeAdjustments[mode] ?: com.hereliesaz.graffitixr.common.model.ModeAdjustment()
    val design = editorUiState.design
    fun tool(id: String) = tools.firstOrNull { it.id == id }
    fun setLocked(want: Boolean) {
        if (locked != want) editorViewModel.onToggleModeTransformLocked(ar)
    }
    StageChrome(
        stage = stage,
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
        onPoints = onPoints,
                        onEdges = onEdges,
                        onMockup = onMockup,
                        lockLabel = stringResource(DesignR.string.stage_lock_to_wall),
                        onLock = onLock,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (stage == Stage.PAINT && trayOpen) {
                    Box(
                        Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(24.dp))
                            .background(BrandColors.Panel).clickable(onClick = onTrayDismiss)
                    ) {
                        PaintTray(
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (stage != null) {
                        StageSwitch(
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
    // What cannot be used now is not shown.
    val usable = tools.filter { !it.disabled && (it.hostId == null || it.onClick != null) }
    val hosts = usable.filter { it.hostId == null }
    val childrenOf = usable.filter { it.hostId != null }.groupBy { it.hostId }
    Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable(onClick = onDismiss)) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(BrandColors.Panel)
                .clickable(enabled = false) {}
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            hosts.forEach { host ->
                val route = host.route
                Pill(
                    text = host.text,
                    selected = route != null && route == currentRoute,
                    enabled = !host.disabled,
                    onClick = {
                        if (route != null) onRoute(route)
                        onDismiss()
                    },
                )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolChip(entry: ToolEntry, kids: List<ToolEntry>, onDismiss: () -> Unit) {
    Pill(
        text = entry.text,
        selected = entry.active,
        enabled = !entry.disabled && entry.onClick != null,
        onClick = { entry.onClick?.invoke(); if (kids.isEmpty()) onDismiss() },
    )
    kids.forEach { ToolChip(it, emptyList(), onDismiss) }
}

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val bg = if (selected) BrandColors.Accent else BrandColors.Raised
    val fg = if (selected) BrandColors.Ink else BrandColors.Bone
    Box(
        Modifier.heightIn(min = 44.dp).clip(CircleShape).background(bg)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) fg else BrandColors.Mute)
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
    val adj = editorUiState.modeAdjustments[mode] ?: com.hereliesaz.graffitixr.common.model.ModeAdjustment()
    val design = editorUiState.design
    fun tool(id: String) = tools.firstOrNull { it.id == id }
    fun setLocked(want: Boolean) {
        if (locked != want) editorViewModel.onToggleModeTransformLocked(ar)
    }
    StageChrome(
        stage = stage,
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
        pointsState = ChipState(
            label = tool("doodle.create")?.text.orEmpty(),
            stateLine = arUiState.splatCount.toString(),
            selected = tool("doodle.create")?.active == true,
        ),
        edgesState = ChipState(
            label = tool("mode.ar.outline")?.text.orEmpty(),
            stateLine = if (arUiState.outline.active) "●" else "—",
            selected = arUiState.outline.active,
        ),
        mockupState = ChipState(
            label = tool("mode.mockup")?.text.orEmpty(),
            stateLine = if (editorUiState.backgroundBitmap != null) "●" else "—",
            selected = false,
        ),
        onPoints = { tool("doodle.create")?.onClick?.invoke() },
        onEdges = { tool("mode.ar.outline")?.onClick?.invoke() },
        onMockup = { onRoute(com.hereliesaz.graffitixr.common.model.EditorMode.MOCKUP.name) },
        placementLocked = locked,
        onLock = { setLocked(true) },
    )
}
