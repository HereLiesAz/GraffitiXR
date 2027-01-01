package com.hereliesaz.graffitixr.design.components

import android.view.OrientationEventListener
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints

/**
 * The app is a portrait app (the activity is locked to it). When the phone is held sideways the screen stays
 * put. This is the turn still to be applied here, in degrees clockwise (0, 90 or 270); 0 inside something
 * already turned.
 */
val LocalUiTurn = compositionLocalOf { 0 }

/** How the phone is held, whatever has been turned already: for windows of their own, such as popups. */
val LocalPhoneTurn = compositionLocalOf { 0 }

/**
 * The turn for a phone at [deviceDegrees] (OrientationEventListener: clockwise from upright) in a window the
 * system has already turned by [displayQuarters] (Display.rotation; 0 where the portrait lock holds). Near a
 * diagonal, upside down, or lying flat it keeps [previous].
 */
fun uiTurn(deviceDegrees: Int, displayQuarters: Int, previous: Int): Int {
    if (deviceDegrees < 0) return previous
    val quarter = ((deviceDegrees + 45) / 90) % 4
    val off = Math.floorMod(deviceDegrees - quarter * 90 + 180, 360) - 180
    if (quarter == 2 || kotlin.math.abs(off) > 30) return previous
    return Math.floorMod(-(quarter + displayQuarters) * 90, 360)
}

/** Follows the phone and provides [LocalUiTurn] to [content]. */
@Composable
fun ProvideUiTurn(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var turn by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                turn = uiTurn(orientation, view.display?.rotation ?: 0, turn)
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
    CompositionLocalProvider(LocalUiTurn provides turn, LocalPhoneTurn provides turn, content = content)
}

/** Turns this element in place by [LocalUiTurn], taking its turned size in the layout. Touch turns with it. */
fun Modifier.turned(): Modifier = composed {
    val turn = LocalUiTurn.current
    if (turn == 0) {
        Modifier
    } else {
        Modifier.layout { measurable, c ->
            val placeable = measurable.measure(Constraints(c.minHeight, c.maxHeight, c.minWidth, c.maxWidth))
            val width = placeable.height.coerceIn(c.minWidth, c.maxWidth)
            val height = placeable.width.coerceIn(c.minHeight, c.maxHeight)
            layout(width, height) {
                placeable.placeWithLayer((width - placeable.width) / 2, (height - placeable.height) / 2) {
                    rotationZ = turn.toFloat()
                }
            }
        }
    }
}

/**
 * Turns a button in place only if it is as wide as it is tall. Any other button stays as it is: turned, it
 * would cover its neighbours.
 */
fun Modifier.turnedIfSquare(): Modifier = composed {
    val turn = LocalUiTurn.current
    if (turn == 0) {
        Modifier
    } else {
        Modifier.layout { measurable, c ->
            val placeable = measurable.measure(c)
            layout(placeable.width, placeable.height) {
                if (isSquare(placeable.width, placeable.height)) {
                    placeable.placeWithLayer(0, 0) { rotationZ = turn.toFloat() }
                } else {
                    placeable.place(0, 0)
                }
            }
        }
    }
}

/** Equal sides, give or take the pixel that rounding dp can leave. */
fun isSquare(width: Int, height: Int): Boolean = kotlin.math.abs(width - height) <= 1

/** A whole panel or screen turned as one piece; nothing inside turns again. */
@Composable
fun TurnedWhole(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.turned(), propagateMinConstraints = true) {
        CompositionLocalProvider(LocalUiTurn provides 0, content = content)
    }
}

/**
 * A full-screen layer laid out for the way the phone is held: held sideways it is a landscape screen, so what
 * is aligned inside it takes a new place (the top is the user's top). Upright it changes nothing.
 */
@Composable
fun SidewaysLayer(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    // [modifier] is applied before the turn, so its padding is in screen terms: pass the screen's own bars.
    TurnedWhole(Modifier.fillMaxSize().then(modifier)) { Box(Modifier.fillMaxSize(), content = content) }
}
