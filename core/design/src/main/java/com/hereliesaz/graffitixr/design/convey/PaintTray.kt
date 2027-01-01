package com.hereliesaz.graffitixr.design.convey

import com.hereliesaz.graffitixr.design.components.turned
import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.BrandColors
import compose.conveyance.ConveyAffordance
import compose.conveyance.foundation.ConveyScrubAxis
import compose.conveyance.foundation.ConveyScrubField
import compose.conveyance.foundation.ConveyScrubShape
import compose.conveyance.foundation.ConveyScrubSize
import compose.conveyance.foundation.ConveySwitch
import compose.conveyance.tokens.ConveySize

/** The tray's values in the app's own units (see [PaintMapping]): opacity 0..1, brightness -1..1, contrast 0..2, saturation 0..2. */
data class PaintTrayValues(
    val opacity: Float = 1f,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val invert: Boolean = false,
    val lines: Boolean = false,
    val grid: Boolean = false,
)

/** Every callback receives app units, already mapped back from the tray's whole numbers. */
data class PaintTrayHandlers(
    val onOpacity: (Float) -> Unit,
    val onBrightness: (Float) -> Unit,
    val onContrast: (Float) -> Unit,
    val onSaturation: (Float) -> Unit,
    val onInvert: (Boolean) -> Unit,
    val onLines: (Boolean) -> Unit,
    val onGrid: (Boolean) -> Unit,
    /** A drag ended or typed text was accepted: the place to save and share the edit. Optional. */
    val onFinished: (() -> Unit)? = null,
    /** The first change of a drag or entry, before it is applied: the place to record an undo step. */
    val onStarted: (() -> Unit)? = null,
)

/**
 * Brackets one scrub. convey reports no gesture start, so the first change after a finish is it; a
 * finish with no change before it is nothing to commit.
 */
internal class ScrubSession {
    private var active = false

    fun change(onStarted: (() -> Unit)?) {
        if (active) return
        active = true
        onStarted?.invoke()
    }

    fun finish(onFinished: (() -> Unit)?) {
        if (!active) return
        active = false
        onFinished?.invoke()
    }
}

data class PaintTrayLabels(
    val opacity: String,
    val light: String,
    val contrast: String,
    val color: String,
    val invert: String,
    val lines: String,
    val grid: String,
)

/** Bottom-sheet content for the Paint stage: four scrub fields, then Invert, Lines and Grid. State stays with the caller. */
@Composable
fun PaintTray(
    values: PaintTrayValues,
    handlers: PaintTrayHandlers,
    labels: PaintTrayLabels,
    modifier: Modifier = Modifier,
    /** Picture stage: the picture's own tone only, so no placement opacity and no plane grid. */
    showOpacity: Boolean = true,
    showGrid: Boolean = true,
    /** A short, wide screen: the switches sit beside the fields instead of under them. */
    oneRow: Boolean = false,
) {
    val switches: @Composable () -> Unit = {
        TraySwitch(labels.invert, HelpTopic.INVERT, values.invert, handlers.onInvert)
        TraySwitch(labels.lines, HelpTopic.LINES, values.lines, handlers.onLines)
        if (showGrid) TraySwitch(labels.grid, HelpTopic.GRID, values.grid, handlers.onGrid)
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (oneRow) 6.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top,
        ) {
            if (showOpacity) TrayField(
                label = labels.opacity,
                help = HelpTopic.OPACITY,
                value = PaintMapping.opacityToUi(values.opacity),
                range = PaintMapping.OpacityRange,
                onValue = { handlers.onOpacity(PaintMapping.opacityFromUi(it)) },
                onStarted = handlers.onStarted,
                onFinished = handlers.onFinished,
            )
            TrayField(
                label = labels.light,
                help = HelpTopic.LIGHT,
                value = PaintMapping.lightToUi(values.brightness),
                range = PaintMapping.BipolarRange,
                onValue = { handlers.onBrightness(PaintMapping.lightFromUi(it)) },
                onStarted = handlers.onStarted,
                onFinished = handlers.onFinished,
            )
            TrayField(
                label = labels.contrast,
                help = HelpTopic.CONTRAST,
                value = PaintMapping.contrastToUi(values.contrast),
                range = PaintMapping.BipolarRange,
                onValue = { handlers.onContrast(PaintMapping.contrastFromUi(it)) },
                onStarted = handlers.onStarted,
                onFinished = handlers.onFinished,
            )
            TrayField(
                label = labels.color,
                help = HelpTopic.COLOR,
                value = PaintMapping.colorToUi(values.saturation),
                range = PaintMapping.BipolarRange,
                onValue = { handlers.onSaturation(PaintMapping.colorFromUi(it)) },
                onStarted = handlers.onStarted,
                onFinished = handlers.onFinished,
            )
            if (oneRow) switches()
        }
        if (!oneRow) Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) { switches() }
    }
}

@Composable
private fun TrayField(
    label: String,
    help: HelpTopic,
    value: Int,
    range: ClosedFloatingPointRange<Float>,
    onValue: (Float) -> Unit,
    onStarted: (() -> Unit)?,
    onFinished: (() -> Unit)?,
) {
    val session = remember { ScrubSession() }
    val finished by rememberUpdatedState(onFinished)
    // A tray that goes away mid-drag still commits what the drag changed.
    DisposableEffect(Unit) { onDispose { session.finish(finished) } }
    Column(Modifier.turned().helped(help), horizontalAlignment = Alignment.CenterHorizontally) {
        ConveyScrubField(
            value = value.toFloat(),
            onValueChange = {
                session.change(onStarted)
                onValue(it)
            },
            label = label,
            axis = ConveyScrubAxis.Vertical,
            size = ConveyScrubSize.Diameter(76.dp),
            shape = ConveyScrubShape.Square,
            colors = GxrConvey.scrubColors(),
            valueRange = range,
            step = 1f,
            onValueChangeFinished = { session.finish(onFinished) },
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = BrandColors.Bone,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun TraySwitch(label: String, help: HelpTopic, checked: Boolean, onChange: (Boolean) -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.turned().helped(help).heightIn(min = 48.dp),
    ) {
        val colors = GxrConvey.switchColors
        ConveySwitch(
            checked = checked,
            onCheckedChange = onChange,
            affordance = ConveyAffordance.None,
            checkedTrackColor = colors.checkedTrack,
            checkedThumbColor = colors.checkedThumb,
            uncheckedTrackColor = colors.uncheckedTrack,
            uncheckedThumbColor = colors.uncheckedThumb,
            contentDescription = label,
            minTouchTarget = ConveySize.Component.MinTouchTarget,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = BrandColors.Bone,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
