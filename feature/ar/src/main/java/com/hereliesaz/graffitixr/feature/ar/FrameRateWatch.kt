package com.hereliesaz.graffitixr.feature.ar

/**
 * Notices a camera view that has slowed to a crawl. Fed each frame's timestamp, it averages the time between
 * frames and reports only changes: true once frames average below [SLOW_FPS], false once they are back above
 * [RECOVERED_FPS] (the gap between the two keeps the warning from flickering). A pause longer than
 * [PAUSE_NS] (the view was away) starts over and is not counted as a slow frame.
 *
 * Not thread-safe: the GL thread alone calls it.
 */
internal class FrameRateWatch {
    private var lastNs = 0L
    private var averageNs = 0f
    private var frames = 0
    private var slow = false

    /** The new state when this frame changes it, otherwise null. */
    fun frame(nowNs: Long): Boolean? {
        val gap = nowNs - lastNs
        val first = lastNs == 0L
        lastNs = nowNs
        if (first || gap > PAUSE_NS || gap <= 0L) {
            frames = 0
            averageNs = 0f
            return report(false)
        }
        averageNs = if (frames == 0) gap.toFloat() else averageNs * 0.95f + gap * 0.05f
        if (frames < SETTLE_FRAMES) {
            frames++
            return null
        }
        val fps = 1e9f / averageNs
        return when {
            fps < SLOW_FPS -> report(true)
            fps > RECOVERED_FPS -> report(false)
            else -> null
        }
    }

    private fun report(now: Boolean): Boolean? = if (now == slow) null else now.also { slow = it }

    private companion object {
        const val SLOW_FPS = 20f
        const val RECOVERED_FPS = 24f
        /** Frames averaged before anything is said: start-up is always uneven. */
        const val SETTLE_FRAMES = 60
        const val PAUSE_NS = 1_000_000_000L
    }
}
