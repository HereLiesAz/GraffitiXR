package com.hereliesaz.graffitixr.feature.ar

import com.hereliesaz.graffitixr.feature.ar.link.LinkViewFeed
import com.hereliesaz.graffitixr.feature.ar.link.offerPlanes
import android.content.Context
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.hereliesaz.graffitixr.common.model.CoopSpatialFrame
import com.hereliesaz.sphereslam.camera.CameraIntrinsics
import com.hereliesaz.sphereslam.camera.CameraIntrinsicsEstimator
import com.hereliesaz.sphereslam.camera.CaptureRotation
import com.hereliesaz.sphereslam.camera.ProjectionMatrix
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import java.nio.ByteBuffer
import kotlin.math.abs
import timber.log.Timber
import com.hereliesaz.sphereslam.camera.CameraIntrinsicsTransforms
import com.hereliesaz.sphereslam.camera.LumaFrameBufferPool

internal fun shouldHoldCoopPeerPose(
    lastFreshSolveMs: Long,
    nowMs: Long,
    maxHoldMs: Long = 400L,
): Boolean =
    lastFreshSolveMs != Long.MIN_VALUE &&
        nowMs >= lastFreshSolveMs &&
        nowMs - lastFreshSolveMs <= maxHoldMs

/**
 * CameraX tracker used when a standalone phone joins an ARCore-hosted co-op session.
 *
 * There is no KPM page in that project. The host's MobileGS doodle is therefore the visual
 * reference: PnP solves camera-from-doodle and protocol-v3 metadata composes it into the host
 * wall frame. This analyzer never creates or consumes an ARCore Session.
 */
