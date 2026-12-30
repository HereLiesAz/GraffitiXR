package com.hereliesaz.graffitixr.common.timelapse

/** One frame is captured every this many milliseconds. */
const val TIMELAPSE_INTERVAL_MS = 2_000L

/** Playback rate of the finished video. */
const val TIMELAPSE_FPS = 30

/** A session ends, and is saved, when free space falls under this. */
const val TIMELAPSE_MIN_FREE_BYTES = 200L * 1024 * 1024

/** How many video frames a marked picture is held for: one second. */
const val TIMELAPSE_MARK_HOLD = TIMELAPSE_FPS

/**
 * The mark where a Learning coat starts: its swatch and [label] (`2/4`, or a tick for the whole picture),
 * drawn on a picture that is held so it can be found when scrubbing.
 */
data class TimelapseMarker(val label: String, val argb: Long) {
    companion object {
        /** For coat [current] of [swatches]; [current] == size is the whole picture. Null before any coat. */
        fun coat(current: Int, swatches: List<Long>): TimelapseMarker? = when {
            swatches.isEmpty() || current !in 0..swatches.size -> null
            current == swatches.size -> TimelapseMarker("✓", 0xFFFFFFFFL)
            else -> TimelapseMarker("${current + 1}/${swatches.size}", swatches[current])
        }
    }
}

/** A frame or video size in pixels. */
data class TimelapseSize(val width: Int, val height: Int)

/** Where a frame lands inside the fixed video frame. */
data class TimelapseRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** The pure arithmetic of a time-lapse: sizes, placement, timestamps and the covered-camera test. */
object TimelapseMath {

    /** Long and short side caps, largest first: 1080p, then what a weaker encoder may need. */
    private val CAPS = listOf(1920 to 1080, 1280 to 720, 854 to 480, 640 to 360)

    /**
     * [width] x [height] scaled down (never up) so the long side is at most [maxLong] and the short
     * side at most [maxShort], with each side a multiple of its alignment.
     */
    fun fit(
        width: Int,
        height: Int,
        maxLong: Int = 1920,
        maxShort: Int = 1080,
        widthAlignment: Int = 2,
        heightAlignment: Int = 2,
    ): TimelapseSize {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val k = minOf(1.0, maxLong.toDouble() / maxOf(w, h), maxShort.toDouble() / minOf(w, h))
        fun align(v: Double, a: Int): Int {
            val step = a.coerceAtLeast(1)
            return ((v + 0.5).toInt() / step * step).coerceAtLeast(step)
        }
        return TimelapseSize(align(w * k, widthAlignment), align(h * k, heightAlignment))
    }

    /** The largest size for a [width] x [height] source that [supported] accepts, or null if none. */
    fun choose(
        width: Int,
        height: Int,
        widthAlignment: Int = 2,
        heightAlignment: Int = 2,
        supported: (TimelapseSize) -> Boolean,
    ): TimelapseSize? = CAPS.asSequence()
        .map { (long, short) ->
            // 4:2:0 needs even sides whatever the encoder reports.
            fit(width, height, long, short, even(widthAlignment), even(heightAlignment))
        }
        .firstOrNull(supported)

    private fun even(a: Int): Int = if (a % 2 == 0) a.coerceAtLeast(2) else a * 2

    /**
     * Where a source frame goes in the video frame: whole, centred, black around it. The video size is
     * fixed at the first frame, so a rotated screen is letterboxed rather than stretched.
     */
    fun letterbox(srcWidth: Int, srcHeight: Int, dstWidth: Int, dstHeight: Int): TimelapseRect {
        val k = minOf(dstWidth.toFloat() / srcWidth, dstHeight.toFloat() / srcHeight)
        val w = srcWidth * k
        val h = srcHeight * k
        val left = (dstWidth - w) / 2f
        val top = (dstHeight - h) / 2f
        return TimelapseRect(left, top, left + w, top + h)
    }

    /** Presentation time of the [index]th captured frame. */
    fun presentationTimeUs(index: Int, fps: Int = TIMELAPSE_FPS): Long = index * 1_000_000L / fps

    fun bitRate(size: TimelapseSize): Int =
        (size.width.toLong() * size.height * TIMELAPSE_FPS * 15 / 100).coerceIn(1_000_000L, 12_000_000L).toInt()

    /**
     * True when camera-only pixels are black all over: a lens against a pocket, a palm or a table.
     * A dim wall at night keeps some light somewhere and is not covered.
     */
    fun isCameraCovered(argb: IntArray): Boolean {
        if (argb.isEmpty()) return false
        var sum = 0L
        var max = 0
        for (p in argb) {
            val luma = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
            sum += luma
            if (luma > max) max = luma
        }
        return sum / argb.size < 12 && max < 40
    }
}
