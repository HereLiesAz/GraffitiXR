package com.hereliesaz.graffitixr.feature.ar.link

import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop
import com.hereliesaz.sphereslam.camera.CaptureRotation
import java.nio.ByteBuffer

/**
 * THE condition for the hand phone's camera counting toward tracking in Link. Change it here.
 *
 * [contributeMode] is the Settings switch (on by default; off is view-only). [locked] is a recent lock
 * onto the shared marks and [tracking] this phone's own tracker being live.
 */
internal fun handPhoneContributes(contributeMode: Boolean, connected: Boolean, tracking: Boolean, locked: Boolean): Boolean =
    contributeMode && connected && tracking && locked

/** A camera frame turned display-upright and subsampled, ready to JPEG. */
internal class Nv21Frame(val bytes: ByteArray, val width: Int, val height: Int, val intrinsics: FloatArray)

/**
 * Copies YUV_420_888 planes into an upright NV21 image whose longer edge is at most [maxEdge], taking
 * every n-th pixel. [rotationDeg] is the clockwise turn that makes the sensor image upright, and
 * [uprightIntrinsics] (fx, fy, cx, cy) already describe the turned full-size image. Buffers are read
 * with absolute gets, so their positions are left alone. Null for an image too small to halve.
 */
internal fun packNv21(
    y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
    width: Int, height: Int, yRowStride: Int, uvRowStride: Int, uvPixelStride: Int,
    rotationDeg: Int, uprightIntrinsics: FloatArray, maxEdge: Int,
): Nv21Frame? {
    val step = (maxOf(width, height) + maxEdge - 1) / maxEdge
    if (step < 1) return null
    val sw = (width / step) and 1.inv()
    val sh = (height / step) and 1.inv()
    if (sw < 2 || sh < 2) return null
    val rot = Math.floorMod(rotationDeg, 360)
    val turned = rot == 90 || rot == 270
    val outW = if (turned) sh else sw
    val outH = if (turned) sw else sh
    val out = ByteArray(outW * outH * 3 / 2)
    // Source pixel (before subsampling) shown at output pixel (ox, oy), packed as x in the high half.
    fun source(ox: Int, oy: Int): Long {
        val sx: Int
        val sy: Int
        when (rot) {
            90 -> { sx = oy; sy = sh - 1 - ox }
            180 -> { sx = sw - 1 - ox; sy = sh - 1 - oy }
            270 -> { sx = sw - 1 - oy; sy = ox }
            else -> { sx = ox; sy = oy }
        }
        return ((sx * step).toLong() shl 32) or (sy * step).toLong()
    }
    for (oy in 0 until outH) {
        for (ox in 0 until outW) {
            val s = source(ox, oy)
            out[oy * outW + ox] = y.get(s.toInt() * yRowStride + (s shr 32).toInt())
        }
    }
    var i = outW * outH
    for (oy in 0 until outH step 2) {
        for (ox in 0 until outW step 2) {
            val s = source(ox, oy)
            val at = (s.toInt() / 2) * uvRowStride + ((s shr 32).toInt() / 2) * uvPixelStride
            out[i++] = v.get(at)
            out[i++] = u.get(at)
        }
    }
    return Nv21Frame(out, outW, outH, FloatArray(4) { uprightIntrinsics[it] / step })
}

/**
 * Where the hand phone's trackers offer their camera frames to Link. Null [session] (any time but while
 * joined to a host) costs a tracker one field read.
 */
internal object LinkViewFeed {
    @Volatile var session: LinkFeedSession? = null
}

/**
 * One joined session's rate limit and lock memory. [contributeMode] and [connected] are read per frame.
 * One frame is in flight at a time: the next waits for the host's answer, or [ANSWER_TIMEOUT_MS].
 */
internal class LinkFeedSession(
    private val contributeMode: () -> Boolean,
    private val connected: () -> Boolean,
    private val send: (Nv21Frame) -> Unit,
    private val clock: () -> Long,
) {
    private var lastLockMs = NEVER
    private var lastSentMs = NEVER
    private var inFlight = false
    private var lastRelocSeq = Float.NaN

    /** Whether a new relocalisation result (SlamManager.getRelocResult layout) is a lock on the shared marks. */
    @Synchronized
    fun isNewRelocLock(result: FloatArray): Boolean {
        val seq = result[18]
        val first = lastRelocSeq.isNaN()
        if (seq == lastRelocSeq) return false
        lastRelocSeq = seq
        // Whatever was solved before this session began says nothing about it.
        return !first && EdgeDoodleCoop.isDoodleLock(result[16], result[17])
    }

    /**
     * A tracker's current frame. [locked] is this frame's own lock verdict, remembered for
     * [LOCK_FRESH_MS]. [frame] is called, on the caller's thread, only when a frame is due.
     */
    @Synchronized
    fun offer(tracking: Boolean, locked: Boolean, frame: () -> Nv21Frame?) {
        val now = clock()
        if (locked) lastLockMs = now
        val lockFresh = lastLockMs != NEVER && now - lastLockMs <= LOCK_FRESH_MS
        if (!handPhoneContributes(contributeMode(), connected(), tracking, lockFresh)) return
        if (lastSentMs != NEVER) {
            val since = now - lastSentMs
            if (since < MIN_INTERVAL_MS || (inFlight && since < ANSWER_TIMEOUT_MS)) return
        }
        val packed = frame() ?: return
        lastSentMs = now
        inFlight = true
        send(packed)
    }

    /** The host answered (or the frame could not be sent). */
    @Synchronized
    fun answered() {
        inFlight = false
    }

    companion object {
        const val MIN_INTERVAL_MS = 1_000L
        const val ANSWER_TIMEOUT_MS = 5_000L
        const val LOCK_FRESH_MS = 5_000L
        private const val NEVER = Long.MIN_VALUE
    }
}

/**
 * Offers one tracker frame, turning sensor-native intrinsics upright. For trackers that hold the three
 * planes of a camera image.
 */
internal fun LinkFeedSession.offerPlanes(
    tracking: Boolean, locked: Boolean,
    y: ByteBuffer, u: ByteBuffer, v: ByteBuffer,
    width: Int, height: Int, yRowStride: Int, uvRowStride: Int, uvPixelStride: Int,
    rotationDeg: Int, sensorIntrinsics: FloatArray,
) = offer(tracking, locked) {
    val k = CaptureRotation.rotateIntrinsics(
        sensorIntrinsics[0], sensorIntrinsics[1], sensorIntrinsics[2], sensorIntrinsics[3],
        width.toFloat(), height.toFloat(), rotationDeg,
    )
    packNv21(
        y, u, v, width, height, yRowStride, uvRowStride, uvPixelStride, rotationDeg,
        floatArrayOf(k[0], k[1], k[2], k[3]), com.hereliesaz.graffitixr.core.collaboration.GuestView.MAX_EDGE_PX,
    )
}
