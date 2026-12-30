// FILE: core/design/src/main/java/com/hereliesaz/graffitixr/design/convey/StepBar.kt
package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.R
import com.hereliesaz.graffitixr.design.components.GxrChip
import com.hereliesaz.graffitixr.design.help.HelpTopic
import com.hereliesaz.graffitixr.design.theme.HudPillShape
import com.hereliesaz.graffitixr.design.theme.HudScrim

/** What [StepBar] can be asked to do. */
class StepBarActions(
    val onSelect: (Int) -> Unit,
    val onBack: () -> Unit,
    val onTones: (Int) -> Unit,
    val onCoverUnder: (Boolean) -> Unit,
    val onLines: (Boolean) -> Unit,
    val onColours: (Boolean) -> Unit,
    val onKeepDoodle: (Boolean) -> Unit,
)

/** The paint to buy: one amount per coat in paint order, the total, and the coverage they assume. */
class StepPaint(val amounts: List<String>, val total: String, val assumes: String)

/**
 * The lines that come before the coats. [showing]: one is on the wall ([line] of [count], pass [pass] of
 * [passes]; [line] == [count] is the whole drawing, to check). [on] is the switch.
 */
class StepBarLines(
    val on: Boolean,
    val showing: Boolean,
    val line: Int,
    val count: Int,
    val pass: Int,
    val passes: Int,
    val canBack: Boolean,
)

