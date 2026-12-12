package com.hereliesaz.graffitixr.design.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.convey.GxrConvey
import compose.conveyance.foundation.ConveyScrubAxis
import compose.conveyance.foundation.ConveyScrubField
import compose.conveyance.foundation.ConveyScrubShape
import compose.conveyance.foundation.ConveyScrubSize
import kotlin.math.roundToInt

/**
 * The adjustment dial, as a convey scrub field: drag vertically to change the value, shown as a
 * whole-number percentage of its range's own scale (a field of 0..1 reads 0..100, 0..2 reads 0..200).
 *
 * Kept under the old name and signature so every caller stays as it was; there is no separate
 * hand-drawn knob any more. [color], [defaultValue] and [valueFormatter] are accepted and ignored: the
 * field takes the app's scrub colours, and reads its own number.
 *
 * convey reports no gesture start, so [onValueChangeStart] fires on the first change after a finish,
 * which is when a drag begins.
 */
@Composable
fun Knob(
    text: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeStart: (() -> Unit)? = null,
    onValueChangeFinished: (() -> Unit)? = null,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") color: Color = Color.White,
    labelColor: Color = Color.White,
    @Suppress("UNUSED_PARAMETER") defaultValue: Float = valueRange.start,
    @Suppress("UNUSED_PARAMETER") valueFormatter: (Float) -> String = { "%.2f".format(it) },
) {
    var dragging by remember { mutableStateOf(false) }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        ConveyScrubField(
            value = (value * 100f).roundToInt().toFloat(),
            onValueChange = {
                if (!dragging) {
                    dragging = true
                    onValueChangeStart?.invoke()
                }
                onValueChange(it / 100f)
            },
            label = text,
            axis = ConveyScrubAxis.Vertical,
            size = ConveyScrubSize.Diameter(64.dp),
            shape = ConveyScrubShape.Circle,
            colors = GxrConvey.scrubColors(),
            valueRange = (valueRange.start * 100f)..(valueRange.endInclusive * 100f),
            step = 1f,
            onValueChangeFinished = {
                dragging = false
                onValueChangeFinished?.invoke()
            },
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/**
 * Applies an absolute [target] (clamped to [range]) as one bracketed change, the way an accessibility
 * set-progress action arrives. Returns false, firing nothing, when it leaves the value as it was.
 */
internal fun applyKnobProgress(
    target: Float,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    onStart: (() -> Unit)?,
    onValueChange: (Float) -> Unit,
    onFinished: (() -> Unit)?,
): Boolean {
    val newValue = target.coerceIn(range.start, range.endInclusive)
    if (newValue == current) return false
    onStart?.invoke()
    onValueChange(newValue)
    onFinished?.invoke()
    return true
}
