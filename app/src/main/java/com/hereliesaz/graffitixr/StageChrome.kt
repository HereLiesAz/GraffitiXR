package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.design.components.LocalUiTurn
import com.hereliesaz.graffitixr.design.components.SidewaysLayer
import com.hereliesaz.graffitixr.design.help.LocalHelp
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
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
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.FlashlightOff
import androidx.compose.material.icons.outlined.FlashlightOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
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
import com.hereliesaz.graffitixr.common.model.freezeOffered
import com.hereliesaz.graffitixr.common.model.Stage
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.convey.ChipState
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import com.hereliesaz.graffitixr.design.convey.LocalControlHeight
import com.hereliesaz.graffitixr.design.convey.GxrConveyTheme
import com.hereliesaz.graffitixr.design.convey.PaintTray
import com.hereliesaz.graffitixr.design.convey.PaintTrayHandlers
import com.hereliesaz.graffitixr.design.convey.PaintTrayLabels
import com.hereliesaz.graffitixr.design.convey.PaintTrayValues
import com.hereliesaz.graffitixr.design.convey.PlaceChips
import com.hereliesaz.graffitixr.design.convey.StageLabels
import com.hereliesaz.graffitixr.design.convey.StageSwitch
import com.hereliesaz.graffitixr.design.theme.BrandColors

/** Tools the stage chrome already offers, by [ToolEntry.id]. Not shown again in the Tools menu. */
internal val CHROME_OWNED_TOOLS = setOf(
    "doodle.create",     // the Place chip
    "mode.ar.outline",   // the Place chip
    "design.invert",     // the tray's Invert
    "design.outline",    // the tray's Lines
    "design.adjust",     // the tray's tone fields
    "mode.ar.light",     // the flashlight button
    "mode.overlay.light", // the flashlight button
)

/** Modes the chrome enters itself: Design and AR by the stage bar, Mockup by its Place chip. */
private val CHROME_OWNED_MODES = setOf("DESIGN", "AR", "MOCKUP")

/** How long the Paint tray stays up after the last touch or change. */
private const val TRAY_IDLE_HIDE_MS = 4000L

