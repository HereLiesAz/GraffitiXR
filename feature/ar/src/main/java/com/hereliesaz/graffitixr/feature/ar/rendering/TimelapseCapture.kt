package com.hereliesaz.graffitixr.feature.ar.rendering

import android.graphics.Bitmap
import android.opengl.GLES30
import com.hereliesaz.graffitixr.common.timelapse.TimelapseFrame
import com.hereliesaz.graffitixr.common.timelapse.TimelapseMath
import com.hereliesaz.graffitixr.common.timelapse.TimelapseRecorder
import timber.log.Timber
import java.nio.ByteBuffer

/** Side of the camera-only thumbnail the covered-lens test reads. */
private const val PROBE_EDGE = 16

/**
 * The time-lapse's copy of the GL picture, GL thread only, without waiting on the GPU: the
 * framebuffer is scaled into a small target, read into a pixel buffer object, and mapped on a later
 * frame once its fence has signalled.
 *
 * Per captured frame: [beginFrame] after the camera is drawn and before the design, then [copy]
 * after the design and before anything that must stay out of the video.
 */
internal class TimelapseCapture {
    private var recorder: TimelapseRecorder? = null
    private var due = false
    private var fence = 0L
    private var lastTimestamp = 0L
    private var width = 0
    private var height = 0
    private var blitRefused = false
    private val picture = Target()
    private val probe = Target()

    /** Delivers a finished readback, then starts the next capture if the recorder wants one. */
    fun beginFrame(next: TimelapseRecorder?, cameraTimestampNs: Long, nowMs: Long, w: Int, h: Int) {
        deliver()
        due = false
        if (next == null || fence != 0L || w <= 0 || h <= 0) return
        // No new camera image: the camera is unavailable, and the last one is not recorded twice.
        if (cameraTimestampNs == 0L || cameraTimestampNs == lastTimestamp) return
        if (!next.claimFrame(nowMs)) return
        recorder = next
        lastTimestamp = cameraTimestampNs
        due = true
        // Camera only at this point, so a dark design cannot read as a covered lens.
        read(probe, w, h, PROBE_EDGE, PROBE_EDGE)
    }

    /** Copies what is on the framebuffer now. Does nothing unless a capture is due. */
    fun copy(w: Int, h: Int) {
        if (!due) return
        due = false
        val size = TimelapseMath.fit(w, h)
        if (!read(picture, w, h, size.width, size.height)) return
        fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
        GLES30.glFlush()
    }

    private fun read(target: Target, w: Int, h: Int, dw: Int, dh: Int): Boolean {
        val prev = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, prev, 0)
        while (GLES30.glGetError() != GLES30.GL_NO_ERROR) { /* clear stale errors */ }
        var rw = dw
        var rh = dh
        if (!blitRefused) {
            target.ensure(dw, dh)
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, prev[0])
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, target.fbo)
            GLES30.glBlitFramebuffer(0, 0, w, h, 0, 0, dw, dh, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_LINEAR)
            if (GLES30.glGetError() == GLES30.GL_NO_ERROR) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, target.fbo)
            } else {
                // A multisampled surface cannot be scaled by a blit: read it whole, scale on the encoder.
                blitRefused = true
                Timber.w("Time-lapse: framebuffer blit refused; reading full size")
            }
        }
        if (blitRefused) {
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, prev[0])
            rw = w
            rh = h
        }
        target.pack(rw, rh)
        GLES30.glReadPixels(0, 0, rw, rh, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, 0)
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, prev[0])
        if (target === picture) {
            width = rw
            height = rh
        }
        return GLES30.glGetError() == GLES30.GL_NO_ERROR
    }

    /** Hands a finished readback to the recorder; returns at once when the GPU is not done. */
    private fun deliver() {
        if (fence == 0L) return
        val status = GLES30.glClientWaitSync(fence, 0, 0)
        if (status == GLES30.GL_TIMEOUT_EXPIRED) return
        GLES30.glDeleteSync(fence)
        fence = 0L
        if (status == GLES30.GL_WAIT_FAILED) return
        val target = recorder ?: return
        // A covered lens: the frame is skipped.
        if (map(probe) { bytes -> isCovered(bytes) } == true) return
        val bitmap = map(picture) { bytes ->
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                // The surface is translucent; the video is not.
                it.setHasAlpha(false)
                it.copyPixelsFromBuffer(bytes)
            }
        } ?: return
        target.offer(TimelapseFrame(bitmap, bottomUp = true))
    }

    private fun <T> map(target: Target, use: (ByteBuffer) -> T): T? {
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, target.pbo)
        val mapped = GLES30.glMapBufferRange(
            GLES30.GL_PIXEL_PACK_BUFFER, 0, target.bytes, GLES30.GL_MAP_READ_BIT,
        ) as? ByteBuffer
        val out = mapped?.let {
            try {
                use(it)
            } catch (e: OutOfMemoryError) {
                Timber.e(e, "Time-lapse: no memory for a frame")
                null
            } finally {
                GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER)
            }
        }
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, 0)
        return out
    }

    /** Samples an evenly spaced grid of RGBA pixels, whatever size was read. */
    private fun isCovered(rgba: ByteBuffer): Boolean {
        val pixels = rgba.capacity() / 4
        val count = minOf(pixels, PROBE_EDGE * PROBE_EDGE)
        if (count == 0) return false
        // An odd step does not stay in one column of an even-width picture.
        val step = (pixels / count).let { if (it > 1 && it % 2 == 0) it - 1 else it }
        return TimelapseMath.isCameraCovered(
            IntArray(count) { i ->
                val at = i * step * 4
                val r = rgba.get(at).toInt() and 0xFF
                val g = rgba.get(at + 1).toInt() and 0xFF
                val b = rgba.get(at + 2).toInt() and 0xFF
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            },
        )
    }

    /** The GL context is gone: its names are forgotten, not deleted. */
    fun forget() {
        picture.forget()
        probe.forget()
        fence = 0L
        due = false
        blitRefused = false
    }

    fun release() {
        if (fence != 0L) GLES30.glDeleteSync(fence)
        picture.release()
        probe.release()
        forget()
        recorder = null
    }

    /** A scaled colour target and the pixel buffer it is read into. */
    private class Target {
        var fbo = 0
        private var rbo = 0
        private var w = 0
        private var h = 0
        var pbo = 0
        var bytes = 0
            private set

        fun ensure(width: Int, height: Int) {
            if (fbo != 0 && w == width && h == height) return
            val ids = IntArray(1)
            if (fbo == 0) {
                GLES30.glGenFramebuffers(1, ids, 0); fbo = ids[0]
                GLES30.glGenRenderbuffers(1, ids, 0); rbo = ids[0]
            }
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rbo)
            GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, width, height)
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, 0)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fbo)
            GLES30.glFramebufferRenderbuffer(
                GLES30.GL_DRAW_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rbo,
            )
            w = width
            h = height
        }

        /** Binds the pixel buffer, sized for [width] x [height] RGBA. */
        fun pack(width: Int, height: Int) {
            if (pbo == 0) {
                val ids = IntArray(1)
                GLES30.glGenBuffers(1, ids, 0); pbo = ids[0]
                bytes = 0
            }
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER, pbo)
            val needed = width * height * 4
            if (needed != bytes) {
                GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER, needed, null, GLES30.GL_STREAM_READ)
                bytes = needed
            }
        }

        fun release() {
            if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            if (rbo != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(rbo), 0)
            if (pbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(pbo), 0)
        }

        fun forget() {
            fbo = 0; rbo = 0; pbo = 0; w = 0; h = 0; bytes = 0
        }
    }
}
