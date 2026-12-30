package com.hereliesaz.graffitixr.core.collaboration.wire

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
    fun `Delta and GuestOp round-trip with Steps plan`() {
        val plan = com.hereliesaz.graffitixr.common.model.StepPlan(
            source = com.hereliesaz.graffitixr.common.model.StepSource.SHEETS,
            tones = 6, current = 2, done = setOf(0, 1), coverUnder = false,
            picture = "picture-key", on = true,
        )
        val delta = DeltaPayload(seq = 9L, op = Op.StepPlanChange(plan))
        assertEquals(delta, OpCodec.decode<DeltaPayload>(OpCodec.encode(delta)))
        val guest = GuestOpPayload(guestInstance = "g1", guestSeq = 5L, op = Op.StepPlanChange(plan))
        assertEquals(guest, OpCodec.decode<GuestOpPayload>(OpCodec.encode(guest)))
    }

    @Test
    fun `Bye round-trips with each reason`() {
        CoopSessionState.EndReason.entries.forEach { reason ->
            val original = ByePayload(reason)
            assertEquals(original, OpCodec.decode<ByePayload>(OpCodec.encode(original)))
        }
    }
}
