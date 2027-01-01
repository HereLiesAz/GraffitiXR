package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.design.components.GxrButton
import com.hereliesaz.graffitixr.design.components.GxrButtonKind
import com.hereliesaz.graffitixr.design.R as DesignR

/** Remembered once seen; Settings > reset tutorials brings it back. */
internal const val LINK_INTRO_KEY = "link_intro"

/**
 * The scenes of the Link tutorial, in order. [focus] is where the view is centred (in phone half-heights,
 * the tripod phone at -1.2 and the hand phone at 1.2) and [zoom] how close.
 */
internal enum class LinkScene(val focus: Float, val zoom: Float, @StringRes val instruction: Int) {
    SETUP(0f, 1f, DesignR.string.link_intro_setup),
    TRIPOD(-1.2f, 1.6f, DesignR.string.link_intro_tripod),

    /** The hand phone has not yet found the tripod phone's marks. */
    HAND_SEARCHING(1.2f, 1.6f, DesignR.string.link_intro_hand_search),

    /** It has: it now stays put on them. */
    HAND_LOCKED(1.2f, 1.6f, DesignR.string.link_intro_hand_locked),
}

private const val APART = 1.2f

/** A full-screen, four-step picture of the two-phone setup. Lines only: two phones and the tripod. */
@Composable
internal fun LinkIntro(onDone: () -> Unit, modifier: Modifier = Modifier) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val scene = LinkScene.entries[step]
    val last = step == LinkScene.entries.lastIndex
    val focus by animateFloatAsState(scene.focus, tween(900, easing = FastOutSlowInEasing), label = "focus")
    val zoom by animateFloatAsState(scene.zoom, tween(900, easing = FastOutSlowInEasing), label = "zoom")
    val t by rememberInfiniteTransition(label = "link").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(CoachMotion.MATCH.millis, easing = LinearEasing), RepeatMode.Restart),
        label = "link",
    )
    BackHandler(onBack = onDone)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            // Swallows touches: the screen underneath is not in use.
            .clickable(interactionSource = null, indication = null) {}
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Canvas(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f).clipToBounds()) {
            val unit = size.minDimension / 5f
            withTransform({
                translate(left = -focus * unit * zoom)
                scale(zoom, zoom, center)
            }) {
                // The tripod under the left phone.
                val head = Offset(center.x - APART * unit, center.y + unit)
                for (spread in listOf(-0.7f, 0f, 0.7f)) {
                    drawLine(
                        Color.White, head, Offset(head.x + spread * unit, head.y + 1.4f * unit),
                        2.dp.toPx(), StrokeCap.Round,
                    )
                }
                drawPhone(PhonePose(x = -APART, yaw = 20f), 1f)
                val hand = if (scene == LinkScene.HAND_LOCKED) phonePose(CoachMotion.MATCH, 1f) else phonePose(CoachMotion.MATCH, t)
                drawPhone(hand.copy(x = hand.x * 0.4f + APART), 1f)
            }
        }
        Text(
            text = stringResource(scene.instruction),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!last) GxrButton(help = HelpTopic.SKIP, text = stringResource(DesignR.string.link_intro_skip), onClick = onDone)
            GxrButton(
                help = if (last) HelpTopic.CLOSE else HelpTopic.CAPTURE_NEXT,
                text = stringResource(if (last) DesignR.string.done_button else DesignR.string.next_button),
                onClick = { if (last) onDone() else step++ },
                kind = GxrButtonKind.Primary,
            )
        }
    }
}