internal class CoopPeerDoodleAnalyzer(
    private val context: Context,
    private val cameraId: String,
    private val slam: SlamManager,
    peerDoodle: ByteArray,
    private val spatialFrame: CoopSpatialFrame,
    private val onFrameTracked: (SphereSlamStandaloneFrame?) -> Unit,
    private val onDiagnostic: (String) -> Unit = {},
    /** Battery / heat safeties and Adaptive rate; a refused frame is closed unanalyzed. */
    private val frameGate: AnalysisFrameGate = AnalysisFrameGate(),
) : ImageAnalysis.Analyzer, AutoCloseable {

    private val peerBytes = peerDoodle.copyOf()
    private var directBuffer: ByteBuffer? = null
    private var lastSeq = 0f
    private var lastGood: SphereSlamStandaloneFrame? = null
    private var lastFreshSolveMs = Long.MIN_VALUE
    @Volatile private var closed = false

    init {
        require(peerBytes.isNotEmpty()) { "peer doodle required" }
        require(spatialFrame.doodleAvailable) { "spatial frame says no peer doodle" }
        slam.ensureInitialized()
        // MobileGS is process-global. A local standalone map belongs to a different coordinate
        // object and must not survive installation of peer geometry.
        slam.clearWallFeatureMap()
        slam.overlayMarkCenterLocal = null
        slam.captureAnchorCam = spatialFrame.doodleFromWall.toFloatArray()
        slam.setTrackingPoseValid(false)
        slam.alignToPeer(peerBytes)
        onDiagnostic(
            "Co-op peer tracker installed backend=${spatialFrame.hostBackend} " +
                "scale=${spatialFrame.scale} revision=${spatialFrame.anchorRevision}",
        )
    }

    // SphereSLAM LumaFrameBufferPool: no frame-sized allocation per frame. One stream, one pool.
    private val lumaPool = LumaFrameBufferPool(slots = 2)

    override fun analyze(image: ImageProxy) {
        var workStartNs = Long.MIN_VALUE
        try {
            if (closed) return
            if (!frameGate.admit(image.imageInfo.timestamp)) return
            workStartNs = android.os.SystemClock.elapsedRealtimeNanos()
            val y = image.planes.firstOrNull() ?: return
            val rawWidth = image.width
            val rawHeight = image.height
            // Full buffer, not the FILL_CENTER viewport cropRect — the same reasoning as
            // SphereSlamStandaloneTrackingAnalyzer.analyze: the screen crop is display-only.
            val crop = android.graphics.Rect(0, 0, rawWidth, rawHeight)
            if (crop.width() <= 0 || crop.height() <= 0) return
            val rotationDeg = image.imageInfo.rotationDegrees

            // Pooled: the frame is copied into the direct buffer below and never kept past analyze().
            val rotated = lumaPool.packCropAndRotate(
                source = y.buffer,
                sourceWidth = rawWidth,
                sourceHeight = rawHeight,
                rowStride = y.rowStride,
                pixelStride = y.pixelStride,
                cropLeft = crop.left,
                cropTop = crop.top,
                cropWidth = crop.width(),
                cropHeight = crop.height(),
                rotationDegrees = rotationDeg,
            )
            val rawIntrinsics = CameraIntrinsicsEstimator.estimate(
                context,
                cameraId,
                rawWidth,
                rawHeight,
            ) ?: return
            val cropped = CameraIntrinsicsTransforms.crop(
                intrinsics = rawIntrinsics,
                cropLeft = crop.left,
                cropTop = crop.top,
                cropWidth = crop.width(),
                cropHeight = crop.height(),
            )
            val ri = CaptureRotation.rotateIntrinsics(
                cropped.fx,
                cropped.fy,
                cropped.cx,
                cropped.cy,
                cropped.width.toFloat(),
                cropped.height.toFloat(),
                rotationDeg,
            )
            val intrinsics = CameraIntrinsics(
                fx = ri[0],
                fy = ri[1],
                cx = ri[2],
                cy = ri[3],
                width = rotated.width,
                height = rotated.height,
            )
            slam.setLiveIntrinsics(intrinsics.fx, intrinsics.fy, intrinsics.cx, intrinsics.cy)
            slam.setTrackingPoseValid(false)

            var buffer = directBuffer
            if (buffer == null || buffer.capacity() < rotated.bytes.size) {
                buffer = ByteBuffer.allocateDirect(rotated.bytes.size)
                directBuffer = buffer
            }
            buffer.clear()
            buffer.put(rotated.bytes)
            buffer.flip()
            slam.feedLumaFrame(buffer, rotated.width, rotated.height, image.imageInfo.timestamp)

            val reloc = slam.getRelocResult()
            val solved = CoopPeerWallPoseSolver.solve(reloc, spatialFrame)
            LinkViewFeed.session?.let { link ->
                val planes = image.planes
                link.offerPlanes(
                    tracking = true,
                    locked = link.isNewRelocLock(reloc),
                    y = planes[0].buffer, u = planes[1].buffer, v = planes[2].buffer,
                    width = rawWidth, height = rawHeight,
                    yRowStride = planes[0].rowStride, uvRowStride = planes[1].rowStride,
                    uvPixelStride = planes[1].pixelStride,
                    rotationDeg = rotationDeg,
                    sensorIntrinsics = floatArrayOf(rawIntrinsics.fx, rawIntrinsics.fy, rawIntrinsics.cx, rawIntrinsics.cy),
                )
            }
            if (solved != null && solved.seq != lastSeq) {
                lastSeq = solved.seq
                val projection = ProjectionMatrix.buildFrom(intrinsics)
                val tracked = SphereSlamStandaloneFrame(
                    viewMatrix = solved.viewMatrix,
                    projMatrix = projection,
                    frameIntrinsics = intrinsics,
                    frameAspect = rotated.width.toFloat() / rotated.height.toFloat(),
                    frameHeightPixels = rotated.height,
                    timestampNs = image.imageInfo.timestamp,
                    pageNo = -1,
                    reprojectionError = -1f,
                    inlierCount = solved.inliers,
                    unitsPerPixel = unitsPerPixel(
                        solved.viewMatrix,
                        projection,
                        rotated.height,
                    ),
                    observationAgeMs = null,
                    matchDurationMs = 0f,
                    source = SphereSlamStandalonePoseSource.PEER_DOODLE,
                )
                lastGood = tracked
                lastFreshSolveMs = android.os.SystemClock.elapsedRealtime()
                onFrameTracked(tracked)
                return
            }

            // Native relocalization is intentionally throttled/asynchronous, so a tiny hold prevents
            // flashing between worker solves. It MUST be bounded: after the same 400 ms window used
            // by the normal standalone visual bridge, the pose is stale camera state and keeping it
            // would make the mural ride the screen after the peer target leaves view.
            val nowMs = android.os.SystemClock.elapsedRealtime()
            val held = lastGood?.takeIf {
                shouldHoldCoopPeerPose(
                    lastFreshSolveMs = lastFreshSolveMs,
                    nowMs = nowMs,
                    maxHoldMs = MAX_PEER_POSE_HOLD_MS,
                )
            }
            if (held == null) lastGood = null
            onFrameTracked(held)
        } catch (t: Throwable) {
            if (!closed) {
                Timber.w(t, "Co-op peer doodle analysis failed")
                onDiagnostic("Co-op peer tracker failure=${t.javaClass.simpleName}")
                onFrameTracked(null)
            }
        } finally {
            image.close()
            if (workStartNs != Long.MIN_VALUE) {
                frameGate.onWorkDone(android.os.SystemClock.elapsedRealtimeNanos() - workStartNs)
            }
        }
    }

    private fun unitsPerPixel(view: FloatArray, projection: FloatArray, frameHeight: Int): Float {
        if (frameHeight <= 0 || projection[5] == 0f) return 0f
        val depth = abs(view[14])
        return depth * 2f * (1f / projection[5]) / frameHeight.toFloat()
    }

    private companion object {
        const val MAX_PEER_POSE_HOLD_MS = 400L
    }

    override fun close() {
        closed = true
        slam.setTrackingPoseValid(false)
        directBuffer = null
        lastGood = null
    }
}
