package com.hereliesaz.graffitixr.feature.ar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.common.util.classifyLasso

/** The lasso's colour: the old UI's hot pink. */
internal val LassoColor = Color(0xFFFF00C8)

/** Stroke widths of the live lasso and of the loop highlighted once taken. */
internal val LassoWidth = 9.dp
internal val LassoClosingWidth = 5.dp
internal val LoopWidth = 12.dp
private val LoopTailWidth = 6.dp

/**
 * "Circle the Doodle". Watches one finger. A short touch (it never leaves the touch slop) is a plain
 * tap: [onCapture] gets the tap point and a null polygon, exactly the old tap-to-capture. A drag is a
 * lasso: [onPoints] streams the stroke so it can be drawn live, and on release, if it has the extent and
 * closes on its start (see `classifyLasso`), [onCapture] gets the polygon's centroid and the polygon
 * (normalized screen coordinates). A drag that is not a circle falls back to a tap at its end point.
 * [onPoints] is called with an empty list when the gesture ends so the overlay clears. When a loop was
 * taken, [onLoop] gets the whole stroke and the loop (view pixels) just before [onCapture].
 */
suspend fun PointerInputScope.detectCircleOrTap(
    onPoints: (List<Offset>) -> Unit,
    onCapture: (nx: Float, ny: Float, polygon: FloatArray?) -> Unit,
    onLoop: (stroke: List<Offset>, loop: List<Offset>) -> Unit = { _, _ -> },
) {
    val w = size.width
    val h = size.height
    if (w <= 0 || h <= 0) return
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val path = ArrayList<Offset>()
        path.add(down.position)
        var dragging = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                // Lifted: this is where the stroke ends.
                if (change.position != path.last()) path.add(change.position)
                change.consume()
                break
            }
            if (change.positionChange() != Offset.Zero) {
                path.add(change.position)
                if (!dragging) {
                    val from = path.first()
                    if ((change.position - from).getDistance() > viewConfiguration.touchSlop) dragging = true
                }
                if (dragging) onPoints(path.toList())
                change.consume()
            }
        }
        onPoints(emptyList())

        val end = path.last()
        if (dragging) {
            val lasso = classifyLasso(
                FloatArray(path.size) { path[it].x },
                FloatArray(path.size) { path[it].y },
                w, h,
            )
            if (lasso != null) {
                // The detected loop in view pixels, so the overlay can show what was taken.
                onLoop(
                    path.toList(),
                    List(lasso.polygon.size / 2) { Offset(lasso.polygon[it * 2] * w, lasso.polygon[it * 2 + 1] * h) },
                )
                onCapture(lasso.centroidX, lasso.centroidY, lasso.polygon)
                return@awaitEachGesture
            }
        }
        // A tap, or a drag that is not a circle: behave exactly as the old tap did.
        onCapture((end.x / w).coerceIn(0f, 1f), (end.y / h).coerceIn(0f, 1f), null)
    }
}

/** The live lasso: a hot-pink stroke through [points] with a closing line back to the start. Clears when empty. */
@Composable
fun CircleLassoOverlay(points: List<Offset>, modifier: Modifier = Modifier) {
    if (points.size < 2) return
    Canvas(modifier.fillMaxSize()) {
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
        }
        val style = Stroke(width = LassoWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(path, LassoColor, style = style)
        // The closing line, dimmer so it reads as "this is where it will close".
        drawLine(
            LassoColor.copy(alpha = 0.5f),
            points.last(), points.first(),
            strokeWidth = LassoClosingWidth.toPx(), cap = StrokeCap.Round,
        )
    }
}

/**
 * What was taken: the whole [stroke] dimmed and the detected [loop] drawn thick in the capture accent,
 * fading out with [alpha] (1 → 0 over about 400 ms, driven by the caller). Draws nothing when empty.
 */
@Composable
fun CircleLoopHighlight(stroke: List<Offset>, loop: List<Offset>, alpha: Float, modifier: Modifier = Modifier) {
    if (stroke.size < 2 || loop.size < 3 || alpha <= 0f) return
    Canvas(modifier.fillMaxSize()) {
        val tails = Path().apply {
            moveTo(stroke[0].x, stroke[0].y)
            for (i in 1 until stroke.size) lineTo(stroke[i].x, stroke[i].y)
        }
        drawPath(
            tails, LassoColor.copy(alpha = 0.3f * alpha),
            style = Stroke(width = LoopTailWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val loopPath = Path().apply {
            moveTo(loop[0].x, loop[0].y)
            for (i in 1 until loop.size) lineTo(loop[i].x, loop[i].y)
            close()
        }
        drawPath(
            loopPath, LassoColor.copy(alpha = alpha),
            style = Stroke(width = LoopWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}
