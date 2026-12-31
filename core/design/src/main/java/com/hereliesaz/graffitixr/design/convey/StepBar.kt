// FILE: core/design/src/main/java/com/hereliesaz/graffitixr/design/convey/StepBar.kt
package com.hereliesaz.graffitixr.design.convey

import androidx.compose.foundation.background
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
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
)

/** The paint to buy: one amount per coat in paint order, the total, and the coverage they assume. */
class StepPaint(val amounts: List<String>, val total: String, val assumes: String)

/**
 * The lines that come before the coats. [showing]: one is on the wall ([line] of [count], pass [pass] of
 * [passes]; [line] == [count] is the whole drawing, to check).
 */
class StepBarLines(
    val showing: Boolean,
    val line: Int,
    val count: Int,
    val pass: Int,
    val passes: Int,
    val canBack: Boolean,
)

/**
 * Learning, for someone who has never painted: one sentence saying what to do, a dot per coat in its own
 * tone or colour to show how far along they are (tap one to go there), and one button that shows the whole
 * picture or goes back to painting. Nothing is confirmed: the camera moves on from a covered coat.
 *
 * [current] runs from 0 to `swatches.size`, the last being the whole picture. [colours] words the sentence.
 * While [lines] is showing, the sentence is about the line, with Back and the way on to painting.
 * The choices made once, before starting, are in [StepStart].
 */
@Composable
fun StepBar(
    swatches: List<Long>,
    current: Int,
    done: Set<Int>,
    colours: Boolean,
    actions: StepBarActions,
    modifier: Modifier = Modifier,
    lines: StepBarLines? = null,
) {
    val coats = swatches.size
    val inLines = lines?.showing == true
    val whole = !inLines && current >= coats
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val argb = swatches.getOrNull(current)
            // The paint to pick up, big enough to hold a can against.
            if (!inLines && argb != null) {
                Box(Modifier.size(48.dp).background(swatchColor(argb), CircleShape).border(2.dp, Color.White, CircleShape))
            }
            val sentence = when {
                inLines -> stringResource(R.string.steps_trace)
                whole -> stringResource(R.string.steps_here_whole)
                colours -> stringResource(R.string.steps_paint_colour)
                else -> stringResource(R.string.steps_paint_shade)
            }
            Label(sentence, Modifier.weight(1f, fill = false), MaterialTheme.typography.titleMedium)
        }
        if (lines != null && inLines) {
            Label(
                when {
                    lines.line >= lines.count -> stringResource(R.string.steps_lines_all)
                    lines.passes > 1 -> stringResource(R.string.steps_line_pass, lines.line + 1, lines.count, lines.pass)
                    else -> stringResource(R.string.steps_line, lines.line + 1, lines.count)
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (lines.canBack) Chip(stringResource(R.string.steps_back), HelpTopic.STEP_BACK) { actions.onBack() }
                Chip(stringResource(R.string.steps_skip_lines), HelpTopic.STEP_SKIP) { actions.onSelect(0) }
            }
        } else {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                swatches.forEachIndexed { index, argb ->
                    val name = stringResource(R.string.steps_count, index + 1, coats)
                    Swatch(
                        text = if (index in done) "✓" else "",
                        description = if (index in done) "$name, ${stringResource(R.string.done_button)}" else name,
                        chosen = current == index,
                        fill = swatchColor(argb),
                        ink = swatchNumberColor(argb),
                        help = HelpTopic.STEP_PICK,
                        onClick = { actions.onSelect(index) },
                    )
                }
            }
            val unpainted = (0 until coats).firstOrNull { it !in done }
            if (!whole) {
                Chip(stringResource(R.string.steps_show_whole), HelpTopic.STEP_WHOLE) { actions.onSelect(coats) }
            } else if (unpainted != null) {
                Chip(stringResource(R.string.steps_resume), HelpTopic.STEP_PICK) { actions.onSelect(unpainted) }
            }
        }
    }
}

/**
 * What Learning asks once, before the first coat: lines first or not, colour or shades, and how much paint.
 * A choice is null when this picture or screen does not offer it, and [paint] while the size is not known.
 */
@Composable
fun StepStart(
    lines: Boolean?,
    onLines: (Boolean) -> Unit,
    colours: Boolean?,
    onColours: (Boolean) -> Unit,
    swatches: List<Long>,
    paint: StepPaint?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lines != null) {
            Chip(stringResource(R.string.steps_lines_first), HelpTopic.STEP_LINES, selected = lines, role = Role.Switch) {
                onLines(!lines)
            }
        }
        if (colours != null) {
            Chip(stringResource(R.string.steps_colour), HelpTopic.STEP_COLOUR, selected = colours, role = Role.Switch) {
                onColours(!colours)
            }
        }
        if (paint != null) PaintList(swatches, paint)
    }
}

/** Scrolls within a quarter of the screen, so it stays clear of the bottom chrome. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaintList(swatches: List<Long>, paint: StepPaint) {
    Column(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .heightIn(max = (LocalConfiguration.current.screenHeightDp / 4).dp)
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Label(stringResource(R.string.steps_paint))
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
private fun Label(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
) {
    Text(
        text = text,
        color = Color.White,
        style = style,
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