/**
 * The editor's whole chrome since the rail was removed: the stage switch and a Tools button at the
 * bottom (thumb range), the Place chips while placing, the Paint tray when a hold asks for it, and the
 * Tools drop-up above the bottom row. Stateless: the caller owns every value and action.
 *
 * [stage] is null in Trace, Mockup and Overlay, which sit outside the three stages: the switch is then
 * replaced by Picture and Place buttons, so the way back is always one tap away.
 */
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
    touching: Boolean,
    adjustmentsLocked: Boolean,
    trayValues: PaintTrayValues,
    trayHandlers: PaintTrayHandlers,
    /** Names what the tray is adjusting when it is one imported stencil sheet, not the whole design. */
    trayTarget: String? = null,
    pointsState: ChipState?,
    edgesState: ChipState?,
    mockupState: ChipState?,
    onPoints: () -> Unit,
    onEdges: () -> Unit,
    onMockup: () -> Unit,
    curtainActive: Boolean = false,
    onShowWholePicture: () -> Unit = {},
    isRightHanded: Boolean = true,
    overlayTools: Boolean = false,
    showModeChips: Boolean = false,
    captureHint: String? = null,
    flashlightAvailable: Boolean = false,
    /** Sits above the stage bar on the flashlight's side; draws nothing when the torch has no levels. */
    torchControl: @Composable () -> Unit = {},
    flashlightOn: Boolean = false,
    onFlashlight: () -> Unit = {},
    undoCount: Int = 0,
    redoCount: Int = 0,
    resetActive: Boolean = false,
    onUndo: () -> Unit = {},
    onRedo: () -> Unit = {},
    onReset: () -> Unit = {},
    /** Frozen: the chrome is the flashlight (still usable) and a lock icon that answers with the unfreeze hint. */
    /** The artist is pointing out the Doodle or the surface's edges: the adjustments get out of the way. */
    marking: Boolean = false,
    frozen: Boolean = false,
    onUnlockHint: () -> Unit = {},
    /** Offered in Paint: the one tap that locks the touchscreen for painting. */
    onFreeze: (() -> Unit)? = null,
    /** Offered where painting happens: turns Learning on and off. */
    onSteps: (() -> Unit)? = null,
    stepsOn: Boolean = false,
    /** Offered in Place when the design has moved since it was last locked. */
    onRestoreLock: (() -> Unit)? = null,
    /** The design's width on the wall, offered in Place when it is known; a tap types a new one. */
    widthLabel: String? = null,
    onWidth: () -> Unit = {},
    /** The height the bottom stack takes (navigation bar included), 0 when gone: capture controls sit above it. */
    onHeight: (androidx.compose.ui.unit.Dp) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onHeight(0.dp) } }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val controlHeight = if (frozen || stage == Stage.PAINT) GxrConvey.GloveControlHeight else GxrConvey.ControlHeight
    if (frozen) {
        GxrConveyTheme { CompositionLocalProvider(LocalControlHeight provides controlHeight) {
            Box(modifier.fillMaxSize()) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .onSizeChanged { onHeight(with(density) { it.height.toDp() }) }
                        .navigationBarsPadding()
                        .padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
                    horizontalArrangement = if (isRightHanded) Arrangement.End else Arrangement.Start,
                ) {
                    // The flashlight keeps its corner and keeps working: frozen should not make the light go dark.
                    // The lock beside it only shows the key combo; unfreezing stays on the volume keys.
                    val lock: @Composable () -> Unit = {
                        com.hereliesaz.graffitixr.design.components.GxrIconButton(
                            onClick = onUnlockHint,
                            help = HelpTopic.UNLOCK,
                            icon = Icons.Outlined.Lock,
                            contentDescription = stringResource(DesignR.string.unlock_hint),
                        )
                    }
                    val light: @Composable () -> Unit = {
                        if (flashlightAvailable) {
                            com.hereliesaz.graffitixr.design.components.GxrIconButton(
                                onClick = onFlashlight,
                                help = HelpTopic.FLASHLIGHT,
                                icon = if (flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                                contentDescription = stringResource(DesignR.string.nav_light),
                                selected = flashlightOn,
                                role = androidx.compose.ui.semantics.Role.Switch,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isRightHanded) { lock(); light() } else { light(); lock() }
                    }
                }
            }
        } }
        return
    }
    // Keep adjustments available in every image mode until its existing lock is engaged.
    // A transform gesture temporarily clears the tray; onGestureEnd restores it.
    val showTray = shouldShowAdjustmentTray(hasPicture, touching, adjustmentsLocked, frozen, marking)
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val layout = stageChromeLayout(configuration.screenWidthDp, configuration.screenHeightDp)
    GxrConveyTheme { CompositionLocalProvider(LocalControlHeight provides controlHeight) {
        Box(modifier.fillMaxSize()) {
            var chromeHeight by remember { mutableStateOf(0.dp) }
            Column(
                // Above the system navigation bar: the app draws edge to edge, and the stage bar sat under its buttons.
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .onSizeChanged {
                        chromeHeight = with(density) { it.height.toDp() }
                        onHeight(chromeHeight)
                    }
                    .navigationBarsPadding().padding(bottom = if (layout.compact) 6.dp else 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (layout.compact) 6.dp else 12.dp),
            ) {
                val torch: @Composable () -> Unit = {
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        contentAlignment = if (isRightHanded) Alignment.CenterEnd else Alignment.CenterStart,
                    ) { torchControl() }
                }
                val hint: @Composable () -> Unit = {
                    // While a capture waits for its gesture the sentence sits right above the Edges chip, so it
                    // reads into it: "Circle your Doodle, or mark the surface's" then [Edges].
                    if (LocalUiTurn.current == 0 && showModeChips && captureHint != null && edgesState != null) {
                        Text(
                            text = captureHint,
                            color = Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .padding(horizontal = 24.dp)
                                .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
                val chips: @Composable () -> Unit = {
                    if (showModeChips) {
                        PlaceChips(
                            points = pointsState,
                            edges = edgesState,
                            mockup = mockupState,
                            onPoints = onPoints,
                            onEdges = onEdges,
                            onMockup = onMockup,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
                val tray: @Composable () -> Unit = {
                    if (showTray) {
                        // Above everything beside it, and not clipped: a scrub field draws its guide outside its own
                        // bounds while it is dragged, and that must stay visible over the stage bar and the camera.
                        // A Column, so a stencil sheet's name sits above the fields, not over them.
                        Column(
                            Modifier.zIndex(10f).padding(horizontal = 8.dp)
                                .background(BrandColors.Panel)
                                .border(1.5.dp, BrandColors.Accent)
                        ) {
                            if (trayTarget != null) {
                                Text(
                                    text = trayTarget,
                                    color = BrandColors.Accent,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                            PaintTray(
                                showOpacity = stage == Stage.PAINT || overlayTools,
                                showGrid = stage == Stage.PAINT,
                                oneRow = layout.trayOneRow,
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
                }
                // History and the stage's own actions: each shows only while it has something to do
                // (what cannot be used is hidden).
                val historyShown = hasPicture && (undoCount > 0 || redoCount > 0 || resetActive)
                val hasActions = historyShown || onSteps != null || onRestoreLock != null || widthLabel != null
                val actions: @Composable () -> Unit = {
                    if (historyShown && undoCount > 0) {
                        com.hereliesaz.graffitixr.design.components.GxrIconButton(
                            onClick = onUndo,
                            help = HelpTopic.UNDO,
                            icon = Icons.AutoMirrored.Outlined.Undo,
                            contentDescription = stringResource(DesignR.string.adj_undo),
                        )
                    }
                    if (historyShown && resetActive) Pill(stringResource(DesignR.string.adj_reset), true, HelpTopic.RESET, onReset)
                    if (onRestoreLock != null) Pill(stringResource(DesignR.string.place_restore_lock), false, HelpTopic.LAST_LOCK, onRestoreLock)
                    if (widthLabel != null) Pill(widthLabel, false, HelpTopic.WIDTH, onWidth)
                    if (onSteps != null) Pill(stringResource(DesignR.string.steps_button), stepsOn, HelpTopic.STEPS, onSteps)
                    if (historyShown && redoCount > 0) {
                        com.hereliesaz.graffitixr.design.components.GxrIconButton(
                            onClick = onRedo,
                            help = HelpTopic.REDO,
                            icon = Icons.AutoMirrored.Outlined.Redo,
                            contentDescription = stringResource(DesignR.string.adj_redo),
                        )
                    }
                }
                if (!layout.compact) {
                    torch()
                    hint()
                    chips()
                    tray()
                    if (hasActions) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) { actions() }
                    }
                } else {
                    // A short screen: the chips and the history share one row, so the stack stays under the top HUD.
                    // Only where even that cannot fit (split screen) does the upper part scroll.
                    Column(
                        Modifier.weight(1f, fill = false)
                            .then(if (layout.scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        torch()
                        hint()
                        tray()
                        if (showModeChips || hasActions) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                chips()
                                actions()
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Settings (a ConveyMenu drop-up, Settings among its entries) on the thumb's far side,
                    // the flashlight where the Tools button was. Left-handed mirrors them.
                    val settings: @Composable () -> Unit = {
                        val owned = ownedTools(redoDoodle = stage == Stage.PLACE && pointsState == null)
                        val menu = remember(tools, currentRoute, owned) { toolMenu(tools, currentRoute, onRoute, owned) }
                        val help = LocalHelp.current
                        compose.conveyance.foundation.ConveyMenu(
                            label = stringResource(DesignR.string.stage_tools),
                            icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                            modifier = Modifier.helped(HelpTopic.TOOLS),
                            iconOnly = true,
                            items = menu.items,
                            expanded = toolsOpen,
                            onExpandedChange = onToolsOpen,
                            onItemClick = { picked ->
                                val topic = menu.helps[picked.key]
                                topic?.let(help::explain)
                                if (topic == null || help.performs(topic)) {
                                    menu.actions[picked.key]?.invoke()
                                    onToolsOpen(false)
                                }
                            },
                            direction = compose.conveyance.foundation.ConveyMenuDirection.Up,
                        )
                    }
                    val flashlight: @Composable () -> Unit = {
                        // Only where a light can be used (AR, Overlay): what cannot be used is not shown.
                        if (flashlightAvailable) {
                            com.hereliesaz.graffitixr.design.components.GxrIconButton(
                                onClick = onFlashlight,
                                help = HelpTopic.FLASHLIGHT,
                                icon = if (flashlightOn) Icons.Outlined.FlashlightOn else Icons.Outlined.FlashlightOff,
                                contentDescription = stringResource(DesignR.string.nav_light),
                                selected = flashlightOn,
                                role = androidx.compose.ui.semantics.Role.Switch,
                            )
                        }
                    }
                    val wholePicture: @Composable () -> Unit = {
                        if ((stage == Stage.PAINT || overlayTools) && curtainActive) {
                            com.hereliesaz.graffitixr.design.components.GxrIconButton(
                                onClick = onShowWholePicture,
                                help = HelpTopic.EYE,
                                icon = Icons.Outlined.Visibility,
                                contentDescription = stringResource(DesignR.string.stage_show_whole_picture),
                                selected = true,
                            )
                        }
                    }
                    // Freeze: a lock icon beside the flashlight, where the frozen screen shows its lock.
                    val freeze: @Composable () -> Unit = {
                        if (onFreeze != null) {
                            com.hereliesaz.graffitixr.design.components.GxrIconButton(
                                onClick = onFreeze,
                                help = HelpTopic.FREEZE,
                                icon = Icons.Outlined.Lock,
                                contentDescription = stringResource(DesignR.string.freeze_button),
                            )
                        }
                    }
                    if (isRightHanded) settings() else { flashlight(); freeze() }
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
                    } else {
                        // Outside the stages (Trace, Mockup, Overlay) the stage switch cannot show a selection:
                        // these lead back into them, since Tools does not list Design or AR.
                        Row(
                            Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        ) {
                            Pill(stringResource(DesignR.string.stage_picture), false, HelpTopic.TAB_PICTURE) { onStage(Stage.PICTURE) }
                            if (canEnter(Stage.PLACE)) {
                                Pill(stringResource(DesignR.string.stage_place), false, HelpTopic.TAB_PLACE) { onStage(Stage.PLACE) }
                            }
                        }
                    }
                    wholePicture()
                    if (isRightHanded) { freeze(); flashlight() } else settings()
                }
            }
            // Held sideways the hint cannot sit above its chip: it goes to the bottom of the user's view.
            if (LocalUiTurn.current != 0 && showModeChips && captureHint != null && edgesState != null) {
                SidewaysLayer(Modifier.padding(bottom = chromeHeight)) {
                    Text(
                        text = captureHint,
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(16.dp)
                            .background(com.hereliesaz.graffitixr.design.theme.HudScrim, com.hereliesaz.graffitixr.design.theme.HudPillShape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    } }
}

/**
 * Adjustment controls stay visible while an image is unlocked, except during an active transform.
 * Touchscreen Freeze and per-mode transform locks both suppress the same tray presentation.
 */
internal fun shouldShowAdjustmentTray(
    hasPicture: Boolean,
    touching: Boolean,
    adjustmentsLocked: Boolean,
    frozen: Boolean,
    marking: Boolean = false,
): Boolean = hasPicture && !touching && !adjustmentsLocked && !frozen && !marking

/** How the bottom stack is arranged for the window it has. */
internal data class StageChromeLayout(val compact: Boolean, val trayOneRow: Boolean, val scrolls: Boolean)

/** Below [SHORT_SCREEN_DP] the full stack runs into the top HUD (phones in landscape, split screen). */
internal fun stageChromeLayout(widthDp: Int, heightDp: Int): StageChromeLayout {
    val compact = heightDp < SHORT_SCREEN_DP
    return StageChromeLayout(
        compact = compact,
        // Four 76 dp fields and three switches need this width to share one row.
        trayOneRow = compact && widthDp >= ONE_ROW_TRAY_DP,
        scrolls = heightDp < TINY_SCREEN_DP,
    )
}

private const val SHORT_SCREEN_DP = 520
private const val ONE_ROW_TRAY_DP = 560
private const val TINY_SCREEN_DP = 340

/** With no Doodle chip on Place, Tools is the only way to make the Doodle again, so it lists it. */
internal fun ownedTools(redoDoodle: Boolean): Set<String> =
    if (redoDoodle) CHROME_OWNED_TOOLS - "doodle.create" else CHROME_OWNED_TOOLS

/** Place offers the Doodle until one exists and Edges can take its place (Edges needs the wall found). */
internal fun showDoodleChip(available: Boolean, existingDoodle: Boolean, edgesUsable: Boolean): Boolean =
    available && !(existingDoodle && edgesUsable)

internal class ToolMenu(
    val items: List<compose.conveyance.foundation.ConveyMenuItem>,
    val actions: Map<Any, () -> Unit>,
    val helps: Map<Any, HelpTopic>,
)

/**
 * The Tools drop-up's entries, in registry order top to bottom (convey puts item 0 nearest the trigger, so
 * the top level is reversed). A folder keeps its tools as nested options, to any depth (AR > Co-op > Host).
 * What cannot be used now is not listed, and neither is what the stage chrome already offers: one
 * function, one place.
 */
internal fun toolMenu(
    tools: List<ToolEntry>,
    currentRoute: String?,
    onRoute: (String) -> Unit,
    owned: Set<String> = CHROME_OWNED_TOOLS,
): ToolMenu {
    val usable = tools.filter { !it.disabled && it.id !in owned }
    val childrenOf = usable.filter { it.hostId != null }.groupBy { it.hostId }
    val actions = mutableMapOf<Any, () -> Unit>()
    val helps = mutableMapOf<Any, HelpTopic>()
    fun item(e: ToolEntry, asLeaf: Boolean = false): compose.conveyance.foundation.ConveyMenuItem? {
        val kids = if (asLeaf) emptyList() else childrenOf[e.id].orEmpty().mapNotNull { item(it) }
        // A mode the chrome enters itself is not offered here; any other routed host is.
        val routeOpen = e.route != null && e.route !in CHROME_OWNED_MODES
        fun leaf(key: String): compose.conveyance.foundation.ConveyMenuItem {
            val selected = e.active || (e.route != null && e.route == currentRoute)
            helps[key] = e.help
            actions[key] = { if (e.onClick == null) e.route?.let(onRoute) else e.onClick.invoke(); Unit }
            return compose.conveyance.foundation.ConveyMenuItem(
                label = e.text,
                state = if (selected) compose.conveyance.foundation.ConveyState.Selected else compose.conveyance.foundation.ConveyState.Rest,
                key = key,
            )
        }
        return when {
            kids.isEmpty() -> if (routeOpen || e.onClick != null) leaf(e.id) else null
            else -> compose.conveyance.foundation.ConveyMenuItem(
                label = e.text,
                key = e.id,
                children = (if (routeOpen) listOf(leaf(e.id + ".open")) else emptyList()) + kids,
            )
        }
    }
    // One list, not a folder per mode: a mode's own tools (registered only while it is open) stand in the
    // list itself, with the mode's entry before them only where this menu is the way into it.
    val top = usable.filter { it.hostId == null }.flatMap { e ->
        val kids = childrenOf[e.id].orEmpty()
        if (e.route != null && kids.isNotEmpty()) {
            val enter = if (e.route !in CHROME_OWNED_MODES) item(e, asLeaf = true) else null
            listOfNotNull(enter) + kids.mapNotNull { item(it) }
        } else {
            listOfNotNull(item(e))
        }
    }
    return ToolMenu(top.asReversed(), actions, helps)
}

@Composable
private fun Pill(text: String, selected: Boolean, help: HelpTopic, onClick: () -> Unit) {
    val colors = com.hereliesaz.graffitixr.design.convey.GxrConvey.chipColors
    com.hereliesaz.graffitixr.design.components.GxrChip(onClick = onClick, help = help, selected = selected) {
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
    doodleAvailable: Boolean = false,
    autoDoodle: Boolean = false,
    /** A Doodle capture is waiting, running or being confirmed. */
    markingDoodle: Boolean = false,
    doodleCapturing: Boolean = false,
    existingDoodle: Boolean = false,
    onCaptureHintShown: (Boolean) -> Unit = {},
    /** The "already set: keep or capture again" popup is up. */
    onPromptShown: (Boolean) -> Unit = {},
    onLeavePlace: () -> Unit = {},
    onDoodleMode: () -> Unit = {},
    onAreaMode: () -> Unit = {},
    frozen: Boolean = false,
    onUnlockHint: () -> Unit = {},
    onFreeze: () -> Unit = {},
    /** The design's size on the wall in metres (width, height), when the AR renderer has placed it. */
    designSizeMeters: Pair<Float, Float>? = null,
    torchControl: @Composable () -> Unit = {},
    onChromeHeight: (androidx.compose.ui.unit.Dp) -> Unit = {},
) {
    val mode = editorUiState.editorMode
    val ar = com.hereliesaz.graffitixr.common.model.EditorMode.AR
    val hasPicture = editorUiState.design != null
    val locked = editorUiState.modeAdjustments[ar]?.isTransformLocked == true
    val adjustmentsLocked = if (mode == com.hereliesaz.graffitixr.common.model.EditorMode.DESIGN) {
        editorUiState.design?.isImageLocked == true
    } else {
        editorUiState.modeAdjustments[mode]?.isTransformLocked == true
    }
    val rules = com.hereliesaz.graffitixr.common.model.StageRules
    val stage = rules.stageFor(mode, hasPicture, locked)
    val design = editorUiState.design
    // Where the tone handlers write decides where the tray reads (see EditorViewModel
    // dispatchModeAdjustIfInMode): the picture itself in Design, the mode's adjustment in every other mode.
    // One imported sheet selected: the tray edits that sheet. Its transforms still belong to the whole design.
    val sheet = design?.stencilSheets?.getOrNull(editorUiState.selectedStencilSheet ?: -1)
    val adj = if (sheet != null) {
        com.hereliesaz.graffitixr.common.model.ModeAdjustment(
            opacity = sheet.opacity,
            brightness = sheet.brightness,
            contrast = sheet.contrast,
            saturation = sheet.saturation,
        )
    } else if (mode == com.hereliesaz.graffitixr.common.model.EditorMode.DESIGN && design != null) {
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
    val flashlightTool = (tool("mode.ar.light") ?: tool("mode.overlay.light"))?.takeIf { !it.disabled && it.onClick != null }
    fun setLocked(want: Boolean) {
        if (locked != want) editorViewModel.onToggleModeTransformLocked(ar)
    }
    val outlining = arUiState.outline.active
    val inMockup = mode == com.hereliesaz.graffitixr.common.model.EditorMode.MOCKUP
    val doodleChip = ChipState(stringResource(DesignR.string.nav_grid), arUiState.splatCount.toString(), doodleCapturing)
    val areaChip = tool("mode.ar.outline")?.takeIf { !it.disabled }?.let {
        ChipState(stringResource(DesignR.string.nav_surface_outline), if (outlining) "●" else "—", outlining)
    }
    fun enterAr() { if (mode != ar) onRoute(ar.name) }
    // Leaving Paint for Place unlocks the placement, so one stray thumb must not do it.
    var unlockAskedAt by remember { mutableStateOf(0L) }
    val unlockHint = stringResource(DesignR.string.paint_unlock_again)
    // Entering Place never leaves the user wondering what to do next: it arms the Doodle: the first way a surface
    // is fingerprinted. When a Doodle already exists it does not skip ahead or recapture on its own: it names the Doodle
    // and asks. Waits until its mode is ready, acts once per visit, and never overrides a capture already running.
    val autoDoodleNow by rememberUpdatedState(autoDoodle)
    val hasEdges = arUiState.surfaceOutline.size >= 6
    val existing = existingDoodle || hasEdges
    // Name what is already set: the Doodle, the edges, or both.
    val existingName = when {
        existingDoodle && hasEdges -> stringResource(DesignR.string.place_existing_both, arUiState.splatCount)
        existingDoodle -> stringResource(DesignR.string.place_existing_doodle, arUiState.splatCount)
        else -> stringResource(DesignR.string.place_existing_edges)
    }
    val progressMessage = stringResource(DesignR.string.place_progress, existingName)
    var armedThisVisit by remember { mutableStateOf(false) }
    var edgesArmedThisVisit by remember { mutableStateOf(false) }
    var confirmExisting by remember { mutableStateOf(false) }
    LaunchedEffect(stage) { if (stage != Stage.PLACE) { armedThisVisit = false; edgesArmedThisVisit = false; confirmExisting = false } }
    LaunchedEffect(stage, autoDoodle, existing, areaChip != null, doodleCapturing, outlining) {
        if (stage != Stage.PLACE || armedThisVisit) return@LaunchedEffect
        // A capture already running is the visit's capture: ending it later must not arm another.
        if (doodleCapturing || outlining) { armedThisVisit = true; return@LaunchedEffect }
        val areaReady = areaChip != null
        when {
            // Progress already made (a placement kept): show what is set and that progress, do not ask.
            existing && locked -> com.hereliesaz.graffitixr.design.feedback.HudMessages.show(progressMessage, long = true)
            existingDoodle && !hasEdges && areaReady -> return@LaunchedEffect
            existing -> confirmExisting = true
            autoDoodleNow -> onDoodleMode()
            // Edges arms itself only where there is no Doodle to make; otherwise wait for it to be ready.
            !doodleAvailable && areaReady -> onAreaMode()
            else -> return@LaunchedEffect
        }
        armedThisVisit = true
    }
    // The Doodle is made and no edges are marked yet: Place moves on to Edges, including right after the capture,
    // as soon as the wall is found. Once per visit, so cancelling Edges stays cancelled. A placement already
    // locked is left alone: coming back to Place then is for moving the picture, and Edges would take the drag.
    LaunchedEffect(stage, existingDoodle, hasEdges, areaChip != null, doodleCapturing, outlining) {
        if (stage != Stage.PLACE) return@LaunchedEffect
        if (outlining) edgesArmedThisVisit = true
        if (!existingDoodle || hasEdges || locked || areaChip == null) return@LaunchedEffect
        if (edgesArmedThisVisit || doodleCapturing || outlining) return@LaunchedEffect
        confirmExisting = false
        edgesArmedThisVisit = true
        armedThisVisit = true
        onAreaMode()
    }
    val promptShown = confirmExisting && stage == Stage.PLACE
    LaunchedEffect(promptShown) { onPromptShown(promptShown) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onPromptShown(false) } }
    if (confirmExisting && stage == Stage.PLACE) {
        // A popup, not a full-screen sheet: the sheet's own buttons sat under the stage chrome.
        com.hereliesaz.graffitixr.design.components.GxrPopup(
            title = stringResource(DesignR.string.place_existing_title),
            confirmHelp = HelpTopic.CLOSE,
            secondaryHelp = HelpTopic.CAPTURE_AGAIN,
            confirmLabel = stringResource(DesignR.string.place_existing_use),
            onConfirm = { confirmExisting = false },
            onDismiss = { confirmExisting = false },
            // "Capture again" is its own action: a tap outside the popup only closes it (keeps what is set).
            secondaryLabel = stringResource(DesignR.string.place_existing_redo),
            onSecondary = {
                confirmExisting = false
                if (areaChip != null && hasEdges && !existingDoodle) onAreaMode() else onDoodleMode()
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                com.hereliesaz.graffitixr.design.components.GxrDialogText(
                    stringResource(DesignR.string.place_existing_text, existingName)
                )
            }
        }
    }
    val chipsShown = stage == Stage.PLACE || mode == com.hereliesaz.graffitixr.common.model.EditorMode.MOCKUP
    val captureHintShown = doodleCapturing && areaChip != null && chipsShown
    LaunchedEffect(captureHintShown) { onCaptureHintShown(captureHintShown) }
    // A capture (Doodle or Edges) belongs to Place. The chrome stays up during capture, so tapping Picture or Paint
    // used to leave the capture screen's hint and shutter drawn over the picture and the tray: leaving Place ends it.
    // Only the move ends it: a capture started in Picture or Paint (Recapture on a returning project) runs there.
    var lastStage by remember { mutableStateOf(stage) }
    LaunchedEffect(stage) {
        if (movedOffPlace(lastStage, stage) && (doodleCapturing || outlining)) onLeavePlace()
        lastStage = stage
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onCaptureHintShown(false) } }
    // The design's size on the wall, set by slider as well as pinched.
    val imperial = arUiState.isImperialUnits
    val unit = stringResource(if (imperial) DesignR.string.unit_feet else DesignR.string.unit_meters)
    fun inUnits(meters: Float) = String.format(java.util.Locale.getDefault(), "%.2f", inChosenUnits(meters, imperial))
    val size = designSizeMeters?.takeIf { stage == Stage.PLACE }
    val widthLabel = size?.let { stringResource(DesignR.string.place_width, "${inUnits(it.first)} $unit") }
    var typingWidth by remember { mutableStateOf(false) }
    if (typingWidth && size != null) {
        // The picture keeps its proportions, so either slider sets both.
        var width by remember { mutableStateOf(size.first) }
        val aspect = size.second / size.first
        val widths = sizeSliderRange(size.first)
        val range = inChosenUnits(widths.start, imperial)..inChosenUnits(widths.endInclusive, imperial)
        val sliderColors = com.hereliesaz.graffitixr.design.convey.GxrConvey.scrubColors()
        com.hereliesaz.graffitixr.design.components.GxrPopup(
            title = stringResource(DesignR.string.place_width_title, unit),
            confirmHelp = HelpTopic.SET_WIDTH,
            confirmLabel = stringResource(DesignR.string.place_width_set),
            onConfirm = {
                editorViewModel.applyArFit(0f, 0f, 0f, width / size.first)
                typingWidth = false
            },
            onDismiss = { typingWidth = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                compose.conveyance.foundation.ConveySlider(
                    value = inChosenUnits(width * aspect, imperial),
                    onValueChange = { width = fromChosenUnits(it, imperial) / aspect },
                    label = stringResource(DesignR.string.size_height),
                    modifier = Modifier.helped(HelpTopic.SET_WIDTH).fillMaxWidth(),
                    valueRange = range.start * aspect..range.endInclusive * aspect,
                    step = 0.01f,
                    valueLabel = { String.format(java.util.Locale.getDefault(), "%.2f", it) },
                    shape = compose.conveyance.foundation.ConveyScrubShape.Square,
                    colors = sliderColors,
                )
                compose.conveyance.foundation.ConveySlider(
                    value = inChosenUnits(width, imperial),
                    onValueChange = { width = fromChosenUnits(it, imperial) },
                    label = stringResource(DesignR.string.size_width),
                    modifier = Modifier.helped(HelpTopic.SET_WIDTH).fillMaxWidth(),
                    valueRange = range,
                    step = 0.01f,
                    valueLabel = { String.format(java.util.Locale.getDefault(), "%.2f", it) },
                    shape = compose.conveyance.foundation.ConveyScrubShape.Square,
                    colors = sliderColors,
                )
            }
        }
    }
    val captureHintText = if (captureHintShown) stringResource(DesignR.string.doodle_circle_or_edges_hint) else null
    StageChrome(
        stage = stage,
        hasPicture = hasPicture,
        // Paint is entered by tapping its tab from Place, which locks the placement: the tab is the one way in,
        // not a second one beside a Lock to wall button.
        canEnter = { rules.canEnter(it, hasPicture, locked) || (it == Stage.PAINT && stage == Stage.PLACE) },
        onStage = { target ->
            when (target) {
                Stage.PICTURE -> onRoute(rules.modeFor(target).name)
                Stage.PLACE -> {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (stage == Stage.PAINT && !confirmsSecondPress(unlockAskedAt, now)) {
                        unlockAskedAt = now
                        com.hereliesaz.graffitixr.design.feedback.HudMessages.show(unlockHint, long = false)
                    } else {
                        unlockAskedAt = 0L
                        if (mode != ar) onRoute(ar.name)
                        setLocked(false)
                    }
                }
                Stage.PAINT -> { if (mode != ar) onRoute(ar.name); setLocked(true) }
            }
        },
        tools = tools,
        currentRoute = currentRoute,
        onRoute = onRoute,
        toolsOpen = toolsOpen,
        onToolsOpen = onToolsOpen,
        touching = editorUiState.gestureInProgress || editorUiState.paintTouching,
        adjustmentsLocked = adjustmentsLocked,
        trayValues = PaintTrayValues(
            opacity = adj.opacity,
            brightness = adj.brightness,
            contrast = adj.contrast,
            saturation = adj.saturation,
            invert = if (sheet != null) sheet.inverted else design?.isInverted == true,
            lines = design?.isSketch == true,
            grid = editorUiState.showDesignGrid,
        ),
        trayTarget = sheet?.name,
        trayHandlers = PaintTrayHandlers(
            onOpacity = { editorViewModel.onOpacityChanged(it) },
            onBrightness = { editorViewModel.onBrightnessChanged(it) },
            onContrast = { editorViewModel.onContrastChanged(it) },
            onSaturation = { editorViewModel.onSaturationChanged(it) },
            onInvert = { if (it != (if (sheet != null) sheet.inverted else design?.isInverted == true)) editorViewModel.onToggleInvert() },
            onLines = { if (it != (design?.isSketch == true)) editorViewModel.onToggleOutline() },
            onGrid = { if (it != editorUiState.showDesignGrid) editorViewModel.toggleDesignGrid() },
            // One undo step per scrub, then saved and shared when it ends.
            onStarted = { editorViewModel.onAdjustmentStart() },
            onFinished = { editorViewModel.onAdjustmentEnd() },
        ),
        // Place has two ways to capture, Doodle and Area (outlining the wall or canvas edges), and both are always
        // offered: use one, then the other. The Doodle starts by itself on entering Place. In Mockup both show too.
        captureHint = captureHintText,
        onHeight = onChromeHeight,
        showModeChips = stage == Stage.PLACE || mode == com.hereliesaz.graffitixr.common.model.EditorMode.MOCKUP,
        pointsState = doodleChip.takeIf { showDoodleChip(doodleAvailable, existingDoodle, areaChip != null) },
        edgesState = areaChip,
        mockupState = tool("mode.mockup")?.takeIf { !it.disabled && !inMockup }?.let {
            ChipState(it.text, if (editorUiState.backgroundBitmap != null) "●" else "—", false)
        },
        onPoints = { enterAr(); onDoodleMode() },
        // A lit chip turns it off again: Edges holds the screen's taps, so there must be a way out in Place.
        onEdges = { if (outlining) onLeavePlace() else { enterAr(); onAreaMode() } },
        onMockup = { onRoute(com.hereliesaz.graffitixr.common.model.EditorMode.MOCKUP.name) },
        curtainActive = editorUiState.paintCurtain.fraction > 0f,
        isRightHanded = editorUiState.isRightHanded,
        overlayTools = mode == com.hereliesaz.graffitixr.common.model.EditorMode.OVERLAY,
        flashlightAvailable = flashlightTool != null,
        torchControl = torchControl,
        flashlightOn = arUiState.isFlashlightOn,
        onFlashlight = { flashlightTool?.onClick?.invoke() },
        onShowWholePicture = { editorViewModel.onShowWholePicture() },
        undoCount = editorUiState.undoCount,
        redoCount = editorUiState.redoCount,
        // Reset appears in Place as soon as the design has been moved, and wherever its restore is pending.
        // Never over a lock, which refuses it.
        resetActive = !(mode == ar && locked) && (
            editorUiState.transformStash != null ||
                (stage == Stage.PLACE && editorUiState.modeAdjustments[ar]?.isPlaced() == true)
            ),
        onFreeze = onFreeze.takeIf {
            (stage == Stage.PAINT || mode == com.hereliesaz.graffitixr.common.model.EditorMode.TRACE) &&
                editorUiState.freezeOffered
        },
        onSteps = ({
            if (editorUiState.stepPlan?.on == true) editorViewModel.closeSteps() else editorViewModel.openSteps()
        }).takeIf { com.hereliesaz.graffitixr.common.model.stepsApply(mode, hasPicture, locked) },
        stepsOn = editorUiState.stepPlan?.on == true,
        onRestoreLock = editorUiState.lastLockedPlacement
            ?.takeIf { stage == Stage.PLACE && editorUiState.modeAdjustments[ar]?.samePlacement(it) == false }
            ?.let { { editorViewModel.restoreLockedPlacement() } },
        widthLabel = widthLabel,
        onWidth = { typingWidth = true },
        onUndo = { editorViewModel.onUndoClicked() },
        onRedo = { editorViewModel.onRedoClicked() },
        onReset = { editorViewModel.onResetClicked() },
        frozen = frozen,
        marking = markingDoodle || doodleCapturing || outlining,
        onUnlockHint = onUnlockHint,
    )
}
