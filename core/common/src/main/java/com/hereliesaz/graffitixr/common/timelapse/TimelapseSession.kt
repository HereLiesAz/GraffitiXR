package com.hereliesaz.graffitixr.common.timelapse

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.Executor

/** Why a session ended. */
enum class TimelapseStop { USER, MODE_CHANGE, BACKGROUND, LOW_STORAGE, ERROR }

/** What became of a session. */
sealed interface TimelapseResult {
    data class Saved(val frames: Int, val stop: TimelapseStop) : TimelapseResult

    /** Stopped before a frame was taken: nothing is left in the gallery. */
    data class Empty(val stop: TimelapseStop) : TimelapseResult

    /** Refused to start: too little free space. */
    data object NoSpace : TimelapseResult

    data object Failed : TimelapseResult
}

/** [tag] is what the caller started the session for (the editor mode). */
data class TimelapseState(val recording: Boolean = false, val tag: String? = null, val frames: Int = 0)

/** Where frames go. Used from the session's executor only. */
interface TimelapseSink<F> {
    fun write(frame: F)

    /** The next frame written carries [marker]. */
    fun mark(marker: TimelapseMarker) {}

    /** Finalises the file, keeping it only if a frame reached it. False if it could not be kept. */
    fun close(): Boolean
}

/**
 * One time-lapse at a time: paces the capture, hands frames to the sink on [executor] (which must run
 * tasks one at a time, in order) and finalises the file whatever ends the session.
 *
 * A producer asks [claimFrame] when it could capture, and answers a true with one [offer]. Every
 * offered frame is passed to [discard] once the session is done with it.
 */
class TimelapseSession<F>(
    private val executor: Executor,
    private val openSink: (F) -> TimelapseSink<F>,
    private val freeBytes: () -> Long,
    private val discard: (F) -> Unit = {},
    private val onResult: (TimelapseResult) -> Unit = {},
    private val intervalMs: Long = TIMELAPSE_INTERVAL_MS,
    private val minFreeBytes: Long = TIMELAPSE_MIN_FREE_BYTES,
) {
    private val lock = Any()
    private val _state = MutableStateFlow(TimelapseState())
    val state: StateFlow<TimelapseState> = _state.asStateFlow()

    /** Set while the phone is covered or pocketed: no frame is taken. */
    @Volatile var covered: Boolean = false

    // Guarded by [lock].
    private var epoch = 0
    private var lastClaimMs: Long? = null
    private var inFlight = false

    // Executor only.
    private var sink: TimelapseSink<F>? = null
    private var open = false
    private var frames = 0
    private var marker: TimelapseMarker? = null

    /** Marks the next frame taken; a newer mark replaces one still waiting. Nothing when not recording. */
    fun mark(marker: TimelapseMarker) {
        synchronized(lock) {
            if (_state.value.recording) executor.execute { this.marker = marker }
        }
    }

    fun start(tag: String? = null) {
        if (_state.value.recording) return
        if (freeBytes() < minFreeBytes) {
            onResult(TimelapseResult.NoSpace)
            return
        }
        synchronized(lock) {
            epoch++
            lastClaimMs = null
            covered = false
            _state.value = TimelapseState(recording = true, tag = tag)
            executor.execute {
                open = true
                frames = 0
                sink = null
                marker = null
            }
        }
    }

    /** True at most once per interval, while recording, uncovered and not still encoding. */
    fun claimFrame(nowMs: Long): Boolean = synchronized(lock) {
        val last = lastClaimMs
        if (!_state.value.recording || covered || inFlight || (last != null && nowMs - last < intervalMs)) {
            false
        } else {
            lastClaimMs = nowMs
            true
        }
    }

    fun offer(frame: F) {
        synchronized(lock) {
            if (!_state.value.recording || covered || inFlight) {
                discard(frame)
                return
            }
            inFlight = true
            val of = epoch
            executor.execute { encode(frame, of) }
        }
    }

    fun stop(reason: TimelapseStop) {
        synchronized(lock) {
            if (!_state.value.recording) return
            _state.update { it.copy(recording = false) }
            executor.execute { finish(reason) }
        }
    }

    private fun encode(frame: F, of: Int) {
        try {
            if (!open) return
            if (freeBytes() < minFreeBytes) {
                end(of, TimelapseStop.LOW_STORAGE)
                return
            }
            val target = sink ?: openSink(frame).also { sink = it }
            marker?.let { target.mark(it) }
            marker = null
            target.write(frame)
            frames++
            synchronized(lock) { if (of == epoch) _state.update { it.copy(frames = frames) } }
        } catch (e: Exception) {
            timber.log.Timber.e(e, "Time-lapse: frame failed")
            end(of, TimelapseStop.ERROR)
        } catch (e: OutOfMemoryError) {
            timber.log.Timber.e(e, "Time-lapse: out of memory")
            end(of, TimelapseStop.ERROR)
        } finally {
            discard(frame)
            synchronized(lock) { inFlight = false }
        }
    }

    /** A stop decided on the executor. */
    private fun end(of: Int, reason: TimelapseStop) {
        synchronized(lock) { if (of == epoch) _state.update { it.copy(recording = false) } }
        finish(reason)
    }

    private fun finish(reason: TimelapseStop) {
        if (!open) return
        open = false
        val target = sink
        sink = null
        val kept = try {
            target?.close() ?: false
        } catch (e: Exception) {
            timber.log.Timber.e(e, "Time-lapse: could not finalise")
            false
        }
        onResult(
            when {
                frames > 0 && kept -> TimelapseResult.Saved(frames, reason)
                frames > 0 || reason == TimelapseStop.ERROR -> TimelapseResult.Failed
                else -> TimelapseResult.Empty(reason)
            },
        )
    }
}