/**
 * Learning: a numbered swatch per coat in its own tone or colour, then one for the whole picture, and
 * under them Back, the step count, the number of coats, Colour, Cover under, Keep Doodle and the paint
 * list. What has nothing to do on the current step is hidden.
 *
 * [current] runs from 0 to `swatches.size`, the last being the whole picture. [tones] is the number asked
 * for, or null when the coats are imported sheets. [colours] is null when the picture has none to offer,
 * and [paint] while the size on the wall is not known. There is nothing to confirm: the camera moves on from a
 * covered coat, and the numbers are the way on where it cannot tell. While [lines] is showing no coat is
 * chosen, and the count is of lines.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StepBar(
    swatches: List<Long>,
    current: Int,
    done: Set<Int>,
    tones: Int?,
    toneRange: IntRange,
    coverUnder: Boolean,
    actions: StepBarActions,
    modifier: Modifier = Modifier,
    lines: StepBarLines? = null,
    colours: Boolean? = null,
    keepDoodle: Boolean = false,
    paint: StepPaint? = null,
) {
    var paintOpen by rememberSaveable { mutableStateOf(false) }
    // The list takes the place of the chips, so the top stack grows no taller than it must.
    val listing = paintOpen && paint != null && !inLinesNow(lines)
    val coats = swatches.size
    val inLines = lines?.showing == true
    val whole = !inLines && current >= coats
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            swatches.forEachIndexed { index, argb ->
                val name = stringResource(R.string.steps_count, index + 1, coats)
                Swatch(
                    // A painted coat shows a tick in place of its number; its place in the row still says which.
                    text = if (index in done) "✓" else "${index + 1}",
                    description = if (index in done) "$name, ${stringResource(R.string.done_button)}" else name,
                    chosen = !inLines && current == index,
                    fill = swatchColor(argb),
                    ink = swatchNumberColor(argb),
                    help = HelpTopic.STEP_PICK,
                    onClick = { actions.onSelect(index) },
                )
            }
            val all = stringResource(R.string.stencil_layer_all)
            val chips = GxrConvey.chipColors
            Swatch(
                text = all,
                description = all,
                chosen = whole,
                fill = if (whole) chips.selected else chips.unselected,
                ink = if (whole) chips.onSelected else chips.onUnselected,
                help = HelpTopic.STEP_WHOLE,
                onClick = { actions.onSelect(coats) },
            )
        }
        if (listing && paint != null) {
            PaintList(swatches, paint) { paintOpen = false }
        } else FlowRow(
            modifier = Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val back = if (inLines) lines?.canBack == true else current > 0 || lines?.canBack == true
            if (back) Chip(stringResource(R.string.steps_back), HelpTopic.STEP_BACK) { actions.onBack() }
            if (lines != null && inLines) {
                val text = when {
                    lines.line >= lines.count -> stringResource(R.string.steps_lines_all)
                    lines.passes > 1 -> stringResource(R.string.steps_line_pass, lines.line + 1, lines.count, lines.pass)
                    else -> stringResource(R.string.steps_line, lines.line + 1, lines.count)
                }
                Label(text, Modifier.align(Alignment.CenterVertically))
            }
            if (lines != null) {
                Chip(stringResource(R.string.steps_lines), HelpTopic.STEP_LINES, selected = lines.on, role = Role.Switch) {
                    actions.onLines(!lines.on)
                }
            }
            // The whole picture is not a coat; its chip above says where the artist is.
            if (!whole && !inLines) {
                Label(stringResource(R.string.steps_count, current + 1, coats), Modifier.align(Alignment.CenterVertically))
            }
            if (!whole && !inLines && !keepDoodle) {
                Chip(
                    stringResource(R.string.steps_cover),
                    HelpTopic.STEP_COVER,
                    selected = coverUnder,
                    role = Role.Switch,
                ) { actions.onCoverUnder(!coverUnder) }
            }
            if (colours != null && !inLines) {
                Chip(stringResource(R.string.steps_colour), HelpTopic.STEP_COLOUR, selected = colours, role = Role.Switch) {
                    actions.onColours(!colours)
                }
            }
            // One coat has no order to choose.
            if (!inLines && (coats > 1 || keepDoodle)) {
                Chip(stringResource(R.string.steps_keep), HelpTopic.STEP_KEEP, selected = keepDoodle, role = Role.Switch) {
                    actions.onKeepDoodle(!keepDoodle)
                }
            }
            if (paint != null && !inLines) {
                Chip(stringResource(R.string.steps_paint), HelpTopic.STEP_PAINT) { paintOpen = true }
            }
            if (tones != null && !inLines) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (tones > toneRange.first) {
                        Chip("−", HelpTopic.STEP_FEWER, description = stringResource(R.string.steps_fewer)) {
                            actions.onTones(tones - 1)
                        }
                    }
                    val label = if (colours == true) R.string.steps_colours else R.string.steps_tones
                    Label(stringResource(label, tones))
                    if (tones < toneRange.last) {
                        Chip("+", HelpTopic.STEP_MORE, description = stringResource(R.string.steps_more)) {
                            actions.onTones(tones + 1)
                        }
                    }
                }
            }
        }
    }
}

private fun inLinesNow(lines: StepBarLines?) = lines?.showing == true

/** Scrolls within a quarter of the screen, so it stays clear of the bottom chrome. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaintList(swatches: List<Long>, paint: StepPaint, onClose: () -> Unit) {
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .heightIn(max = (LocalConfiguration.current.screenHeightDp / 4).dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip(stringResource(R.string.steps_paint), HelpTopic.STEP_PAINT, selected = true, onClick = onClose)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            paint.amounts.forEachIndexed { index, amount ->
                val argb = swatches.getOrNull(index) ?: return@forEachIndexed
                Text(
                    text = "${index + 1} · #${"%06X".format(argb and 0xFFFFFF)} · $amount",
                    color = swatchNumberColor(argb),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.background(swatchColor(argb), HudPillShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        Label(paint.total)
        Label(paint.assumes)
    }
}

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = androidx.compose.ui.graphics.Color.White,
        style = MaterialTheme.typography.labelLarge,
        modifier = modifier.background(HudScrim, HudPillShape).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun Chip(
    text: String,
    help: HelpTopic,
    selected: Boolean = false,
    role: Role = Role.Button,
    description: String? = null,
    onClick: () -> Unit,
) {
    val colors = GxrConvey.chipColors
    GxrChip(
        onClick = onClick,
        help = help,
        selected = selected,
        role = role,
        modifier = if (description == null) Modifier else Modifier.semantics { contentDescription = description },
    ) {
        Text(text, color = if (selected) colors.onSelected else colors.onUnselected)
    }
}
