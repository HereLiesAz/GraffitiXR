package com.hereliesaz.graffitixr.design.help

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.graffitixr.design.R
import com.hereliesaz.graffitixr.design.theme.BrandColors

/** Whether help is on, and the line it is showing. */
class HelpState {
    var on by mutableStateOf(false)
        private set
    var shown by mutableStateOf<HelpTopic?>(null)
        private set

    fun toggle() {
        on = !on
        shown = if (on) HelpTopic.HELP_ON else null
    }

    fun explain(topic: HelpTopic) {
        if (on) shown = topic
    }

    fun dismiss() {
        shown = null
    }

    /** Whether a tap on [topic]'s control should still do what it does. */
    fun performs(topic: HelpTopic): Boolean = !on || topic.navigates
}

val LocalHelp = staticCompositionLocalOf { HelpState() }

/**
 * While help is on, a tap here shows [topic]. Watched in the Initial pass, ahead of the control inside: unless
 * [HelpTopic.navigates], the press and release are consumed so the control does not act. Moves pass through
 * (so a list still scrolls) unless [HelpTopic.blocksDrag].
 */
fun Modifier.helped(topic: HelpTopic): Modifier = composed {
    val help = LocalHelp.current
    if (!help.on) return@composed this
    pointerInput(topic) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!topic.navigates) down.consume()
            var moved = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    ?: break
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                if (!change.pressed) {
                    if (!topic.navigates) change.consume()
                    if (!moved) help.explain(topic)
                    break
                }
                if (topic.blocksDrag) change.consume()
            }
        }
    }
}

/** The "?" in a square: outlined when off, filled with the "?" knocked out when on. */
@Composable
fun HelpToggle(help: HelpState, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.tip_button)
    Box(
        modifier
            // 48 dp to touch, a 32 dp square to see.
            .size(48.dp)
            .clickable(role = Role.Switch) { help.toggle() }
            .semantics {
                contentDescription = label
                toggleableState = ToggleableState(help.on)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .background(if (help.on) BrandColors.Bone else BrandColors.Glass)
                .border(2.dp, BrandColors.Bone),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "?",
                color = if (help.on) BrandColors.Ink else BrandColors.Bone,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** The explanation itself. A tap puts it away; help stays on. */
@Composable
fun HelpCard(help: HelpState, modifier: Modifier = Modifier) {
    val topic = help.shown ?: return
    Text(
        stringResource(topic.text),
        color = BrandColors.Bone,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .widthIn(max = 320.dp)
            .clickable { help.dismiss() }
            .background(BrandColors.Panel)
            .border(1.5.dp, BrandColors.Bone)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}
