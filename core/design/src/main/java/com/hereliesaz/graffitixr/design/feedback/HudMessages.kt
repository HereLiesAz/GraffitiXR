package com.hereliesaz.graffitixr.design.feedback

import com.hereliesaz.graffitixr.design.components.LocalUiTurn
import com.hereliesaz.graffitixr.design.components.turned
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.theme.Danger
import com.hereliesaz.graffitixr.design.theme.HudPillShape
import com.hereliesaz.graffitixr.design.theme.HudScrim
import compose.conveyance.foundation.ConveyLabels
import compose.conveyance.foundation.ConveyNotice
import compose.conveyance.foundation.ConveyState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** One transient message: [long] stays up longer; [error] gets the danger outline. */
data class HudMessage(
    val text: String,
    val long: Boolean = false,
    val error: Boolean = false,
    /** A readout of where something now stands: the next such readout takes its place at once. */
    val status: Boolean = false,
)

/**
 * The app's transient messages, in place of platform Toasts: any layer posts here
 * ([show], callable from any thread) and [HudMessageHost] draws them as a branded HUD pill over
 * whatever screen is up. A burst keeps only the newest few.
 */
object HudMessages {
    // DROP_OLDEST: with the default (SUSPEND) a full buffer made tryEmit discard the NEWEST message.
    private val _messages = MutableSharedFlow<HudMessage>(
        extraBufferCapacity = KEPT,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private const val KEPT = 8
    val messages: SharedFlow<HudMessage> = _messages.asSharedFlow()

    fun show(text: String, long: Boolean = false, error: Boolean = false) {
        _messages.tryEmit(HudMessage(text, long, error))
    }

    private val _newStatus = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val newStatus: SharedFlow<Unit> = _newStatus.asSharedFlow()

    /** [text] as a status readout: it cuts short the readout before it, so stepping fast never lags behind. */
    fun status(text: String) {
        _messages.tryEmit(HudMessage(text, status = true))
        _newStatus.tryEmit(Unit)
    }

    @Volatile private var appContext: android.content.Context? = null

    /** Called once from Application.onCreate, so [appString] can resolve text outside a composition. */
    fun init(context: android.content.Context) {
        appContext = context.applicationContext
    }

    /** [id] in the app's current language, for messages posted from callbacks with no composition. */
    fun appString(@androidx.annotation.StringRes id: Int): String = appContext?.getString(id) ?: ""
}

/**
 * Draws [HudMessages] one at a time, each for 2 s (3.5 s when long), in a popup above the bottom
 * edge, so it shows over every screen wherever it is composed. Place it once, at the root.
 * [bottomClearance] is the height of whatever controls are up at the bottom: a message sits above them.
 */
@Composable
fun HudMessageHost(
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 0.dp,
    /** The height of the cards stacked above those controls; they move to the side with the phone. */
    stackClearance: Dp = 0.dp,
) {
    var current by remember { mutableStateOf<HudMessage?>(null) }
    LaunchedEffect(Unit) {
        HudMessages.messages.collect { message ->
            current = message
            val time = if (message.long) LONG_MS else SHORT_MS
            if (message.status) withTimeoutOrNull(time) { HudMessages.newStatus.first() } else delay(time)
            current = null
            delay(GAP_MS)
        }
    }
    if (current == null) return
    val turn = LocalUiTurn.current
    Popup(
        // Held sideways, the user's bottom is one of the screen's sides.
        alignment = when (turn) {
            90 -> Alignment.CenterStart
            270 -> Alignment.CenterEnd
            else -> Alignment.BottomCenter
        },
        offset = with(LocalDensity.current) {
            val aside = stackClearance.roundToPx()
            when (turn) {
                90 -> IntOffset(aside, 0)
                270 -> IntOffset(-aside, 0)
                else -> IntOffset(0, -(maxOf(MIN_BOTTOM, bottomClearance + 8.dp) + stackClearance).roundToPx())
            }
        },
        properties = PopupProperties(focusable = false),
    ) {
    AnimatedVisibility(visible = current != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier.turned()) {
        val message = current ?: return@AnimatedVisibility
        // convey's notice: a status message that is one element and says its words in its own state. It is
        // Settled (done) for news, Refused (it failed, shakes once) for an error.
        ConveyNotice(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .padding(horizontal = 16.dp),
            state = if (message.error) ConveyState.Refused else ConveyState.Settled,
            labels = ConveyLabels(settled = message.text, refused = message.text),
        )
    }
    }
}

private const val SHORT_MS = 2_000L
private const val LONG_MS = 3_500L
private const val GAP_MS = 150L

// With no controls up: still clear of the system navigation bar.
private val MIN_BOTTOM = 96.dp
