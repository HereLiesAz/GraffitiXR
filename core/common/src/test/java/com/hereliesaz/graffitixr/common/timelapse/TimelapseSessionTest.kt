package com.hereliesaz.graffitixr.common.timelapse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class TimelapseSessionTest {

    private class Sink : TimelapseSink<String> {
        val written = mutableListOf<String>()
        var closed = 0
        var fail = false
        override fun mark(marker: TimelapseMarker) {
            written += "mark " + marker.label
        }

        override fun write(frame: String) {
            if (fail) throw IllegalStateException("encoder")
            written += frame
        }

        override fun close(): Boolean {
            closed++
            return written.isNotEmpty()
        }
    }

    private val sink = Sink()
    private val results = mutableListOf<TimelapseResult>()
    private val discarded = mutableListOf<String>()
    private var free = Long.MAX_VALUE
    private var opened = 0

    private fun session(executor: Executor = Executor { it.run() }) = TimelapseSession<String>(
        executor = executor,
        openSink = { opened++; sink },
        freeBytes = { free },
        discard = { discarded += it },
        onResult = { results += it },
    )

    @Test
    fun `a mark goes onto the next frame only, and only while recording`() {
        val s = session()
        s.mark(TimelapseMarker("1/3", 0))
        s.start()
        s.offer("a")
        s.mark(TimelapseMarker("1/3", 0))
        s.mark(TimelapseMarker("2/3", 0))
        s.offer("b")
        s.offer("c")
        assertEquals(listOf("a", "mark 2/3", "b", "c"), sink.written)
    }

    @Test
    fun `coats are numbered and the whole picture is ticked`() {
        val swatches = listOf(1L, 2L)
        assertEquals(TimelapseMarker("2/2", 2L), TimelapseMarker.coat(1, swatches))
        assertEquals("✓", TimelapseMarker.coat(2, swatches)?.label)
        assertEquals(null, TimelapseMarker.coat(0, emptyList()))
    }

    @Test
    fun `off unless started`() {
        val s = session()
        assertFalse(s.claimFrame(0))
        s.offer("a")
        assertEquals(0, opened)
        assertEquals(listOf("a"), discarded)
    }

    @Test
    fun `one frame every two seconds`() {
        val s = session()
        s.start()
        assertTrue(s.claimFrame(10_000))
        assertFalse(s.claimFrame(11_999))
        assertTrue(s.claimFrame(12_000))
    }

    @Test
    fun `stop finalises once and reports the frames`() {
        val s = session()
        s.start("AR")
        s.offer("a")
        s.offer("b")
        assertEquals(2, s.state.value.frames)
        s.stop(TimelapseStop.BACKGROUND)
        s.stop(TimelapseStop.USER)
        assertEquals(1, sink.closed)
        assertEquals(listOf<TimelapseResult>(TimelapseResult.Saved(2, TimelapseStop.BACKGROUND)), results)
        assertFalse(s.state.value.recording)
    }

    @Test
    fun `a covered phone takes no frame`() {
        val s = session()
        s.start()
        s.covered = true
        assertFalse(s.claimFrame(0))
        s.offer("a")
        assertTrue(sink.written.isEmpty())
        s.covered = false
        assertTrue(s.claimFrame(2_000))
    }

    @Test
    fun `no new frame is claimed while one is still encoding`() {
        val queue = ArrayDeque<Runnable>()
        val s = session { queue.add(it) }
        s.start()
        assertTrue(s.claimFrame(0))
        s.offer("a")
        assertFalse(s.claimFrame(5_000))
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertTrue(s.claimFrame(5_000))
    }

    @Test
    fun `a frame offered before stop is written before the file closes`() {
        val queue = ArrayDeque<Runnable>()
        val s = session { queue.add(it) }
        s.start()
        s.offer("a")
        s.stop(TimelapseStop.USER)
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals(listOf("a"), sink.written)
        assertEquals(listOf<TimelapseResult>(TimelapseResult.Saved(1, TimelapseStop.USER)), results)
    }

    @Test
    fun `low storage ends the session and keeps what it has`() {
        val s = session()
        s.start()
        s.offer("a")
        free = 0
        s.offer("b")
        assertFalse(s.state.value.recording)
        assertEquals(listOf<TimelapseResult>(TimelapseResult.Saved(1, TimelapseStop.LOW_STORAGE)), results)
    }

    @Test
    fun `an encoder error still finalises the earlier frames`() {
        val s = session()
        s.start()
        s.offer("a")
        sink.fail = true
        s.offer("b")
        assertEquals(1, sink.closed)
        assertEquals(listOf<TimelapseResult>(TimelapseResult.Saved(1, TimelapseStop.ERROR)), results)
        assertEquals(listOf("a", "b"), discarded)
    }

    @Test
    fun `stopping before the first frame leaves nothing`() {
        val s = session()
        s.start()
        s.stop(TimelapseStop.MODE_CHANGE)
        assertEquals(0, opened)
        assertEquals(listOf<TimelapseResult>(TimelapseResult.Empty(TimelapseStop.MODE_CHANGE)), results)
    }

    @Test
    fun `it does not start without space`() {
        free = 0
        val s = session()
        s.start()
        assertFalse(s.state.value.recording)
        assertEquals(listOf<TimelapseResult>(TimelapseResult.NoSpace), results)
    }
}
