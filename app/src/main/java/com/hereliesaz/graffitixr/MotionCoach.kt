package com.hereliesaz.graffitixr

import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hereliesaz.graffitixr.common.model.ScanPhase
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.design.theme.HudPillShape
import com.hereliesaz.graffitixr.design.theme.HudScrim
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A way the artist should move the phone, with the one line that says so. */
internal enum class CoachMotion(val millis: Int, @StringRes val instruction: Int) {
    /** The ambient scan: the phone circles the artist, rising and dipping, so it sweeps a whole sphere. */
    TURN(14000, DesignR.string.coach_turn),

    /** Two side-to-side arcs, then one wide slow orbit with a tilt, which gives depth something to measure. */
    BUILD(10000, DesignR.string.coach_build),
    /** One lens only: rock the top of the phone from the wrist, which gives depth estimation parallax. */
    SWAY(5000, DesignR.string.coach_sway),
    CLOSER(2600, DesignR.string.coach_closer),
    RISE(3600, DesignR.string.coach_rise),

    /** Point back at the saved target. */
    AIM(2600, DesignR.string.coach_aim),

    /** Co-op guest: find the marks the host captured. */
    MATCH(2600, DesignR.string.coach_match),

    /** Co-op host: turn the code to the other phone. */
    SHOW(3000, DesignR.string.coach_show),

    /** Co-op, link lost: come back to the other phone, drawn standing still. */
    APPROACH(2800, DesignR.string.coach_approach),
}

/**
 * Which motion would help now, or null. [searching] is the saved target not yet found; [busy] covers
 * the moments the phone must stay put or the screen is in use (capturing, outlining, hidden HUD).
 * [mono] is depth from a single lens.
 */
internal fun coachMotion(
    busy: Boolean,
    arReady: Boolean,
    tracking: Boolean,
    searching: Boolean,
    anchored: Boolean,
    scanPhase: ScanPhase,
    splatCount: Int,
    guest: Boolean = false,
    reconnecting: Boolean = false,
    mono: Boolean = false,
): CoachMotion? = when {
    busy -> null
    reconnecting -> CoachMotion.APPROACH
    !arReady -> null
    // A guest uses the host's map: the only thing to do is find the host's marks.
    guest -> if (anchored && tracking && !searching) null else CoachMotion.MATCH
    searching || !tracking -> CoachMotion.AIM
    anchored -> null
    scanPhase == ScanPhase.AMBIENT -> CoachMotion.TURN
    scanPhase != ScanPhase.WALL -> null
    // With nothing mapped yet, one lens needs a little movement to judge depth from.
    mono && splatCount < SWAY_UNTIL -> CoachMotion.SWAY
    // The same thresholds as the written scan hint.
    splatCount < 5000 -> CoachMotion.BUILD
    splatCount < 20000 -> CoachMotion.CLOSER
    splatCount < 40000 -> CoachMotion.RISE
    else -> null
}

/** Points mapped before a one-lens phone moves on from swaying. */
internal const val SWAY_UNTIL = 2000

/** The sway: how far the top leans each way (degrees), and how far below the phone's middle the wrist is. */
internal const val SWAY_LEAN = 22f
private const val WRIST = 1.4f

/** How far the arm carries the whole phone each way while the wrist rocks it. */
internal const val SWAY_ARM = 0.35f

/**
 * Where the drawn phone is: offsets in phone half-heights ([z] away from the viewer), angles in degrees.
 * The screen faces the viewer and the camera faces away at zero [yaw]; [size] shrinks the drawing.
 */
internal data class PhonePose(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val roll: Float = 0f,
    val size: Float = 1f,
)

/** How far in front of the artist the wall spot is, and how far above the phone's level. */
internal const val WALL_Z = 2.5f
internal const val SPOT_Y = -1f

/** How far from the artist the phone is held while turning round. */
internal const val TURN_RADIUS = 1.5f

/** How far up and down it looks while turning, in degrees, and how many times per turn. */
internal const val TURN_TILT = 40f
internal const val TURN_WAVES = 3

private fun degrees(radians: Float) = radians * 180f / PI.toFloat()

/**
 * A phone [angle] degrees round the wall spot from straight in front of it, camera still on the spot. This
 * is the arm's movement: the phone travels, it does not spin where it is.
 */
private fun aimed(angle: Float, y: Float = 0f, roll: Float = 0f): PhonePose {
    val a = angle * PI.toFloat() / 180f
    return PhonePose(
        x = WALL_Z * sin(a), y = y, z = WALL_Z * (1 - cos(a)),
        yaw = -angle, pitch = degrees(atan2(y - SPOT_Y, WALL_Z)), roll = roll,
    )
}

/** A phone leaning [angle] degrees about the wrist below it; [reach] is how far up from its middle. */
private fun swung(angle: Float, reach: Float = 0f): PhonePose {
    val a = angle * PI.toFloat() / 180f
    return PhonePose(x = (WRIST + reach) * sin(a), y = WRIST - (WRIST + reach) * cos(a), roll = angle)
}

