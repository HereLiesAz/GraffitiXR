package com.hereliesaz.graffitixr.core.collaboration.wire

import com.hereliesaz.graffitixr.common.model.StepSource
import com.hereliesaz.graffitixr.common.model.CoopSessionState
import com.hereliesaz.graffitixr.common.model.CoopTrackingBackend
import com.hereliesaz.graffitixr.core.collaboration.testSpatialFrame
import com.hereliesaz.graffitixr.common.model.Layer
import com.hereliesaz.graffitixr.common.model.Op
import org.junit.Assert.assertEquals
import org.junit.Test

class OpCodecTest {

    @Test
    fun `Hello round-trips`() {
        val original = HelloPayload(
            guestNonce = ByteArray(16) { it.toByte() },
            proof = ByteArray(32) { (it * 3).toByte() },
            clientVersion = 3,
            deviceName = "Pixel",
            localBackend = CoopTrackingBackend.SPHERESLAM,
        )
        assertEquals(original, OpCodec.decode<HelloPayload>(OpCodec.encode(original)))
    }

    @Test
    fun `HelloOk round-trips`() {
        val original = HelloOkPayload(
            sessionId = "sid",
            protocolVersion = 3,
            hostNonce = ByteArray(16) { (it + 1).toByte() },
            hostProof = ByteArray(32) { (it * 5).toByte() },
        )
        assertEquals(original, OpCodec.decode<HelloOkPayload>(OpCodec.encode(original)))
    }

    @Test
    fun `HelloRejected round-trips with each reason`() {
        HelloRejectedPayload.RejectReason.entries.forEach { reason ->
            val original = HelloRejectedPayload(reason)
            assertEquals(original, OpCodec.decode<HelloRejectedPayload>(OpCodec.encode(original)))
        }
    }

    @Test
    fun `BulkBegin round-trips`() {
        val original = BulkBeginPayload("p1", 5, 1024, 4096, testSpatialFrame())
        assertEquals(original, OpCodec.decode<BulkBeginPayload>(OpCodec.encode(original)))
    }

    @Test
    fun `Delta round-trips with DesignReplace op`() {
        val original = DeltaPayload(seq = 42L, op = Op.DesignReplace(Layer(id = "L1", name = "one")))
        assertEquals(original, OpCodec.decode<DeltaPayload>(OpCodec.encode(original)))
    }

    @Test
    fun `Delta and GuestOp round-trip with WallWidth op`() {
        val delta = DeltaPayload(seq = 7L, op = Op.WallWidth(4.25f))
        assertEquals(delta, OpCodec.decode<DeltaPayload>(OpCodec.encode(delta)))
        val guestOp = GuestOpPayload(guestInstance = "g1", guestSeq = 3L, op = Op.WallWidth(12.5f))
        assertEquals(guestOp, OpCodec.decode<GuestOpPayload>(OpCodec.encode(guestOp)))
    }

    @Test
    fun `Delta and GuestOp round-trip with SurfaceOutline op, empty included`() {
        val pts = listOf(0f, 0f, 4f, 0f, 4f, 3f, 0f, 3f)
        val delta = DeltaPayload(seq = 8L, op = Op.SurfaceOutline(pts))
        assertEquals(delta, OpCodec.decode<DeltaPayload>(OpCodec.encode(delta)))
        val cleared = GuestOpPayload(guestInstance = "g1", guestSeq = 4L, op = Op.SurfaceOutline(emptyList()))
        assertEquals(cleared, OpCodec.decode<GuestOpPayload>(OpCodec.encode(cleared)))
    }

    @Test
    fun `Bye round-trips with each reason`() {
        CoopSessionState.EndReason.entries.forEach { reason ->
            val original = ByePayload(reason)
            assertEquals(original, OpCodec.decode<ByePayload>(OpCodec.encode(original)))
        }
    }

    @Test
    fun `Delta and GuestOp round-trip with the Learning ops`() {
        val share = Op.StepShare(StepSource.TONES, 4, 1, listOf(0), true, true, emptyList(), List(64) { 10 }, 1f)
        val delta = DeltaPayload(seq = 9L, op = share)
        assertEquals(delta, OpCodec.decode<DeltaPayload>(OpCodec.encode(delta)))
        val guestOp = GuestOpPayload(guestInstance = "g1", guestSeq = 5L, op = share)
        assertEquals(guestOp, OpCodec.decode<GuestOpPayload>(OpCodec.encode(guestOp)))
        val strokes = DeltaPayload(seq = 12L, op = Op.StepLines("2.a;1.b", listOf(0, 1), listOf(listOf(0, 0, 9, 9), listOf(1, 2, 3, 4))))
        assertEquals(strokes, OpCodec.decode<DeltaPayload>(OpCodec.encode(strokes)))
        val onLines = DeltaPayload(seq = 13L, op = share.copy(linesAvailable = true, line = 3, lineDone = listOf(0, 1), lineKey = "2.a",
            colours = true, keepDoodle = true))
        assertEquals(onLines, OpCodec.decode<DeltaPayload>(OpCodec.encode(onLines)))
        val sheets = share.copy(source = StepSource.SHEETS, sheets = listOf(0xFF000000L, 0xFFFFFFFFL), coverUnder = false)
        val sheetDelta = DeltaPayload(seq = 11L, op = sheets)
        assertEquals(sheetDelta, OpCodec.decode<DeltaPayload>(OpCodec.encode(sheetDelta)))
        val covered = DeltaPayload(seq = 10L, op = share.copy(covered = 0))
        assertEquals(covered, OpCodec.decode<DeltaPayload>(OpCodec.encode(covered)))
    }
}
