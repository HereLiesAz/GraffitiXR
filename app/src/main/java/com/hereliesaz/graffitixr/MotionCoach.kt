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
import kotlin.math.cos
import kotlin.math.sin

/** A way the artist should move the phone, with the one line that says so. */
internal enum class CoachMotion(val millis: Int, @StringRes val instruction: Int) {
    /** Turn all the way round (the ambient scan). */
    TURN(5000, DesignR.string.coach_turn),

    /** Two side-to-side arcs, then one wide slow orbit with a tilt, which gives depth something to measure. */
    BUILD(10000, DesignR.string.coach_build),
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
    // The same thresholds as the written scan hint.
    splatCount < 5000 -> CoachMotion.BUILD
    splatCount < 20000 -> CoachMotion.CLOSER
    splatCount < 40000 -> CoachMotion.RISE
    else -> null
}

/** Where the drawn phone is: offsets in phone half-heights ([z] away from the viewer), angles in degrees. */
internal data class PhonePose(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val roll: Float = 0f,
)

/** The pose at [t] (0..1) through one loop of [motion]. */
internal fun phonePose(motion: CoachMotion, t: Float): PhonePose {
    val wave = sin(2 * PI * t).toFloat()
    // Eased 0..1 over the first 70% of the loop, then held.
    val arrive = (t / 0.7f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
    return when (motion) {
        CoachMotion.TURN -> PhonePose(yaw = 360f * t)
        CoachMotion.BUILD -> {
            val part = t * 5f
            if (part < 3f) {
                // Two arcs in three fifths, the phone kept aimed at the same spot.
                val s = sin(2 * PI * part / 1.5f).toFloat()
                PhonePose(x = 1.1f * s, y = 0.35f * s * s - 0.2f, yaw = -35f * s)
            } else {
                val s = sin(2 * PI * (part - 3f) / 2f).toFloat()
                PhonePose(x = 1.3f * s, z = 0.6f * s * s, yaw = -55f * s, roll = 18f * s)
            }
        }
        CoachMotion.CLOSER -> PhonePose(z = 1.4f - 2.2f * arrive)
        CoachMotion.RISE -> PhonePose(y = -0.8f * wave, pitch = 25f * wave)
        CoachMotion.AIM, CoachMotion.MATCH -> PhonePose(x = 0.9f * (1 - arrive), yaw = 70f * (1 - arrive))
        CoachMotion.SHOW -> PhonePose(yaw = 180f * arrive)
        CoachMotion.APPROACH -> PhonePose(x = -1.4f + arrive, z = 0.8f * (1 - arrive))
    }
}

/** A line drawing of the phone, and only the phone, making [motion], over its instruction. Takes no touches. */
@Composable
internal fun MotionCoach(motion: CoachMotion, modifier: Modifier = Modifier, figure: Dp = 180.dp) {
    key(motion) {
        val t by rememberInfiniteTransition(label = "coach").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(motion.millis, easing = LinearEasing), RepeatMode.Restart),
            label = "coach",
        )
        Column(modifier.widthIn(max = 320.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.size(figure)) {
                // The other phone, standing still.
                if (motion == CoachMotion.APPROACH) drawPhone(PhonePose(x = 0.9f), 0.6f)
                // Two fading echoes show which way it is going.
                drawPhone(phonePose(motion, (t - 0.08f).coerceAtLeast(0f)), 0.12f)
                drawPhone(phonePose(motion, (t - 0.04f).coerceAtLeast(0f)), 0.25f)
                drawPhone(phonePose(motion, t), 1f)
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

internal fun DrawScope.drawPhone(pose: PhonePose, alpha: Float) {
    val unit = size.minDimension / 5f
    fun project(px: Float, py: Float, pz: Float): Offset {
        val yaw = pose.yaw * PI.toFloat() / 180f
        val pitch = pose.pitch * PI.toFloat() / 180f
        val roll = pose.roll * PI.toFloat() / 180f
        val rx = px * cos(roll) - py * sin(roll)
        val ry = px * sin(roll) + py * cos(roll)
        val py2 = ry * cos(pitch) - pz * sin(pitch)
        val pz2 = ry * sin(pitch) + pz * cos(pitch)
        val x = rx * cos(yaw) + pz2 * sin(yaw) + pose.x
        val z = -rx * sin(yaw) + pz2 * cos(yaw) + pose.z
        val scale = CAMERA_DISTANCE / (CAMERA_DISTANCE + z)
        return Offset(center.x + x * scale * unit, center.y + (py2 + pose.y) * scale * unit)
    }
    fun line(a: Offset, b: Offset) {
        // A dark edge under the white keeps it readable on a bright wall.
        drawLine(Color.Black.copy(alpha = alpha * 0.6f), a, b, 4.dp.toPx(), StrokeCap.Round)
        drawLine(Color.White.copy(alpha = alpha), a, b, 2.dp.toPx(), StrokeCap.Round)
    }
    fun outline(points: List<Offset>) = points.indices.forEach { line(points[it], points[(it + 1) % points.size]) }

    val corners = listOf(-0.5f to -1f, 0.5f to -1f, 0.5f to 1f, -0.5f to 1f)
    val front = corners.map { (x, y) -> project(x, y, -0.07f) }
    val back = corners.map { (x, y) -> project(x, y, 0.07f) }
    outline(front)
    outline(back)
    front.indices.forEach { line(front[it], back[it]) }
    // The speaker slot says which end is up and which face is the screen.
    line(project(-0.15f, -0.85f, -0.07f), project(0.15f, -0.85f, -0.07f))
}

private const val CAMERA_DISTANCE = 6f