/** The pose at [t] (0..1) through one loop of [motion]. */
internal fun phonePose(motion: CoachMotion, t: Float): PhonePose {
    val wave = sin(2 * PI * t).toFloat()
    // Eased 0..1 over the first 70% of the loop, then held.
    val arrive = (t / 0.7f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    return when (motion) {
        // Over a sphere whose centre is the artist: once round, up and down on the way, camera facing out.
        CoachMotion.TURN -> {
            val yaw = 360f * t
            val pitch = TURN_TILT * sin(2 * PI * TURN_WAVES * t).toFloat()
            val a = yaw * PI.toFloat() / 180f
            val b = pitch * PI.toFloat() / 180f
            PhonePose(
                x = TURN_RADIUS * cos(b) * sin(a), y = -TURN_RADIUS * sin(b), z = TURN_RADIUS * cos(b) * cos(a),
                yaw = yaw, pitch = pitch, size = 0.6f,
            )
        }
        CoachMotion.BUILD -> {
            val part = t * 5f
            if (part < 3f) {
                // Two arcs in three fifths, the phone kept aimed at the same spot.
                val s = sin(2 * PI * part / 1.5f).toFloat()
                aimed(24f * s, y = 0.35f * s * s - 0.2f)
            } else {
                val s = sin(2 * PI * (part - 3f) / 2f).toFloat()
                aimed(32f * s, y = -0.2f, roll = 18f * s)
            }
        }
        // Held out: the wrist rocks it, top leading, while the arm drifts it side to side, and also
        // toward and away from the wall, which depth needs too.
        CoachMotion.SWAY -> swung(SWAY_LEAN * wave).let {
            it.copy(x = it.x + SWAY_ARM * wave, z = 0.4f * sin(4 * PI * t).toFloat())
        }
        // Away from the artist, towards the wall.
        CoachMotion.CLOSER -> aimed(0f).copy(z = -0.8f + 2f * arrive)
        CoachMotion.RISE -> aimed(0f, y = -0.8f * wave)
        CoachMotion.AIM, CoachMotion.MATCH -> aimed(35f * (1 - arrive))
        // The one turn about the phone's own axis: showing its screen to the other phone.
        CoachMotion.SHOW -> PhonePose(yaw = 180f * arrive)
        CoachMotion.APPROACH -> PhonePose(x = -1.4f + arrive, z = 0.8f * (1 - arrive))
    }
}

/** A drawing of the phone making [motion], with the path it takes, over its instruction. Takes no touches. */
@Composable
internal fun MotionCoach(motion: CoachMotion, modifier: Modifier = Modifier, figure: Dp = 180.dp) {
    key(motion) {
        val t by rememberInfiniteTransition(label = "coach").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(motion.millis, easing = LinearEasing), RepeatMode.Restart),
            label = "coach",
        )
        // Seen from above and behind the artist; higher for the full turn so its circle reads as one.
        val tilt = if (motion == CoachMotion.TURN) 35f else 18f
        Column(modifier.widthIn(max = 320.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(figure)) {
                drawGuide(motion, tilt)
                // The other phone, standing still.
                if (motion == CoachMotion.APPROACH) drawPhone(PhonePose(x = 0.9f), 0.6f, tilt)
                // Two fading echoes show which way it is going.
                drawPhone(phonePose(motion, (t - 0.08f).coerceAtLeast(0f)), 0.12f, tilt)
                drawPhone(phonePose(motion, (t - 0.04f).coerceAtLeast(0f)), 0.25f, tilt)
                drawPhone(phonePose(motion, t), 1f, tilt)
            }
            Text(
                text = stringResource(motion.instruction),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .background(HudScrim, HudPillShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/** A point in phone half-heights, y downwards, z away from the viewer. */
private data class Point(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Point) = Point(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Point) = Point(x - o.x, y - o.y, z - o.z)
    infix fun dot(o: Point) = x * o.x + y * o.y + z * o.z

    /** As seen by a viewer raised by [degrees]: what is further away sits higher. */
    fun tilted(degrees: Float): Point {
        val a = degrees * PI.toFloat() / 180f
        return Point(x, y * cos(a) - z * sin(a), y * sin(a) + z * cos(a))
    }
}

private fun DrawScope.project(p: Point): Offset {
    val scale = CAMERA_DISTANCE / (CAMERA_DISTANCE + p.z) * size.minDimension / 5f
    return Offset(center.x + p.x * scale, center.y + p.y * scale)
}

private fun DrawScope.edge(a: Offset, b: Offset, alpha: Float) {
    // A dark edge under the white keeps it readable on a bright wall.
    drawLine(Color.Black.copy(alpha = alpha * 0.6f), a, b, 4.dp.toPx(), StrokeCap.Round)
    drawLine(Color.White.copy(alpha = alpha), a, b, 2.dp.toPx(), StrokeCap.Round)
}

/** Where the phone is going: a dashed track, and for the aimed motions the spot on the wall. */
private fun DrawScope.drawGuide(motion: CoachMotion, tilt: Float) {
    fun track(steps: Int, at: (Float) -> PhonePose) {
        val points = (0..steps).map { at(it / steps.toFloat()) }.map { project(Point(it.x, it.y, it.z).tilted(tilt)) }
        for (i in 0 until steps step 2) edge(points[i], points[i + 1], 0.35f)
    }
    when (motion) {
        CoachMotion.TURN -> track(96) { phonePose(motion, it) }
        CoachMotion.BUILD -> track(24) { aimed(64f * it - 32f) }
        CoachMotion.CLOSER, CoachMotion.AIM, CoachMotion.MATCH -> track(12) { phonePose(motion, 0.7f * it) }
        CoachMotion.RISE -> track(12) { aimed(0f, y = 1.6f * it - 0.8f) }
        // The path of the top edge, which is what leads.
        CoachMotion.SWAY -> track(12) {
            val side = 2f * it - 1f
            swung(SWAY_LEAN * side, reach = 1.15f).let { p -> p.copy(x = p.x + SWAY_ARM * side) }
        }
        CoachMotion.SHOW, CoachMotion.APPROACH -> return
    }
    if (motion == CoachMotion.TURN || motion == CoachMotion.SWAY) return
    val spot = Point(0f, SPOT_Y, WALL_Z)
    fun at(x: Float, y: Float) = project((spot + Point(x, y, 0f)).tilted(tilt))
    edge(at(-0.3f, 0f), at(0.3f, 0f), 0.8f)
    edge(at(0f, -0.3f), at(0f, 0.3f), 0.8f)
}

/** The phone as a solid slab: a screen with its speaker slot on one face, a camera on the other. */
internal fun DrawScope.drawPhone(pose: PhonePose, alpha: Float, tilt: Float = 0f) {
    val yaw = pose.yaw * PI.toFloat() / 180f
    val pitch = pose.pitch * PI.toFloat() / 180f
    val roll = pose.roll * PI.toFloat() / 180f
    fun turned(p: Point): Point {
        val rx = p.x * cos(roll) - p.y * sin(roll)
        val ry = p.x * sin(roll) + p.y * cos(roll)
        val py = ry * cos(pitch) - p.z * sin(pitch)
        val pz = ry * sin(pitch) + p.z * cos(pitch)
        return Point(rx * cos(yaw) + pz * sin(yaw), py, -rx * sin(yaw) + pz * cos(yaw))
    }
    fun world(x: Float, y: Float, z: Float): Point {
        val p = turned(Point(x * pose.size, y * pose.size, z * pose.size))
        return (p + Point(pose.x, pose.y, pose.z)).tilted(tilt)
    }
    fun face(corners: List<Point>, fill: Color) {
        val points = corners.map(::project)
        val shape = Path().apply {
            moveTo(points[0].x, points[0].y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
            close()
        }
        // Echoes stay outlines, so they do not pile up into a smear.
        if (alpha >= 0.5f) drawPath(shape, fill.copy(alpha = alpha))
        points.indices.forEach { edge(points[it], points[(it + 1) % points.size], alpha) }
    }
    val eye = Point(0f, 0f, -CAMERA_DISTANCE)
    fun seen(corners: List<Point>, outward: Point) =
        (turned(outward).tilted(tilt) dot (eye - corners[0])) > 0f
    fun rect(x0: Float, y0: Float, x1: Float, y1: Float, z: Float) =
        listOf(world(x0, y0, z), world(x1, y0, z), world(x1, y1, z), world(x0, y1, z))

    val d = 0.1f
    val front = rect(-0.5f, -1f, 0.5f, 1f, -d)
    val back = rect(-0.5f, -1f, 0.5f, 1f, d)
    val sides = listOf(Point(0f, -1f, 0f), Point(1f, 0f, 0f), Point(0f, 1f, 0f), Point(-1f, 0f, 0f))
    sides.forEachIndexed { i, outward ->
        val j = (i + 1) % 4
        val quad = listOf(front[i], front[j], back[j], back[i])
        if (seen(quad, outward)) face(quad, SIDE)
    }
    if (seen(front, Point(0f, 0f, -1f))) {
        face(front, BODY)
        face(rect(-0.4f, -0.8f, 0.4f, 0.86f, -d), SCREEN)
        face(rect(-0.14f, -0.92f, 0.14f, -0.9f, -d), BODY)
    }
    if (seen(back, Point(0f, 0f, 1f))) {
        face(back, BODY)
        face(rect(-0.36f, -0.86f, 0f, -0.5f, d), SCREEN)
        face(rect(-0.26f, -0.76f, -0.1f, -0.6f, d), Color.White)
    }
}

private val BODY = Color(0xFF111111)
private val SIDE = Color(0xFF6A6A6A)
private val SCREEN = Color(0xFF3A3A3A)

private const val CAMERA_DISTANCE = 6f
