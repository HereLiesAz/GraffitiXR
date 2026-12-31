// FILE: feature/ar/src/main/java/com/hereliesaz/graffitixr/feature/ar/rendering/ArRenderer.kt
package com.hereliesaz.graffitixr.feature.ar.rendering

import com.hereliesaz.graffitixr.feature.ar.link.offerPlanes
import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import com.hereliesaz.graffitixr.common.model.ScanPhase
import com.hereliesaz.graffitixr.nativebridge.YuvConverter
import com.hereliesaz.graffitixr.feature.ar.AnchorLockTracker
import com.hereliesaz.graffitixr.feature.ar.DisplayRotationHelper
import com.hereliesaz.graffitixr.feature.ar.anchor.AnchorOrchestrator
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import timber.log.Timber
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.concurrent.withLock

private const val SPHERESLAM_STATUS_FRESH_NS = 1_000_000_000L

/** Result of [ArRenderer.requestResume]/[ArRenderer.requestPause]. */
sealed class SessionLifecycleOutcome {
    /** Session.resume()/pause() ran to completion. */
    object Applied : SessionLifecycleOutcome()
    /** No live session to act on (never attached, or detached) — not an error. */
    object NoSession : SessionLifecycleOutcome()
    /** The GL thread held [ArRenderer]'s session lock (wedged inside onDrawFrame) past the timeout. */
    object LockTimeout : SessionLifecycleOutcome()
    /** ARCore itself rejected the call (e.g. CameraNotAvailableException). */
    data class Failed(val error: Exception) : SessionLifecycleOutcome()
}

class ArRenderer(
    private val context: Context,
    private val slamManager: SlamManager,
    // Last arg is the camera→point distance (meters) at the tapped pixel, or -1f when unavailable.
    private val onDoodleCaptured: (Bitmap, Int, Int, ByteBuffer?, Int, Int, Int, FloatArray?, FloatArray, Int, Float, FloatArray?, com.hereliesaz.graffitixr.common.model.CaptureEnvironment) -> Unit,
    private val onTrackingUpdated: (Boolean, Int, Boolean, Float, Float, Triple<Float, Float, Float>?, Boolean, Float) -> Unit,
    private val onLightUpdated: (Float) -> Unit,
    private val onDiag: (String) -> Unit = {},
    // Fired on the GL thread when a requested target capture threw before reaching onDoodleCaptured,
    // so the ViewModel can drop the request (otherwise isCaptureRequested stays up forever and no
    // later tap can re-arm it) and tell the artist.
    private val onCaptureFailed: (Throwable) -> Unit = {},
    // Fired once on the GL thread immediately after the primary anchor is
    // created. The ViewModel uses this to flip ArUiState.isAnchorEstablished,
    // which in turn unlocks the Design rail and advances scanPhase to COMPLETE.
    private val onAnchorEstablished: () -> Unit = {},
    // Fired once on the GL thread the first time a tracking plane is found. The
    // ViewModel flips ArUiState.planeDetected so first-run onboarding can drop
    // the "move your device" guidance once a surface exists.
    private val onPlaneDetected: () -> Unit = {},
    // First-run walkthrough: fires once when the fused pose has held one spot long
    // enough to place the user's artwork. No-op outside the walkthrough's detect
    // phase (doodleLockActive false).
    private val onDoodleLocked: () -> Unit = {},
    // Fired from the GL thread when a torch request was rejected by ARCore (no flash unit, or a
    // camera config that can't drive one), so the UI can drop the toggle instead of latching a
    // light that never came on.
    private val onFlashlightUnavailable: () -> Unit = {},
    // Fired from the GL thread when the artwork's footprint appears or changes size — the artist
    // placed a design, or pinched one. IMPLEMENTATION.md 2.2/2.4: this is where the doodle
    // actually gets partitioned, because target creation is what establishes the anchor the artwork
    // sits on, so a capture has no footprint to partition against.
    //
    // Edge-triggered on the EFFECTIVE (scale-included) half-extents: the renderer knows when the
    // number moved and the ViewModel does not, so filtering here costs one float compare a frame and
    // saves a listener that would otherwise have to poll. It is a FILTER, not a debounce — a live
    // pinch still fires every frame, and collapsing that is the consumer's job.
    private val onDesignFootprintChanged:
        (com.hereliesaz.graffitixr.feature.ar.anchor.DoodlePartition.DesignFootprint) -> Unit = {},
) : GLSurfaceView.Renderer {

    /**
     * When true the render loop early-returns on the next tick instead of
     * driving ARCore. Set by ArViewModel.exitArMode() so that mode-exit is
     * effectively instantaneous from the user's perspective even if the
     * session cleanup coroutine hasn't completed yet.
     */
    @Volatile var isDestroying: Boolean = false

    /** The time-lapse this renderer records into while one is running. Set from the UI. */
    @Volatile var timelapse: com.hereliesaz.graffitixr.common.timelapse.TimelapseRecorder? = null
    private val timelapseCapture = TimelapseCapture()

    private val backgroundScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val sessionLock = ReentrantLock()

    /**
     * The live ARCore session, or null when detached. @Volatile because [destroy] may null this
     * WITHOUT holding [sessionLock] (when the GL thread is wedged inside [onDrawFrame] holding the
     * lock, blocking on it would freeze the caller — see [destroy]). [onDrawFrame] reads it exactly
     * once into a local under the lock, so a concurrent null is observed cleanly on the next frame.
     */
    @Volatile var session: Session? = null
        private set

    /**
     * Latest ARCore [Frame] snapshot, refreshed each tick. Read-only for off-thread
     * callers (e.g. UI hit-testing); may be null before the first successful update.
     */
    /**
     * Latest ARCore frame snapshot. WARNING: do NOT call Session/Frame methods on this from off
     * the GL thread — ARCore is not thread-safe and a hitTest here racing update() corrupts
     * native state. For hit tests, use [requestHitTest], which runs on the GL thread under
     * [sessionLock]. [AtomicReference] only makes the REFERENCE itself safe to read cross-thread;
     * it does not make the [Frame] object it points to safe to call methods on — see
     * [latestFrameTimestampNs] for the one piece of it ([Frame.getTimestamp]) that is meant to be
     * read off-thread.
     */
    val latestFrame: AtomicReference<Frame?> = AtomicReference(null)

    /**
     * Timestamp (ns) of the most recently processed ARCore frame, or 0 if none has arrived yet —
     * a plain `@Volatile Long` cached by the GL thread alongside [latestFrame], specifically so
     * off-thread callers (e.g. [com.hereliesaz.graffitixr.feature.ar.lastArFrameTimestampNs],
     * polled ~1 Hz from a Compose coroutine to report camera-feeding health) never need to touch
     * the [Frame] object itself. Reading `latestFrame.get()?.timestamp` directly used to call
     * [Frame.getTimestamp] — a native ARCore call — from whatever thread the poller ran on, which
     * is exactly what the warning on [latestFrame] says not to do: the AtomicReference makes the
     * REFERENCE safe to hand across threads, not the native call inside it. This field is written
     * only from the GL thread (same place [latestFrame] is set) and is a plain value type, so
     * reading it off-thread touches no ARCore native state at all.
     */
    @Volatile var latestFrameTimestampNs: Long = 0L
        private set

    private class PendingHitTest(
        val x: Float,
        val y: Float,
        val result: kotlinx.coroutines.CompletableDeferred<FloatArray?>
    )
    private val hitTestQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingHitTest>()

    /**
     * Thread-safe ARCore hit test: the request is queued and executed inside the next
     * [onDrawFrame] under [sessionLock], serialized with update()/configure() like every other
     * Session access. Completes with the hit pose translation (x, y, z) or null (no hit, no
     * session, or renderer destroyed). Callers should await with a timeout — if the render loop
     * is paused, no frame will arrive to serve the request.
     */
    /** The GL surface's centre in pixels, for a centre hit test; null before the surface has a size. */
    fun viewCenter(): Pair<Float, Float>? =
        if (surfaceWidth > 0 && surfaceHeight > 0) surfaceWidth / 2f to surfaceHeight / 2f else null

    /** The last tracked camera position (x, y, z) and viewing direction (x, y, z), world metres; null before tracking. */
    @Volatile var latestCameraPose: FloatArray? = null
        private set

    fun requestHitTest(x: Float, y: Float): kotlinx.coroutines.Deferred<FloatArray?> {
        val d = kotlinx.coroutines.CompletableDeferred<FloatArray?>()
        if (isDestroying || session == null) {
            d.complete(null)
            return d
        }
        hitTestQueue.add(PendingHitTest(x, y, d))
        return d
    }

    private fun drainHitTestQueue(frame: Frame) {
        while (true) {
            val req = hitTestQueue.poll() ?: break
            val translation = try {
                selectHitTestTranslation(frame, req.x, req.y)
            } catch (e: Exception) {
                Timber.w(e, "queued hitTest failed")
                null
            }
            req.result.complete(translation)
        }
    }

    /**
     * Picks the best `Frame.hitTest` result at ([x], [y]) instead of blindly taking `hits[0]`: prefer
     * a `Plane` hit inside its polygon, else a `DepthPoint`/`Point` hit, else the nearest hit — same
     * preference order as the anchor-establishment hit-test below, and for the same reason: `hits[0]`
     * is the closest result, which is usually a stray feature point in front of the wall rather than
     * the wall itself. Also rejects anything outside a sane 0.1-10 m range, matching the bound used
     * there. Returns null when nothing qualifies (no hits, or the chosen hit is out of range).
     *
     * This feeds [requestHitTest] → `ArViewModel.arCoreHitTestToWorld` → calibration-tap point
     * collection, so a bad hit here doesn't corrupt data (there's a downstream sanity check on the
     * collected points) — it just makes calibration silently fail and forces a re-tap.
     */
    private fun selectHitTestTranslation(frame: Frame, x: Float, y: Float): FloatArray? {
        val hits = frame.hitTest(x, y)
        var chosen: com.google.ar.core.HitResult? = null
        for (h in hits) {
            val t = h.trackable
            if (t is com.google.ar.core.Plane && t.isPoseInPolygon(h.hitPose)) { chosen = h; break }
            if (chosen == null && (t is com.google.ar.core.DepthPoint || t is com.google.ar.core.Point ||
                    t is com.google.ar.core.StreetscapeGeometry)) chosen = h
        }
        if (chosen == null) chosen = hits.firstOrNull()
        val hit = chosen ?: return null

        val pose = hit.hitPose
        val camPose = frame.camera.pose
        val dx = pose.tx() - camPose.tx()
        val dy = pose.ty() - camPose.ty()
        val dz = pose.tz() - camPose.tz()
        val dist = Math.sqrt((dx * dx + dy * dy + dz * dz).toDouble())
        if (dist !in 0.1..10.0) return null
        return pose.translation
    }

    private fun failPendingHitTests() {
        while (true) {
            val req = hitTestQueue.poll() ?: break
            req.result.complete(null)
        }
        failPendingWallPoints()
    }

    // Measure (BACKLOG Phase 6 step 1): taps resolved against the plane the design is drawn on.
    private class PendingWallPoint(
        val x: Float,
        val y: Float,
        val planeLocal: FloatArray?,
        val result: kotlinx.coroutines.CompletableDeferred<WallPoint?>,
    )
    private val wallPointQueue = java.util.concurrent.ConcurrentLinkedQueue<PendingWallPoint>()

    /**
     * A measured wall point and the wall plane it was taken on, both relative to the UNFUSED ARCore
     * consensus anchor (so fusion corrections cannot move either).
     *
     * @property local the hit (x, y, z), metres, anchor-local.
     * @property planeLocal the wall frame (local z = 0 is the plane), anchor-local, 4x4 column-major.
     */
    class WallPoint(val local: FloatArray, val planeLocal: FloatArray)

    /**
     * Resolve normalised screen point ([nx], [ny]) — [0,1], y down, relative to the AR view — to a
     * point on the wall. With [planeLocal] null the plane is the one the design is drawn on right
     * now; pass the FIRST point's [WallPoint.planeLocal] for the second tap so both points lie on one
     * plane even if fusion re-orients the drawn frame between taps. Served on the next frame after
     * the overlay base frame is computed; completes null with no trustworthy wall frame, a
     * grazing/out-of-range ray, or a destroyed renderer. Await with a timeout.
     */
    fun requestWallPoint(nx: Float, ny: Float, planeLocal: FloatArray? = null): kotlinx.coroutines.Deferred<WallPoint?> {
        val d = kotlinx.coroutines.CompletableDeferred<WallPoint?>()
        if (isDestroying || session == null) {
            d.complete(null)
            return d
        }
        wallPointQueue.add(PendingWallPoint(nx, ny, planeLocal?.copyOf(), d))
        return d
    }

    private fun failPendingWallPoints() {
        while (true) {
            val req = wallPointQueue.poll() ?: break
            req.result.complete(null)
        }
    }

    // --- Surface outline overlay ---------------------------------------------------------------
    // Corners (flat frame-local x/y) the UI wants projected to screen each frame. [outlinePlaneLocal]
    // non-null = an in-progress session's plane, carried through the unfused backbone; null = the drawn
    // overlay base frame (a saved outline). Delivered on the GL thread, throttled, only while set.
    @Volatile private var outlinePoints: FloatArray = FloatArray(0)
    @Volatile private var outlinePlaneLocal: FloatArray? = null
    @Volatile var onOutlineScreen: ((FloatArray) -> Unit)? = null

    fun setOutlineOverlay(points: FloatArray, planeLocal: FloatArray?) {
        outlinePoints = points.copyOf()
        outlinePlaneLocal = planeLocal?.copyOf()
    }

    // The project's saved outline, handed to the native map as a mask (drops and stops growing features
    // on the wall outside the shape). Re-sent every OUTLINE_MASK_PERIOD frames while the wall frame is
    // trustworthy: the anchor, its rotation correction and the engine all restart over a session, and
    // a re-send of an unchanged outline costs nothing and changes nothing native-side.
    @Volatile var surfaceOutlineProvider: (() -> List<Float>?)? = null

    /** Paint-stage curtain: share (0..1) of the screen width hidden from the left (or right) edge. */
    @Volatile var curtainFraction: Float = 0f
    @Volatile var curtainEdge: com.hereliesaz.graffitixr.common.gesture.CurtainEdge =
        com.hereliesaz.graffitixr.common.gesture.CurtainEdge.LEFT
    private var outlineMaskSent = false

    private val TRANSIENT_MASK_PERIOD = 10
    private val TRANSIENT_LABELS = setOf(
        com.google.ar.core.SemanticLabel.PERSON.ordinal,
        com.google.ar.core.SemanticLabel.VEHICLE.ordinal,
        com.google.ar.core.SemanticLabel.TREE.ordinal,
    )

    // --- Edges-only tracking (saved surface edges, no Doodle) -------------------------------------
    // The edges are then the tracking target: native keeps the outline in the overlay base frame E itself
    // (the corners as (x, y, 0)), reads E's earth-frame record to find a fresh session's camera, and is told
    // E's world pose each few frames while the anchor is trusted so the paint grid has a camera pose without
    // a Doodle solve. See anchor/EdgeFrame.kt and MobileGS::runEdgesOnlyPass.
    /** True when the project has saved edges and no Doodle. Set by the view model. */
    @Volatile var edgesOnlyProvider: (() -> Boolean)? = null

    /**
     * The overlay base frame's earth-frame record ([com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.earthFrameRecord])
     * as of a few frames ago, or null when there is no trusted anchor or no fresh compass attitude. What
     * the view model writes with the outline when the artist saves the edges.
     */
    @Volatile var latestEdgeEarthFrame: FloatArray? = null
    private var edgesWorldFrameSent = false
    private var edgesOutlineSentKey = 0
    private var edgeAnchorCamGeneration = -1L

    /** GL thread, after [overlayBaseScratch] is final for this frame. */
    private fun serveEdgesOnly(viewMatrix: FloatArray) {
        val trusted = anchorEstablished && overlayRotationCorrectionApplied && !overlayRotationCorrectionPending
        if (!trusted) latestEdgeEarthFrame = null
        // A paused session's view is frozen while the compass is live: the pair would describe no real pose.
        // The record, whenever the frame can be trusted: the edges are saved from a session that has no
        // Doodle yet, so this cannot wait for the edges-only state to be on.
        if (trusted && isTrackingNow && frameCount % 15 == 3) {
            val att = relocAttitude?.invoke()
                ?.takeIf { it.ageNs(android.os.SystemClock.elapsedRealtimeNanos()) <= com.hereliesaz.graffitixr.feature.ar.RelocAttitude.MAX_AGE_NS }
            latestEdgeEarthFrame = att?.let {
                com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.earthFrameRecord(
                    overlayBaseScratch,
                    viewMatrix,
                    com.hereliesaz.graffitixr.feature.ar.RelocAttitude.earthFromCvCamera(
                        it.quaternion,
                        com.hereliesaz.sphereslam.attitude.DeviceCameraRotation.cameraFromDeviceForDisplayFrame(
                            displayRotationHelper.getRotation() * 90,
                        ),
                    ),
                )
            } ?: latestEdgeEarthFrame
        }
        if (edgesOnlyProvider?.invoke() != true) {
            if (edgesWorldFrameSent) { slamManager.setEdgesWorldFromFrame(null); edgesWorldFrameSent = false }
            edgesOutlineSentKey = 0
            return
        }
        // The outline in E itself: sent whether or not the anchor exists yet, because the relock that
        // creates the anchor needs it.
        val pts = surfaceOutlineProvider?.invoke()?.toFloatArray()
        if (pts != null && pts.size >= 6) {
            val key = pts.contentHashCode()
            if (key != edgesOutlineSentKey || frameCount % OUTLINE_MASK_PERIOD == 7) {
                if (slamManager.setSurfaceOutline(com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.cornersXyz(pts))) {
                    edgesOutlineSentKey = key
                }
            }
        }
        if (trusted && isTrackingNow) {
            if (frameCount % 2 == 0) {
                slamManager.setEdgesWorldFromFrame(overlayBaseScratch)
                edgesWorldFrameSent = true
            }
            // Fusion composes a relock fix (a pose of E) with this to get the anchor's own pose; once per
            // anchor, from the frame the overlay rotation correction was applied (still uncorrected).
            if (edgeAnchorCamGeneration != anchorGeneration) {
                com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.liveAnchorCam(overlayBaseScratch, anchorMatrixForEdges)
                    ?.let {
                        slamManager.captureAnchorCam = it
                        edgeAnchorCamGeneration = anchorGeneration
                    }
            }
        } else if (edgesWorldFrameSent) {
            slamManager.setEdgesWorldFromFrame(null)
            edgesWorldFrameSent = false
        }
    }
    private var isTrackingNow = false
    private var anchorMatrixForEdges = FloatArray(16)

    // --- Doodle AND saved edges cooperate (anchor/EdgeDoodleCoop.kt) --------------------------------
    // Native also measures the edges while the Doodle is loaded, into its own slot (SlamManager.getEdgeFixInto);
    // the Doodle's result is never touched. This only reads both and decides, on the GL thread, once a frame:
    //  - FALLBACK: no Doodle lock for FALLBACK_GRACE_MS since the search began -> two agreeing edge fixes make a
    //    return-visit anchor (A = worldFromE * Q), exactly like the edges-only path. A Doodle lock cancels it.
    //  - CROSS-CHECK: an edge fix beside a fresh Doodle lock is only compared (log + diagnostic); never applied.
    //  - HEAL: a strong Doodle lock rewrites E's earth-frame record from the Doodle's; the view model persists it.
    /** True when the project has a Doodle AND saved edges. Set by the view model. */
    @Volatile var edgeCoopProvider: (() -> Boolean)? = null

    /** A healed earth-frame record of `E`, the Doodle lock ([lockSeq]) it came from, and the outline it was made for. */
    class HealedEdgeRecord(val record: FloatArray, val lockSeq: Float, val outlineKey: Int)

    /** The latest healed record, or null. Cleared by the view model when a project loads. */
    @Volatile var healedEdgeRecord: HealedEdgeRecord? = null

    /** The last edge-vs-Doodle comparison ([EdgeDoodleCoop.CrossCheck.summary]), for diagnostics; null before one. */
    @Volatile var edgeDoodleCheckSummary: String? = null

    /** Set by the view model on a project load; the GL thread drops its cooperation state at the next frame. */
    @Volatile var edgeCoopResetRequested = false

    private val coopDoodleBuf = FloatArray(com.hereliesaz.graffitixr.nativebridge.SlamManager.RELOC_RESULT_SIZE)
    private val coopEdgeBuf = FloatArray(com.hereliesaz.graffitixr.nativebridge.SlamManager.RELOC_RESULT_SIZE)
    private var coopWasOn = false
    private var coopDoodleLastSeq = 0f
    private var coopEdgeLastSeq = 0f
    private var coopDoodleLockNs = 0L
    private var coopDoodleWorldE: FloatArray? = null
    private var coopSearchStartNs = 0L
    private var coopEdgeCandidate: FloatArray? = null
    private var coopLastHealNs = 0L
    private var coopPushedRecord: List<Float> = emptyList()

    private fun resetEdgeCoop() {
        coopWasOn = false
        coopDoodleLastSeq = 0f; coopEdgeLastSeq = 0f
        coopDoodleLockNs = 0L; coopDoodleWorldE = null
        coopSearchStartNs = 0L; coopEdgeCandidate = null
        coopLastHealNs = 0L; coopPushedRecord = emptyList()
        healedEdgeRecord = null; edgeDoodleCheckSummary = null
    }

    /** `E` as the Doodle lock [r] places it (its anchor, run through the overlay rule), or null while that is not defined yet. */
    private fun doodleImpliedEdgeFrame(r: FloatArray, cac: FloatArray?): FloatArray? {
        if (cac == null || !overlayRotationCorrectionApplied || overlayRotationCorrectionPending) return null
        val v = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.solveViewOf(r) ?: return null
        val anchor = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.composeCorrected(v, r.copyOf(16), cac)
        return com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop.overlayBaseFromAnchor(anchor, overlayRotationCorrection)
    }

    /** GL thread, once per frame, before the return-visit anchor block. */
    private fun observeEdgeCoop(frame: Frame) {
        val coop = com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop
        if (edgeCoopResetRequested) { edgeCoopResetRequested = false; resetEdgeCoop() }
        if (edgeCoopProvider?.invoke() != true) {
            if (coopWasOn) resetEdgeCoop()
            return
        }
        coopWasOn = true
        val ts = frame.timestamp
        if (anchorEstablished) coopSearchStartNs = 0L else if (coopSearchStartNs == 0L) coopSearchStartNs = ts
        val cac = slamManager.captureAnchorCam

        // The Doodle: has it locked, and where does that lock put E?
        val r = slamManager.getRelocResultInto(coopDoodleBuf)
        if (r[18] > 0f && r[18] != coopDoodleLastSeq) {
            coopDoodleLastSeq = r[18]
            if (coop.isDoodleLock(r[16], r[17])) {
                coopDoodleLockNs = ts
                coopEdgeCandidate = null   // the Doodle has the wall: an edge fix is no longer an anchor source
                coopDoodleWorldE = doodleImpliedEdgeFrame(r, cac)
                if (coop.isHealQuality(r[16], r[17])) healEdgeRecord(r, ts)
            }
        }

        // The edges: a new fix, measured into its own slot.
        val er = slamManager.getEdgeFixInto(coopEdgeBuf)
        if (er[18] > 0f && er[18] != coopEdgeLastSeq) {
            coopEdgeLastSeq = er[18]
            if (er[16] >= 1f) onEdgeFix(frame, er, ts)
        }
    }

    private fun healEdgeRecord(r: FloatArray, ts: Long) {
        val coop = com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop
        val eD = coopDoodleWorldE ?: return
        if (coopLastHealNs != 0L && ts - coopLastHealNs < 2_000_000_000L) return
        val v = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.solveViewOf(r) ?: return
        val recD = slamManager.getEarthFrame() ?: return
        val healed = coop.healRecord(
            recD, r.copyOf(16),
            com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.camFromFrameCv(v, eD),
        ) ?: return
        val outline = surfaceOutlineProvider?.invoke()?.toFloatArray() ?: return
        coopLastHealNs = ts
        healedEdgeRecord = HealedEdgeRecord(healed, r[18], outline.contentHashCode())
        // Refresh native's prior for the edge fallback from the Doodle's refined pose (in memory only; the
        // view model decides whether the project file is worth rewriting).
        if (coop.differsMeaningfully(coopPushedRecord, healed)) {
            slamManager.setEdgeFallback(
                com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.cornersXyz(outline), healed,
            )
            coopPushedRecord = healed.toList()
        }
    }

    private fun onEdgeFix(frame: Frame, er: FloatArray, ts: Long) {
        val coop = com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop
        val v = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.solveViewOf(er) ?: return
        if (coop.isDoodleLockFresh(coopDoodleLockNs, ts)) {
            // The Doodle has the wall: compare, never apply. Whatever the edges say, the Doodle's lock stands.
            coopEdgeCandidate = null
            val check = coop.crossCheck(coopDoodleWorldE, coop.worldFromFrameCv(v, er.copyOf(16)))
            edgeDoodleCheckSummary = check.summary()
            if (check.flagged) {
                Timber.w("ARDIAG edge-vs-doodle ${check.summary()} votes=${er[16].toInt()}")
                onDiag("EDGECHECK ${check.summary()}")
            } else {
                Timber.i("ARDIAG edge-vs-doodle ${check.summary()} votes=${er[16].toInt()}")
            }
            return
        }
        // No Doodle lock. Stand in as a return-visit anchor only after the Doodle has had its grace period.
        if (anchorEstablished || pendingAnchorEstablishment || isCapturingDoodle || slamManager.awaitingNewDoodle) return
        if (cloudHoldsAnchor()) return   // a cloud resolve is in flight: it, not the compass, seeds the anchor
        if (frame.camera.trackingState != TrackingState.TRACKING) return
        val searchMs = if (coopSearchStartNs > 0L) (ts - coopSearchStartNs) / 1_000_000L else 0L
        if (coop.arbitrate(false, true, searchMs) != com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop.Source.EDGE) return
        // Votes stand for feature inliers (native: corners x kEdgeFixCornerWeight); PoseFusion's own gates apply.
        if (!coop.isDoodleLock(er[16], er[17])) { coopEdgeCandidate = null; return }
        val pose = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.composeCorrected(
            v, er.copyOf(16), com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.anchorCam(),
        )
        if (wallOrientationRejects(frame, pose)) { coopEdgeCandidate = null; return }
        val prev = coopEdgeCandidate
        if (prev != null && !com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.diverged(prev, pose)) {
            coopEdgeCandidate = null
            pendingRelocAnchor = pose
            pendingAnchorEstablishment = true
            Timber.i("ARDIAG return-visit anchor from EDGE fallback seq=${er[18]} votes=${er[16].toInt()} after ${searchMs}ms without a Doodle lock")
            onDiag("EDGEFALLBACK anchor from edges after ${searchMs}ms (Doodle not locked)")
        } else {
            coopEdgeCandidate = pose
        }
    }

    // --- ARCore Cloud Anchor for E (anchor/EdgeCloudAnchor.kt) ---------------------------------------
    // HOST: with edges saved and the overlay base frame E trusted, host an anchor at E's pose (after the feature
    // map quality gate). RESOLVE: on a project open with a stored non-expired id, once TRACKING, resolve it; its
    // pose is E's world pose, which seeds the same pending return-visit anchor the compass relock does (A =
    // worldFromE * Q). While a resolve is in flight the edges-only compass anchor waits (15 s at most); any
    // failure, expiry or timeout leaves the compass pass to carry on. A locked Doodle always wins.

    /** The project's stored cloud anchor ([EdgeCloudAnchor.recordOf]), or null. Set by the view model. */
    @Volatile var edgeCloudRecordProvider: (() -> EdgeCloudAnchor.Record?)? = null

    /** A cloud anchor was hosted for the outline [outline]: the view model persists it (GL thread; hop off it). */
    @Volatile var onEdgeCloudHosted: ((EdgeCloudAnchor.Record, List<Float>) -> Unit)? = null

    /** Set by the view model on a project load; the GL thread drops its cloud state at the next frame. */
    @Volatile var edgeCloudResetRequested = false

    private class CloudHostResult(val id: String?, val state: String, val outline: List<Float>, val ttlDays: Int)
    private class CloudResolveResult(val anchor: com.google.ar.core.Anchor?, val state: String, val generation: Int)

    private val cloudResolvePlan = EdgeCloudAnchor.ResolvePlan()
    private val cloudHostPlan = EdgeCloudAnchor.HostPlan()
    @Volatile private var cloudHostResult: CloudHostResult? = null
    @Volatile private var cloudResolveResult: CloudResolveResult? = null
    private var cloudOutlineKey = 0
    private var cloudKnownGone = false
    private var cloudHealPending = false
    private var cloudHealCount = 0
    private var cloudHostLocal: com.google.ar.core.Anchor? = null
    private var cloudHostOutline: List<Float> = emptyList()
    private var cloudHostLocalSinceMs = 0L
    private var cloudHostStarted = false

    // Bumped by every reset. ARCore futures are not cancelled by one (a project switch, say), so each
    // answer carries the generation it was asked in and a stale one is thrown away.
    @Volatile private var cloudGeneration = 0

    private fun resetEdgeCloud() {
        cloudGeneration++
        cloudResolvePlan.reset(); cloudHostPlan.reset()
        cloudHostResult = null
        cloudResolveResult?.anchor?.let { runCatching { it.detach() } }
        cloudResolveResult = null
        cloudHostLocal?.let { runCatching { it.detach() } }
        cloudHostLocal = null; cloudHostStarted = false
        cloudOutlineKey = 0; cloudKnownGone = false; cloudHealPending = false
    }

    /** True while a resolve is in flight: the edges-only compass anchor waits for it (at most the 15 s timeout). */
    private fun cloudHoldsAnchor(): Boolean =
        cloudResolvePlan.phase == EdgeCloudAnchor.ResolvePlan.Phase.RESOLVING

    /** GL thread, once per frame, before [observeEdgeCoop]. */
    private fun observeEdgeCloud(frame: Frame) {
        if (edgeCloudResetRequested) { edgeCloudResetRequested = false; resetEdgeCloud() }
        val outline = surfaceOutlineProvider?.invoke()
        if (outline == null || outline.size < 6) {
            if (cloudOutlineKey != 0) resetEdgeCloud()
            return
        }
        // A wall that already has an anchor (this session drew the edges; a Doodle locked first) needs no resolve.
        if (cloudResolvePlan.phase == EdgeCloudAnchor.ResolvePlan.Phase.IDLE && (anchorEstablished || pendingAnchorEstablishment)) {
            cloudResolvePlan.supersede()
        }
        val s = session ?: return
        val tracking = frame.camera.trackingState == TrackingState.TRACKING
        val key = outline.hashCode()
        if (key != cloudOutlineKey) {
            // New or redrawn edges: the stored anchor (if any) was cleared with the old outline; host afresh.
            if (cloudOutlineKey != 0) { cloudHostPlan.reset(); cloudKnownGone = false }
            cloudOutlineKey = key
        }
        val record = edgeCloudRecordProvider?.invoke()
        val wall = System.currentTimeMillis()
        val mono = android.os.SystemClock.elapsedRealtime()

        // 1. Answers from ARCore (posted by its callbacks; consumed here on the GL thread).
        cloudResolveResult?.let {
            cloudResolveResult = null
            if (it.generation == cloudGeneration) onCloudResolveAnswer(frame, it)
            else it.anchor?.let { a -> runCatching { a.detach() } }
        }
        cloudHostResult?.let { cloudHostResult = null; onCloudHostAnswer(it, mono) }

        // 2. Resolve.
        when (cloudResolvePlan.tick(record, wall, mono, tracking)) {
            EdgeCloudAnchor.ResolvePlan.Do.START -> startCloudResolve(s, record!!)
            EdgeCloudAnchor.ResolvePlan.Do.TIMED_OUT -> {
                Timber.w("ARDIAG cloud anchor resolve timed out after ${EdgeCloudAnchor.RESOLVE_TIMEOUT_MS}ms; compass edges pass takes over")
                onDiag("CLOUD resolve timeout, compass fallback")
            }
            EdgeCloudAnchor.ResolvePlan.Do.NOTHING -> Unit
        }
        if (cloudResolvePlan.phase == EdgeCloudAnchor.ResolvePlan.Phase.FALLBACK && cloudResolvePlan.reason == EdgeCloudAnchor.ResolveOutcome.EXPIRED && !cloudKnownGone) {
            cloudKnownGone = true   // expired: wants a new host once the frame is trusted
            Timber.i("ARDIAG cloud anchor expired (hosted ${record?.hostedAtMillis}, ttl ${record?.ttlDays} d); compass edges pass, re-host when established")
        }

        // 3. Heal the stored earth record from the resolved pose (like a Doodle lock does), once.
        val trusted = anchorEstablished && overlayRotationCorrectionApplied && !overlayRotationCorrectionPending
        if (cloudHealPending && trusted) {
            latestEdgeEarthFrame?.let { rec ->
                cloudHealPending = false
                cloudHealCount++
                healedEdgeRecord = HealedEdgeRecord(rec.copyOf(), 10_000_000f + cloudHealCount, outline.toFloatArray().contentHashCode())
                Timber.i("ARDIAG edge record healed from cloud anchor resolve")
            }
        }

        // 4. Host.
        pumpCloudHost(frame, s, outline, record, trusted && tracking, wall, mono)
    }

    private fun startCloudResolve(s: Session, record: EdgeCloudAnchor.Record) {
        try {
            val generation = cloudGeneration
            s.resolveCloudAnchorAsync(record.id) { anchor, state ->
                if (generation == cloudGeneration) cloudResolveResult = CloudResolveResult(anchor, state.name, generation)
                else runCatching { anchor?.detach() }
            }
            Timber.i("ARDIAG cloud anchor resolve started (hosted ${record.hostedAtMillis}, ttl ${record.ttlDays} d)")
        } catch (e: Exception) {
            // CloudAnchorsNotConfiguredException (mode off), no network, session paused...
            Timber.w("ARDIAG cloud anchor resolve not started: ${e.javaClass.simpleName}; compass fallback")
            cloudResolvePlan.onResult(EdgeCloudAnchor.ResolveOutcome.OTHER)
        }
    }

    private fun onCloudResolveAnswer(frame: Frame, r: CloudResolveResult) {
        val outcome = EdgeCloudAnchor.outcomeOf(r.state)
        val anchor = r.anchor
        try {
            if (outcome != EdgeCloudAnchor.ResolveOutcome.SUCCESS || anchor == null) {
                val o = if (outcome == EdgeCloudAnchor.ResolveOutcome.SUCCESS) EdgeCloudAnchor.ResolveOutcome.OTHER else outcome
                if (cloudResolvePlan.onResult(o) == EdgeCloudAnchor.ResolvePlan.Phase.FALLBACK) {
                    if (EdgeCloudAnchor.isGone(o)) cloudKnownGone = true
                    Timber.w("ARDIAG cloud anchor resolve failed state=${r.state}; compass edges pass takes over")
                    onDiag("CLOUD resolve ${r.state}, compass fallback")
                }
                return
            }
            val mayApply = EdgeCloudAnchor.mayApplyResolved(
                anchorEstablished, pendingAnchorEstablishment, isCapturingDoodle, slamManager.awaitingNewDoodle,
                com.hereliesaz.graffitixr.feature.ar.anchor.EdgeDoodleCoop.isDoodleLockFresh(coopDoodleLockNs, frame.timestamp),
            )
            val worldFromE = FloatArray(16)
            anchor.pose.toMatrix(worldFromE, 0)
            val a = if (mayApply && anchor.trackingState == TrackingState.TRACKING && frame.camera.trackingState == TrackingState.TRACKING) {
                EdgeCloudAnchor.anchorFromResolvedFrame(worldFromE, com.hereliesaz.graffitixr.feature.ar.anchor.EdgeFrame.anchorCam())
            } else null
            if (a == null) {
                cloudResolvePlan.onNotApplied()
                Timber.i("ARDIAG cloud anchor resolved but not applied (mayApply=$mayApply tracking=${anchor.trackingState}); the existing anchor / Doodle stands")
                return
            }
            // COLD_SNAP-equivalent: the same pending return-visit anchor a two-fix relock makes.
            pendingRelocAnchor = a
            pendingAnchorEstablishment = true
            cloudResolvePlan.onApplied()
            cloudHealPending = true
            Timber.i("ARDIAG return-visit anchor from CLOUD anchor (resolved)")
            onDiag("CLOUD anchor resolved: edges relocked without the compass")
        } finally {
            anchor?.let { runCatching { it.detach() } }
        }
    }

    private fun pumpCloudHost(
        frame: Frame, s: Session, outline: List<Float>,
        record: EdgeCloudAnchor.Record?,
        trustedTracking: Boolean, wall: Long, mono: Long,
    ) {
        // A local anchor created for hosting must be TRACKING before ARCore will host it.
        val local = cloudHostLocal
        if (local != null && !cloudHostStarted) {
            if (local.trackingState == TrackingState.TRACKING) {
                cloudHostStarted = true
                val ttl = EdgeCloudAnchor.TTL_DAYS
                val snapshot = cloudHostOutline
                try {
                    val generation = cloudGeneration
                    s.hostCloudAnchorAsync(local, ttl) { id, state ->
                        // A stale answer must not be saved as the record of the wall now loaded.
                        if (generation == cloudGeneration) cloudHostResult = CloudHostResult(id, state.name, snapshot, ttl)
                    }
                    Timber.i("ARDIAG cloud anchor host started ttl=${ttl}d")
                } catch (e: Exception) {
                    Timber.w("ARDIAG cloud anchor host not started: ${e.javaClass.simpleName}")
                    cloudHostPlan.onHosted(false, mono)
                    runCatching { local.detach() }; cloudHostLocal = null; cloudHostStarted = false
                }
            } else if (mono - cloudHostLocalSinceMs > 5_000L) {
                Timber.w("ARDIAG cloud anchor host: local anchor never tracked")
                cloudHostPlan.onHosted(false, mono)
                runCatching { local.detach() }; cloudHostLocal = null
            }
            return
        }
        val ready = trustedTracking && !isCapturingDoodle && !slamManager.awaitingNewDoodle &&
            cloudResolvePlan.phase != EdgeCloudAnchor.ResolvePlan.Phase.RESOLVING
        val wanted = EdgeCloudAnchor.shouldHost(record, wall, cloudKnownGone)
        if (cloudHostPlan.tick(mono, wanted, ready) != EdgeCloudAnchor.HostPlan.Do.ESTIMATE_QUALITY) return
        val quality = try {
            EdgeCloudAnchor.qualityOf(s.estimateFeatureMapQualityForHosting(frame.camera.pose).name)
        } catch (e: Exception) {
            Timber.w("ARDIAG cloud anchor quality estimate unavailable: ${e.javaClass.simpleName}")
            cloudHostPlan.onQualityUnavailable()
            return
        }
        when (cloudHostPlan.onQuality(quality)) {
            EdgeCloudAnchor.HostPlan.Do.HOST_NOW -> try {
                val q = com.hereliesaz.sphereslam.math.RigidMath.matrixToQuaternion(overlayBaseScratch)
                cloudHostLocal = s.createAnchor(
                    com.google.ar.core.Pose(
                        floatArrayOf(overlayBaseScratch[12], overlayBaseScratch[13], overlayBaseScratch[14]),
                        floatArrayOf(q[0], q[1], q[2], q[3]),
                    ),
                )
                cloudHostOutline = outline
                cloudHostLocalSinceMs = mono
                cloudHostStarted = false
            } catch (e: Exception) {
                Timber.w("ARDIAG cloud anchor host: createAnchor failed ${e.javaClass.simpleName}")
                cloudHostPlan.onHosted(false, mono)
            }
            EdgeCloudAnchor.HostPlan.Do.HINT -> {
                Timber.i("ARDIAG cloud anchor host waiting: feature map quality insufficient, asking for more angles")
                com.hereliesaz.graffitixr.design.feedback.HudMessages.show(
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(com.hereliesaz.graffitixr.design.R.string.ar_hud_cloud_more_angles),
                    long = true,
                )
            }
            else -> Unit
        }
    }

    private fun onCloudHostAnswer(r: CloudHostResult, mono: Long) {
        cloudHostLocal?.let { runCatching { it.detach() } }
        cloudHostLocal = null; cloudHostStarted = false
        val id = r.id
        if (r.state == "SUCCESS" && !id.isNullOrBlank()) {
            cloudHostPlan.onHosted(true, mono)
            cloudKnownGone = false
            // The anchor just hosted is this session's own: nothing to resolve.
            cloudResolvePlan.supersede()
            val rec = EdgeCloudAnchor.Record(id, System.currentTimeMillis(), r.ttlDays)
            Timber.i("ARDIAG cloud anchor hosted ttl=${r.ttlDays}d")
            onEdgeCloudHosted?.invoke(rec, r.outline)
        } else {
            cloudHostPlan.onHosted(false, mono)
            Timber.w("ARDIAG cloud anchor host failed state=${r.state}")
        }
    }

    /** GL thread, after [overlayBaseScratch] is final for this frame. */
    private fun applyOutlineMask(anchorMatrix: FloatArray, wallReady: Boolean) {
        // An edges-only project keeps its outline in E (serveEdgesOnly), never in the anchor's frame.
        if (edgesOnlyProvider?.invoke() == true) return
        if (!wallReady || frameCount % OUTLINE_MASK_PERIOD != 7) return
        val pts = surfaceOutlineProvider?.invoke()?.toFloatArray() ?: FloatArray(0)
        if (pts.isEmpty()) {
            if (outlineMaskSent) outlineMaskSent = !slamManager.setSurfaceOutline(FloatArray(0))
            return
        }
        val xyz = com.hereliesaz.graffitixr.feature.ar.anchor.OutlineProjection
            .toFrameXyz(pts, overlayBaseScratch, anchorMatrix) ?: return
        outlineMaskSent = slamManager.setSurfaceOutline(xyz)
    }

    /**
     * Tells native which parts of the camera picture are a person, vehicle or tree standing in front of the
     * wall, so they are not judged as paint. Labelled AND nearer than the wall: a painted portrait lies on
     * the wall and still counts.
     */
    private fun publishTransientMask(
        frame: com.google.ar.core.Frame,
        view: FloatArray,
        anchorMatrix: FloatArray,
        wallReady: Boolean,
    ) {
        if (!wallReady || !depthApiEnabled || frameCount % TRANSIENT_MASK_PERIOD != 3) return
        try {
            frame.acquireSemanticImage().use { labels ->
                frame.acquireDepthImage16Bits().use { depth ->
                    val camera = frame.camera
                    val k = camera.imageIntrinsics
                    val w = k.imageDimensions[0]
                    val h = k.imageDimensions[1]
                    val cols = TransientMask.COLS
                    val rows = TransientMask.ROWS
                    val at = FloatArray(cols * rows * 2)
                    for (i in 0 until cols * rows) {
                        at[2 * i] = (i % cols + 0.5f) / cols
                        at[2 * i + 1] = (i / cols + 0.5f) / rows
                    }
                    val tex = FloatArray(at.size)
                    frame.transformCoordinates2d(
                        com.google.ar.core.Coordinates2d.IMAGE_NORMALIZED, at,
                        com.google.ar.core.Coordinates2d.TEXTURE_NORMALIZED, tex,
                    )
                    // The wall in camera space: through the anchor, its +Y the normal when that is known to
                    // be the wall's, else square to the camera.
                    val p = FloatArray(4)
                    android.opengl.Matrix.multiplyMV(p, 0, view, 0, floatArrayOf(anchorMatrix[12], anchorMatrix[13], anchorMatrix[14], 1f), 0)
                    val n = floatArrayOf(0f, 0f, 1f, 0f)
                    if (anchorNormalIsWall) {
                        android.opengl.Matrix.multiplyMV(n, 0, view, 0, floatArrayOf(anchorMatrix[4], anchorMatrix[5], anchorMatrix[6], 0f), 0)
                    }
                    val labelPlane = labels.planes[0]
                    val depthPlane = depth.planes[0]
                    val depthBytes = depthPlane.buffer.order(java.nio.ByteOrder.nativeOrder())
                    val mask = ByteArray(cols * rows)
                    for (i in mask.indices) {
                        val u = tex[2 * i]
                        val v = tex[2 * i + 1]
                        if (u !in 0f..1f || v !in 0f..1f) continue
                        val lx = (u * labels.width).toInt().coerceAtMost(labels.width - 1)
                        val ly = (v * labels.height).toInt().coerceAtMost(labels.height - 1)
                        val label = labelPlane.buffer.get(ly * labelPlane.rowStride + lx * labelPlane.pixelStride)
                        if (label.toInt() !in TRANSIENT_LABELS) continue
                        val dx = (u * depth.width).toInt().coerceAtMost(depth.width - 1)
                        val dy = (v * depth.height).toInt().coerceAtMost(depth.height - 1)
                        val meters = (depthBytes.getShort(dy * depthPlane.rowStride + dx * depthPlane.pixelStride)
                            .toInt() and 0xFFFF) / 1000f
                        val wall = TransientMask.wallDepth(
                            p, n,
                            (at[2 * i] * w - k.principalPoint[0]) / k.focalLength[0],
                            (at[2 * i + 1] * h - k.principalPoint[1]) / k.focalLength[1],
                        )
                        if (TransientMask.inFront(meters, wall)) mask[i] = 1
                    }
                    val turn = (sensorOrientation - displayRotationHelper.getRotation() * 90 + 360) % 360
                    val (turned, width) = TransientMask.turned(mask, cols, rows, turn)
                    slamManager.setTransientMask(turned, width)
                }
            }
        } catch (e: com.google.ar.core.exceptions.NotYetAvailableException) {
            // Early frames: nothing to mask yet.
        } catch (e: IllegalStateException) {
            // Semantics off for this session.
        }
    }

    /** GL thread, after [overlayBaseScratch] is final for this frame. */
    private fun publishOutlineScreen(view: FloatArray, proj: FloatArray, wallReady: Boolean) {
        val pts = outlinePoints
        val cb = onOutlineScreen
        if (pts.isEmpty() || cb == null || frameCount % 2 != 0) return
        val screen = if (!wallReady) {
            FloatArray(pts.size) { Float.NaN }
        } else {
            val plane = outlinePlaneLocal
            val frame = if (plane != null) {
                com.hereliesaz.sphereslam.math.RigidMath.multiply(backboneScratch, plane)
            } else {
                overlayBaseScratch
            }
            com.hereliesaz.graffitixr.feature.ar.anchor.OutlineProjection.toScreen(pts, frame, view, proj)
        }
        cb(screen)
    }

    /** GL thread, after [overlayBaseScratch] is final for this frame. */
    private fun drainWallPointQueue(view: FloatArray, proj: FloatArray, wallReady: Boolean) {
        while (true) {
            val req = wallPointQueue.poll() ?: break
            val point = if (!wallReady) {
                null
            } else {
                try {
                    val wm = com.hereliesaz.graffitixr.feature.ar.anchor.WallMeasure
                    val pm = com.hereliesaz.sphereslam.math.RigidMath
                    // The plane: the first tap's, carried through the unfused backbone, or the drawn
                    // wall frame expressed anchor-locally.
                    val planeLocal = req.planeLocal
                        ?: pm.multiply(pm.rigidInverse(backboneScratch), overlayBaseScratch)
                    val planeWorld = pm.multiply(backboneScratch, planeLocal)
                    wm.screenRay(req.x, req.y, view, proj)
                        ?.let { wm.intersectWallWorld(it, planeWorld) }
                        ?.let { wm.toFrameLocal(it, backboneScratch) }
                        ?.let { WallPoint(it, planeLocal) }
                } catch (e: Exception) {
                    Timber.w(e, "wall-point request failed")
                    null
                }
            }
            req.result.complete(point)
        }
    }

    private val backgroundRenderer = BackgroundRenderer()

    /** Set with the session's image stabilization mode. */
    var imageStabilized: Boolean
        get() = backgroundRenderer.stabilized
        set(value) { backgroundRenderer.stabilized = value }
    private val displayRotationHelper = DisplayRotationHelper(context)
    private val overlayRenderer = OverlayRenderer(context)
    // The CV preview: a second quad with the design's own placement, textured with everything the passes
    // are looking for (see MobileGS::renderCvPreview). Drawn straight after the design.
    private val cvPreviewRenderer = OverlayRenderer(context)
    @Volatile private var pendingCvPreview: Bitmap? = null
    @Volatile private var cvPreviewDirty = false
    @Volatile var cvPreviewVisible: Boolean = false
    private val pointCloudRenderer = PointCloudRenderer()
    private val planeRenderer = PlaneRenderer()
    // Diagnostic "what is the AR seeing" view: current-frame ARCore feature points (yellow) +
    // tracked planes, drawn over the camera whenever showFeaturePoints is set. Tied by MainScreen
    // to the Diagnostic Overlay setting. Separate from pointCloudRenderer, which accumulates points
    // across frames in memory for scan hints/phase completion — neither renderer persists points
    // with the project (see ArDebugRenderer's class doc for why the point cloud specifically doesn't).
    private val arDebugRenderer = ArDebugRenderer()
    // Independent perception-layer toggles (Settings; default on). Drawn while in AR and tracking,
    // suppressed during target capture. Each governs one layer of "what the AR is seeing".
    // showFeaturePoints defaults to false here, matching EditorUiState.showFeaturePoints's own
    // default (core/common/EditorModels.kt) — MainScreen always pushes the real persisted value into
    // this field right after attaching the renderer, but for the one composition before that push
    // lands, this field's own default is what's actually drawn, so it needs to agree with the UI
    // state's default rather than silently overriding it to "on".
    @Volatile var showFeaturePoints: Boolean = false // ARCore tracker landmarks (yellow dots)
    @Volatile var showPlaneGrids: Boolean = true      // detected planes as metric grids
    @Volatile var showPoints: Boolean = true          // accumulated sparse point cloud

    // --- Throttled perception (FBO-cached) -----------------------------------------------------
    // World-locked perception is redrawn into an offscreen buffer only when the pose moves or the
    // map grows, capped at a selectable rate, and composited every frame. Camera + overlay +
    // gestures keep full display rate; the expensive voxel/coverage passes run at the cap. See
    // PerceptionFbo. If the FBO is unavailable, perception falls back to drawing every frame.
    private val perceptionFbo = PerceptionFbo()
    // Perception redraws at PERCEPTION_FULL_FPS normally and drops to PERCEPTION_FLOOR_FPS while a
    // throttle trigger is active. systemThrottle is OR-ed from the *enabled* thermal / power-save /
    // low-battery triggers by ArViewModel; lagThrottleEnabled gates the renderer's own measured-lag
    // trigger. All four triggers are user-toggleable in Settings.
    @Volatile var systemThrottle: Boolean = false
    @Volatile var lagThrottleEnabled: Boolean = true
    private var lastPerceptionRefreshMs = 0L
    private val lastPerceptionView = FloatArray(16)
    private var havePerceptionCache = false
    private var lastPerceptionLayerMask = 0
    private var lastPerceptionPointCount = -1
    private var perceptionRefreshAvgMs = 0f

    // --- Adaptive idle rate (pushed from ArViewModel via MainScreen) -----------------------------
    // When the projection is locked and the phone is held still, the heavy native SLAM/VIO map
    // integration is gated to idleRateCeilingFps; it snaps back to full rate instantly on motion or
    // interaction. session.update() and the cheap camera+overlay draw keep running every vsync, so
    // tracking stays healthy and a static scene looks identical — the saving is the gated SLAM work.
    @Volatile var adaptiveRateEnabled: Boolean = true
    @Volatile var idleRateCeilingFps: Int = 12
    @Volatile var activeRateCeilingFps: Int = 0   // 0 = uncapped
    @Volatile var gestureInProgress: Boolean = false
    /** True while the pipeline is in the gated idle state. Read-only for callers. */
    @Volatile var isIdle: Boolean = false
        private set
    // GL-thread-only idle bookkeeping.
    private val idlePose = FloatArray(16)
    private var haveIdlePose = false
    private var noMotionSinceMs = 0L
    private var resumeHoldUntilMs = 0L
    // Set by [requestResume]; the next frame re-arms PoseFusion's cold snap.
    @Volatile private var resumedSinceLastFrame = false
    private var lastHeavyWorkMs = 0L

    private val anchorOrchestrator = AnchorOrchestrator()
    private val poseFusion = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion()
    // Eases corrections into the DRAWN design only; everything else reads the true pose. GL thread.
    private val correctionEaser = com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionEaser()

    /** The image database configured into the current session (see [installImageTarget]), or null. */
    @Volatile
    var imageTarget: com.hereliesaz.graffitixr.feature.ar.anchor.InstalledImageTarget? = null
        private set

    /**
     * Configures [database] into the running session, between frames. False when the session is no
     * longer [target]'s, the GL thread did not let go in time, or ARCore refused the configuration.
     */
    fun installImageTarget(
        target: com.hereliesaz.graffitixr.feature.ar.anchor.InstalledImageTarget,
        database: com.google.ar.core.AugmentedImageDatabase,
    ): Boolean = withLockedSession { s ->
        if (s !== target.session) return@withLockedSession false
        runCatching {
            val config = s.config
            config.augmentedImageDatabase = database
            s.configure(config)
            imageTarget = target
        }.onFailure { Timber.e(it, "Failed to configure the image database") }.isSuccess
    } ?: false

    /**
     * The anchor pose ARCore's image tracking measures on this frame, or null: no database, one made
     * for another Doodle, or no picture of it fully tracked.
     */
    private fun imageAnchorFix(activeSession: Session, captureAnchorCam: FloatArray): FloatArray? {
        val target = imageTarget ?: return null
        if (target.session !== activeSession || target.doodleGeneration != slamManager.getDoodleGeneration()) return null
        val image = activeSession.getAllTrackables(com.google.ar.core.AugmentedImage::class.java)
            .firstOrNull {
                it.name in target.names && it.trackingState == TrackingState.TRACKING &&
                    it.trackingMethod == com.google.ar.core.AugmentedImage.TrackingMethod.FULL_TRACKING
            } ?: return null
        val worldFromImage = FloatArray(16).also { image.centerPose.toMatrix(it, 0) }
        return com.hereliesaz.graffitixr.feature.ar.anchor.ImageTargetPose
            .correctedAnchor(worldFromImage, target.fpFromImage, captureAnchorCam)
    }
    // Decides which correction source (hybrid KPM vs MobileGS reloc) drives poseFusion on a frame, so
    // the two never alternate frame by frame. GL thread only. See CorrectionSourceArbiter.
    private val correctionArbiter = com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter()
    // Reused destination for SlamManager.getRelocResultInto: the reloc result is read up to three
    // times a frame on the GL thread, and a fresh 35-float array per read was steady GC churn. GL
    // thread only; nothing retains it across a call.
    private val relocBuf = FloatArray(com.hereliesaz.graffitixr.nativebridge.SlamManager.RELOC_RESULT_SIZE)
    // A/B switch for the Sub-project A harness: when false, the overlay is driven purely by the
    // world-locked ARCore anchor (the stable pre/post-anchor behavior). When true, the mark-PnP
    // relocalization correction is fused on top — which, for a richly-detailed doodle (e.g. a
    // painting) that relocalizes nearly every frame, can yank the overlay to a camera-relative pose
    // and make it ride the screen. Default ON: without it a saved target never pulls the overlay onto
    // the wall; the artist can switch it off from the diagnostics overlay.
    @Volatile var fusionEnabled: Boolean = true
    // Whether the ARCore Depth API is enabled this session. Mirrors the user's "ARCore depth" setting
    // (default on) minus safe mode; ArViewModel.applyArCoreDepthMode writes it on every session
    // configure. The `false` here is only the pre-attach value. Depth can be switched off per device
    // because on some hardware the ML depth graph errors and starves VIO (see initArSessionLocked).
    @Volatile var depthApiEnabled: Boolean = false

    /** Whether the 360-degree ambient sweep is required. See ArUiState.ambientScanEnabled. */
    @Volatile var ambientScanEnabled: Boolean = true

    // Eval (Sub-project A): null unless dev/eval mode is on. Set from ArViewModel.
    @Volatile var driftCostProbe: com.hereliesaz.graffitixr.feature.ar.eval.DriftCostProbe? = null

    /**
     * Why pose fusion was skipped this frame, or null when it ran.
     *
     * Written on the GL thread and read by the diagnostics tick on another, hence @Volatile. Held as
     * a nullable rather than folded into `PoseFusion.diagnostics()` because these are precisely the
     * cases where `PoseFusion` is not called at all and therefore cannot know.
     */
    @Volatile var fusionSkipReason: com.hereliesaz.graffitixr.common.model.FusionState? = null

    /**
     * How far the primary anchor's artwork suggestion currently disagrees with the support anchors',
     * in metres, or -1 with no tracking primary or support anchor (or no live session, or the GL
     * thread couldn't be locked out in time — folded into the same sentinel, since callers already
     * treat -1 as "nothing to report"). Deliberately NOT movement since establishment: see
     * `AnchorOrchestrator.primaryAnchorDriftMeters`. Gives a "the overlay is receding" report a
     * number to check before anything downstream of the anchor (fusion, relocalization).
     *
     * Called from `ArViewModel.buildDiagnosticReport()` on the main thread, i.e. off the GL thread.
     * `AnchorOrchestrator`'s `synchronized(this)` covers only its own Kotlin collection fields —
     * `primaryAnchorDriftMeters()` also reads `Anchor.pose`, a real ARCore native call, which is not
     * safe to run concurrently with the GL thread's own ARCore calls under [sessionLock]. Routed
     * through [withLockedSession] (bounded, like every other off-GL-thread ARCore touch in this class)
     * so the two cannot race.
     */
    fun primaryAnchorDriftMeters(): Float =
        withLockedSession { anchorOrchestrator.primaryAnchorDriftMeters() } ?: -1f

    /**
     * Active (TRACKING) consensus-anchor count, serialized against [onDrawFrame] via
     * [withLockedSession] for the same reason [primaryAnchorDriftMeters] is: despite
     * `AnchorOrchestrator`'s `synchronized(this)`, `getActiveAnchorCount()` reads `Anchor.trackingState`
     * — a real ARCore native call — which off-GL-thread callers must not run concurrently with the GL
     * thread's own ARCore calls. This is a `ReentrantLock`, so the existing on-GL-thread caller (inside
     * [onDrawFrame], already holding [sessionLock]) re-enters it for free rather than deadlocking.
     * Returns 0 if there is no live session or the lock could not be acquired in time.
     */
    fun activeAnchorCount(): Int = withLockedSession { anchorOrchestrator.getActiveAnchorCount() } ?: 0

    /**
     * The last fusion decision, for the overlay and the eval CSV. Combines [fusionSkipReason] — the
     * states only the renderer can see — with `PoseFusion`'s own record of what it did when it ran.
     */
    fun fusionDiagnostics(): com.hereliesaz.graffitixr.common.model.FusionDiagnostics {
        val skip = fusionSkipReason
        return if (skip != null) {
            com.hereliesaz.graffitixr.common.model.FusionDiagnostics(state = skip)
        } else {
            poseFusion.diagnostics()
        }
    }

    /**
     * The hybrid KPM sidecar's decision about its most recent observation, with the evidence it
     * decided on. NOT_SAMPLED until the sidecar is armed and has evaluated one.
     */
    fun hybridKpmDiagnostics(): com.hereliesaz.graffitixr.common.model.HybridKpmDiagnostics =
        lastHybridKpmDiagnostics

    /**
     * Live status of SphereSLAM's ARCore-sidecar mode.
     *
     * A retained old observation is not evidence of current tracking, so [trackingData] is true only
     * when the latest KPM observation is within one second of the newest ARCore frame timestamp.
     * [active] means frames are actually being fed: it is false while fusion is off.
     */
    fun sphereSlamRuntimeStatus(): com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeStatus {
        val available = sphereSlamTracker.isNativeAvailable
        val referenceReady = sphereSlamTracker.isReferenceReady
        val observation = sphereSlamTracker.latestObservation()
        val frameTimestampNs = latestFrameTimestampNs
        val observationFresh =
            observation != null &&
                frameTimestampNs > 0L &&
                observation.timestampNs > 0L &&
                observation.timestampNs <= frameTimestampNs &&
                frameTimestampNs - observation.timestampNs <= SPHERESLAM_STATUS_FRESH_NS
        return com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeStatus(
            available = available,
            mode = if (available) {
                com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.ARCORE_SIDECAR
            } else {
                com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.UNAVAILABLE
            },
            // Truthful "active": KPM frames are submitted only while drift correction (fusion) is on
            // — fusion off skips the feed entirely — so a ready reference alone feeds nothing.
            active = isSphereSlamSidecarActive(available, referenceReady, fusionEnabled),
            referenceReady = referenceReady,
            trackingData = observationFresh,
        )
    }

    /**
     * Latest physical device attitude, or null when unavailable. Supplied by the ViewModel, which
     * owns the sensor lifecycle — the renderer only reads it, and only at capture.
     */
    @Volatile var attitudeSampler: (() -> com.hereliesaz.graffitixr.common.model.DeviceAttitude?)? = null

    /** Latest location fix, or null. Same ownership split as [attitudeSampler]. */
    @Volatile var locationSampler: (() -> com.hereliesaz.graffitixr.common.model.LocationFix?)? = null
    // Scratch holder for the mark-PnP "truth" pose read from the native anchor transform.
    // Visible-confidence threshold above which mark-PnP is treated as truth for eval.
    /**
     * Inliers required before a relocalization is trusted as eval ground truth.
     *
     * A standalone threshold for gating the eval CSV's truth-pose column — NOT a reuse of a
     * `PoseFusion` constant. `PoseFusion.MIN_INLIER_RATIO` (0.5) is a ratio, not a count, and
     * `PoseFusion.COLD_SNAP_MIN_INLIERS` (20) is the bar for a hard snap, a stricter and differently
     * motivated gate. This value has not been shown to match either, so treat it as its own number
     * until it is deliberately reconciled with one of them.
     */
    private val MIN_TRUTH_INLIERS = 6

    @Volatile var showAnchorBoundary: Boolean = false
    // ONE-WAY LATCH, currently: grep confirms the only assignment anywhere in the repo is
    // `anchorEstablished = true` (in onDrawFrame's establishment block) — nothing ever sets this
    // false, so the `!value` branch below never runs today. It is not dead by accident: it is what a
    // future "clear target / rescan mid-session" action would need (AnchorOrchestrator reset, the
    // screen-fit re-armed, the perception map un-hidden), and is kept ready rather than deleted.
    //
    // Investigated for this fix: ArViewModel's existing capture-retry paths
    // (clearCaptureForRetry/clearTapHighlights) looked like candidates, but both run BEFORE an anchor
    // is ever established — they discard a rejected TAP so the artist can re-aim, on the path that
    // runs prior to `setInitialAnchorFromCapture()`/`pendingAnchorEstablishment`. Wiring a reset
    // there would be a no-op on the normal path and actively wrong on the (currently unreachable)
    // path where they fire after a real anchor exists, tearing one down that nothing asked to clear.
    // No other "clear target"/"retake" action exists in ArViewModel today; the only real reset is
    // the full teardown in `ArViewModel.exitArMode()`, which drops the whole renderer/session rather
    // than flipping this flag. `ArUiState.isAnchorEstablished` (the UI-facing mirror of this) is the
    // same shape: set true once in `onPrimaryAnchorEstablished()`, set false only in `exitArMode()`.
    @Volatile var anchorEstablished: Boolean = false
        set(value) {
            field = value
            if (!value) {
                anchorOrchestrator.clear()
                quadInitialFitApplied = false
                // Anchor cleared → the artist is back to scanning, so the voxel/perception map
                // must become visible again. (It was hidden when the anchor was established.)
                hideVisualization = false
            }
        }
    /** When true the SLAM/cloud visualization is suppressed — processing continues but nothing is drawn. */
    /**
     * The phone's north-referenced attitude (`TYPE_ROTATION_VECTOR`, body → East-North-Up), or null
     * without one. Fed to MobileGS with each frame so relocalization can turn a lost frame square-on
     * to the wall ([com.hereliesaz.graffitixr.feature.ar.RelocAttitude]).
     */
    @Volatile var relocAttitude: (() -> com.hereliesaz.sphereslam.attitude.AttitudeSample?)? = null

    @Volatile var hideVisualization: Boolean = false
    /** Current scan phase. Fog is rendered only when AMBIENT and not yet anchored. */
    @Volatile var scanPhase: ScanPhase = ScanPhase.AMBIENT

    @Volatile private var isFlashlightRequested: Boolean = false
    // Set by updateFlashlight (any thread); consumed at the top of onDrawFrame so the ARCore
    // configure() runs on the GL thread under sessionLock, never concurrently with update().
    @Volatile private var flashDirty: Boolean = false
    // Guards onFlashlightUnavailable so a rejected torch reports once per request, not once a frame.
    private var flashUnsupportedReported: Boolean = false

    /**
     * How many points the accumulated ARCore cloud currently holds. Read from any thread (the field
     * is @Volatile); the count only ever grows within a session and resets with the renderer.
     */
    val mappedPointCount: Int get() = pointCloudRenderer.accumulatedPointCount

    /**
     * The anchor the accumulated point cloud is stored relative to.
     *
     * ARCore feature points are reported in the current frame's world estimate, and that estimate
     * moves: positions are refined continuously and the whole frame is corrected on loop closure.
     * Content that must stay attached to the real world across those corrections has to hang off an
     * Anchor, which ARCore re-poses for exactly this reason — the artwork already does this through
     * AnchorOrchestrator; the cloud did not, which is why it drifted.
     *
     * Created lazily on the first TRACKING frame and dropped if it ever stops tracking (see
     * [cloudAnchorModel]) — an anchor ARCore has given up on can no longer carry a correction, and
     * points expressed against it are stale in a way nothing downstream can detect.
     */
    private var cloudAnchor: com.google.ar.core.Anchor? = null
    private val cloudAnchorModelScratch = FloatArray(16)
    private val worldToCloudAnchorScratch = FloatArray(16)

    /**
     * Detaches and forgets [cloudAnchor] — clearing the accumulated point cloud with it — if it has
     * STOPPED (a PAUSED anchor resumes, and is kept).
     *
     * Split out of [cloudAnchorModel] (which still calls this first) so this check can run on its
     * own, independent of whether a NEW cloud anchor should also be created right now. Previously the
     * only way to reach this check was through [cloudAnchorModel], and after an anchor is established
     * that function's only remaining caller was inside the `showPoints` DRAW-toggle branch of the
     * perception-layer draw path — so with `showPoints` off, a cloud anchor that died AFTER
     * establishment was never detected, and `pointCloudRenderer.accumulatedPointCount` (which drives
     * scan-hint/phase-completion logic) stayed stuck reporting a stale, no-longer-valid count. Called
     * unconditionally once per frame at the same throttled cadence as the rest of the accumulate
     * logic (see the frame-data-pipeline block in [onDrawFrame]) so liveness is checked regardless of
     * `showPoints` or [anchorEstablished].
     */
    private fun checkCloudAnchorLiveness() {
        val existing = cloudAnchor ?: return
        if (isAnchorDead(existing.trackingState)) {
            // The anchor is gone, so every accumulated point is expressed against a frame ARCore no
            // longer maintains. Detaching without clearing would leave that stale geometry pinned to
            // a fresh anchor at a different pose — worse than starting over.
            try { existing.detach() } catch (_: Exception) { /* already detached */ }
            cloudAnchor = null
            pointCloudRenderer.clear()
        }
    }

    /**
     * The live anchor->world matrix for [cloudAnchor], creating the anchor if needed, or null when
     * the session cannot supply one this frame (not tracking yet).
     *
     * Re-read every frame on purpose: caching it would reintroduce precisely the staleness the
     * anchor exists to remove. Only call this where creating a fresh cloud anchor is actually wanted
     * (pre-establishment accumulation, or drawing the accumulated cloud) — for the liveness check
     * alone, independent of creation, use [checkCloudAnchorLiveness] directly.
     */
    private fun cloudAnchorModel(session: Session, camera: com.google.ar.core.Camera): FloatArray? {
        if (camera.trackingState != TrackingState.TRACKING) return null
        checkCloudAnchorLiveness()
        if (cloudAnchor?.trackingState == TrackingState.PAUSED) return null
        val anchor = cloudAnchor ?: try {
            session.createAnchor(camera.pose).also { cloudAnchor = it }
        } catch (e: Exception) {
            Timber.w(e, "cloud anchor creation failed")
            return null
        }
        anchor.pose.toMatrix(cloudAnchorModelScratch, 0)
        return cloudAnchorModelScratch
    }

    @Volatile private var pendingOverlayBitmap: Bitmap? = null
    @Volatile private var overlayBitmapDirty = false

    // Tracks whether the screen-fit quad extent has been applied for this anchor.
    // Cleared when the anchor is reset; set after the first successful bitmap upload
    // so subsequent re-composites don't snap the user's scale back to the initial fit.
    @Volatile private var quadInitialFitApplied = false
    // Metric design size across sessions (GraffitiProject.arDesignHalfWidthM). The provider returns
    // the saved half-width or <= 0 when none; the callback reports a fresh screen fit so it can be
    // saved. Both set by ArViewModel on attach.
    @Volatile var savedDesignHalfWidthProvider: () -> Float = { -1f }
    @Volatile var onDesignHalfWidthFitted: (Float) -> Unit = {}
    @Volatile private var lastBitmapW: Int = 0
    @Volatile private var lastBitmapH: Int = 0

    private var frameCount = 0
    // Camera-streaming watchdog: report the first frame ARCore actually delivers (ts>0) and warn once
    // if no camera frame has arrived a few seconds after the session started driving.
    private var camStreamReported = false
    private var camStallWarned = false
    // One-shot: true once the first tracking plane has been reported via onPlaneDetected.
    private var planeDetectedReported = false

    // First-run doodle demo. doodleLockActive is set by the host while the onboarding overlay is up;
    // when active the renderer auto-establishes a wall anchor, and (once the host has built a
    // doodle from the user's drawing) tracks the fused mark-PnP pose, firing onDoodleLocked when
    // it holds steady AND relocalization is confident (DOODLE_MIN_RELOC_INLIERS).
    private val anchorLockTracker = AnchorLockTracker()
    private var doodleLockReported = false
    private var doodleAutoAnchorRequested = false
    // Wall plane the doodle anchor landed on: [px,py,pz, nx,ny,nz] in world space. Written on the GL
    // thread at anchor establishment, read off-thread by ArViewModel to build the doodle from the
    // user's drawing (no tap). Volatile for safe publication across threads.
    @Volatile
    var doodleWallPlane: FloatArray? = null
        private set

    // @Volatile: set on the UI thread (MainScreen update), read on the GL thread. Setting it true
    // after it was false (a fresh onboarding on this renderer instance) clears the one-shot latches so
    // the auto-anchor + lock can run again — otherwise a retried phase would be permanently disabled.
    @Volatile
    var doodleLockActive: Boolean = false
        set(value) {
            if (value && !field) {
                doodleLockReported = false
                doodleAutoAnchorRequested = false
                doodleWallPlane = null
                anchorLockTracker.reset()
            }
            field = value
        }
    // Render-thread stall watchdog. The GL thread can block inside session.update() forever when the
    // camera never feeds ARCore; a side thread watches these markers and reports the stuck step on
    // screen (the blocked GL thread can't report for itself).
    @Volatile private var lastTickMs = 0L
    @Volatile private var lastStep = "init"
    @Volatile private var stallReported = false
    // True while the session is paused (requestPause → requestResume): no frames are expected, so the
    // stall watchdog must not read the silence as a stall (nor blame the camera for it).
    @Volatile private var stallWatchdogPaused = false
    // When the current camera config started being driven (attach/reconfigure). The no-first-frame
    // verdict is measured against this in wall time, not frames: this device's first camera frame
    // arrives ~3s after resume, which at 30fps blew past the old 90-frame check and produced a
    // false "camera not streaming" alarm every session.
    @Volatile private var camWaitStartMs = 0L
    // Self-heal hook. Fired at most once (off the GL thread) the moment ARCore stops receiving camera
    // frames — i.e. the live session's camera config isn't streaming. Lets the ViewModel reconfigure to
    // a mono config even while the GL thread is blocked in update() and no tracking callback can fire.
    @Volatile private var cameraNotFeedingReported = false
    var onCameraNotFeeding: ((cameraEverStreamed: Boolean) -> Unit)? = null

    /** Told (on the GL thread) when the frame rate drops badly, and again when it recovers. */
    var onFrameRateLow: ((Boolean) -> Unit)? = null
    private val frameRateWatch = com.hereliesaz.graffitixr.feature.ar.FrameRateWatch()
    private var watchdog: Thread? = null
    // Written under `sessionLock` off the GL thread (attachSession, and its catch fallback) and
    // read on the GL thread without it, so it needs the visibility guarantee. It was a plain var:
    // no happens-before, so the GL thread could keep observing the initializer on a device where
    // the real value is 270. That now decides an eval column's value, not just a rotation.
    //
    // The initializer is also the commonest real value AND the exception fallback, so a
    // getCameraCharacteristics failure yields a plausible, indistinguishable reading. Not changed
    // here — every rotation consumer would need a "sensor orientation unknown" path — but recorded
    // because `captureRotationNeededDeg` inherits it, and E0b's attributability rests on it.
    @Volatile private var sensorOrientation = 90

    /**
     * `rotationNeeded` at the moment the active target was captured, or [NOT_SAMPLED] if this
     * renderer has not performed a capture. **E0b's independent variable**; see
     * `EvalSample.captureRotationNeededDeg`. Set where the capture's geometry is fixed, not where
     * the eval tick happens to run.
     *
     * Stays [NOT_SAMPLED] for a target restored from a saved project — the renderer never saw that
     * capture. That is the honest reading; a 0 would silently file it as E0b's control condition.
     */
    @Volatile
    private var lastCaptureRotationNeededDeg =
        com.hereliesaz.graffitixr.feature.ar.eval.EvalSampleLog.NOT_SAMPLED
    @Volatile private var isSurfaceCreated = false

    private var lastPoseX = 0f
    private var lastPoseY = 0f
    private var lastPoseZ = 0f
    // ARCore frame timestamp (ns) of the last motion sample, so velocity uses the real interval
    // rather than a hardcoded rate that only matched one of the two feed throttles.
    private var lastMotionSampleNs = 0L
    // Last camera rotation quaternion [x,y,z,w], for delta-based angular velocity.
    private var lastQuat: FloatArray? = null

    @Volatile var captureRequested: Boolean = false
    // Normalized (0..1) screen tap to measure distance for on the next capture; consumed on the GL thread.
    @Volatile var pendingCaptureTap: FloatArray? = null
    @Volatile private var surfaceWidth: Int = 0
    @Volatile private var surfaceHeight: Int = 0
    // EMA-smoothed center depth (meters) for the live reticle; raw per-pixel ARCore depth is too noisy.
    @Volatile private var smoothedCenterDepth: Float = -1f
    @Volatile var isCapturingDoodle: Boolean = false
    @Volatile var pendingAnchorEstablishment: Boolean = false
    // GL thread: when the pending request was first seen (see anchorRequestAction); 0 when none is.
    private var anchorRequestSinceMs = 0L
    // The wall plane the artist tapped to create this target, [px,py,pz, nx,ny,nz] in world space.
    // The anchor is placed ON it: that is the surface the doodle is back-projected onto, so an
    // anchor anywhere else (a stray hit-test point, or a free point in the air) is co-registered with
    // a different surface than the marks. Consumed by the next establishment.
    @Volatile var pendingCapturedWallPlane: FloatArray? = null
    // Return-visit anchoring. A reopened project (or a co-op guest) restores its doodle and the
    // native reloc thread solves PnP against it, but nothing used to turn that solve into an anchor:
    // the only anchor sources were a fresh capture (which overwrites the saved target) and the doodle
    // demo. So the mural never came back to the wall. When a saved capture pose exists and no anchor
    // does, two consecutive high-confidence reloc solves that agree (PoseFusion.diverged == false) are
    // taken as the wall's pose and handed to the normal establishment path via [pendingRelocAnchor].
    // Requiring agreement guards against a single bad solve.
    private var relocAnchorCandidate: FloatArray? = null
    private val turnVeto = com.hereliesaz.graffitixr.feature.ar.TurnVetoOverride()
    private var relocAnchorLastSeq = 0f
    @Volatile private var pendingRelocAnchor: FloatArray? = null
    // World-space surface normal captured at anchor establishment, always oriented to point toward the
    // camera/user. The artwork is ALWAYS laid flat against the selected surface and facing the user by
    // rebuilding the overlay base frame each draw so its local +Z = this normal (see overlayDraw),
    // regardless of whether the anchor landed on a real plane, a depth/feature point, or the fallback.
    // (x,y,z); zero-length until an anchor is established, in which case the raw anchor frame is used.
    private val anchorSurfaceNormal = FloatArray(3)

    // ARDIAG overlay-basis line (diagnostic only; changes no behavior). Which branch of the anchor
    // establishment placed the current anchor, and when the basis was last logged.
    @Volatile private var anchorPathTag = "none"
    private var lastOverlayDiagMs = 0L

    // Set true the frame an anchor is established; consumed (and cleared) the moment anchorMatrix is
    // next computed, to capture [overlayRotationCorrection] against that frame's rotation. Deferred
    // because anchorMatrix (the consensus/fused pose) isn't available yet inside the establishment
    // block itself — it's computed later in the same frame.
    //
    // NOT unconditionally consumed on the first attempt: the freshly-created anchor may not have
    // reached TrackingState.TRACKING yet on this exact frame, in which case anchorMatrix is
    // AnchorOrchestrator's no-tracking-anchor fallback (identity: setInitialAnchor clears the last
    // good matrix) rather than this anchor's own pose — see the validation where this flag is consumed.
    private var overlayRotationCorrectionPending: Boolean = false
    // The correction was given up only because the anchor was not tracking: try again when it is.
    private var overlayCorrectionAwaitsTracking = false
    // Measure gates (set at anchor establishment / correction outcome). The overlay base frame's
    // local z is the real surface normal (a wall, or a table under a canvas) only when the anchor's
    // normal came from a surface (a plane hit, or a confirmed reloc pose) AND the one-time rotation
    // correction was applied. Depth/feature-point and fallback anchors use the anchor→camera
    // direction, a camera-facing plane that foreshortens an oblique wall.
    private var anchorNormalIsWall = false
    private var overlayRotationCorrectionApplied = false
    // A reloc-restored anchor's surface is only inferred from viewing angle, so Measure stays off
    // until a live plane hit at the anchor confirms it (see [confirmRelocWallFromPlaneHit]).
    private var relocWallUnconfirmed = false

    /**
     * True while the established anchor's drawn frame is a trustworthy wall plane for Measure (see
     * [anchorNormalIsWall]). Tracking is NOT part of this — a momentary loss should not make the
     * rail item flicker; taps during a loss are refused individually.
     */
    /** An Edges session is waiting for an anchor (none existed when it started). */
    @Volatile var outlineWantsAnchor: Boolean = false

    @Volatile var wallMeasureAvailable: Boolean = false
        private set
    // How many consecutive frames [overlayRotationCorrectionPending] has been retried because the
    // candidate correction failed validation. Reset whenever a NEW establishment arms the pending
    // flag, and again once the candidate is either applied or discarded. Capped by
    // MAX_OVERLAY_CORRECTION_RETRY_FRAMES so an anchor that never starts tracking doesn't leave the
    // flag pending for the rest of the session.
    private var overlayRotationCorrectionRetryFrames: Int = 0
    // The disambiguating "up" reference (see the candidate-build block below) resolved from the LIVE
    // camera matrix on the FIRST attempt for the current pending correction, then reused unchanged for
    // every retry. Frozen here rather than re-derived from viewMatrix each retry frame — recomputing it
    // per-retry is the exact bug this fix closes: an up vector that tracks the live camera made the
    // eventually-accepted correction depend on which frame the retry happened to land on.
    private val overlayRotationCorrectionUpSnapshot = FloatArray(3)

    /**
     * One-time rotation correction, computed the instant an anchor is established and never touched
     * again until the next one. ARCore tracks and drift-corrects an anchor's pose continuously, and
     * once a doodle exists PoseFusion refines it further — that rotation is already the
     * correctly-tracked orientation ARCore/the consensus system produced; this app's only real job is
     * choosing which way is "up, facing the user" for the artwork, which is a one-time framing
     * decision, not something that needs re-solving every frame.
     *
     * overlayDraw composes this with the LIVE anchorMatrix rotation (correction * liveRotation) rather
     * than rebuilding the in-plane frame from scratch each frame, so ARCore's/PoseFusion's ongoing
     * corrections keep flowing into the artwork's orientation instead of being frozen out of it. That
     * rebuild-every-frame approach is also what caused the artwork to visibly spin in sync with phone
     * tilt on near-horizontal anchors: the disambiguating "up" vector it fell back on was read from
     * the live camera each frame instead of fixed once.
     *
     * 4x4 column-major, rotation only (zero translation); identity until an anchor is established.
     */
    private val overlayRotationCorrection = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )
    private val overlayTargetBasisScratch = FloatArray(16)
    private val overlayRotScratch = FloatArray(16)
    private val overlayRotScratch2 = FloatArray(16)
    // Trial correction, built fresh each attempt while [overlayRotationCorrectionPending] is set.
    // Kept separate from [overlayRotationCorrection] (the LIVE value overlayDraw reads every frame)
    // so a failed validation this attempt cannot clobber whatever the previous good value was —
    // identity, on the very first attempt, which matches "use the raw anchor frame" for the frames
    // spent retrying.
    private val overlayRotationCorrectionCandidate = FloatArray(16)

    @Volatile var exportRequested: Boolean = false
    var onExportCaptured: ((Bitmap) -> Unit)? = null

    /**
     * Tripod stream (Link): while set, the composited framebuffer is read back about [STREAM_INTERVAL_MS]
     * apart, downscaled on the GPU to at most [streamMaxEdgePx] on its long side, and handed here.
     * Called on the GL thread, so the receiver must move the encode off it. The bitmap stays this
     * renderer's (it is reused for the next tick): the receiver must not recycle it, and must be done
     * reading it before [streamBusy] reports false again. Null (the default) costs nothing.
     */
    @Volatile var streamSink: ((Bitmap) -> Unit)? = null

    /**
     * True while the stream's receiver is still busy with the last frame: no readback is done then
     * (the frame would only be dropped), so a slow encode costs the GL thread nothing.
     */
    @Volatile var streamBusy: () -> Boolean = { false }

    /** The streamed frame's long side, at most (the encoder's own cap; bigger is wasted readback). */
    @Volatile var streamMaxEdgePx: Int = 960
    private var lastStreamMs = 0L
    // GL-thread only: the small FBO the frame is blitted (downscaled, flipped) into, and the readback
    // buffer and bitmap reused tick to tick.
    private val streamReadback = StreamReadback()

    // Pre-allocated buffers for Surface Mesh updates (32x32 grid)
    private val meshVerticesBuffer = FloatArray(32 * 32 * 3)
    private val meshWeightsBuffer = FloatArray(32 * 32)

    // --- Whole-design AR overlay transform (the "Layer" item in AR) ---
    // In-plane translation (meters along the overlay's local X/Y), uniform scale, and rotation about
    // the wall normal, applied to the artwork overlay ON TOP of the tracked anchor. Driven by the
    // persisted per-mode adjustment (modeAdjustments[AR]); pushed from MainScreen.
    @Volatile var overlayPanX: Float = 0f
    @Volatile var overlayPanY: Float = 0f
    @Volatile var overlayScale: Float = 1f
    // Rotation of the whole design about the overlay's normal (Z-axis, degrees): spins the
    // artwork in the surface plane. Driven by the persisted per-mode adjustment.
    @Volatile var overlayRotationDeg: Float = 0f
    // Content-level perspective rotation (degrees) matching Compose's graphicsLayer rotationX/Y.
    // Applied as a 2D perspective transform on the texture content — the GL quad stays flat on the
    // wall while the artwork appears tilted, consistent with Overlay/Mockup/Trace modes.
    @Volatile var overlayRotationX: Float = 0f
    @Volatile var overlayRotationY: Float = 0f
    // Meters-per-pixel at the overlay's depth this frame, so the UI can convert a screen-pixel drag
    // into an in-plane translation in meters. 0 until the overlay has been positioned.
    @Volatile var currentMetersPerPixel: Float = 0f
    // In-plane offset (overlay-local meters) that shifts the overlay center from the tracked anchor
    // onto the matched-marks centroid. Recomputed each frame from SlamManager.overlayMarkCenterLocal
    // (the marks centroid in the doodle anchor's frame) against the live anchor, so it tracks
    // drift and survives anchor re-establishment and project reload.
    private var markOffsetX: Float = 0f
    private var markOffsetY: Float = 0f
    // Per-frame pose scratch. These were allocated fresh inside onDrawFrame, so at 60 fps they made
    // five 16-float arrays a frame purely to be filled and dropped — allocation churn on the GL
    // thread, which is the one thread whose pauses the artist sees as the overlay stuttering
    // against the wall. Owned by onDrawFrame; not safe to read from another thread.
    /** The open project's saved place on Earth, and where to keep a new one. Set by the ViewModel. */
    var geoProjectProvider: (() -> com.hereliesaz.graffitixr.feature.ar.anchor.GeoProject?)? = null
    var onGeoAnchor: ((projectId: String, record: List<Double>) -> Unit)? = null

    /** There is a Doodle to keep a place for; CloudAnchorGate asks for consent once there is. */
    val hasDoodleAnchor: Boolean get() = slamManager.captureAnchorCam != null

    // GL thread only.
    private var geoTickMs = 0L
    private var geoKey: String? = null
    private var geoRestored = false
    private var geoSavedError = Double.MAX_VALUE
    private var geoSeenSeq = 0f

    /**
     * Once a second, outdoors with a Street View grade fix (ARCore Geospatial): a Doodle lock records where
     * the wall stands on Earth, and a later visit puts the design there before the Doodle is found, which
     * then corrects it.
     */
    private fun geospatialTick(session: Session, frame: com.google.ar.core.Frame) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - geoTickMs < 1_000L) return
        geoTickMs = now
        val earth = session.earth?.takeIf { it.trackingState == TrackingState.TRACKING } ?: return
        if (frame.camera.trackingState != TrackingState.TRACKING || slamManager.awaitingNewDoodle) return
        val project = geoProjectProvider?.invoke() ?: return
        val cac = slamManager.captureAnchorCam ?: return
        val camera = earth.cameraGeospatialPose
        if (!com.hereliesaz.graffitixr.feature.ar.anchor.GeoAnchor.accurate(camera.horizontalAccuracy, camera.orientationYawAccuracy)) return
        val key = "${project.id}/${project.doodleKey}"
        if (key != geoKey) {
            geoKey = key
            geoRestored = false
            geoSavedError = Double.MAX_VALUE
        }

        val r = slamManager.getRelocResultInto(relocBuf)
        val strong = r[18] > 0f && r[18] != geoSeenSeq && r[17] > 0f &&
            r[16] / r[17] >= com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.COLD_SNAP_INLIER_RATIO &&
            r[16] >= com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.COLD_SNAP_MIN_INLIERS
        if (strong) {
            geoSeenSeq = r[18]
            geoRestored = true // the Doodle is found: nothing left to restore
            // Metres plus a tenth of the yaw degrees: keep only a clearly better fix than the last one saved.
            val error = camera.horizontalAccuracy + camera.orientationYawAccuracy / 10.0
            if (error < geoSavedError * 0.8) {
                val view = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.solveViewOf(r) ?: return
                val wall = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.composeCorrected(view, r.copyOf(16), cac)
                val q = com.hereliesaz.sphereslam.math.RigidMath.matrixToQuaternion(wall)
                val place = earth.getGeospatialPose(
                    com.google.ar.core.Pose(
                        floatArrayOf(wall[12], wall[13], wall[14]), floatArrayOf(q[0], q[1], q[2], q[3]),
                    ),
                )
                geoSavedError = error
                onGeoAnchor?.invoke(
                    project.id,
                    com.hereliesaz.graffitixr.feature.ar.anchor.GeoAnchor(
                        place.latitude, place.longitude, place.altitude, place.eastUpSouthQuaternion,
                        project.doodleKey,
                    ).toList(),
                )
            }
            return
        }

        if (geoRestored || anchorEstablished || pendingAnchorEstablishment || isCapturingDoodle) return
        val saved = com.hereliesaz.graffitixr.feature.ar.anchor.GeoAnchor.of(project.record, project.doodleKey) ?: return
        val q = saved.quaternion
        val pose = earth.getPose(saved.latitude, saved.longitude, saved.altitude, q[0], q[1], q[2], q[3])
        pendingRelocAnchor = FloatArray(16).also { pose.toMatrix(it, 0) }
        pendingAnchorEstablishment = true
        geoRestored = true
        Timber.i("ARDIAG return-visit anchor from GEOSPATIAL (within ${camera.horizontalAccuracy} m)")
    }

    /** Set to get the next tracked camera frame, upright, with its view matrix. Called once, on the GL thread. */
    @Volatile var relocFrameRequest: ((Bitmap, FloatArray) -> Unit)? = null

    private val viewMatrixScratch = FloatArray(16)
    // Rotation-only dead reckoning while ARCore is lost: the view and attitude at the last TRACKED frame, and scratch.
    private val deadReckonRefView = FloatArray(16)
    private var deadReckonRefAttitude: FloatArray? = null
    private val deadReckonOut = FloatArray(16)
    // The matching RAW-camera (mapping) view at the last tracked frame, scratch for its derived value, and
    // whether this frame's view was dead-reckoned (so the KPM sidecar may treat it as a usable camera pose).
    private val deadReckonRefMapView = FloatArray(16)
    private var deadReckonActive = false
    private var deadReckonRefJustSet = false   // this frame refreshed the reference view (so the mapping ref pairs with it)
    private val projMatrixScratch = FloatArray(16)
    // The pose seam: the camera pose that drives the native SLAM map flows through this, not off the
    // ARCore frame directly, so a non-ARCore VIO can later feed the same consumer. See PoseSource.
    private val poseSource = com.hereliesaz.graffitixr.feature.ar.pose.ArCorePoseSource()
    // Parallel wall tracker. It observes camera luma beside ARCore; it never replaces poseSource.
    // Its output is reserved for relocalization/drift fusion once metric page scale is established.
    private val sphereSlamTracker = com.hereliesaz.sphereslam.SphereSlamTracker()
    // The app's anticipated views of the KPM page (the doodle's teleological layer): the
    // half-sphere of Settings → Anticipation, throttled by battery, heat and this renderer's load.
    private val anticipation = com.hereliesaz.graffitixr.feature.ar.anticipation.AnticipationFeeder(
        sink = object : com.hereliesaz.graffitixr.feature.ar.anticipation.AnticipationFeeder.Sink {
            override fun addViews(pageNo: Int, views: List<com.hereliesaz.sphereslam.AnticipatedView>) =
                sphereSlamTracker.addAnticipatedViews(views)
            override fun setSearchable(ids: Set<String>?) = sphereSlamTracker.setSearchableAnticipatedViews(ids)
        },
        settings = com.hereliesaz.graffitixr.common.model.AnticipationSettings.DEFAULT,
        pressure = com.hereliesaz.graffitixr.feature.ar.anticipation.AndroidDevicePressure(context),
    )
    // The tracker's camera (the CPU image KPM matches), which views are rendered for.
    @Volatile private var anticipationCamera: com.hereliesaz.sphereslam.camera.CameraIntrinsics? = null
    private var frameStartNs = 0L

    /** Settings → Anticipation; applies from the next frame. */
    var anticipationSettings: com.hereliesaz.graffitixr.common.model.AnticipationSettings
        get() = anticipation.settings
        set(value) {
            anticipation.settings = value
        }

    /**
     * Anticipate the tracker's new reference page for [camera]; [widthMeters] is the page's physical
     * width (ARCore references are metric), so no view is built nearer than the lens focuses.
     */
    private fun anticipateReference(
        luma: ByteArray,
        width: Int,
        height: Int,
        camera: com.hereliesaz.sphereslam.SphereSlamTracker.CameraModel,
        widthMeters: Float,
    ) {
        anticipation.reset()
        anticipationCamera = com.hereliesaz.sphereslam.camera.CameraIntrinsics(camera.fx, camera.fy, camera.cx, camera.cy, camera.width, camera.height)
        anticipation.setPage(0, luma, width, height, widthMeters.toDouble().takeIf { it.isFinite() && it > 0.0 })
    }
    // KPM is asynchronous; this ring pairs each observation with the ARCore view + consensus anchor
    // from the SAME sensor timestamp before any correction enters PoseFusion.
    private val hybridPoseHistory =
        com.hereliesaz.sphereslam.sidecar.HybridPoseHistory()
    @Volatile private var hybridReferenceGeometry:
        com.hereliesaz.sphereslam.SphereSlamPoseMath.PageGeometry? = null
    @Volatile private var hybridReferencePhysicallyMetric: Boolean = false
    // ARCore anchor attached to the physical KPM page. Its pose is solved at capture from the same
    // wall-plane intersections that create the rectified KPM page, so KPM and ARCore share one
    // explicit page coordinate object from the first frame.
    private var hybridPageAnchor: com.google.ar.core.Anchor? = null
    // Fixed page-from-artwork-anchor relation, frozen only when BOTH ARCore anchors track together.
    private var hybridPageFromArtworkAnchor: FloatArray? = null
    private var lastHybridObservationTimestampNs: Long = Long.MIN_VALUE
    // An accepted observation's log line waits until PoseFusion has decided whether it is held for
    // agreement, so logcat and the overlay agree. GL thread only.
    private var logHybridAcceptedPending = false
    // Decision payload for the most recent KPM observation evaluated; read off the GL thread by
    // [hybridKpmDiagnostics]. Immutable data class, so a volatile reference swap is a safe publish.
    @Volatile private var lastHybridKpmDiagnostics =
        com.hereliesaz.graffitixr.common.model.HybridKpmDiagnostics()
    // This session's freshly captured metric page, held until the page↔artwork relation freezes and
    // the two can be persisted as one unit. Null for a restored page (already persisted) and after
    // emit. GL-thread only.
    private var hybridCapturedLuma: ByteArray? = null
    private var hybridCapturedWidth = 0
    private var hybridCapturedHeight = 0
    private var hybridCapturedWidthMeters = 0f
    // A persisted page waiting for the GL thread (needs live camera intrinsics to re-arm KPM).
    @Volatile private var pendingHybridRestore: com.hereliesaz.graffitixr.feature.ar.HybridKpmPage? = null
    // Set by every restoreHybridPage call: the GL thread drops a previously RESTORED page (never a
    // live capture) before arming the new one, so another project's page cannot linger.
    @Volatile private var pendingHybridRestoreReplace = false
    // The armed hybrid reference came from restoreHybridPage, not this session's capture. GL thread.
    private var hybridReferenceRestored = false
    // Set once this renderer has started a target capture. A persisted page belongs to a target
    // from an earlier session; after a capture it can only be older than what this session holds,
    // so restores are refused for the rest of the renderer's life (also closes the window where a
    // slow IO read lands after the capture already discarded the queued restore).
    @Volatile private var doodleCaptureStarted = false
    // Bumped every time an artwork anchor is established (capture confirm OR return-visit reloc).
    // The page↔artwork relation may only freeze against an anchor established AFTER the hybrid
    // page was captured: on a re-capture the old anchor is still live for a few frames and freezing
    // against it pins the page to the placement being replaced.
    private var anchorGeneration = 0L
    // KPM observations at or before this frame timestamp predate the current anchor (GL thread).
    private var hybridEligibleAfterNs = Long.MIN_VALUE
    private var hybridCaptureAnchorGeneration = Long.MAX_VALUE

    /**
     * Emitted on the GL thread once a freshly captured metric page AND its page↔artwork relation
     * exist, so the owner can persist them together. Handlers must hand off to another thread.
     */
    @Volatile var onHybridPageFrozen: ((com.hereliesaz.graffitixr.feature.ar.HybridKpmPage) -> Unit)? = null

    /**
     * Emitted on the GL thread when a new ARCore target capture begins. The owner must drop any
     * frozen-but-uncommitted page from an earlier capture; it must NOT eagerly delete the persisted
     * page, because a capture can still be cancelled or fail to produce a doodle, and the
     * persisted page is bound to its doodle (see ArViewModel) and simply stops restoring once a
     * newer doodle replaces it.
     */
    @Volatile var onHybridPageInvalidated: (() -> Unit)? = null

    /**
     * Queue a persisted hybrid page for re-arming on the next tracking frame. Dropped, not applied,
     * if this session already has its own hybrid page or a capture is pending — a live capture is
     * always newer than anything on disk.
     */
    fun restoreHybridPage(page: com.hereliesaz.graffitixr.feature.ar.HybridKpmPage?) {
        if (doodleCaptureStarted) return
        // Flag first: the GL thread reads it before the page, so it never arms a page unreplaced.
        pendingHybridRestoreReplace = true
        pendingHybridRestore = page?.takeIf { it.isValid() }
    }
    private val mappingViewMatrixScratch = FloatArray(16)
    private val backboneScratch = FloatArray(16)
    // The frozen backbone, and the correction standing when the hold began (GL thread).
    private var backboneWasHolding = false
    private var heldBackbone: FloatArray? = null
    private var correctionAtHold: FloatArray? = null
    // Scratch for composing the overlay matrix (anchor frame * in-plane transform).
    private val overlayBaseScratch = FloatArray(16)
    private val overlayLocalScratch = FloatArray(16)
    private val overlayComposedScratch = FloatArray(16)
    // The same frames for the drawn design, which eases towards the ones above ([correctionEaser]).
    private val overlayDrawnBaseScratch = FloatArray(16)
    private val overlayDrawnScratch = FloatArray(16)
    private val overlayRigidScratch = FloatArray(16)

    // Where the artwork sits (IMPLEMENTATION.md 2.3/2.4), assembled here and handed out through
    // onDesignFootprintChanged.
    //
    // The lock is now GL-thread-only on both sides: the capture-path reader it originally guarded
    // went with `designFootprint()`. It is kept because the four values are only meaningful
    // together, so a future reader from another thread inherits the guarantee rather than having to
    // rediscover the need for it; uncontended, it costs nothing.

    // Guards the design pose while it is composed and copied out. GL-thread-only on both sides now
    // that the capture-path reader is gone, so it states an invariant more than it contends: the
    // pose and the extents handed to onDesignFootprintChanged must come from the same frame.
    private val designFootprintLock = Any()
    private val designRigidModel = FloatArray(16)
    private val designAnchorInvScratch = FloatArray(16)

    // Extracted so the two rules it has to obey — compare against the last PUBLISH not the last
    // frame, and take only drift-immune inputs — are pinned by tests instead of comments. Each was
    // violated once here, and neither was reachable from a test while it lived inside onDrawFrame.
    private val designMoveDetector =
        com.hereliesaz.graffitixr.feature.ar.anchor.DesignMoveDetector()

    private var designPlaced = false

    // Scratch for the 2D perspective content rotation matrix (X/Y axes).
    private val contentRotationScratch = FloatArray(16)
    private val contentRotationTemp = FloatArray(16)
    private val contentRotationMul = FloatArray(16)

    /**
     * Builds a 4×4 column-major matrix that applies 2D perspective rotation for the given X/Y
     * angles (degrees), matching Compose's `graphicsLayer { rotationX; rotationY }`.
     * The matrix warps vertex positions in the overlay's local XY plane (Z stays 0, W encodes
     * perspective) so the shader can divide by W and feed standard W=1 vertices to the MVP pipeline.
     * Returns null when both angles are zero (identity — the shader uses its own identity fallback).
     */
    private fun buildContentRotation(rx: Float, ry: Float): FloatArray? {
        if (rx == 0f && ry == 0f) return null
        // Camera distance relative to the overlay's half-extent. Higher = subtler perspective.
        val d = OverlayRenderer.QUAD_HALF_EXTENT * CONTENT_PERSPECTIVE_FACTOR

        // Build Y perspective matrix: foreshortens left/right edges.
        // Column-major: [cosY,0,0,sinY/d, 0,1,0,0, 0,0,1,0, 0,0,0,1]
        android.opengl.Matrix.setIdentityM(contentRotationScratch, 0)
        if (ry != 0f) {
            val rad = Math.toRadians(ry.toDouble())
            contentRotationScratch[0] = kotlin.math.cos(rad).toFloat()
            contentRotationScratch[3] = kotlin.math.sin(rad).toFloat() / d
        }

        if (rx != 0f) {
            val rad = Math.toRadians(rx.toDouble())
            // Build X perspective matrix: foreshortens top/bottom edges.
            // Column-major: [1,0,0,0, 0,cosX,0,sinX/d, 0,0,1,0, 0,0,0,1]
            android.opengl.Matrix.setIdentityM(contentRotationTemp, 0)
            contentRotationTemp[5] = kotlin.math.cos(rad).toFloat()
            contentRotationTemp[7] = kotlin.math.sin(rad).toFloat() / d
            // Compose: result = Y * X (X applied first to vertices, then Y).
            android.opengl.Matrix.multiplyMM(
                contentRotationMul, 0, contentRotationScratch, 0, contentRotationTemp, 0
            )
            System.arraycopy(contentRotationMul, 0, contentRotationScratch, 0, 16)
        }

        return contentRotationScratch
    }

    private fun resetHybridReference(detachPageAnchor: Boolean = true) {
        // Stop the old page synchronously BEFORE any asynchronous replacement work. Otherwise an
        // in-flight matcher can publish a perfectly valid observation from the superseded wall.
        sphereSlamTracker.clearReference()
        anticipation.reset()
        anticipationCamera = null
        hybridReferenceGeometry = null
        hybridReferencePhysicallyMetric = false
        hybridPoseHistory.clear()
        hybridPageFromArtworkAnchor = null
        lastHybridObservationTimestampNs = Long.MIN_VALUE
        lastHybridKpmDiagnostics = com.hereliesaz.graffitixr.common.model.HybridKpmDiagnostics()
        hybridCapturedLuma = null
        hybridCaptureAnchorGeneration = Long.MAX_VALUE
        hybridReferenceRestored = false

        // Capture-time replacement calls this from onDrawFrame while sessionLock is already held, so
        // detaching here is serialized with every other ARCore call. Off-GL teardown passes false and
        // performs the native Anchor.detach only after its bounded sessionLock acquisition below.
        if (detachPageAnchor) {
            try {
                hybridPageAnchor?.detach()
            } catch (_: Exception) {
                // Session teardown / an already-detached anchor is harmless here.
            }
            hybridPageAnchor = null
        }
    }

    /**
     * Re-arm KPM from a persisted page. GL thread only. No ARCore page anchor is created: the
     * correction solve reads only `page_from_artwork` and the live artwork backbone.
     */
    private fun applyHybridRestore(
        page: com.hereliesaz.graffitixr.feature.ar.HybridKpmPage,
        intrinsics: com.google.ar.core.CameraIntrinsics,
    ) {
        try {
            val dims = intrinsics.imageDimensions
            val dpi = com.hereliesaz.sphereslam.SphereSlamPoseMath
                .dpiForReferenceWidth(page.width, page.widthMeters)
            val cameraModel = com.hereliesaz.sphereslam.SphereSlamTracker.CameraModel(
                width = dims[0],
                height = dims[1],
                fx = intrinsics.focalLength[0],
                fy = intrinsics.focalLength[1],
                cx = intrinsics.principalPoint[0],
                cy = intrinsics.principalPoint[1],
            )
            sphereSlamTracker.reset(cameraModel)
            sphereSlamTracker.setReference(
                luma = java.nio.ByteBuffer.wrap(page.luma),
                width = page.width,
                height = page.height,
                rowStride = page.width,
                dpi = dpi,
            )
            anticipateReference(page.luma, page.width, page.height, cameraModel, page.widthMeters)
            hybridReferenceGeometry = com.hereliesaz.sphereslam.SphereSlamPoseMath
                .pageGeometry(page.width, page.height, dpi)
            hybridReferencePhysicallyMetric = true
            hybridPageFromArtworkAnchor = page.pageFromArtwork.copyOf()
            hybridReferenceRestored = true
            Timber.i(
                "ARDIAG hybrid KPM page restored ${page.width}x${page.height} " +
                    "wall=${page.widthMeters}m dpi=$dpi"
            )
        } catch (e: Exception) {
            // A restore that cannot arm leaves the sidecar off, exactly as before persistence
            // existed; the MobileGS return-visit path is unaffected.
            resetHybridReference()
            Timber.w(e, "ARDIAG hybrid KPM restore failed")
        }
    }

    /** Must be called only while [sessionLock] is held. */
    private fun detachHybridPageAnchorLocked() {
        try {
            hybridPageAnchor?.detach()
        } catch (_: Exception) {
            // Best-effort teardown; the owning Session may already be closing.
        } finally {
            hybridPageAnchor = null
        }
    }

    private fun createWorldAnchor(
        session: Session,
        worldFromLocal: FloatArray,
    ): com.google.ar.core.Anchor {
        val q = com.hereliesaz.sphereslam.math.RigidMath
            .matrixToQuaternion(worldFromLocal)
        return session.createAnchor(
            com.google.ar.core.Pose(
                floatArrayOf(worldFromLocal[12], worldFromLocal[13], worldFromLocal[14]),
                q,
            )
        )
    }

    fun attachSession(session: Session?) {
        sessionLock.withLock {
            if (session != null && attachedSession != null && attachedSession !== session) {
                forgetReplacedSessionLocked()
            }
            if (session != null) attachedSession = session
            this.session = session
            // A database is configured into one session; another has none.
            if (imageTarget?.session !== session) imageTarget = null
            if (session != null) {
                // Reset so the per-frame startup heartbeat fires on every (re)attach/resume, not just
                // the first session — resume is a common spot for camera/GL init stalls.
                frameCount = 0
                resetCameraStreamWatchdog()
                displayRotationHelper.onResume()
                // Display geometry is per-session state. This session is new, so it has never been told
                // the viewport — and onSurfaceChanged won't fire again for a surface that already
                // exists (AR re-entry, resume, or a rebuild onto a fallback camera config). Force the
                // geometry to be re-pushed on the next frame and drop the cached camera UV transform,
                // which belongs to the previous session. Without both, the background quad gets a
                // transform derived from ARCore's default geometry and the camera renders magnified to
                // the point of showing a single pixel across the whole screen.
                displayRotationHelper.markGeometryDirty()
                backgroundRenderer.invalidateDisplayGeometry()
                if (isSurfaceCreated) {
                    session.setCameraTextureName(backgroundRenderer.textureId)
                }

                // Apply queued flashlight state immediately upon attachment (sessionLock is held)
                flashDirty = false
                applyFlashlightStateLocked(session)
                // A fresh session is configured from initArSessionLocked's default; re-assert the
                // artist's choice so it survives AR re-entry and any session rebuild.
                applyFocusModeLocked(session)

                try {
                    val cameraId = session.cameraConfig.cameraId
                    val manager = context.getSystemService(android.content.Context.CAMERA_SERVICE)
                            as android.hardware.camera2.CameraManager
                    val characteristics = manager.getCameraCharacteristics(cameraId)
                    sensorOrientation = characteristics
                        .get(android.hardware.camera2.CameraCharacteristics.SENSOR_ORIENTATION)
                        ?: 90
                    // Anticipated views nearer than this lens focuses would be blur: not built.
                    anticipation.minFocusMeters = com.hereliesaz.graffitixr.feature.ar.anticipation.HalfSphere.minFocusMeters(
                        characteristics.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
                    )
                } catch (_: Exception) {
                    sensorOrientation = 90
                    anticipation.minFocusMeters = com.hereliesaz.graffitixr.feature.ar.anticipation.HalfSphere.DEFAULT_MIN_FOCUS_M
                }
            } else {
                displayRotationHelper.onPause()
            }
        }
    }

    /**
     * The last session attached, kept across detach: a different one is a different tracking world.
     * Guarded by [sessionLock].
     */
    private var attachedSession: Session? = null

    /**
     * Drops everything that names the replaced session's anchors or its world coordinates. That
     * session is closed, so its anchors are forgotten without a native call. Call with [sessionLock]
     * held.
     */
    private fun forgetReplacedSessionLocked() {
        preCaptureAnchor = null
        restorePreCaptureAnchorRequested = false
        anchorEstablished = false // also clears the orchestrator, which never detaches on clear
        pendingAnchorEstablishment = false
        pendingRelocAnchor = null
        pendingCapturedWallPlane = null
        anchorRequestSinceMs = 0L
        relocAnchorCandidate = null
        turnVeto.reset()
        anchorSurfaceNormal.fill(0f)
        anchorNormalIsWall = false
        relocWallUnconfirmed = false
        wallMeasureAvailable = false
        overlayRotationCorrectionPending = false
        overlayRotationCorrectionApplied = false
        overlayCorrectionAwaitsTracking = false
        android.opengl.Matrix.setIdentityM(overlayRotationCorrection, 0)
        cloudAnchor = null
        pointCloudRenderer.clear()
        cloudResolveResult = null
        cloudHostLocal = null
        resetEdgeCloud()
        resetEdgeCoop()
        hybridPageAnchor = null
        resetHybridReference(detachPageAnchor = false)
        doodleCaptureStarted = false // the persisted page may be offered again
        poseFusion.reset(slamManager.getRelocResultInto(relocBuf)[18])
        correctionArbiter.reset()
        backboneWasHolding = false; heldBackbone = null; correctionAtHold = null
        anchorGeneration++
    }

    /** The anchor a capture replaced, until the capture succeeds or is abandoned. GL thread. */
    internal class PreCaptureAnchor(
        val established: Boolean,
        val anchorTransform: FloatArray?,
        val surfaceNormal: FloatArray,
        val rotationCorrection: FloatArray,
        val rotationPending: Boolean,
        val rotationApplied: Boolean,
        val normalIsWall: Boolean,
        val wallUnconfirmed: Boolean,
        val pathTag: String,
        val fusionCorrection: FloatArray?,
    ) {
        lateinit var anchors: com.hereliesaz.graffitixr.feature.ar.anchor.AnchorOrchestrator.Held
    }

    private var preCaptureAnchor: PreCaptureAnchor? = null
    @Volatile private var restorePreCaptureAnchorRequested = false

    /** A failed recapture put the anchor back (GL thread); false: there was none, and is none. */
    @Volatile var onAnchorRestored: ((anchored: Boolean) -> Unit)? = null

    /** The capture that asked for a new anchor failed: put the old one back. Safe from any thread. */
    fun restorePreCaptureAnchor() {
        restorePreCaptureAnchorRequested = true
    }

    /** The anchor state as it stands. Call before establishment writes anything. */
    internal fun snapshotPreCaptureAnchor() = PreCaptureAnchor(
        anchorEstablished, slamManager.getAnchorTransform(),
        anchorSurfaceNormal.copyOf(), overlayRotationCorrection.copyOf(),
        overlayRotationCorrectionPending, overlayRotationCorrectionApplied,
        anchorNormalIsWall, relocWallUnconfirmed, anchorPathTag, poseFusion.snapshotCorrection(),
    )

    /** Sets the old anchors aside, just before the capture's anchor replaces them. */
    internal fun holdPreCaptureAnchor(before: PreCaptureAnchor) {
        restorePreCaptureAnchorRequested = false
        if (preCaptureAnchor != null) return // still unresolved: the older one is the one to return to
        before.anchors = anchorOrchestrator.hold()
        preCaptureAnchor = before
    }

    /**
     * Once a frame, under [sessionLock]: keeps or undoes a capture's anchor. The gate is read first,
     * because an abandoned capture asks for the restore before it lowers the gate.
     */
    internal fun settlePreCaptureAnchor() {
        val awaiting = slamManager.awaitingNewDoodle
        val restore = restorePreCaptureAnchorRequested
        val held = preCaptureAnchor
        if (held == null) {
            if (restore && !awaiting) restorePreCaptureAnchorRequested = false
            return
        }
        if (!restore) {
            if (!awaiting) {
                anchorOrchestrator.discard(held.anchors)
                preCaptureAnchor = null
            }
            return
        }
        restorePreCaptureAnchorRequested = false
        preCaptureAnchor = null
        // With no anchor before, a saved Doodle must stay free to find its own wall; with no saved
        // Doodle either, the new anchor is the only placement there is, so it stands.
        if (!held.established && slamManager.captureAnchorCam == null) return
        anchorOrchestrator.restore(held.anchors)
        System.arraycopy(held.surfaceNormal, 0, anchorSurfaceNormal, 0, 3)
        System.arraycopy(held.rotationCorrection, 0, overlayRotationCorrection, 0, 16)
        overlayRotationCorrectionPending = held.rotationPending
        overlayRotationCorrectionApplied = held.rotationApplied
        anchorNormalIsWall = held.normalIsWall
        relocWallUnconfirmed = held.wallUnconfirmed
        anchorPathTag = held.pathTag
        if (held.established) held.anchorTransform?.let { slamManager.updateAnchorTransform(it) }
        anchorEstablished = held.established
        poseFusion.reset(slamManager.getRelocResultInto(relocBuf)[18])
        poseFusion.restoreCorrection(held.fusionCorrection)
        correctionArbiter.reset()
        backboneWasHolding = false; heldBackbone = null; correctionAtHold = null
        anchorGeneration++
        hybridPoseHistory.clear()
        doodleCaptureStarted = false
        onAnchorRestored?.invoke(held.established)
    }

    /** The latest CV preview composite, or null to drop it. Safe from any thread. */
    fun setCvPreview(bitmap: Bitmap?) {
        pendingCvPreview = bitmap
        cvPreviewDirty = true
    }

    fun updateOverlayBitmap(bitmap: Bitmap?) {
        pendingOverlayBitmap = bitmap
        overlayBitmapDirty = true
        if (bitmap != null) {
            lastBitmapW = bitmap.width
            lastBitmapH = bitmap.height
        }
    }

    fun updateOverlayExtent(halfW: Float, halfH: Float) {
        // Border marks the detected anchor region (small, derived from depth).
        overlayRenderer.setBorderExtent(halfW, halfH)
        // Image quad is always large so artwork is never spatially confined.
        overlayRenderer.setExtent(OverlayRenderer.QUAD_HALF_EXTENT, OverlayRenderer.QUAD_HALF_EXTENT)
        // Re-arm the one-shot screen fit. This call OVERWRITES whatever the fit last set with a 10 m
        // placeholder; without re-arming, the fit never restores a real size, the published design
        // footprint stays that placeholder, and Φ swallows every feature in view — reporting zero
        // backbone, and repartitioning the live doodle into one that can never relocalize.
        quadInitialFitApplied = false
    }

    /**
     * Request a flashlight state change. ONLY sets flags: the actual ARCore configure() is applied
     * on the GL thread at the top of the next frame (or in [attachSession], which holds the lock).
     * Calling configure() directly from here — the main thread — raced session.update() on the GL
     * thread; ARCore's Session is not thread-safe and that race corrupted its perception pipeline
     * (native SIGSEGV on ARCore's MTC_vio thread).
     */
    fun updateFlashlight(isOn: Boolean) {
        isFlashlightRequested = isOn
        flashDirty = true
    }

    /**
     * Request an autofocus-mode change, applied on the GL thread like [updateFlashlight] and for the
     * same reason: `Session.configure()` from the main thread races `update()`, and ARCore's Session
     * is not thread-safe.
     *
     * Exists so `FocusMode.FIXED` vs `AUTO` can be A/B'd on a wall without rebuilding the session.
     * The two are a genuine trade-off, not a bug with a right answer: FIXED parks the lens at
     * infinity and keeps the optics constant, which is what ARCore's triangulation wants, but at
     * arm's length in low light it delivers a blurred frame with no usable texture — no features, no
     * planes. AUTO fixes the blur and in exchange sweeps the effective focal length mid-stream,
     * which on devices with sloppy OEM intrinsics is a documented source of tracking instability.
     * Which one wins depends on the device and on how the artist works, so it is a switch.
     */
    fun updateAutoFocus(enabled: Boolean) {
        isAutoFocusRequested = enabled
        focusDirty = true
    }

    @Volatile private var isAutoFocusRequested: Boolean = true
    @Volatile private var focusDirty: Boolean = false

    /**
     * Applies the requested focus mode via Session.configure(). MUST be called with [sessionLock]
     * held, for the same serialisation reason as [applyFlashlightStateLocked].
     */
    private fun applyFocusModeLocked(activeSession: Session) {
        val wanted = if (isAutoFocusRequested) Config.FocusMode.AUTO else Config.FocusMode.FIXED
        try {
            val config = activeSession.config
            if (config.focusMode != wanted) {
                config.focusMode = wanted
                activeSession.configure(config)
                onDiag("focus: ${if (isAutoFocusRequested) "AUTO" else "FIXED"}")
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to set focus mode via ARCore Config")
            onDiag("focus: change rejected (${e.javaClass.simpleName})")
        }
    }

    /**
     * Applies the requested flash mode via Session.configure(). MUST be called with [sessionLock]
     * held (GL frame body or [attachSession]) so configure() is serialized against update().
     */
    private fun applyFlashlightStateLocked(activeSession: Session) {
        val wanted = if (isFlashlightRequested) Config.FlashMode.TORCH else Config.FlashMode.OFF
        try {
            val config = activeSession.config
            if (config.flashMode != wanted) {
                config.flashMode = wanted
                activeSession.configure(config)
            }
            flashUnsupportedReported = false
        } catch (e: Exception) {
            // ARCore rejects TORCH when the device has no flash unit or the selected camera config
            // can't drive it. This used to be logged and dropped, so the rail's torch button latched
            // on while the light stayed off and the artist had no way to know the camera — not their
            // technique — was why a dark wall wouldn't read. Surface it once per request instead.
            Timber.e(e, "Failed to set flash mode via ARCore Config")
            if (isFlashlightRequested && !flashUnsupportedReported) {
                flashUnsupportedReported = true
                onDiag("flashlight: not available on this camera config (${e.javaClass.simpleName})")
                onFlashlightUnavailable()
            }
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        onDiag("surface: onSurfaceCreated start")
        GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
        backgroundRenderer.createOnGlThread(context)
        // The GL surface is (re)born here, so recompute the camera UV transform once the follow-up
        // onSurfaceChanged has pushed the viewport, rather than reusing UVs cached before the pause.
        backgroundRenderer.invalidateDisplayGeometry()
        timelapseCapture.forget()
        onDiag("surface: bg prog=${backgroundRenderer.isProgramReady} shader=${backgroundRenderer.shaderLog} tex=${backgroundRenderer.textureId}")

        // onSurfaceCreated runs on every NEW EGL context — first creation and again after
        // GLSurfaceView.onPause destroyed the old one (background/foreground). Every sub-renderer
        // forgets the dead context's GL names in its createOnGlThread; the artwork texture lives
        // only in GPU memory, so re-upload the retained bitmap into the fresh texture. Without this
        // the overlay kept `hasTexture == true` over an empty texture and drew black.
        overlayRenderer.createOnGlThread()
        if (pendingOverlayBitmap != null) overlayBitmapDirty = true
        cvPreviewRenderer.createOnGlThread()
        if (pendingCvPreview != null) cvPreviewDirty = true
        pointCloudRenderer.createOnGlThread(context)
        planeRenderer.createOnGlThread(context)
        arDebugRenderer.createOnGlThread(context)
        try {
            perceptionFbo.createOnGlThread(context)
        } catch (t: Throwable) {
            Timber.e(t, "ARDIAG perception FBO init failed — perception will draw un-throttled")
            onDiag("surface: perceptionFbo FAILED ${t.javaClass.simpleName}")
        }
        isSurfaceCreated = true
        onDiag("surface: done")

        Timber.i("ARDIAG onSurfaceCreated: bgTexture=${backgroundRenderer.textureId}")

        sessionLock.withLock {
            session?.setCameraTextureName(backgroundRenderer.textureId)
        }

        startStallWatchdog()
    }

    /** Watches the GL render thread from the side. If onDrawFrame stops advancing — blocked inside
     *  session.update() or another native call — the blocked thread can't report on itself, so this
     *  one surfaces the stuck step on screen exactly once (per attach/reconfigure — see
     *  [resetCameraStreamWatchdog]).
     *
     *  This tracks "time since the last onDrawFrame tick" ([lastTickMs]), which keeps advancing right
     *  up until a stall starts NO MATTER WHEN that is — including well after the camera has already
     *  been streaming successfully for a while (e.g. it is later disconnected, or an unrelated ARCore
     *  native call wedges). The condition below must therefore NOT also require `!camStreamReported`:
     *  that field latches true on the FIRST successful camera frame and is only cleared by
     *  [resetCameraStreamWatchdog], so gating on it made this watchdog fire at most once ever, and only
     *  for a stall that happened before any frame had arrived — a later stall, which is exactly the
     *  case this doc describes, could never be caught. */
    private fun startStallWatchdog() {
        if (watchdog != null) return
        lastTickMs = android.os.SystemClock.elapsedRealtime()
        watchdog = Thread {
            while (!isDestroying) {
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
                val tick = lastTickMs
                if (tick == 0L || isDestroying || stallWatchdogPaused) continue
                val age = android.os.SystemClock.elapsedRealtime() - tick
                if (age > 2500 && !stallReported) {
                    stallReported = true
                    // lastStep now tracks every stage of onDrawFrame (not just up to "update"), so
                    // this names the actual wedged stage: "update" = ARCore blocked waiting on the
                    // camera; "slamCamera"/"slamFeed"/"mesh" = a native SLAM call; "frameDone" =
                    // the frame finished and the GL thread never came back (swap/pause/scheduler).
                    val whenText = if (camStreamReported) {
                        "camera had already been streaming"
                    } else {
                        "no camera frame ever arrived"
                    }
                    onDiag("RENDER STALLED f=$frameCount step=$lastStep for ${age}ms ($whenText)")
                    // Pass whether a camera frame ever arrived: a stall AFTER streaming began is a
                    // native/GL stall (slamCamera/slamFeed/mesh), not a camera-feed fault, and must not
                    // make the ViewModel blame the camera config.
                    reportCameraNotFeeding(camStreamReported)
                }
            }
        }.apply { isDaemon = true; name = "ArStallWatchdog"; start() }
    }

    /** Fire the camera-not-feeding self-heal hook at most once. Called from the side watchdog thread
     *  (GL thread blocked in update()) or the draw thread's "no frame after Nf" check — both mean the
     *  selected camera config isn't streaming into ARCore. [cameraEverStreamed] is false for a true
     *  no-first-frame fault and true for a stall after frames were already flowing. */
    private fun reportCameraNotFeeding(cameraEverStreamed: Boolean) {
        if (cameraNotFeedingReported) return
        cameraNotFeedingReported = true
        onCameraNotFeeding?.invoke(cameraEverStreamed)
    }

    /** Clears the camera-streaming/stall verdict so a freshly attached or reconfigured session earns a
     *  fresh on-screen verdict and the self-heal hook re-arms for the new camera config. */
    fun resetCameraStreamWatchdog() {
        camStreamReported = false
        camStallWarned = false
        stallReported = false
        cameraNotFeedingReported = false
        lastTickMs = android.os.SystemClock.elapsedRealtime()
        camWaitStartMs = lastTickMs
    }

    /** Stops the stall watchdog's clock while the session is paused: no frames arrive then by design. */
    private fun pauseStallWatchdog() {
        stallWatchdogPaused = true
    }

    /** Restarts the stall watchdog's clock after a pause; a stall verdict from before it does not carry over. */
    private fun resumeStallWatchdog() {
        lastTickMs = android.os.SystemClock.elapsedRealtime()
        camWaitStartMs = lastTickMs
        stallReported = false
        stallWatchdogPaused = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        surfaceWidth = width
        surfaceHeight = height
        displayRotationHelper.onSurfaceChanged(width, height)
        slamManager.setViewportSize(width, height)
        if (perceptionFbo.ready) perceptionFbo.resize(width, height)
    }

    /**
     * Draw every world-locked perception layer in one pass: the diagnostic layers (feature points,
     * plane grids, accumulated point cloud), each behind its own toggle.
     * Called either into the throttled FBO (normal path) or directly every frame (FBO-unavailable
     * fallback). Mirrors the gating each layer had when drawn inline.
     */
    private fun drawPerceptionLayers(
        frame: Frame,
        activeSession: Session,
        camera: com.google.ar.core.Camera,
        viewMatrix: FloatArray,
        projMatrix: FloatArray,
        voxelRevealMaskActive: Boolean,
        isTracking: Boolean
    ) {
        // Diagnostic perception view: ALL active layers of what the AR is seeing.
        // showVoxels/showMesh are NOT consulted: the voxel/splat map and SurfaceMesh were deleted, so
        // neither draws anything, and including them here meant two toggles that render nothing could
        // still switch on the container for the three that do. Only the layers that actually draw
        // decide whether the perception view is worth composing.
        val anyLayerOn = showFeaturePoints || showPlaneGrids || showPoints
        // Show the perception mask (feature points / voxels) on the LIVE camera during scanning —
        // including while aiming a target. The captured frame is the raw camera image (GL overlays
        // aren't baked in), so the mask belongs here, not painted onto the frozen target preview.
        // The confidence-tinted voxel cloud must NOT be drawn over the artwork — it would occlude
        // the very thing the artist is here to see. anchorEstablished is the authoritative gate:
        // once a target exists the map is hidden (the artist is painting). We deliberately key off anchorEstablished
        // rather than the shared hideVisualization flag, which freeze/export/user-settings also toggle
        // and would otherwise flip the cloud back on mid-session. hideVisualization still suppresses it
        // on demand (freeze preview, export capture, manual setting). Processing keeps running
        // regardless; only the draw is gated.
        if (perceptionVisible(hideVisualization, isTracking, anchorEstablished, anyLayerOn)) {
            if (showFeaturePoints) {
                try {
                    frame.acquirePointCloud().use { arDebugRenderer.update(it) }
                } catch (_: Exception) {
                    // NotYetAvailable/DeadlineExceeded — draw the last uploaded cloud instead.
                }
                arDebugRenderer.draw(viewMatrix, projMatrix)
            }
            if (showPlaneGrids) {
                planeRenderer.drawPlanes(activeSession, viewMatrix, projMatrix, camera.pose, gridMode = true)
            }
            if (showPoints) {
                // Through the anchor's CURRENT pose, so every ARCore world correction since the
                // points were captured is applied to them. Skipped when there is no tracked anchor:
                // there is no frame to express them in, and drawing them at the identity would put
                // the whole cloud at the world origin.
                cloudAnchorModel(activeSession, camera)?.let { model ->
                    pointCloudRenderer.draw(viewMatrix, projMatrix, model)
                }
            }
            // A1 (voxel-map removal): voxel/mesh debug draw retired — the dense map is being removed
            // (A3 deletes the native subsystem). ARCore-based perception layers above (feature points,
            // plane grids, accumulated cloud points) remain as the cheap "what am I seeing" indicators.
            if (frameCount % 120 == 0) {
                // Decides "no data" vs "drawn but invisible" from the diag log alone. planes=0 with
                // healthy feat/pts for many seconds used to be a dead end: it doesn't say whether
                // ARCore's plane finder ever fired at all (rawPlanes=0, a config/pipeline problem) or
                // fired but the results never reached TRACKING (rawPlanes>0, planes=0 — a scene/motion
                // problem, e.g. candidates stuck PAUSED or repeatedly discarded). cfg carries the
                // session settings that change what the plane finder can see, so a capture spanning a
                // mid-session focus/stereo change is no longer ambiguous about which mode was active
                // when planes failed to form.
                val allPlanes = activeSession.getAllTrackables(com.google.ar.core.Plane::class.java)
                val planeCount = allPlanes.count { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null }
                val rawPlaneCount = allPlanes.size
                val cfg = activeSession.config
                onDiag(
                    "debugView: feat=${arDebugRenderer.lastPointCount} planes=$planeCount rawPlanes=$rawPlaneCount " +
                        "pts=${pointCloudRenderer.accumulatedPointCount} fps=${effectivePerceptionFps()} " +
                        "focus=${cfg.focusMode} depth=${cfg.depthMode} planeMode=${cfg.planeFindingMode} " +
                        "stereo=${activeSession.cameraConfig.stereoCameraUsage == com.google.ar.core.CameraConfig.StereoCameraUsage.REQUIRE_AND_USE}"
                )
            }
        }
    }

    /** Perception redraw rate: full normally, floored while any enabled throttle trigger is active. */
    /**
     * `[tx, ty, tz, qx, qy, qz, qw]` for an ARCore pose, or empty if it throws.
     *
     * Flattened rather than stored as a Pose because this crosses into a serializable model: a Pose
     * is an ARCore handle, and persisting one would tie a saved project to the SDK's object graph.
     */
    private fun poseToList(pose: com.google.ar.core.Pose?): List<Float> = try {
        if (pose == null) emptyList() else listOf(
            pose.tx(), pose.ty(), pose.tz(),
            pose.qx(), pose.qy(), pose.qz(), pose.qw(),
        )
    } catch (e: Exception) {
        Timber.w(e, "pose flatten failed")
        emptyList()
    }

    /**
     * Whether system auto-rotate is on.
     *
     * Recorded at capture because it is the one setting that explains a `rotationNeeded` which
     * disagrees with the physical attitude: `screenOrientation="fullUser"` honours it, so with
     * auto-rotate off the window orientation stops following the device entirely. It is also the
     * precondition for EVALUATION.md E0b — with it off, rotating the phone does not move the
     * experiment's independent variable at all.
     */
    private fun isAutoRotateEnabled(): Boolean = try {
        android.provider.Settings.System.getInt(
            context.contentResolver,
            android.provider.Settings.System.ACCELEROMETER_ROTATION,
        ) == 1
    } catch (_: Exception) {
        false
    }

    private fun effectivePerceptionFps(): Int {
        val laggy = lagThrottleEnabled && perceptionRefreshAvgMs > PERCEPTION_LAG_MS
        return if (systemThrottle || laggy) PERCEPTION_FLOOR_FPS else PERCEPTION_FULL_FPS
    }

    /** True when the camera pose moved enough since the last perception refresh to warrant a redraw. */
    private fun perceptionPoseChanged(view: FloatArray): Boolean {
        var maxDelta = 0f
        for (i in 0 until 16) {
            val d = kotlin.math.abs(view[i] - lastPerceptionView[i])
            if (d > maxDelta) maxDelta = d
        }
        return maxDelta > PERCEPTION_POSE_EPSILON
    }

    /** True when the camera pose moved past the (coarser) idle threshold since the last heavy frame. */
    private fun idlePoseChanged(view: FloatArray): Boolean {
        var maxDelta = 0f
        for (i in 0 until 16) {
            val d = kotlin.math.abs(view[i] - idlePose[i])
            if (d > maxDelta) maxDelta = d
        }
        return maxDelta > IDLE_POSE_EPSILON
    }

    /**
     * Decides whether to run the heavy native SLAM/VIO work this frame, updating [isIdle]. Returns
     * true on a full (heavy) frame; false on a gated idle frame. The phone is "idle" only when the
     * anchor is established, no scan/capture/gesture is active, tracking is healthy, and the
     * pose has been still past the enter-debounce. Exit from idle is instant (first motion frame),
     * with a brief full-rate hold so it can't oscillate at the threshold. While idle, heavy work runs
     * at [idleRateCeilingFps]; while active it's uncapped unless [activeRateCeilingFps] > 0.
     */
    private fun shouldRunHeavyThisFrame(view: FloatArray, tracking: Boolean): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val active = !anchorEstablished || captureRequested || isCapturingDoodle ||
            scanPhase == ScanPhase.AMBIENT || gestureInProgress || !tracking
        val moved = !haveIdlePose || idlePoseChanged(view)
        if (active || moved) {
            isIdle = false
            resumeHoldUntilMs = now + RESUME_HOLD_MS
            noMotionSinceMs = 0L
        } else if (now >= resumeHoldUntilMs) {
            if (noMotionSinceMs == 0L) noMotionSinceMs = now
            if (now - noMotionSinceMs >= IDLE_ENTER_DEBOUNCE_MS) isIdle = true
        }
        val targetFps = when {
            !adaptiveRateEnabled -> 0   // master off → always full rate (no idle or battery capping)
            isIdle -> idleRateCeilingFps.coerceAtLeast(1)
            activeRateCeilingFps > 0 -> activeRateCeilingFps
            else -> 0
        }
        val heavy = targetFps <= 0 || (now - lastHeavyWorkMs) >= (1000L / targetFps)
        if (heavy) {
            lastHeavyWorkMs = now
            // Re-baseline the idle pose only on heavy frames, so slow drift accumulates across gated
            // frames and eventually trips idlePoseChanged() rather than being silently tracked away.
            System.arraycopy(view, 0, idlePose, 0, 16)
            haveIdlePose = true
        }
        return heavy
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        // Mode-exit was requested: stop driving ARCore so teardown is effectively
        // instantaneous and we never touch a session that is being closed.
        if (isDestroying) return
        frameCount++
        frameStartNs = android.os.SystemClock.elapsedRealtimeNanos()
        frameRateWatch.frame(frameStartNs)?.let { onFrameRateLow?.invoke(it) }
        // Latch the export request HERE, at the top of the frame, not at the readback site near the
        // end. ArViewModel.requestExport sets hideVisualization before exportRequested, so observing
        // the request at frame start guarantees the suppression is already in effect for everything
        // this frame draws. Reading the flag at the end instead meant a request landing mid-frame —
        // after the perception layers had already been drawn with suppression off — was still served
        // by that same frame's readback, baking feature points / plane grids into the exported image.
        // Only latched here; consumed at the export block below, so a frame that bails early (no
        // session yet) still leaves the request pending for the next one, as before.
        val exportThisFrame = exportRequested
        lastTickMs = android.os.SystemClock.elapsedRealtime()
        lastStep = "lock"

        sessionLock.withLock {
            val activeSession = session
            if (activeSession == null) {
                if (frameCount == 1 || frameCount % 120 == 0) {
                    Timber.w("ARDIAG onDrawFrame: session null -> camera black")
                    onDiag("render: f=$frameCount session null -> black")
                }
                return
            }

            lastStep = "setTex"
            activeSession.setCameraTextureName(backgroundRenderer.textureId)
            if (flashDirty) {
                flashDirty = false
                lastStep = "flash"
                applyFlashlightStateLocked(activeSession)
            }
            if (focusDirty) {
                focusDirty = false
                lastStep = "focus"
                applyFocusModeLocked(activeSession)
            }
            lastStep = "displayGeom"
            displayRotationHelper.updateSessionIfNeeded(activeSession)

            lastStep = "update"
            val frame: Frame = try {
                activeSession.update()
            } catch (_: SessionPausedException) {
                if (frameCount % 120 == 0) {
                    Timber.w("ARDIAG onDrawFrame: SessionPaused -> camera black")
                    onDiag("render: session paused -> black")
                }
                return
            } catch (e: Exception) {
                Timber.e(e, "ARDIAG ARCore session update failed -> camera black")
                if (frameCount % 120 == 0) onDiag("render: update() failed: ${e.javaClass.simpleName} -> black")
                return
            }

            latestFrame.set(frame)
            latestFrameTimestampNs = frame.timestamp
            lastStep = "hitTests"
            drainHitTestQueue(frame)
            // Camera-streaming verdict, surfaced on-screen so we don't need adb. ARCore returns ts=0
            // until its first camera image lands; once ts>0 the camera IS streaming into the texture.
            val ts = frame.timestamp
            if (ts > 0L && !camStreamReported) {
                camStreamReported = true
                onDiag("CAMERA STREAMING f=$frameCount ts=$ts track=${frame.camera.trackingState}")
            } else if (ts == 0L && !camStreamReported && !camStallWarned &&
                camWaitStartMs > 0L &&
                android.os.SystemClock.elapsedRealtime() - camWaitStartMs > 8000L
            ) {
                // 8s of wall time with no camera image: the device's camera pipeline never started
                // feeding ARCore (resume() succeeded but no frames) — distinct from a slow first
                // frame (this device routinely takes ~3s) and from a slow converge.
                camStallWarned = true
                onDiag("CAMERA STALL: no frame after ${frameCount}f / ${android.os.SystemClock.elapsedRealtime() - camWaitStartMs}ms (ts still 0) -> camera not streaming")
                // This branch is reached only while !camStreamReported, so no frame ever arrived.
                reportCameraNotFeeding(cameraEverStreamed = false)
            }
            // AMBIENT scan in progress (reported in the heartbeat log; the camera background itself is a
            // plain pass-through — the screen-space halftone reveal was removed in 425ed4012).
            val scanActive = !anchorEstablished && ambientScanEnabled && scanPhase == ScanPhase.AMBIENT
            // Voxel-method reveal-mask: while scanning in VOXEL_HASH, the camera renders full colour
            // but DIMMED, and the voxel coverage pass (composited below as a mask) reveals the world
            // at full brightness/colour only where it has been mapped — so the user literally sees
            // what hasn't been scanned yet (it stays dark).
            // A1 (voxel-map removal): the dense voxel map is being retired — it never fed pose
            // (relocalization rides the doodle + PnP), and was scan-reveal visualization only.
            // Forcing the reveal mask off disables drawCoverage() and the camera dimming. Reversible:
            // restore the !anchorEstablished/VOXEL_HASH predicate to re-enable. Native map processing is
            // untouched here (A3 removes it).
            val voxelRevealMaskActive = false
            lastStep = "bgDraw"
            // Always draw the camera in full colour (the B&W path is retired); the dimming + reveal
            // for voxel scanning is done by the perception composite (reveal mask), not the camera shader.
            backgroundRenderer.draw(frame)
            timelapseCapture.beginFrame(
                timelapse, frame.timestamp, android.os.SystemClock.elapsedRealtime(), surfaceWidth, surfaceHeight,
            )
            // Coverage mask is now drawn with the throttled perception layers (see "debugView").
            if (frameCount <= 10 || frameCount % 60 == 0) {
                Timber.i("ARDIAG drawFrame f=$frameCount tracking=${frame.camera.trackingState} anchor=$anchorEstablished ambientScan=$ambientScanEnabled scanActive=$scanActive")
                // On-screen heartbeat. f climbing => render loop alive; ts (camera frame timestamp)
                // changing => ARCore is streaming camera images; track => PAUSED until ARCore converges.
                // f stuck at 1 = loop stalled; f climbs + ts frozen = camera not streaming; f climbs +
                // ts changes + still black = camera is drawing but hidden (z-order/opaque overlay).
                onDiag("render: f=$frameCount track=${frame.camera.trackingState} ts=${frame.timestamp}")
            }

            // Scan/world-mapping indicator: detected planes render as metric grids anchored to the
            // real 3D surfaces (0.25 m cells, local axes emphasised), so the user can read each
            // plane's orientation at a glance. Only while scanning and tracking.
            lastStep = "planes"
            // Scan-time plane grids are now drawn with the throttled perception layers (see "debugView").

            observeEdgeCloud(frame)
            observeEdgeCoop(frame)
            lastStep = "anchorEstablish"
            settlePreCaptureAnchor()
            // First-run doodle demo: once a surface exists and we're tracking, auto-establish the
            // wall anchor (same path as a capture confirm, minus the doodle) so the scribble has
            // somewhere to stick. One-shot per doodle session.
            if (doodleLockActive && !anchorEstablished && !pendingAnchorEstablishment &&
                !doodleAutoAnchorRequested && planeDetectedReported &&
                frame.camera.trackingState == TrackingState.TRACKING
            ) {
                doodleAutoAnchorRequested = true
                pendingAnchorEstablishment = true
            }
            // Edges started on a project with no anchor: same establishment as a capture confirm, minus the Doodle.
            if (outlineWantsAnchor && !anchorEstablished && !pendingAnchorEstablishment && !isCapturingDoodle &&
                frame.camera.trackingState == TrackingState.TRACKING &&
                // A plane under the screen centre, not merely one somewhere: an anchor on a stray point has
                // no wall frame, and nothing would replace it.
                frame.hitTest(surfaceWidth / 2f, surfaceHeight / 2f).any { h ->
                    (h.trackable as? com.google.ar.core.Plane)?.isPoseInPolygon(h.hitPose) == true
                }
            ) {
                pendingAnchorEstablishment = true
            }
            if (!anchorEstablished && !pendingAnchorEstablishment && !isCapturingDoodle &&
                !slamManager.awaitingNewDoodle &&
                // An edges-only project waits for its cloud resolve (<= 15 s); a Doodle's own fix never waits.
                !(cloudHoldsAnchor() && edgesOnlyProvider?.invoke() == true) &&
                frame.camera.trackingState == TrackingState.TRACKING
            ) {
                val cac = slamManager.captureAnchorCam
                if (cac != null) {
                    val r = slamManager.getRelocResultInto(relocBuf)
                    val seq = r[18]
                    if (seq > 0f && seq != relocAnchorLastSeq) {
                        relocAnchorLastSeq = seq
                        val inliers = r[16]
                        val ratio = if (r[17] > 0f) inliers / r[17] else 0f
                        if (ratio >= com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.COLD_SNAP_INLIER_RATIO &&
                            inliers >= com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.COLD_SNAP_MIN_INLIERS
                        ) {
                            val v = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.solveViewOf(r)
                                ?: FloatArray(16).also { frame.camera.getViewMatrix(it, 0) }
                            val pose = com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion
                                .composeCorrected(v, r.copyOf(16), cac)
                            val prev = relocAnchorCandidate
                            if (wallOrientationRejects(frame, pose, turnVeto)) {
                                // Right marks, wrong wall: not the saved wall's orientation.
                                relocAnchorCandidate = null
                            } else if (prev != null &&
                                !com.hereliesaz.graffitixr.feature.ar.anchor.PoseFusion.diverged(prev, pose)
                            ) {
                                relocAnchorCandidate = null
                                pendingRelocAnchor = pose
                                pendingAnchorEstablishment = true
                                Timber.i("ARDIAG return-visit anchor from reloc seq=$seq inliers=$inliers ratio=$ratio")
                            } else {
                                relocAnchorCandidate = pose
                            }
                        } else {
                            relocAnchorCandidate = null
                        }
                    }
                }
            }
            // Return visit through ARCore's image tracking: a fully tracked picture of the Doodle is the wall.
            if (!anchorEstablished && !pendingAnchorEstablishment && !isCapturingDoodle &&
                !slamManager.awaitingNewDoodle && frame.camera.trackingState == TrackingState.TRACKING
            ) {
                slamManager.captureAnchorCam?.let { cac -> imageAnchorFix(activeSession, cac) }
                    ?.takeIf { !wallOrientationRejects(frame, it) }
                    ?.let {
                        pendingRelocAnchor = it
                        pendingAnchorEstablishment = true
                        Timber.i("ARDIAG return-visit anchor from the IMAGE target")
                    }
            }
            geospatialTick(activeSession, frame)
            if (!pendingAnchorEstablishment) anchorRequestSinceMs = 0L
            val anchorRequest = if (!pendingAnchorEstablishment) null else {
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (anchorRequestSinceMs == 0L) anchorRequestSinceMs = nowMs
                anchorRequestAction(frame.camera.trackingState == TrackingState.TRACKING, nowMs - anchorRequestSinceMs)
            }
            if (anchorRequest == AnchorRequestAction.DROP) {
                pendingAnchorEstablishment = false
                pendingRelocAnchor = null
                pendingCapturedWallPlane = null
                Timber.w("ARDIAG anchor request dropped: camera not tracking for ${ANCHOR_REQUEST_TTL_MS}ms")
            }
            if (anchorRequest == AnchorRequestAction.ESTABLISH) {
                pendingAnchorEstablishment = false
                // Non-null only for a return-visit anchor (see [relocAnchorCandidate]); consumed here so
                // a later capture-confirm establishment falls through to the hit-test path.
                val relocPose = pendingRelocAnchor
                pendingRelocAnchor = null
                val capturedPlane = pendingCapturedWallPlane
                pendingCapturedWallPlane = null
                // A capture's anchor is provisional until its Doodle is installed.
                val beforeCapture =
                    if (relocPose == null && slamManager.awaitingNewDoodle) snapshotPreCaptureAnchor() else null
                try {
                    val camera = frame.camera
                    val viewMat = FloatArray(16)
                    camera.getViewMatrix(viewMat, 0)
                    
                    val hitX = 0.5f; val hitY = 0.5f
                    // Frame.hitTest expects coordinates in the space passed to
                    // Session.setDisplayGeometry — the GLSurfaceView's actual size (surfaceWidth/
                    // surfaceHeight, set in onSurfaceChanged) — NOT android.resources.displayMetrics,
                    // which is a different quantity (e.g. under multi-window, different DPI scaling
                    // paths, or a GL surface that isn't full-screen). This only "worked" before because
                    // hitX/hitY are both 0.5 (screen center), where both coordinate spaces agree.
                    val hits = frame.hitTest(hitX * surfaceWidth.toFloat(), hitY * surfaceHeight.toFloat())
                    
                    var anchorModelMatrix = FloatArray(16)
                    android.opengl.Matrix.setIdentityM(anchorModelMatrix, 0)

                    val fallbackMatrix = FloatArray(16)
                    android.opengl.Matrix.invertM(fallbackMatrix, 0, viewMat, 0)
                    // Column 2 of the camera's world matrix is its +z (backward) axis, so forward is
                    // its negation. Looking down at a table, the fallback is arm's length, not 2 m.
                    val fallbackDistance = fallbackPlacementDistance(-fallbackMatrix[9])
                    fallbackMatrix[12] += -fallbackMatrix[8] * fallbackDistance
                    fallbackMatrix[13] += -fallbackMatrix[9] * fallbackDistance
                    fallbackMatrix[14] += -fallbackMatrix[10] * fallbackDistance

                    // Prefer a real surface (a wall/plane) over the nearest hit. hits[0] is the closest
                    // result, which is usually a stray feature point in front of the wall — anchoring to
                    // it puts the overlay between the camera and the marks. See chooseAnchorHit.
                    val chosen = chooseAnchorHit(hits) { h ->
                        val t = h.trackable
                        when {
                            t is com.google.ar.core.Plane && t.isPoseInPolygon(h.hitPose) -> AnchorHitKind.PLANE_IN_POLYGON
                            t is com.google.ar.core.DepthPoint || t is com.google.ar.core.Point -> AnchorHitKind.DEPTH_OR_POINT
                            t is com.google.ar.core.StreetscapeGeometry -> AnchorHitKind.BUILDING
                            else -> AnchorHitKind.OTHER
                        }
                    }

                    val camPose = camera.pose
                    val camPosX = camPose.tx(); val camPosY = camPose.ty(); val camPosZ = camPose.tz()

                    var anchor: com.google.ar.core.Anchor? = null
                    // Surface normal (world space) for laying the artwork flat & facing the user. Filled
                    // below from the chosen surface; left as the anchor→camera direction by default.
                    var nrmX = 0f; var nrmY = 0f; var nrmZ = 0f
                    var haveNormal = false
                    // Anchors at [pose] (a plane pose: local +Y is the surface normal). False if the
                    // pose is null or implausibly far, leaving everything untouched.
                    fun placeOnPlane(pose: com.google.ar.core.Pose?): Boolean {
                        if (pose == null) return false
                        val ddx = pose.tx() - camPosX; val ddy = pose.ty() - camPosY; val ddz = pose.tz() - camPosZ
                        val dd = Math.sqrt((ddx * ddx + ddy * ddy + ddz * ddz).toDouble())
                        if (dd !in 0.1..10.0) return false
                        pose.toMatrix(anchorModelMatrix, 0)
                        anchor = activeSession.createAnchor(pose) // a fixed world pose, see the hit branch
                        val axis = FloatArray(3)
                        pose.getTransformedAxis(1, 1f, axis, 0)
                        nrmX = axis[0]; nrmY = axis[1]; nrmZ = axis[2]
                        // Any plane is a real surface to measure: a wall, or a table, canvas or paper.
                        anchorNormalIsWall = true
                        relocWallUnconfirmed = false
                        haveNormal = true
                        return true
                    }
                    if (relocPose != null) {
                        anchorPathTag = "reloc"
                        // The saved wall's pose in this session's world. Its rotation is the day-one
                        // anchor's: a plane hit's local +Y is the wall normal; a fallback anchor has
                        // identity rotation and faced the camera. Take +Y when it plausibly faces the
                        // camera (|cos| > 0.5), else the anchor→camera direction, matching both origins.
                        anchorModelMatrix = relocPose.copyOf()
                        val q = com.hereliesaz.sphereslam.math.RigidMath.matrixToQuaternion(relocPose)
                        anchor = activeSession.createAnchor(
                            com.google.ar.core.Pose(
                                floatArrayOf(relocPose[12], relocPose[13], relocPose[14]),
                                floatArrayOf(q[0], q[1], q[2], q[3]),
                            )
                        )
                        val tcx = camPosX - relocPose[12]; val tcy = camPosY - relocPose[13]; val tcz = camPosZ - relocPose[14]
                        val tcl = Math.sqrt((tcx * tcx + tcy * tcy + tcz * tcz).toDouble()).toFloat()
                        val yx = relocPose[4]; val yy = relocPose[5]; val yz = relocPose[6]
                        val yl = Math.sqrt((yx * yx + yy * yy + yz * yz).toDouble()).toFloat()
                        val cos = if (tcl > 1e-4f && yl > 1e-4f) (yx * tcx + yy * tcy + yz * tcz) / (tcl * yl) else 0f
                        if (kotlin.math.abs(cos) > 0.5f) {
                            nrmX = yx; nrmY = yy; nrmZ = yz
                            // Not yet trusted for Measure: confirmed per frame by a live VERTICAL hit.
                            anchorNormalIsWall = false
                            relocWallUnconfirmed = true
                        } else {
                            nrmX = tcx; nrmY = tcy; nrmZ = tcz
                            anchorNormalIsWall = false
                            relocWallUnconfirmed = false
                        }
                        haveNormal = true
                    } else if (capturedPlane != null && placeOnPlane(poseOnPlane(capturedPlane))) {
                        // Anchored on the very surface the target was created against.
                        anchorPathTag = "capturedPlane"
                    } else if (chosen != null) {
                        anchorPathTag = "hit"
                        relocWallUnconfirmed = false
                        val pose = chosen.hitPose
                        val dx = pose.tx() - camPosX
                        val dy = pose.ty() - camPosY
                        val dz = pose.tz() - camPosZ
                        val dist = Math.sqrt((dx * dx + dy * dy + dz * dz).toDouble())
                        if (dist in 0.1..10.0) {
                            pose.toMatrix(anchorModelMatrix, 0) // full surface pose (position + normal)
                            // A FIXED world pose, not `chosen.createAnchor()`.
                            //
                            // `HitResult.createAnchor()` attaches to the TRACKABLE, so the anchor's
                            // pose keeps following that Plane as ARCore continues to refine, grow and
                            // merge it — normally a small correction. In a difficult scene (dim room,
                            // few real features) the plane can still be actively forming when this
                            // fires, spanning several unrelated surfaces at once, and each refinement
                            // shifts its centre by a lot. The anchor rides along.
                            //
                            // A device run showed exactly this: the overlay receding 6.2 -> 16.0 ft in
                            // four seconds, accelerating, with fusion off and no doodle — nothing
                            // downstream of the anchor was even running. A screenshot from the same
                            // session showed the plane polygon itself spanning a canvas, a doorway and
                            // the floor as one badly-fit surface — the exact shape of trackable this
                            // produces the failure on. `getConsensusMatrix` had exactly one vote
                            // (`setInitialAnchor` always seeds a fresh single anchor), so the
                            // multi-anchor outlier rejection added earlier could not have caught this;
                            // it guards disagreement between anchors, and there was only one.
                            //
                            // `addSupportAnchor` already creates its anchors this way
                            // (`session.createAnchor(worldPose)`); the primary anchor was the one
                            // inconsistent case. The cost is real: the anchor no longer nudges itself
                            // as ARCore's plane estimate improves in the following second or so. That
                            // is a small, one-time precision loss against an unbounded runaway.
                            anchor = activeSession.createAnchor(pose)
                            // Capture the surface normal so the overlay can be laid flat & facing the
                            // user. A plane pose's local +Y is the wall normal; a depth/feature point
                            // has no reliable orientation, so use the anchor→camera direction (a surface
                            // the user chose to paint on faces the user).
                            if (chosen.trackable is com.google.ar.core.Plane) {
                                val axis = FloatArray(3)
                                pose.getTransformedAxis(1, 1f, axis, 0) // local +Y = plane normal
                                nrmX = axis[0]; nrmY = axis[1]; nrmZ = axis[2]
                                // Any plane gives a real surface normal, so Measure works on it: a
                                // wall, or a tabletop with a canvas board or paper on it.
                                anchorNormalIsWall = true
                            } else {
                                nrmX = -dx; nrmY = -dy; nrmZ = -dz // toward the camera
                                anchorNormalIsWall = false
                                if (chosen.trackable is com.google.ar.core.StreetscapeGeometry) {
                                    // A building face: take its +Y only when it looks like a wall's normal
                                    // (level, and facing us). ARCore does not document the axis for these.
                                    val axis = FloatArray(3)
                                    pose.getTransformedAxis(1, 1f, axis, 0)
                                    val facing = -(axis[0] * dx + axis[1] * dy + axis[2] * dz) / dist.toFloat()
                                    if (kotlin.math.abs(axis[1]) < 0.3f && facing > 0.5f) {
                                        nrmX = axis[0]; nrmY = axis[1]; nrmZ = axis[2]
                                        anchorNormalIsWall = true
                                    }
                                }
                            }
                            haveNormal = true
                        }
                    }
                    // No surface under the centre: ARCore's instant placement, at the distance the Doodle was
                    // captured from, and attached so it moves to the true depth once ARCore has it. Never for a
                    // capture, whose anchor the Doodle is measured against.
                    if (anchor == null && !slamManager.awaitingNewDoodle) {
                        val distance = slamManager.captureAnchorCam?.get(14)?.takeIf { it in 0.3f..10f }
                            ?: fallbackDistance
                        frame.hitTestInstantPlacement(hitX * surfaceWidth, hitY * surfaceHeight, distance)
                            .firstOrNull()?.let { h ->
                                anchorPathTag = "instant"
                                anchor = h.createAnchor().also { it.pose.toMatrix(anchorModelMatrix, 0) }
                                anchorNormalIsWall = false
                                relocWallUnconfirmed = false
                                nrmX = camPosX - anchorModelMatrix[12]
                                nrmY = camPosY - anchorModelMatrix[13]
                                nrmZ = camPosZ - anchorModelMatrix[14]
                                haveNormal = true
                            }
                    }
                    if (anchor == null) {
                        anchorPathTag = "fallback"
                        anchorModelMatrix = fallbackMatrix
                        anchor = activeSession.createAnchor(
                            com.google.ar.core.Pose(
                                floatArrayOf(anchorModelMatrix[12], anchorModelMatrix[13], anchorModelMatrix[14]),
                                floatArrayOf(0f, 0f, 0f, 1f)
                            )
                        )
                        // Free/fallback anchor: face the user directly (anchor→camera).
                        anchorNormalIsWall = false
                        relocWallUnconfirmed = false
                        nrmX = camPosX - anchorModelMatrix[12]
                        nrmY = camPosY - anchorModelMatrix[13]
                        nrmZ = camPosZ - anchorModelMatrix[14]
                        haveNormal = true
                    }

                    // Orient the normal toward the camera (so the artwork faces the user) and store it
                    // normalized; a degenerate/zero normal leaves anchorSurfaceNormal zeroed, which the
                    // draw path reads as "use the raw anchor frame".
                    if (haveNormal) {
                        val toCamX = camPosX - anchorModelMatrix[12]
                        val toCamY = camPosY - anchorModelMatrix[13]
                        val toCamZ = camPosZ - anchorModelMatrix[14]
                        if (nrmX * toCamX + nrmY * toCamY + nrmZ * toCamZ < 0f) {
                            nrmX = -nrmX; nrmY = -nrmY; nrmZ = -nrmZ
                        }
                        val len = Math.sqrt((nrmX * nrmX + nrmY * nrmY + nrmZ * nrmZ).toDouble()).toFloat()
                        if (len > 1e-4f) {
                            anchorSurfaceNormal[0] = nrmX / len
                            anchorSurfaceNormal[1] = nrmY / len
                            anchorSurfaceNormal[2] = nrmZ / len
                        } else {
                            anchorSurfaceNormal[0] = 0f; anchorSurfaceNormal[1] = 0f; anchorSurfaceNormal[2] = 0f
                        }
                    } else {
                        anchorSurfaceNormal[0] = 0f; anchorSurfaceNormal[1] = 0f; anchorSurfaceNormal[2] = 0f
                    }
                    // [overlayRotationCorrection] can't be computed here — it needs anchorMatrix (the
                    // consensus/fused pose), which isn't built until later this same frame. Defer.
                    overlayRotationCorrectionPending = true
                    overlayRotationCorrectionApplied = false
                    overlayCorrectionAwaitsTracking = false
                    overlayRotationCorrectionRetryFrames = 0
                    lastOverlayDiagMs = 0L // log the new anchor's basis on the next frame
                    slamManager.updateAnchorTransform(anchorModelMatrix)
                    // Doodle demo: publish the wall plane (anchor point + surface normal) so the
                    // ViewModel can build a doodle from the drawing and relocalize against it.
                    if (doodleLockActive) {
                        // ONLY with a real normal. `anchorSurfaceNormal` is deliberately zeroed on
                        // two branches above — no surface geometry, and a cross product too short to
                        // normalize — and publishing (0,0,0) as a plane is worse than publishing
                        // nothing.
                        //
                        // A zero normal is not a bad plane, it is a plane that rejects everything:
                        // `MetricMarks.backProjectToPlane` (SphereSLAM) computes `nDotD = n·d`, which is exactly 0 for
                        // every pixel, so every ray trips the parallel test and NOT ONE feature is
                        // ever placed. The doodle build then fails on every capture, for any
                        // wall, in any lighting, silently — a device run detected a full mark set and
                        // logged `wallPoints 0` across 953 samples because of this.
                        val n = anchorSurfaceNormal
                        val nLen2 = n[0] * n[0] + n[1] * n[1] + n[2] * n[2]
                        doodleWallPlane = if (nLen2 > 1e-8f && nLen2.isFinite()) {
                            floatArrayOf(
                                anchorModelMatrix[12], anchorModelMatrix[13], anchorModelMatrix[14],
                                n[0], n[1], n[2],
                            )
                        } else {
                            Timber.w("ARDIAG doodle wall plane withheld: surface normal is degenerate")
                            null
                        }
                    }
                    if (beforeCapture != null) holdPreCaptureAnchor(beforeCapture)
                    setPrimaryAnchor(checkNotNull(anchor)) // the fallback branch always creates one
                    // A new anchor/doodle reference point exists now. PoseFusion's standing
                    // `correction` was solved against the OLD anchor's drift (if this is a re-capture
                    // within the same session, not the session's first anchor) and is now WRONG, not
                    // merely stale — applying it to the NEW anchor's pose would offset the overlay and
                    // only ease back out over many relock cycles. markRelocalizing() (called below on
                    // tracking loss) deliberately does NOT clear it, because a plain tracking loss is a
                    // different event from the anchor itself changing. Reset unconditionally; a no-op
                    // on the session's first anchor, since correction starts null anyway.
                    //
                    // The native PnP result still latched at this instant was solved against the
                    // OLD doodle. Hand its seq to the reset so it counts as consumed: with
                    // lastSeq rewound to 0 it looked brand new on the next frame and cold-snapped
                    // the new anchor onto the old wall.
                    poseFusion.reset(slamManager.getRelocResultInto(relocBuf)[18])
                    backboneWasHolding = false; heldBackbone = null; correctionAtHold = null
                    correctionArbiter.reset()
                    anchorGeneration++
                    // KPM observations and pose-history samples from before this anchor existed
                    // pair against a backbone that was not this anchor (e.g. a restored page that
                    // armed during the return-visit scan). Drop them; only later frames may correct.
                    hybridPoseHistory.clear()
                    hybridEligibleAfterNs = frame.timestamp
                    anchorEstablished = true
                    // Announce it beyond the GL thread. This is the ONLY anchor write that counts as
                    // establishment — the plane refiner and the depth fallback both write poses
                    // before this point, in a different frame convention, and a capture that
                    // resolved against one of those would be co-registered ~90° out.
                    slamManager.markAnchorEstablished()
                    hideVisualization = true
                    onAnchorEstablished()

                    Timber.d("Anchor established on GL thread via consensus orchestrator.")
                } catch (e: Exception) {
                    Timber.e(e, "Failed to establish anchor on GL thread")
                }
            }

            GLES30.glDepthMask(true)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)

            val camera = frame.camera

            val isDualLensHardware = activeSession.cameraConfig.stereoCameraUsage == com.google.ar.core.CameraConfig.StereoCameraUsage.REQUIRE_AND_USE

            val viewMatrix = viewMatrixScratch
            val projMatrix = projMatrixScratch
            // Pose seam: fill view/proj through the PoseSource rather than off the camera directly.
            // ArCorePoseSource makes the identical getViewMatrix/getProjectionMatrix calls, so values
            // are unchanged; the indirection is what lets a future non-ARCore VIO feed the same map.
            poseSource.bind(frame)
            val poseMeta = poseSource.sample(viewMatrix, projMatrix, 0.1f, 100.0f)
            // ARCore's pose freezes while it has lost tracking, which glues the overlay to the screen.
            // With an anchor and a fresh attitude, carry the frozen view round by how far the phone has
            // turned since the loss (rotation only; see LostTrackingDeadReckoning). A relock or ARCore
            // regaining tracking replaces it.
            deadReckonActive = false
            deadReckonRefJustSet = false
            run {
                val tracking = poseMeta?.isTracking ?: (frame.camera.trackingState == TrackingState.TRACKING)
                val att = relocAttitude?.invoke()
                    ?.takeIf { it.ageNs(android.os.SystemClock.elapsedRealtimeNanos()) <= com.hereliesaz.graffitixr.feature.ar.RelocAttitude.MAX_AGE_NS }
                val earthFromCv = att?.let {
                    com.hereliesaz.graffitixr.feature.ar.RelocAttitude.earthFromCvCamera(
                        it.quaternion,
                        com.hereliesaz.sphereslam.attitude.DeviceCameraRotation.cameraFromDeviceForDisplayFrame(displayRotationHelper.getRotation() * 90),
                    )
                }
                val step = deadReckonStep(tracking, anchorEstablished, earthFromCv != null, deadReckonRefAttitude != null)
                if (step == DeadReckonStep.RECORD_REFERENCE) {
                    // The reference is the LAST TRACKED frame, kept rolling. The attitude sensor stops
                    // with the screen, so a reference taken on the first frame after a pocket would
                    // forget every turn made in it; the north-referenced attitude is absolute, so the
                    // turn since the last tracked frame is valid across any gap.
                    System.arraycopy(viewMatrix, 0, deadReckonRefView, 0, 16)
                    deadReckonRefAttitude = earthFromCv
                    deadReckonRefJustSet = true
                    return@run
                }
                if (step != DeadReckonStep.DEAD_RECKON) return@run
                val refAtt = checkNotNull(deadReckonRefAttitude)
                com.hereliesaz.graffitixr.feature.ar.LostTrackingDeadReckoning.apply(deadReckonRefView, refAtt, checkNotNull(earthFromCv), deadReckonOut)
                System.arraycopy(deadReckonOut, 0, viewMatrix, 0, 16)
                deadReckonActive = true
            }

            // mappingViewMatrix is NOT what ARCore's own getViewMatrix() returns above — it's built
            // from camera.pose.inverse() so its translation is expressed in the "mapping" convention
            // the target-capture path below (onDoodleCaptured) expects. Kept only for that one use; a
            // sibling mappingProjMatrix that used to accompany it fed nothing but dead native storage
            // (MobileGS::updateMappingCamera wrote it and nothing ever read it back) and was removed.
            val mappingViewMatrix = mappingViewMatrixScratch
            camera.pose.inverse().toMatrix(mappingViewMatrix, 0)
            // The KPM sidecar pairs observations with the RAW-camera pose. Tracked: remember it beside the
            // display view. Lost and dead-reckoned: carry the same camera-frame turn into it,
            // mapping_dr = mapping_ref · view_ref⁻¹ · view_dr (the two views differ only by a fixed
            // camera-frame rotation, so this needs no knowledge of the display convention).
            if (deadReckonActive) {
                deadReckonedMappingView(deadReckonRefMapView, deadReckonRefView, viewMatrix)
                    .copyInto(mappingViewMatrix)
            } else if (deadReckonRefJustSet) {
                System.arraycopy(mappingViewMatrix, 0, deadReckonRefMapView, 0, 16)
            }
            // Where the camera is and which way it looks (world, metres), for decisions made off the
            // GL thread (the close-range backend choice at capture start).
            if (camera.trackingState == TrackingState.TRACKING) {
                val pose = camera.pose
                val forward = pose.zAxis
                latestCameraPose = floatArrayOf(pose.tx(), pose.ty(), pose.tz(), -forward[0], -forward[1], -forward[2])
            }

            val intrinsics = camera.imageIntrinsics

            lastStep = "slamCamera"
            // Via the seam; identical to camera.trackingState == TRACKING (fallback covers the
            // impossible no-frame-bound case so behavior is unchanged).
            val isTracking = poseMeta?.isTracking ?: (camera.trackingState == TrackingState.TRACKING)

            // First-run onboarding: report the first tracking plane exactly once. getAllTrackables is
            // not free, so only poll (throttled) until we've reported, then this is a single boolean
            // check per frame forever after.
            if (!planeDetectedReported && isTracking && frameCount % 30 == 0) {
                val hasPlane = activeSession.getAllTrackables(com.google.ar.core.Plane::class.java)
                    .any { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null }
                if (hasPlane) {
                    planeDetectedReported = true
                    onPlaneDetected()
                }
            }

            // Adaptive idle gating: skip the heavy native SLAM/VIO map integration on gated idle
            // frames (projection locked + phone still). session.update() above still ran, so ARCore's
            // pose keeps advancing and the first heavy frame after resume re-feeds a correct pose.
            // The not-tracking case is never gated (shouldRunHeavyThisFrame forces active), so a
            // relocalization always re-feeds SLAM immediately.
            if (shouldRunHeavyThisFrame(viewMatrix, isTracking)) {
                slamManager.updateCamera(viewMatrix, projMatrix, poseMeta?.timestampNs ?: frame.timestamp)
            }

            lastStep = "light"
            val lightEstimate = frame.lightEstimate
            if (lightEstimate.state == com.google.ar.core.LightEstimate.State.VALID) {
                onLightUpdated(lightEstimate.pixelIntensity)
            }
            // Re-arm the hard cold-snap whenever ARCore isn't tracking (pocket / screen-off / loss), so
            // the next confident relocalization snaps the overlay back instantly rather than easing in.
            if (!isTracking || resumedSinceLastFrame) poseFusion.markRelocalizing()
            val trackingInterrupted = !isTracking || resumedSinceLastFrame
            resumedSinceLastFrame = false
            val depthSupported = depthApiEnabled && activeSession.isDepthModeSupported(Config.DepthMode.AUTOMATIC)

            val yawRad = kotlin.math.atan2(-viewMatrix[2].toDouble(), -viewMatrix[10].toDouble())
            val yawDeg = Math.toDegrees(yawRad).toFloat()

            slamManager.setTrackingPoseValid(isTracking)

            // --- Democratic Consensus Transformation + smoothed reloc fusion ---
            // Backbone: ARCore consensus once anchored, else the native cached pose (as before).
            lastStep = "consensus"
            val backbone = backboneScratch
            if (anchorEstablished) {
                anchorOrchestrator.getConsensusMatrix(backbone)
                // While no anchor tracks, the backbone is frozen at its last good pose, and a relock
                // then writes its correction against that frozen pose. When ARCore's anchor resumes
                // the backbone jumps; re-base such a correction so the overlay doesn't jump with it.
                // A correction untouched during the hold was made against the real anchor, and
                // carries over as it is.
                val holdingNow = anchorOrchestrator.isHolding
                if (holdingNow && !backboneWasHolding) {
                    heldBackbone = backbone.copyOf()
                    correctionAtHold = poseFusion.correctionCopy()
                } else if (!holdingNow && backboneWasHolding) {
                    val held = heldBackbone
                    val now = poseFusion.correctionCopy()
                    if (held != null && now != null && !now.contentEquals(correctionAtHold)) {
                        poseFusion.rebase(held, backbone)
                    }
                    heldBackbone = null
                    correctionAtHold = null
                }
                backboneWasHolding = holdingNow
            } else {
                // Null only under severe allocation pressure (see SlamManager.getAnchorTransform's
                // doc) — leave backbone at whatever it already held (previous frame / identity)
                // rather than crash on a null-array arraycopy.
                slamManager.getAnchorTransform()?.let { System.arraycopy(it, 0, backbone, 0, 16) }
            }
            // Timestamp bridge for asynchronous KPM. KPM consumes RAW sensor camera frames, so
            // pair its timestamp with camera.pose.inverse() (mappingViewMatrix), not the display-
            // rotated render view. The backbone sample is the unfused consensus artwork anchor.
            if (isTracking || deadReckonActive) {
                hybridPoseHistory.add(frame.timestamp, mappingViewMatrix, backbone)
            }

            // Re-arm a persisted hybrid page (SPHERESLAM_TODO §10 durable reopen). Taken exactly
            // once; dropped if this session already owns a hybrid page or a capture is pending.
            if (pendingHybridRestoreReplace) {
                pendingHybridRestoreReplace = false
                if (hybridReferenceRestored) resetHybridReference()
            }
            if (isTracking) {
                pendingHybridRestore?.let { page ->
                    pendingHybridRestore = null
                    if (
                        !captureRequested &&
                        !doodleCaptureStarted &&
                        hybridReferenceGeometry == null &&
                        hybridPageFromArtworkAnchor == null
                    ) {
                        applyHybridRestore(page, intrinsics)
                    }
                }
            }

            // Freeze page-from-artwork exactly once while BOTH ARCore anchors are live. After this
            // point the relative transform is the coordinate contract; future ARCore global world
            // rebases multiply both anchors on the left and cancel out of this relation.
            if (
                hybridPageFromArtworkAnchor == null &&
                anchorEstablished &&
                anchorGeneration > hybridCaptureAnchorGeneration &&
                isTracking &&
                activeAnchorCount() > 0
            ) {
                val pageAnchor = hybridPageAnchor
                if (pageAnchor?.trackingState == TrackingState.TRACKING) {
                    val worldFromPage = FloatArray(16)
                    pageAnchor.pose.toMatrix(worldFromPage, 0)
                    val relation =
                        com.hereliesaz.sphereslam.sidecar.HybridPageFrame
                            .pageFromArtwork(worldFromPage, backbone)
                    hybridPageFromArtworkAnchor = relation
                    Timber.i("ARDIAG hybrid KPM page↔artwork frame frozen")
                    hybridCapturedLuma?.let { luma ->
                        val page = com.hereliesaz.graffitixr.feature.ar.HybridKpmPage(
                            luma = luma,
                            width = hybridCapturedWidth,
                            height = hybridCapturedHeight,
                            widthMeters = hybridCapturedWidthMeters,
                            pageFromArtwork = relation.copyOf(),
                        )
                        hybridCapturedLuma = null
                        if (page.isValid()) onHybridPageFrozen?.invoke(page)
                    }
                }
            }

            val hybridObservation = sphereSlamTracker.latestObservation()
            val hybridDecision =
                if (
                    fusionEnabled &&
                    anchorEstablished &&
                    (isTracking || deadReckonActive) &&
                    sphereSlamTracker.isReferenceReady &&
                    hybridReferencePhysicallyMetric &&
                    hybridPageFromArtworkAnchor != null &&
                    hybridObservation != null &&
                    hybridObservation.timestampNs > hybridEligibleAfterNs
                ) {
                    com.hereliesaz.sphereslam.sidecar.HybridKpmCorrection.solve(
                        observation = hybridObservation,
                        pageGeometry = sphereSlamTracker.currentReferenceGeometry()
                            ?: hybridReferenceGeometry,
                        physicallyMetric = hybridReferencePhysicallyMetric,
                        pageFromAnchor = hybridPageFromArtworkAnchor,
                        poseHistory = hybridPoseHistory,
                        currentFrameTimestampNs = frame.timestamp,
                    )
                } else {
                    null
                }
            if (
                hybridObservation != null &&
                hybridObservation.timestampNs != lastHybridObservationTimestampNs
            ) {
                hybridDecision?.let { decision ->
                    lastHybridObservationTimestampNs = hybridObservation.timestampNs
                    // Published here; refined to AWAITING_AGREEMENT below if PoseFusion holds it.
                    // Rejections are final now; an accepted one is logged after that refinement.
                    lastHybridKpmDiagnostics = decision.diagnostics
                    if (decision.accepted == null) Timber.d("ARDIAG hybrid KPM ${decision.diagnostics.summary()}")
                    else logHybridAcceptedPending = true
                }
            }

            // Fuse in the corrected mark-PnP snap (smoothed) when anchored; the flag lets the eval
            // harness A/B fusion vs the old toggle. Off → exact previous behavior.
            // IMPLEMENTATION.md 0.9 — the correction needs `captureAnchorCam`, the anchor's pose in
            // the CAPTURE camera's CV frame. `getDoodleAnchor()` used to be passed here and is a
            // WORLD-frame model matrix: composing it against a CV-convention PnP result put the
            // correction in mixed frames, which the zero-drift invariant measured at 2.92 off.
            //
            // Null on a pre-Phase-2 doodle, and then fusion is SKIPPED rather than fed a
            // world-frame anchor. Refusing to correct leaves the overlay on the ARCore backbone,
            // which drifts; correcting in the wrong frame pulls it somewhere confidently wrong, and
            // PAPER.md §8.3 is explicit that the second is worse.
            val captureAnchorCam = slamManager.captureAnchorCam
            // A re-capture's anchor exists but its doodle and capture pose are not both installed
            // yet: native may still solve against the previous wall and Kotlin still describes the
            // previous anchor. Reloc is ignored (the arbiter will not pick it, and the skip reason
            // below says why) until SlamManager.completeDoodleReplacement lowers the gate.
            val relocGated = slamManager.awaitingNewDoodle
            // The three reasons fusion can be skipped are known HERE and nowhere else — PoseFusion
            // is never called, so it cannot report them. Without this the overlay simply drifts and
            // every other row on the overlay looks healthy, which is the failure mode this whole
            // record exists to end. NO_CAPTURE_POSE in particular was introduced by 0.9 and is the
            // one most likely to be mistaken for a bug: a pre-Phase-2 project relocalizes fine and
            // is never corrected.
            val hybridFrameReady =
                sphereSlamTracker.isReferenceReady &&
                    hybridReferencePhysicallyMetric &&
                    hybridPageFromArtworkAnchor != null
            fusionSkipReason = when {
                !fusionEnabled -> com.hereliesaz.graffitixr.common.model.FusionState.DISABLED
                !anchorEstablished -> com.hereliesaz.graffitixr.common.model.FusionState.NO_ANCHOR
                // A metric KPM page is a complete alternate relocalization input and does NOT need
                // MobileGS captureAnchorCam. Only report the legacy missing-doodle gates when
                // neither correction source is capable of carrying the standing correction.
                hybridFrameReady -> null
                // The new wall's doodle is still being built: "no doodle yet" is the truth,
                // not NO_CAPTURE_POSE ("old target - re-create it"), which the previous wall's
                // still-loaded point count would otherwise produce.
                relocGated -> com.hereliesaz.graffitixr.common.model.FusionState.NO_DOODLE
                captureAnchorCam == null ->
                    if (slamManager.getWallKeypointCount() <= 0) {
                        com.hereliesaz.graffitixr.common.model.FusionState.NO_DOODLE
                    } else {
                        com.hereliesaz.graffitixr.common.model.FusionState.NO_CAPTURE_POSE
                    }
                else -> null
            }
            val hybridAccepted = hybridDecision?.accepted
            // ONE correction source per frame, by a fixed rule (CorrectionSourceArbiter): an accepted
            // hybrid observation applies; while hybrid is fresh the anchor is HELD on frames without
            // one; MobileGS reloc drives only before hybrid first accepts or after it has been silent
            // for the whole window. Previously a frame with no hybrid observation fell through to
            // reloc, so with both sources present the correction alternated between two estimators.
            val correctionSource =
                if (!fusionEnabled || !anchorEstablished) {
                    com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.Source.NONE
                } else {
                    correctionArbiter.select(
                        nowNs = frame.timestamp,
                        hybridAccepted = hybridAccepted != null,
                        hybridFrameReady = hybridFrameReady,
                        hasRelocCapturePose = captureAnchorCam != null,
                        relocGated = relocGated,
                        // A lock standing on paint gets through a degrading hybrid page: the page is
                        // the wall before the paint, the paint is the wall now.
                        relocPaintBacked = slamManager.getRelocPaintInliers() >=
                            com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.PAINT_BACKED_MIN_INLIERS,
                        hybridConfidence = hybridAccepted?.confidence ?: 1f,
                    )
                }
            // ARCore's image tracking of the SLAM-fed target takes the reloc path's turn while it
            // sees the picture; the sidecar's turns (HYBRID, HOLD) stay its own. Null without a database.
            val imageFix = if (
                fusionEnabled && anchorEstablished && isTracking && captureAnchorCam != null && !relocGated &&
                correctionSource != com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.Source.HYBRID &&
                correctionSource != com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.Source.HOLD
            ) imageAnchorFix(activeSession, captureAnchorCam) else null
            val anchorMatrix: FloatArray = when {
                !fusionEnabled || !anchorEstablished -> backbone
                imageFix != null -> poseFusion.currentAnchorFromImage(
                    backbone = backbone,
                    corrected = imageFix,
                    timestampNs = frame.timestamp,
                    consumedRelocSeq = slamManager.getRelocResultInto(relocBuf)[18],
                )
                correctionSource == com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.Source.HYBRID &&
                    hybridAccepted != null ->
                    poseFusion.currentAnchorFromHybridObservation(
                        currentBackbone = backbone,
                        backboneAtObservation = hybridAccepted.backboneAtObservation,
                        correctedAnchorAtObservation = hybridAccepted.correctedAnchorWorld,
                        observationTimestampNs = hybridAccepted.timestampNs,
                        confidence = hybridAccepted.confidence,
                        inliers = hybridAccepted.inliers,
                    ).also {
                        // The quality gates passed; PoseFusion may still be holding a LARGE move
                        // for agreement. Report that rather than a bare ACCEPTED.
                        val agreeing = poseFusion.hybridAgreementCount()
                        val current = lastHybridKpmDiagnostics
                        if (
                            poseFusion.isAwaitingHybridAgreement() &&
                            current.observationTimestampNs == hybridAccepted.timestampNs
                        ) {
                            lastHybridKpmDiagnostics = current.copy(
                                outcome = com.hereliesaz.graffitixr.common.model.HybridKpmOutcome
                                    .AWAITING_AGREEMENT,
                                agreeingObservations = agreeing,
                                requiredAgreement = com.hereliesaz.sphereslam.sidecar
                                    .HybridAnchorFusion.HYBRID_REQUIRED_AGREEMENT,
                            )
                        }
                        if (logHybridAcceptedPending) {
                            logHybridAcceptedPending = false
                            Timber.d("ARDIAG hybrid KPM ${lastHybridKpmDiagnostics.summary()}")
                        }
                    }
                correctionSource == com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.Source.RELOC &&
                    captureAnchorCam != null && !relocGated ->
                    poseFusion.currentAnchor(
                    backbone = backbone,
                    vCurrent = viewMatrix,
                    reloc = slamManager.getRelocResultInto(relocBuf),
                    captureAnchorCam = captureAnchorCam,
                    // THE teleological input, finally connected. The claim in TELEOLOGICAL_SLAM.md is
                    // that the further along the painting is, the more real-world corroboration the
                    // engine has and the harder the overlay locks. That third stage was never wired:
                    // this argument was pinned at 1f, so painting progress reached the HUD and nothing
                    // else, and correction strength was identical at 0% and 100% painted.
                    //
                    // It now carries the measured corroboration (fraction of the registered artwork's
                    // features the real wall currently answers for). PoseFusion floors it at
                    // CONF_FLOOR, so an unpainted wall still corrects at half strength on the inlier
                    // ratio alone — the previous behaviour is the floor, not the ceiling. See
                    // PoseFusion.CONF_FLOOR's own doc for why "a well-painted wall pulls 2x a bare
                    // one" is NOT the right way to describe the ceiling: `confGlobal` is a
                    // frame-to-frame confidence, not the whole-mural progress ratio the 2x figure was
                    // true of before Phase 5b, and its practical maximum is below 1 for reasons that
                    // doc lays out — so the real gain a well-painted wall earns is less than 2x and
                    // has not been measured.
                    //
                    // Corroboration CONFIDENCE, not painting PROGRESS. Progress answers "how much of
                    // the mural exists" on a timescale of hours; this answers "how much do I trust
                    // this frame" on a timescale of frames. They were one scalar, so a momentary
                    // tracking hiccup decayed the progress reading and went on suppressing correction
                    // strength for seconds after the wall came back into view.
                    //
                    // Negative means no corroboration attempt has produced a measurement yet — a
                    // different state from "measured, found nothing". Map it to 0f so PoseFusion
                    // falls back to CONF_FLOOR and corrects on the inlier ratio alone, rather than
                    // feeding a negative through a parameter documented as [0,1].
                    confGlobal = slamManager.getCorroborationConfidence().coerceAtLeast(0f),
                )
                correctionSource == com.hereliesaz.graffitixr.feature.ar.anchor.CorrectionSourceArbiter.Source.HOLD ->
                    poseFusion.holdCurrentAnchor(backbone)
                else -> backbone
            }

            // Capture [overlayRotationCorrection] the first frame anchorMatrix exists after
            // establishment — at this point getConsensusMatrix is EXPECTED to have exactly one vote
            // (setInitialAnchor always seeds a fresh single anchor), so anchorMatrix's rotation would
            // be just the freshly-created anchor's own pose. Define the correction relative to THAT,
            // once: no assumption needed about what convention createAnchor used internally, since
            // this reads back whatever the tracking/consensus pipeline actually reports.
            //
            // But if the anchor has not reached TrackingState.TRACKING yet on this exact frame,
            // AnchorOrchestrator.getConsensusMatrix's tracking set is empty and anchorMatrix is its
            // no-tracking-anchor fallback instead — identity, since setInitialAnchor clears the last
            // good matrix — NOT this anchor's own pose. A
            // correction solved against that wrong rotation is not merely off: it is baked in once and
            // composed with the REAL anchor's rotation every later frame, so the misorientation is
            // permanent, not something that eases out. Validated below before being accepted.
            if (overlayRotationCorrectionPending) {
                val nx = anchorSurfaceNormal[0]; val ny = anchorSurfaceNormal[1]; val nz = anchorSurfaceNormal[2]
                android.opengl.Matrix.setIdentityM(overlayRotationCorrectionCandidate, 0)
                var haveCandidate = false
                if (nx != 0f || ny != 0f || nz != 0f) {
                    // Pick an up reference that isn't parallel to the normal — same choice overlayDraw
                    // used to remake every frame, made here exactly once. "Once" means once per pending
                    // correction, not once per attempt: this block re-runs every frame while retries are
                    // outstanding (see the retry loop below), so the two branches that read the LIVE
                    // camera matrix (near-horizontal-normal -> camera up; fully degenerate -> camera
                    // backward) are resolved only on the FIRST attempt and then frozen into
                    // [overlayRotationCorrectionUpSnapshot] for every later retry. Re-deriving the up
                    // reference from the live camera on each retry was exactly the bug this field's own
                    // class KDoc (above) already describes as fixed elsewhere: an up vector that changes
                    // as the phone tilts made the accepted correction — and therefore the artwork's
                    // final orientation — depend on which frame the retry happened to land on, instead
                    // of being the one-time framing decision it's supposed to be.
                    var upX: Float; var upY: Float; var upZ: Float
                    if (overlayRotationCorrectionRetryFrames == 0) {
                        upX = 0f; upY = 1f; upZ = 0f
                        if (kotlin.math.abs(ny) > 0.95f) {
                            upX = viewMatrix[1]; upY = viewMatrix[5]; upZ = viewMatrix[9] // camera up
                        }
                        var dot = upX * nx + upY * ny + upZ * nz
                        var yX = upX - dot * nx; var yY = upY - dot * ny; var yZ = upZ - dot * nz
                        var yLen = kotlin.math.sqrt(yX * yX + yY * yY + yZ * yZ)
                        if (yLen <= 1e-4f) {
                            upX = viewMatrix[2]; upY = viewMatrix[6]; upZ = viewMatrix[10] // camera backward (GL/ARCore look down -Z)
                        }
                        overlayRotationCorrectionUpSnapshot[0] = upX
                        overlayRotationCorrectionUpSnapshot[1] = upY
                        overlayRotationCorrectionUpSnapshot[2] = upZ
                    } else {
                        upX = overlayRotationCorrectionUpSnapshot[0]
                        upY = overlayRotationCorrectionUpSnapshot[1]
                        upZ = overlayRotationCorrectionUpSnapshot[2]
                    }
                    val dot = upX * nx + upY * ny + upZ * nz
                    var yX = upX - dot * nx; var yY = upY - dot * ny; var yZ = upZ - dot * nz
                    val yLen = kotlin.math.sqrt(yX * yX + yY * yY + yZ * yZ)
                    if (yLen > 1e-4f) {
                        yX /= yLen; yY /= yLen; yZ /= yLen
                        // +X = +Y × +Z (right-handed: width axis, horizontal across the surface).
                        val xX = yY * nz - yZ * ny
                        val xY = yZ * nx - yX * nz
                        val xZ = yX * ny - yY * nx
                        android.opengl.Matrix.setIdentityM(overlayTargetBasisScratch, 0)
                        overlayTargetBasisScratch[0] = xX; overlayTargetBasisScratch[1] = xY; overlayTargetBasisScratch[2] = xZ
                        overlayTargetBasisScratch[4] = yX; overlayTargetBasisScratch[5] = yY; overlayTargetBasisScratch[6] = yZ
                        overlayTargetBasisScratch[8] = nx; overlayTargetBasisScratch[9] = ny; overlayTargetBasisScratch[10] = nz

                        // candidate = targetBasis * nativeRotation⁻¹ (transpose: rotations are
                        // orthonormal). Composing this with anchorMatrix's rotation every frame
                        // (overlayDraw) then reproduces targetBasis right now and tracks from there —
                        // PROVIDED anchorMatrix here really is the anchor's own pose; see validation.
                        System.arraycopy(anchorMatrix, 0, overlayRotScratch, 0, 16)
                        overlayRotScratch[12] = 0f; overlayRotScratch[13] = 0f; overlayRotScratch[14] = 0f
                        android.opengl.Matrix.transposeM(overlayRotScratch2, 0, overlayRotScratch, 0)
                        android.opengl.Matrix.multiplyMM(overlayRotationCorrectionCandidate, 0, overlayTargetBasisScratch, 0, overlayRotScratch2, 0)
                        haveCandidate = true
                    }
                }

                // Validate before accepting. Two checks, because they catch different failures:
                //
                //  - getActiveAnchorCount() > 0: the anchor setInitialAnchor just seeded is actually
                //    TRACKING right now, i.e. anchorMatrix above really is its own pose and not
                //    AnchorOrchestrator's no-tracking-anchor fallback. This is the check that matters:
                //    the candidate above is ALWAYS algebraically solved to reproduce anchorSurfaceNormal
                //    against whatever anchorMatrix it was handed, so a wrong anchorMatrix at capture
                //    time cannot be detected from the candidate's own math — it can only be detected by
                //    asking whether that anchorMatrix was trustworthy in the first place.
                //  - composed Z-axis close to anchorSurfaceNormal: reproduces (up to fp error) by
                //    construction whenever `haveCandidate` is true, so in practice this only catches
                //    the degenerate up-vector fallback above leaving the candidate at identity. Kept as
                //    a cheap, always-correct invariant rather than relied on as the primary guard.
                val normalIsDegenerate = nx == 0f && ny == 0f && nz == 0f
                var reproducesNormal = normalIsDegenerate // no surface normal -> identity IS the intended answer
                if (!normalIsDegenerate && haveCandidate) {
                    System.arraycopy(anchorMatrix, 0, overlayRotScratch, 0, 16)
                    overlayRotScratch[12] = 0f; overlayRotScratch[13] = 0f; overlayRotScratch[14] = 0f
                    android.opengl.Matrix.multiplyMM(overlayRotScratch2, 0, overlayRotationCorrectionCandidate, 0, overlayRotScratch, 0)
                    val composedDot = overlayRotScratch2[8] * nx + overlayRotScratch2[9] * ny + overlayRotScratch2[10] * nz
                    reproducesNormal = composedDot >= 0.99f
                }
                // Goes through activeAnchorCount() (which wraps this same call in withLockedSession)
                // rather than calling anchorOrchestrator.getActiveAnchorCount() directly, so there is
                // exactly one call path into it and no direct, unsynchronized route can be reintroduced
                // later. sessionLock is reentrant and already held on this thread for the whole frame,
                // so this re-enters for free rather than blocking.
                val anchorTracking = normalIsDegenerate || activeAnchorCount() > 0
                val valid = anchorTracking && reproducesNormal

                when (
                    decideOverlayRotationCorrection(
                        valid = valid,
                        retryFrames = overlayRotationCorrectionRetryFrames,
                        maxRetryFrames = MAX_OVERLAY_CORRECTION_RETRY_FRAMES,
                    )
                ) {
                    OverlayRotationCorrectionDecision.APPLY -> {
                        System.arraycopy(overlayRotationCorrectionCandidate, 0, overlayRotationCorrection, 0, 16)
                        overlayRotationCorrectionPending = false
                        overlayRotationCorrectionApplied = true
                        overlayRotationCorrectionRetryFrames = 0
                    }
                    OverlayRotationCorrectionDecision.RETRY -> {
                        // Leave [overlayRotationCorrectionPending] set: retry against next frame's
                        // anchorMatrix, which is more likely to be the real anchor's own tracked pose.
                        // overlayRotationCorrection is untouched — it stays whatever it was (identity, on
                        // the very first attempt), which draws as "use the raw anchor frame" while retrying.
                        overlayRotationCorrectionRetryFrames++
                    }
                    OverlayRotationCorrectionDecision.DISCARD -> {
                        Timber.w(
                            "ARDIAG overlayRotationCorrection: discarding invalid capture after " +
                                "$overlayRotationCorrectionRetryFrames retries " +
                                "(anchorTracking=$anchorTracking reproducesNormal=$reproducesNormal)"
                        )
                        // A timeout is not validation: keep the existing correction. An anchor that
                        // was not yet tracking is tried again when it is (below); a normal that
                        // could not be reproduced stays given up until the next establishment.
                        overlayRotationCorrectionPending = false
                        overlayRotationCorrectionRetryFrames = 0
                        overlayCorrectionAwaitsTracking = !anchorTracking
                    }
                }
            } else if (overlayCorrectionAwaitsTracking && activeAnchorCount() > 0) {
                overlayCorrectionAwaitsTracking = false
                overlayRotationCorrectionPending = true // solved against the next frame's anchorMatrix
            }

            // First-run doodle demo: feed the anchor's world translation to the lock tracker while the
            // overlay holds. Once it has held steady past the min-draw dwell, fire the swap once.
            if (doodleLockActive && anchorEstablished && !doodleLockReported) {
                // anchorMatrix is the FUSED pose — once a doodle has been built from the user's
                // drawing, poseFusion folds the mark-PnP relocalization correction into it, so the
                // tracker is measuring relocalization stability, not raw ARCore anchor. Gate the swap
                // on BOTH a still fused pose AND a confident relock (PnP inliers), so the lock only
                // fires when the teleological SLAM has genuinely latched onto the drawn marks. On a
                // blank wall relocalization stays weak until the user draws, so this self-times.
                anchorLockTracker.update(anchorMatrix[12], anchorMatrix[13], anchorMatrix[14])
                val relocInliers = slamManager.getRelocResultInto(relocBuf)[16].toInt()
                if (anchorLockTracker.locked && relocInliers >= DOODLE_MIN_RELOC_INLIERS) {
                    doodleLockReported = true
                    onDoodleLocked()
                }
            }

            // Throttle UI and distance updates to 15Hz to match SLAM processing frequency and reduce state churn.
            lastStep = "uiTick"
            if (frameCount % 4 == 0) {
                driftCostProbe?.let { probe ->
                    val stageMs = slamManager.getStageTimings()
                    // Truth = the anchor pose the mark-PnP result implies (markTruthPose), available
                    // only when relocalization actually published one this cycle. NOT the stored
                    // anchor transform, which only moves at establishment and depth fallbacks.
                    //
                    // This gate used to be `getVisibleConfidenceAvg() > markVisibleConf` (0.5f).
                    // getConfidenceAvgs returns a HARDCODED 0.0 — "voxel/splat map deleted" — so the
                    // comparison was `0.0 > 0.5`, always false. truthPose was therefore always null,
                    // and EVERY eval CSV row carried errMm = -1 and marksVisible = false. The
                    // harness's headline metric could not be populated at all, which makes every
                    // errMm comparison in EVALUATION.md (E2's baseline, E3, E4's screening, E10,
                    // E11, E12) unrunnable rather than merely noisy. All of Phase 6a's telemetry fed
                    // a file whose primary column was structurally absent.
                    //
                    // RelocDiagnostics is the live signal: reject == OK means solvePnPRansac
                    // published a pose this cycle, and the inlier count says how well. Read once
                    // here and reused for the reloc columns below, so the row's truth flag and its
                    // diagnostics describe the same relocalization rather than two samples.
                    val relocDiag = slamManager.getRelocDiagnostics()
                    // The corroboration path's two pixel-valued readings. A second call rather than
                    // two more slots in the reloc int[] because a radius rounded to an integer is
                    // destroyed at exactly the tight radii Phase 4 is trying to measure. Read here,
                    // next to relocDiag, so a row's corroboration numbers describe the same tick as
                    // its reject code instead of straddling two attempts.
                    val corrobDiag = slamManager.getCorroborationDiagnostics()
                    val marksVisible = relocDiag.reject == com.hereliesaz.graffitixr.common.model
                        .RelocReject.OK && relocDiag.inliers >= MIN_TRUTH_INLIERS
                    val truth = if (marksVisible && anchorEstablished && !slamManager.awaitingNewDoodle) {
                        com.hereliesaz.graffitixr.feature.ar.eval.markTruthPose(
                            slamManager.getRelocResultInto(relocBuf), slamManager.captureAnchorCam, viewMatrix,
                        )
                    } else null
                    probe.onTick(
                        candidatePose = anchorMatrix,
                        truthPose = truth,
                        // A usable lock now, not the anchorEstablished latch, which never drops.
                        isTracking = isTracking && anchorEstablished && !anchorOrchestrator.isHolding,
                        stageMs = stageMs,
                        cpuPct = -1f, // CPU% sampled by overlay; -1 here keeps the GL thread cheap
                        // Why the last attempt did not publish, logged per row. EVALUATION.md §6:
                        // a configuration whose failures are NO_FEATURES needs different work from
                        // one whose failures are FEW_INLIERS, and the aggregate error number cannot
                        // tell them apart. Cost: one JNI transition, six relaxed atomic loads, and
                        // two short-lived allocations (the jintArray and the RelocDiagnostics). Not
                        // free — but this whole block is inside `driftCostProbe?.let`, so it does
                        // not exist outside an eval run, and the block already allocates two
                        // FloatArrays per tick. (An earlier comment here said "four atomics", which
                        // was neither the count nor the mechanism.)
                        reloc = relocDiag,
                        corrob = corrobDiag,
                        // What fusion actually did with the relock — including "nothing, and here is
                        // why". A run that drifts because fusion was skipped and one that drifts
                        // because it corrected wrongly are indistinguishable without this.
                        fusion = fusionDiagnostics(),
                        // E0b's independent variable is the rotation that was in force AT CAPTURE,
                        // because that is the one baked into the doodle's 3D points. Sampling
                        // the live rotation here instead — which an earlier version of this call
                        // did — files a portrait-captured, landscape-relocalized run under 0, the
                        // control condition, and turns a real effect into a null result.
                        captureRotationNeededDeg = lastCaptureRotationNeededDeg,
                        // The live rotation is still logged, as a secondary signal: the reloc feed
                        // has frame handling of its own, so rows where the two disagree are the
                        // ones worth a second look.
                        liveRotationNeededDeg =
                            (sensorOrientation - displayRotationHelper.getRotation() * 90 + 360) % 360,
                        // EVALUATION.md 3.1 item 3 — the RECORDING's clock, not the wall clock. IF a
                        // run is played back via ArRecordingController.startPlayback, ARCore replays
                        // this recorded value, so two replays of one file would produce rows that
                        // align frame-for-frame where wall-clock rows describe the same frames at
                        // different times and cannot be subtracted. That determinism argument is not
                        // currently exercised end-to-end: nothing in the app calls startPlayback today
                        // (grep confirms zero callers outside ArRecordingController itself) — only
                        // evalStartRecording/evalStopRecording are wired to UI. Logging frame.timestamp
                        // is still the right choice for a LIVE run (it is the recording's own clock
                        // either way), but "aligns frame-for-frame across replays" is a property of a
                        // playback path that exists in the class and is not yet invoked anywhere.
                        frameTimestampNs = frame.timestamp,
                    )
                }

                // Read depth on the GL thread — Frame.acquireDepthImage16Bits() is only valid during
                // onDrawFrame and races session.update() if touched from backgroundScope. Compute the
                // smoothed value here and hand the snapshot to the background readout below.
                if (depthApiEnabled) try {
                    frame.acquireDepthImage16Bits().use { depthImage ->
                        val plane = depthImage.planes[0]
                        // Median of a 7x7 patch (radius 3) rejects per-pixel noise/holes; the
                        // single-pixel read made the live distance flicker wildly.
                        val raw = com.hereliesaz.graffitixr.feature.ar.eval.DepthLookup.depthMetersAtPatch(
                            plane.buffer, plane.rowStride, depthImage.width, depthImage.height, 0.5f, 0.5f, radius = 3
                        )
                        if (raw > 0f) {
                            smoothedCenterDepth = if (smoothedCenterDepth <= 0f) raw
                                else 0.2f * raw + 0.8f * smoothedCenterDepth
                        }
                    }
                } catch (_: Exception) { /* ignore */ }
                // Snapshot the smoothed value (kept across invalid/dropped frames) for the readout.
                val centerDepth = smoothedCenterDepth
                // Both the view matrix AND anchorMatrix are GL-thread scratch/live values: viewMatrix
                // is viewMatrixScratch, refilled in place every frame; anchorMatrix, when fusion is
                // off, IS backboneScratch (the same object), similarly refilled every frame. The
                // comment here used to claim a snapshot avoided staleness while only copying the
                // camera POSITION (for distanceMeters' invertM) and leaving the coroutine body below
                // to read the live viewMatrix/anchorMatrix directly for camera ROTATION and the
                // anchor's position — a background coroutine dispatched via Dispatchers.Default is
                // NOT guaranteed to run before the next GL frame refills those arrays, so those reads
                // could be torn or several frames stale relative to this snapshot. Copy BOTH matrices
                // in full here, on the GL thread, and use only these copies below — never the live
                // viewMatrix/anchorMatrix/scratch arrays.
                val viewMatrixSnapshot = viewMatrix.copyOf()
                val anchorMatrixSnapshot = anchorMatrix.copyOf()

                backgroundScope.launch {
                    // Both modes report the accumulated ARCore point cloud. MURAL used to read
                    // slamManager.getSplatCount(), which is `return 0;` since the voxel/splat map was
                    // deleted — so in MURAL, the DEFAULT mode, splatCount was structurally zero and
                    // four separate decisions silently degraded:
                    //
                    //   * co-op hosting refused outright (`splatCount <= 0` gate) no matter how long
                    //     the artist scanned;
                    //   * the WALL scan hint pinned to "build the map" forever (`< 5000`), with the
                    //     "closer" and "higher/lower" hints unreachable;
                    //   * WALL -> COMPLETE reachable only via the anchor, never via map coverage;
                    //   * the stereo-stuck recovery trigger vacuously true, since it keys on
                    //     `splatCount == 0 && MURAL`.
                    //
                    // Reading a hardcoded 0 is never the right answer, and the point cloud is now the
                    // only live map, so both modes read it. That also restores the stereo check to a
                    // real condition rather than a constant.
                    val count = pointCloudRenderer.accumulatedPointCount

                    var relDir: Triple<Float, Float, Float>? = null
                    val distanceMeters = run {
                        if (!anchorEstablished) return@run -1f
                        val camPose = FloatArray(16)
                        android.opengl.Matrix.invertM(camPose, 0, viewMatrixSnapshot, 0)
                        val dx = anchorMatrixSnapshot[12] - camPose[12]
                        val dy = anchorMatrixSnapshot[13] - camPose[13]
                        val dz = anchorMatrixSnapshot[14] - camPose[14]
                        val len = kotlin.math.sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()

                        if (len > 0.01f) {
                            // android.opengl.Matrix is column-major: index [col * 4 + row]. Rotating
                            // a world-space delta into view space is R · delta, where R takes rows
                            // from R (columns of the view matrix's 3×3 rotation), i.e. strides of 4,
                            // not 1. The old stride-1 indexing computed R^T · delta — correct only
                            // when the camera is world-aligned; as soon as the phone yaws it maps
                            // the target vector onto the wrong axis and the indicator points off.
                            val localX = dx * viewMatrixSnapshot[0] + dy * viewMatrixSnapshot[4] + dz * viewMatrixSnapshot[8]
                            val localY = dx * viewMatrixSnapshot[1] + dy * viewMatrixSnapshot[5] + dz * viewMatrixSnapshot[9]
                            val localZ = dx * viewMatrixSnapshot[2] + dy * viewMatrixSnapshot[6] + dz * viewMatrixSnapshot[10]
                            relDir = Triple(localX / len, localY / len, localZ / len)
                        }

                        // Forward is -Z in the view frame; the third row of R (view-matrix column 2)
                        // is the world-space direction the camera looks along, so dot(delta, -row2)
                        // is positive iff the anchor is in front of the camera. Same column-major
                        // stride fix as above.
                        val fwdDot = dx * (-viewMatrixSnapshot[2]) + dy * (-viewMatrixSnapshot[6]) + dz * (-viewMatrixSnapshot[10])
                        if (len > 0.01f && fwdDot > 0f) len else -1f
                    }

                    onTrackingUpdated(isTracking, count, depthSupported, yawDeg, distanceMeters, relDir, isDualLensHardware, centerDepth)
                }
            }

            lastStep = "capture"
            if (captureRequested) {
                captureRequested = false
                resetHybridReference()
                // A new target may replace the artwork anchor any hybrid relation is expressed
                // against. Drop the queued restore and tell the owner; persistence is bound to the
                // doodle, so nothing on disk needs touching here.
                pendingHybridRestore = null
                doodleCaptureStarted = true
                onHybridPageInvalidated?.invoke()
                try {
                    frame.acquireCameraImage().use { image ->
                        val bitmap = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
                        // Real native YUV→RGBA (OpenCV NEON on ARM). Replaces the fake "direct"
                        // path that went via YuvImage.compressToJpeg + BitmapFactory.decodeByteArray
                        // and cost 100–300 ms per capture.
                        YuvConverter.yuvToRgbaBitmap(image, bitmap)

                        val displayDegrees = displayRotationHelper.getRotation() * 90
                        val rotationNeeded = (sensorOrientation - displayDegrees + 360) % 360
                        // Recorded HERE, where the capture's geometry is decided, because this is
                        // the angle that gets baked into the doodle: backProject runs once
                        // per target inside MetricDoodleBuilder.buildSingle, against these rotated
                        // intrinsics and a view matrix now rotated to match (Phase 0). However the device
                        // is held afterwards, the skew in those 3D points does not change.
                        lastCaptureRotationNeededDeg = rotationNeeded

                        var depthBuffer: ByteBuffer? = null
                        var depthWidth = 0
                        var depthHeight = 0
                        var depthStride = 0

                        if (depthApiEnabled) {
                            try {
                                frame.acquireDepthImage16Bits().use { depthImage ->
                                    val plane = depthImage.planes[0]
                                    val buf = ByteBuffer.allocateDirect(plane.buffer.remaining())
                                    buf.put(plane.buffer)
                                    buf.rewind()
                                    depthBuffer = buf
                                    depthWidth = depthImage.width
                                    depthHeight = depthImage.height
                                    depthStride = plane.rowStride
                                }
                            } catch (e: Exception) {
                                Timber.w(e, "Failed to acquire depth for capture")
                            }
                        }

                        val fx = intrinsics.focalLength[0]
                        val fy = intrinsics.focalLength[1]
                        val cx = intrinsics.principalPoint[0]
                        val cy = intrinsics.principalPoint[1]
                        val dims = intrinsics.imageDimensions
                        val rawW = dims[0].toFloat()
                        val rawH = dims[1].toFloat()

                        // Extracted to CaptureRotation so the convention is testable AT ITS ORIGIN.
                        // Phase 0's correctness argument is that this transform, paired with the
                        // bitmap rotation, turns a sensor ray into R_z(+rotationNeeded) * itself —
                        // and while it lived inline here nothing could drive a pixel through it, so
                        // the derivation and the tests both rested on one reading of these lines.
                        val intrArr = com.hereliesaz.sphereslam.camera.CaptureRotation
                            .rotateIntrinsics(fx, fy, cx, cy, rawW, rawH, rotationNeeded)

                        // Camera→point distance at the tapped pixel (Sub-project C). Map the tap from
                        // view pixels to the depth image via ARCore's rotation/crop-aware transform,
                        // then read the depth buffer. A confident tap also becomes a fusion support
                        // anchor (done here on the GL thread, where frame + activeSession are valid).
                        var tapDistanceMeters = -1f
                        val tap = pendingCaptureTap
                        pendingCaptureTap = null
                        val capturedDepth = depthBuffer
                        if (tap != null && capturedDepth != null && depthWidth > 0 && surfaceWidth > 0) {
                            try {
                                val viewPx = floatArrayOf(tap[0] * surfaceWidth, tap[1] * surfaceHeight)
                                val imgNorm = FloatArray(2)
                                frame.transformCoordinates2d(
                                    com.google.ar.core.Coordinates2d.VIEW, viewPx,
                                    com.google.ar.core.Coordinates2d.IMAGE_NORMALIZED, imgNorm
                                )
                                tapDistanceMeters = com.hereliesaz.graffitixr.feature.ar.eval.DepthLookup
                                    .depthMetersAtPatch(capturedDepth, depthStride, depthWidth, depthHeight, imgNorm[0], imgNorm[1], radius = 3)
                                if (tapDistanceMeters > 0f && anchorEstablished) {
                                    frame.hitTest(viewPx[0], viewPx[1]).firstOrNull()?.let {
                                        anchorOrchestrator.addSupportAnchor(activeSession, it.hitPose)
                                    }
                                }
                            } catch (e: Exception) {
                                Timber.w(e, "Tap depth/support-anchor lookup failed")
                            }
                        }

                        // Single-capture target creation needs the metric wall plane being aimed at.
                        //
                        // This used to accept ONLY a plane classifying as MATCH (green: near-parallel
                        // and within 3 m). But MATCH is a judgement about how good the VIEW is, not
                        // about whether ARCore has solved the plane — a SUBOPTIMAL plane's centerPose
                        // is exactly as metric. Requiring green meant that on a dim wall, or one taken
                        // at an angle, target creation refused outright with "face a wall", and the
                        // artist had no way to proceed. Now any tracking plane under the tap will do,
                        // green preferred; the honest quality bar is downstream, where the doodle
                        // needs enough features to actually localize.
                        var wallPlane: FloatArray? = null
                        if (tap != null && surfaceWidth > 0) {
                            try {
                                val px = tap[0] * surfaceWidth
                                val py = tap[1] * surfaceHeight
                                var fallback: com.google.ar.core.Plane? = null
                                var fallbackHit: com.google.ar.core.Pose? = null
                                for (h in frame.hitTest(px, py)) {
                                    val tr = h.trackable
                                    if (tr !is com.google.ar.core.Plane) continue
                                    if (tr.trackingState != TrackingState.TRACKING) continue
                                    if (tr.subsumedBy != null) continue
                                    if (!tr.isPoseInPolygon(h.hitPose)) continue
                                    if (planeRenderer.classifyPlane(tr, camera.pose) ==
                                            PlaneRenderer.PlaneMatchResult.MATCH) {
                                        fallback = tr
                                        fallbackHit = h.hitPose
                                        break // green wins outright
                                    }
                                    if (fallback == null) { // first non-green hit, kept
                                        fallback = tr
                                        fallbackHit = h.hitPose
                                    }
                                }
                                fallback?.let { tr ->
                                    val nrm = FloatArray(3)
                                    tr.centerPose.getTransformedAxis(1, 1.0f, nrm, 0) // plane local +Y = normal
                                    // The TAPPED point, not the plane's centre: the anchor is placed
                                    // here and the design's size is fitted to its distance.
                                    val p = checkNotNull(fallbackHit)
                                    wallPlane = floatArrayOf(p.tx(), p.ty(), p.tz(), nrm[0], nrm[1], nrm[2])
                                }
                            } catch (e: Exception) {
                                Timber.w(e, "Wall-plane hit-test for capture failed")
                            }
                        }

                        // Hybrid KPM reference: only a physically metric ARCore wall plane is
                        // eligible. The raw camera photo is perspective-warped, so derive a real wall
                        // rectangle in sensor-camera coordinates, rectify it to the physical aspect,
                        // and register THAT image at a DPI whose KPM units are metres.
                        wallPlane?.let { metricPlane ->
                            val geometry =
                                com.hereliesaz.sphereslam.sidecar.MetricPageRectification
                                    .deriveGeometry(
                                        imageWidth = image.width,
                                        imageHeight = image.height,
                                        fx = fx,
                                        fy = fy,
                                        cx = cx,
                                        cy = cy,
                                        // Raw YUV/imageIntrinsics are sensor-oriented; camera.pose
                                        // inverse is the matching sensor-camera GL view.
                                        glView = mappingViewMatrix,
                                        wallPlane = metricPlane,
                                    )
                            val reference = geometry?.let {
                                // Luma of the same sensor-oriented capture the geometry was
                                // derived in; the library resamples the page quad from it.
                                val argb = IntArray(bitmap.width * bitmap.height)
                                bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                                com.hereliesaz.sphereslam.sidecar.MetricPageRectification.rectify(
                                    luma = com.hereliesaz.sphereslam.sidecar.MetricPageRectification
                                        .lumaFromArgb(argb),
                                    width = bitmap.width,
                                    height = bitmap.height,
                                    geometry = it,
                                )
                            }
                            if (geometry != null && reference != null) {
                                val cameraModel = com.hereliesaz.sphereslam.SphereSlamTracker.CameraModel(
                                    width = image.width,
                                    height = image.height,
                                    fx = fx,
                                    fy = fy,
                                    cx = cx,
                                    cy = cy,
                                )
                                sphereSlamTracker.reset(cameraModel)
                                sphereSlamTracker.setReference(
                                    luma = java.nio.ByteBuffer.wrap(reference.luma),
                                    width = reference.width,
                                    height = reference.height,
                                    rowStride = reference.width,
                                    dpi = reference.referenceDpi,
                                )
                                anticipateReference(reference.luma, reference.width, reference.height, cameraModel, reference.widthMeters)
                                hybridReferenceGeometry = reference.pageGeometry
                                hybridReferencePhysicallyMetric = true
                                // Held for persistence until the page↔artwork relation freezes
                                // against an anchor established after this capture.
                                hybridCaptureAnchorGeneration = anchorGeneration
                                hybridCapturedLuma = reference.luma
                                hybridCapturedWidth = reference.width
                                hybridCapturedHeight = reference.height
                                hybridCapturedWidthMeters = reference.widthMeters

                                // page pose is known at capture from the SAME metric geometry. Turn
                                // camera-from-page into world-from-page and let ARCore track that
                                // page origin beside the artwork anchor. No world origin is shared
                                // with KPM and no raw KPM pose ever becomes the renderer camera pose.
                                val worldFromPage =
                                    com.hereliesaz.sphereslam.sidecar.HybridPageFrame
                                        .worldFromPage(
                                            sensorView = mappingViewMatrix,
                                            cameraFromPage = geometry.cameraFromPageGl,
                                        )
                                hybridPageAnchor = createWorldAnchor(activeSession, worldFromPage)
                                Timber.i(
                                    "ARDIAG hybrid KPM metric reference " +
                                        "${reference.width}x${reference.height} " +
                                        "wall=${reference.widthMeters}x${reference.heightMeters}m " +
                                        "dpi=${reference.referenceDpi}"
                                )
                            } else {
                                Timber.w(
                                    "ARDIAG hybrid KPM reference skipped: metric wall rectification failed"
                                )
                            }
                        } ?: Timber.w(
                            "ARDIAG hybrid KPM reference skipped: no metric ARCore wall plane"
                        )

                        // Everything knowable about how and where the device was held, sampled at
                        // the instant the geometry is frozen. backProject runs once per target, so
                        // this is the only moment these conditions exist to be recorded — afterwards
                        // the doodle carries their consequences with no record of their cause.
                        val captureEnvironment = com.hereliesaz.graffitixr.common.model.CaptureEnvironment(
                            capturedAtEpochMs = System.currentTimeMillis(),
                            elapsedRealtimeNs = android.os.SystemClock.elapsedRealtimeNanos(),
                            frame = com.hereliesaz.graffitixr.common.model.FrameOrientation(
                                displayRotationDeg = displayDegrees,
                                sensorOrientationDeg = sensorOrientation,
                                rotationNeededDeg = rotationNeeded,
                                autoRotateEnabled = isAutoRotateEnabled(),
                            ),
                            attitude = attitudeSampler?.invoke(),
                            arPoses = com.hereliesaz.graffitixr.common.model.ArPoseSnapshot(
                                cameraPose = poseToList(camera.pose),
                                displayOrientedPose = poseToList(camera.displayOrientedPose),
                                androidSensorPose = poseToList(frame.androidSensorPose),
                            ),
                            location = locationSampler?.invoke(),
                        )

                        onDoodleCaptured(
                            bitmap, image.width, image.height,
                            depthBuffer,
                            depthWidth, depthHeight, depthStride,
                            intrArr, mappingViewMatrix.copyOf(),
                            rotationNeeded, tapDistanceMeters,
                            wallPlane, captureEnvironment,
                        )
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Failed to capture target frame")
                    onCaptureFailed(e)
                }
            }

            // ── Frame Data Pipeline ──
            // Post-anchor this was every 30th frame — 2 Hz at 60 fps — which is the rate the wall gets
            // re-checked for relocalization while the artist is actually painting, i.e. the rate the
            // overlay can recover after drift or a look-away. That was set when every feed did a full
            // YUV->RGB convert plus rotate on this thread whether or not anything wanted the result;
            // relocWantsFrame() now rejects that work up front, so a feed the reloc worker isn't ready
            // for costs only the YUV assembly. The worker itself self-limits (200 ms between attempts),
            // so feeding at ~6 Hz keeps it saturated without ever queueing.
            //
            // Once the anchor exists the worker sets the pace: every frame is offered and only one it
            // is ready for (relocWantsFrame) is assembled, so it relocks at its own hunting / locked
            // back-off. That includes frames while ARCore has LOST tracking -- out of a pocket, after
            // screen-off -- which is exactly when the Doodle has to find the wall again; gating the
            // feed on isTracking meant snap-back waited for ARCore to recover by itself first.
            lastStep = "slamFeed"
            val throttleRate = 3 // pre-anchor: 20 Hz at 60 fps
            val feedThisFrame = if (anchorEstablished) slamManager.relocWantsFrame()
                else isTracking && frameCount % throttleRate == 0
            if (feedThisFrame) {
                // Device motion (linear and angular velocity); native ignores it today. A lost frame's
                // pose is ARCore's last guess, not a measurement: no motion from it.
                val currentPose = camera.displayOrientedPose
                // After a loss (lastQuat null) the first tracked sample only seeds the deltas: the
                // stored position is from before the loss, so a velocity against it would be a jump.
                if (isTracking && frameCount > 0 && lastQuat != null) {
                    // Delta-based velocity estimation, over the MEASURED interval. This was hardcoded
                    // to 1/20 s "approx 20Hz throttle", which only ever matched the pre-anchor rate —
                    // post-anchor the same divisor was applied to a 2 Hz sample interval, inflating
                    // every reported velocity by 10x. Native `updateDeviceMotion` is currently a
                    // logged no-op, so nothing consumes these yet. Clamped so a long first gap can't produce a wild value.
                    val nowNs = frame.timestamp
                    val dt = if (lastMotionSampleNs > 0L && nowNs > lastMotionSampleNs) {
                        ((nowNs - lastMotionSampleNs) / 1_000_000_000.0f).coerceIn(0.005f, 1f)
                    } else {
                        throttleRate / 60f // first sample: assume the nominal 60 fps camera
                    }
                    lastMotionSampleNs = nowNs
                    val linVel = floatArrayOf(
                        (currentPose.tx() - lastPoseX) / dt,
                        (currentPose.ty() - lastPoseY) / dt,
                        (currentPose.tz() - lastPoseZ) / dt
                    )
                    // Angular velocity from the quaternion delta between throttled frames:
                    // q_rel = q_cur * conj(q_prev) -> axis-angle -> (axis * angle / dt).
                    val q = currentPose.rotationQuaternion
                    val prev = lastQuat
                    val angVel = if (prev != null) angularVelocity(prev, q, dt) else floatArrayOf(0f, 0f, 0f)
                    slamManager.updateDeviceMotion(angVel, linVel)
                    lastQuat = q
                }
                if (isTracking) {
                    lastPoseX = currentPose.tx(); lastPoseY = currentPose.ty(); lastPoseZ = currentPose.tz()
                    if (lastQuat == null) { lastQuat = currentPose.rotationQuaternion; lastMotionSampleNs = frame.timestamp }
                } else {
                    lastMotionSampleNs = 0L; lastQuat = null   // the next tracked sample starts fresh
                }

                // Calculate rotation code to align sensor-native data with display orientation
                val displayRotation = displayRotationHelper.getRotation()
                val cvRotateCode = when ((sensorOrientation - displayRotation * 90 + 360) % 360) {
                    90 -> 0 // cv::ROTATE_90_CLOCKWISE
                    180 -> 1 // cv::ROTATE_180
                    270 -> 2 // cv::ROTATE_90_COUNTERCLOCKWISE
                    else -> -1
                }

                // The reloc PnP's camera matrix must describe the frame it matches: this one, rotated
                // exactly as the feed below rotates it (same convention as the capture path's
                // rotationNeeded). Reusing the capture's intrinsics after the device turns swaps fx/fy
                // and moves the principal point.
                run {
                    val dims = intrinsics.imageDimensions
                    val live = com.hereliesaz.sphereslam.camera.CaptureRotation.rotateIntrinsics(
                        intrinsics.focalLength[0], intrinsics.focalLength[1],
                        intrinsics.principalPoint[0], intrinsics.principalPoint[1],
                        dims[0].toFloat(), dims[1].toFloat(),
                        (sensorOrientation - displayRotation * 90 + 360) % 360,
                    )
                    slamManager.setLiveIntrinsics(live[0], live[1], live[2], live[3])
                }
                // The phone's north-referenced attitude for this frame, as the feed below turns it
                // (display-upright): what lets a lost frame be turned square-on to the wall.
                slamManager.setCameraAttitude(
                    relocAttitude?.invoke()
                        ?.takeIf { it.ageNs(android.os.SystemClock.elapsedRealtimeNanos()) <= com.hereliesaz.graffitixr.feature.ar.RelocAttitude.MAX_AGE_NS }
                        ?.let {
                            com.hereliesaz.graffitixr.feature.ar.RelocAttitude.earthFromCvCamera(
                                it.quaternion,
                                com.hereliesaz.sphereslam.attitude.DeviceCameraRotation.cameraFromDeviceForDisplayFrame(displayRotation * 90),
                            )
                        },
                )

                // One upright RGBA copy of this frame and its view, for whoever asked (the DA3 search).
                relocFrameRequest?.takeIf { isTracking }?.let { request ->
                    relocFrameRequest = null
                    try {
                        frame.acquireCameraImage().use { image ->
                            val raw = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
                            YuvConverter.yuvToRgbaBitmap(image, raw)
                            val turn = (sensorOrientation - displayRotation * 90 + 360) % 360
                            val upright = if (turn == 0) raw else Bitmap.createBitmap(
                                raw, 0, 0, raw.width, raw.height,
                                android.graphics.Matrix().apply { postRotate(turn.toFloat()) }, true,
                            )
                            request(upright, FloatArray(16).also { frame.camera.getViewMatrix(it, 0) })
                        }
                    } catch (e: com.google.ar.core.exceptions.NotYetAvailableException) {
                        relocFrameRequest = request
                    } catch (e: Exception) {
                        Timber.e(e, "ARDIAG da3: no frame")
                    }
                }

                try {
                    frame.acquireCameraImage().use { image ->
                        val planes = image.planes
                        slamManager.feedYuvFrame(
                            planes[0].buffer, planes[1].buffer, planes[2].buffer,
                            image.width, image.height,
                            planes[0].rowStride, planes[1].rowStride, planes[1].pixelStride,
                            frame.timestamp,
                            cvRotateCode
                        )
                        // Link hand phone: offer this frame to the tripod phone while joined.
                        com.hereliesaz.graffitixr.feature.ar.link.LinkViewFeed.session?.let { link ->
                            link.offerPlanes(
                                tracking = isTracking,
                                locked = link.isNewRelocLock(slamManager.getRelocResultInto(relocBuf)),
                                y = planes[0].buffer, u = planes[1].buffer, v = planes[2].buffer,
                                width = image.width, height = image.height,
                                yRowStride = planes[0].rowStride, uvRowStride = planes[1].rowStride,
                                uvPixelStride = planes[1].pixelStride,
                                rotationDeg = (sensorOrientation - displayRotation * 90 + 360) % 360,
                                sensorIntrinsics = floatArrayOf(
                                    intrinsics.focalLength[0], intrinsics.focalLength[1],
                                    intrinsics.principalPoint[0], intrinsics.principalPoint[1],
                                ),
                            )
                        }
                        // KPM is deliberately lower-rate and asynchronous. ARCore still updates
                        // every render frame; SphereSLAM gets a luma snapshot only often enough to
                        // relocalize without turning the GL thread into a photocopier.
                        // Fusion off means no consumer for KPM observations: skip the CPU work.
                        if (fusionEnabled &&
                            frameCount % SPHERESLAM_FEED_DIVISOR == 0 &&
                            sphereSlamTracker.isReferenceReady
                        ) {
                            sphereSlamTracker.submitFrame(
                                luma = planes[0].buffer,
                                width = image.width,
                                height = image.height,
                                rowStride = planes[0].rowStride,
                                timestampNs = frame.timestamp,
                                // The attitude of this raw sensor buffer (not the display-upright
                                // one the reloc feed uses): while lost, the tracker searches the
                                // anticipated views the compass points at.
                                earthFromCamera = relocAttitude?.invoke()
                                    ?.takeIf { it.ageNs(android.os.SystemClock.elapsedRealtimeNanos()) <= com.hereliesaz.graffitixr.feature.ar.RelocAttitude.MAX_AGE_NS }
                                    ?.let {
                                        com.hereliesaz.graffitixr.feature.ar.RelocAttitude.earthFromCvCamera(
                                            it.quaternion,
                                            com.hereliesaz.sphereslam.attitude.DeviceCameraRotation.cameraFromDevice(sensorOrientation),
                                        )
                                    },
                            )
                            // The frame's work so far stands for this renderer's load; this runs every
                            // SPHERESLAM_FEED_DIVISOR frames, so that many frames' worth per interval.
                            // Pocket: the outline's corners say how far off the wall the camera
                            // is, which narrows the views worth searching (-1 = not known).
                            anticipation.setStandoffMeters(
                                slamManager.getOutlineStandoffM().toDouble().takeIf { it > 0.0 },
                                android.os.SystemClock.elapsedRealtime(),
                            )
                            anticipation.onFrame(
                                nowMs = android.os.SystemClock.elapsedRealtime(),
                                workMs = SPHERESLAM_FEED_DIVISOR * (android.os.SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1e6f,
                                timestampNs = frame.timestamp,
                                camera = anticipationCamera,
                            )
                        }
                    }
                } catch (_: com.google.ar.core.exceptions.NotYetAvailableException) {
                    // Normal on first frames
                } catch (e: Exception) {
                    Timber.w(e, "Failed to feed YUV frame")
                }

                // Cloud-anchor liveness: detect a dead cloud anchor and clear the (now-stale)
                // accumulated cloud with it, EVERY frame at this cadence — not only pre-establishment,
                // and not only when the draw path happens to run (see checkCloudAnchorLiveness's doc).
                // A dead anchor found here is also what stops the pre-establishment block below from
                // reusing it, so this must run before that check.
                checkCloudAnchorLiveness()

                // 1. Point Cloud acquisition (only when scanning in CLOUD_POINTS mode)
                if (!anchorEstablished) {
                    try {
                        // Points are stored anchor-local, so accumulation needs the anchor. Without
                        // one (not tracking yet) the frame's points are simply skipped: storing raw
                        // world coordinates is what made the cloud drift.
                        // Creates the anchor on the first tracked frame and validates it after
                        // that. Called here rather than only in the draw path because accumulation
                        // must not depend on the `showPoints` DRAW toggle.
                        cloudAnchorModel(activeSession, camera)
                        val anchorPose = cloudAnchor?.takeIf { it.trackingState == TrackingState.TRACKING }?.pose
                        if (anchorPose != null) {
                            anchorPose.inverse().toMatrix(worldToCloudAnchorScratch, 0)
                            frame.acquirePointCloud().use { pointCloud ->
                                // Always accumulate. This count drives the scan hints and phase
                                // completion, so it cannot hang off `showPoints` — that is a DRAW
                                // toggle, and letting a visualization setting decide whether the map
                                // is built is how turning off a layer silently disables co-op.
                                pointCloudRenderer.update(pointCloud, worldToCloudAnchorScratch)
                            }
                        }
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to acquire point cloud")
                    }
                }

            }

            // Continuous wall-depth refinement: keep the overlay flush with the ARCore plane estimate.
            // Runs at ~1 Hz (every 30 frames) to amortise getAllTrackables() overhead.
            // Only runs BEFORE the anchor is established, to
            // prevent the image from following the camera gaze once locked to a target.
            lastStep = "planeRefine"
            if (!anchorEstablished && frameCount % 30 == 0) {
                try {
                    refineAnchorFromBestPlane(activeSession, viewMatrix)
                } catch (_: Exception) {
                    // Non-fatal: skip this refinement cycle
                }
            }

            // Depth-based fallback: sample centre-screen depth every 10 frames
            lastStep = "depthFallback"
            if (!anchorEstablished && depthSupported && frameCount % 10 == 0) {
                try {
                    frame.acquireDepthImage16Bits().use { depthImage ->
                        val plane = depthImage.planes[0]
                        // DepthLookup reads DEPTH16 in native (little-endian) order; the plane's
                        // ByteBuffer defaults to BIG_ENDIAN, and the bare getShort() this replaced
                        // byte-swapped every sample (1500 mm read back as 7173 mm).
                        val centreM = com.hereliesaz.graffitixr.feature.ar.eval.DepthLookup.depthMetersAt(
                            plane.buffer, plane.rowStride, depthImage.width, depthImage.height, 0.5f, 0.5f,
                        )
                        run {
                            if (centreM >= 0.1f) {   // 10 cm – DepthLookup's 7.9 m valid ceiling
                                val depthM = centreM
                                val cameraMat = FloatArray(16)
                                android.opengl.Matrix.invertM(cameraMat, 0, viewMatrix, 0)
                                val hitX = cameraMat[12] + (-cameraMat[8]) * depthM
                                val hitY = cameraMat[13] + (-cameraMat[9]) * depthM
                                val hitZ = cameraMat[14] + (-cameraMat[10]) * depthM
                                val nx = -cameraMat[8]; val ny = -cameraMat[9]; val nz = -cameraMat[10]
                                var xx = 0f * nz - 1f * ny
                                var xy = 1f * nx - 0f * nz
                                var xz = 0f * ny - 0f * nx
                                val xLen = kotlin.math.sqrt((xx * xx + xy * xy + xz * xz).toDouble()).toFloat()
                                if (xLen > 0.0001f) {
                                    xx /= xLen; xy /= xLen; xz /= xLen
                                    val yx = ny * xz - nz * xy; val yy = nz * xx - nx * xz; val yz = nx * xy - ny * xx
                                    val depthAnchor = FloatArray(16)
                                    android.opengl.Matrix.setIdentityM(depthAnchor, 0)
                                    depthAnchor[0] = xx; depthAnchor[1] = xy; depthAnchor[2] = xz
                                    depthAnchor[4] = yx; depthAnchor[5] = yy; depthAnchor[6] = yz
                                    depthAnchor[8] = nx; depthAnchor[9] = ny; depthAnchor[10] = nz
                                    depthAnchor[12] = hitX; depthAnchor[13] = hitY; depthAnchor[14] = hitZ
                                    slamManager.updateAnchorTransform(depthAnchor)
                                }
                            }
                        }
                    }
                } catch (_: com.google.ar.core.exceptions.NotYetAvailableException) {
                } catch (_: Exception) { /* Non-fatal */ }
            }

            // During scanning we no longer draw the splat cloud / point cloud / plane grid. (Mapping/
            // localization still runs; this only suppressed the busy 3D overlays.)

            lastStep = "overlayTex"
            if (overlayBitmapDirty) {
                overlayBitmapDirty = false
                val bmp = pendingOverlayBitmap
                if (bmp != null) overlayRenderer.updateTexture(bmp) else overlayRenderer.clearTexture()
            }
            if (cvPreviewDirty) {
                cvPreviewDirty = false
                val preview = pendingCvPreview
                if (preview != null && !preview.isRecycled) cvPreviewRenderer.updateTexture(preview) else cvPreviewRenderer.clearTexture()
            }

            // Constrain the textured quad's initial size so it lands within the
            // visible screen frustum at the anchor's distance. Applied once per
            // anchor session — the user can pinch/scale later without being
            // snapped back to the fit.
            if (!quadInitialFitApplied &&
                anchorEstablished &&
                overlayRenderer.hasTexture &&
                lastBitmapW > 0 && lastBitmapH > 0
            ) {
                val camWorld = FloatArray(16)
                android.opengl.Matrix.invertM(camWorld, 0, viewMatrix, 0)
                val ddx = anchorMatrix[12] - camWorld[12]
                val ddy = anchorMatrix[13] - camWorld[13]
                val ddz = anchorMatrix[14] - camWorld[14]
                val dist = kotlin.math.sqrt((ddx * ddx + ddy * ddy + ddz * ddz).toDouble())
                    .toFloat().coerceAtLeast(0.5f)

                // For a standard GL perspective matrix:
                //   projMatrix[0] = 1 / (aspect * tan(fovx/2))
                //   projMatrix[5] = 1 / tan(fovy/2)
                // World half-extent at distance d that just spans the screen:
                //   halfScreenW = d / projMatrix[0],   halfScreenH = d / projMatrix[5]
                val margin = 0.9f
                val halfScreenW = if (projMatrix[0] != 0f) dist / projMatrix[0] * margin else dist * margin
                val halfScreenH = if (projMatrix[5] != 0f) dist / projMatrix[5] * margin else dist * margin

                val bmpAspect = lastBitmapW.toFloat() / lastBitmapH.toFloat()
                val halfWFromH = halfScreenH * bmpAspect
                var halfW: Float
                var halfH: Float
                if (halfWFromH <= halfScreenW) {
                    halfW = halfWFromH
                    halfH = halfScreenH
                } else {
                    halfW = halfScreenW
                    halfH = halfScreenW / bmpAspect
                }
                val savedHalfW = savedDesignHalfWidthProvider()
                if (savedHalfW > 0f && savedHalfW.isFinite()) {
                    // Placed before: keep its real-world size, not the fit to today's distance.
                    halfW = savedHalfW
                    halfH = savedHalfW / bmpAspect
                } else {
                    onDesignHalfWidthFitted(halfW)
                }

                overlayRenderer.setExtent(halfW, halfH)
                quadInitialFitApplied = true
            }

            lastStep = "mesh"
            // Voxel/splat map retirement: the SURFACE_MESH overlay-warp is dropped — always render the
            // overlay flat on the anchor (the dense map that fed the warp is being neutralized/removed).
            val hasMeshData = false

            lastStep = "overlayDraw"
            // Base overlay frame: the anchor's LIVE rotation (already tracked/drift-corrected by
            // ARCore, and once fusion has a doodle, further refined by PoseFusion) with the
            // one-time [overlayRotationCorrection] composed on top — see that field's comment. Nothing
            // gets rebuilt from scratch here; ARCore/the consensus system keep doing the tracking.
            // A zero stored normal (no anchor yet) leaves the raw anchor frame, uncorrected.
            // Clear any stale normal on the GL thread once the anchor is gone (reset/rescan), so a
            // later preview/draw can't reuse the previous anchor's orientation.
            if (!anchorEstablished) {
                anchorSurfaceNormal[0] = 0f; anchorSurfaceNormal[1] = 0f; anchorSurfaceNormal[2] = 0f
            }
            composeOverlayBase(anchorMatrix, overlayBaseScratch)

            logOverlayBasisDiag(overlayBaseScratch, viewMatrix)

            // Measure taps: the overlay base frame's local z = 0 is the wall the design is drawn on —
            // but only when its normal came from the wall itself and the rotation correction has
            // been applied (see [anchorNormalIsWall]). With tracking paused, the view is the frozen
            // last pose while the camera image is live, so refuse rather than return a wrong point.
            if (relocWallUnconfirmed && anchorEstablished && isTracking && frameCount % 15 == 0) {
                confirmRelocWallFromPlaneHit(frame, anchorMatrix)
            }
            val wallReady = anchorEstablished && isTracking && anchorNormalIsWall &&
                overlayRotationCorrectionApplied && !overlayRotationCorrectionPending
            wallMeasureAvailable = anchorEstablished && anchorNormalIsWall && overlayRotationCorrectionApplied
            drainWallPointQueue(viewMatrix, projMatrix, wallReady = wallReady)
            publishOutlineScreen(viewMatrix, projMatrix, wallReady)
            applyOutlineMask(anchorMatrix, wallReady)
            publishTransientMask(frame, viewMatrix, anchorMatrix, wallReady)
            isTrackingNow = isTracking
            System.arraycopy(anchorMatrix, 0, anchorMatrixForEdges, 0, 16)
            serveEdgesOnly(viewMatrix)

            // Center the overlay on the matched-marks centroid instead of the screen-center anchor.
            // overlayMarkCenterLocal is the centroid in the doodle anchor's frame; reconstruct
            // its world position from the live (drift-tracked, reloc-fused) anchor, then project the
            // delta from the anchor onto the overlay-local in-plane axes. Recomputed every frame, so
            // it follows drift and recovers automatically after anchor re-establishment / reload.
            val markLocal = slamManager.overlayMarkCenterLocal
            if (markLocal == null || markLocal.size < 3 || !anchorEstablished) {
                markOffsetX = 0f; markOffsetY = 0f
            } else {
                val cwX = anchorMatrix[0] * markLocal[0] + anchorMatrix[4] * markLocal[1] + anchorMatrix[8] * markLocal[2] + anchorMatrix[12]
                val cwY = anchorMatrix[1] * markLocal[0] + anchorMatrix[5] * markLocal[1] + anchorMatrix[9] * markLocal[2] + anchorMatrix[13]
                val cwZ = anchorMatrix[2] * markLocal[0] + anchorMatrix[6] * markLocal[1] + anchorMatrix[10] * markLocal[2] + anchorMatrix[14]
                val dx = cwX - overlayBaseScratch[12]
                val dy = cwY - overlayBaseScratch[13]
                val dz = cwZ - overlayBaseScratch[14]
                // Project the world delta onto the overlay-local in-plane axes (columns 0 and 1).
                markOffsetX = overlayBaseScratch[0] * dx + overlayBaseScratch[1] * dy + overlayBaseScratch[2] * dz
                markOffsetY = overlayBaseScratch[4] * dx + overlayBaseScratch[5] * dy + overlayBaseScratch[6] * dz
            }

            // Meters-per-pixel at the overlay depth, so the UI can convert a screen drag (px) into an
            // in-plane translation (m). projMatrix[5] = cot(fovY/2), so tan(fovY/2) = 1/projMatrix[5].
            val ovz = viewMatrix[2] * overlayBaseScratch[12] + viewMatrix[6] * overlayBaseScratch[13] +
                viewMatrix[10] * overlayBaseScratch[14] + viewMatrix[14]
            val tanHalfFovY = if (projMatrix[5] != 0f) 1f / projMatrix[5] else 0f
            currentMetersPerPixel =
                if (surfaceHeight > 0) kotlin.math.abs(ovz) * 2f * tanHalfFovY / surfaceHeight else 0f

            // User whole-design transform (AR "Layer" item) + marks-centering offset, in the overlay's
            // local frame: translate along the plane, Z-rotate (in-plane spin), and scale.
            android.opengl.Matrix.setIdentityM(overlayLocalScratch, 0)
            android.opengl.Matrix.translateM(
                overlayLocalScratch, 0, markOffsetX + overlayPanX, markOffsetY + overlayPanY, 0f
            )
            // Spin the artwork in its own plane (Z-axis rotation about the wall normal).
            android.opengl.Matrix.rotateM(overlayLocalScratch, 0, overlayRotationDeg, 0f, 0f, 1f)
            // Snapshot the design's frame BEFORE the scale goes in (IMPLEMENTATION.md 2.3/2.4). Φ
            // needs a rigid matrix with the scale folded into the extents instead: the composed one
            // below is scaled (s, s, 1), which is NOT the uniform similarity an inverse-with-scale
            // would assume, and inverting it as one is wrong on Z. Taken here rather than
            // reconstructed at capture so it cannot drift from the transform actually drawn.
            android.opengl.Matrix.multiplyMM(
                overlayRigidScratch, 0, overlayBaseScratch, 0, overlayLocalScratch, 0
            )
            val newHalfW = overlayRenderer.extentHalfW * overlayScale
            val newHalfH = overlayRenderer.extentHalfH * overlayScale
            // `quadInitialFitApplied` is part of the precondition, not an optimisation. Until the
            // screen-fit above has run, the quad's extents are still QUAD_HALF_EXTENT — a 10 m
            // square placeholder chosen so artwork is never spatially confined. Publishing that as
            // the design's size would make Φ swallow every feature in view and report zero backbone
            // — "the artwork covers the whole wall" on a design the artist has only just opened.
            val placed = anchorEstablished && overlayRenderer.hasTexture && quadInitialFitApplied
            // Size, placement, and which anchor the placement is relative to — one detector.
            //
            // Φ asks where a feature sits relative to the artwork, so dragging or spinning it
            // changes the answer as much as resizing does, and artists drag far more often than they
            // pinch. The anchor generation is in there because a re-capture REPLACES the anchor the
            // design pose is expressed against, and nothing else in the list moves on that path.
            //
            // The reset is a weak guard on its own — `anchorEstablished` is a one-way latch, so
            // `placed` does not drop on a re-capture — but it keeps the remembered values from
            // surviving a gap where the design was not placed at all.
            if (!placed) designMoveDetector.reset()
            val designMoved = placed && designMoveDetector.moved(
                overlayPanX, overlayPanY, overlayRotationDeg, newHalfW, newHalfH,
                slamManager.anchorGeneration.value,
            )
            // Anchor-RELATIVE, not world — see DoodlePartition.DesignFootprint. The live anchor
            // drifts and is corrected by reloc, so its world pose at two moments is not the same
            // physical place, and pairing this with the doodle's capture-time anchor pose is
            // what makes the two ends comparable at all.
            //
            // It cancels the anchor's TRANSLATION exactly: overlayBaseScratch takes its translation
            // from anchorMatrix, so that factor divides out. It does NOT cancel the rotation —
            // overlayBaseScratch overwrites the anchor's 3x3 with a world-fixed frame built from the
            // captured surface normal and world-up, so this product carries R_anchorᵀ and moves when
            // the anchor's orientation estimate does. That is a real residual and it is why the
            // repartition trigger below reads the artist's inputs instead of this matrix. For Φ
            // itself the residual is tolerable: a fraction of a degree moves a design edge by
            // millimetres. Note that is an argument about SMALL corrections, and PoseFusion also
            // performs cold snaps that are not small — a 3° relock at a one-metre lever arm moves an
            // edge ~5 cm, past DEFAULT_INNER_MARGIN. Nothing bounds that today; E8 is where the
            // margins and this interaction get measured rather than asserted.
            var footprint: com.hereliesaz.graffitixr.feature.ar.anchor.DoodlePartition.DesignFootprint? = null
            synchronized(designFootprintLock) {
                val invertible =
                    android.opengl.Matrix.invertM(designAnchorInvScratch, 0, anchorMatrix, 0)
                if (placed && invertible) {
                    android.opengl.Matrix.multiplyMM(
                        designRigidModel, 0, designAnchorInvScratch, 0, overlayRigidScratch, 0,
                    )
                }
                designPlaced = placed && invertible
                if (designPlaced && designMoved) {
                    // [overlayLocalScratch] is still the rigid pan/spin here (the scale goes in below): the
                    // design's pose in the overlay base frame E, which an edges-only project places by.
                    footprint = com.hereliesaz.graffitixr.feature.ar.anchor.DoodlePartition
                        .DesignFootprint(designRigidModel.copyOf(), newHalfW, newHalfH, overlayLocalScratch.copyOf())
                }
            }
            // Re-checked here, not only at the top of the frame. `isDestroying` is set by
            // `exitArMode` on the main thread, but a frame that entered the body before that can sit
            // inside `session.update()` for a whole camera period and arrive here afterwards — with
            // the anchor generation already bumped by teardown, so `designMoved` is unconditionally
            // true. Publishing then re-arms `latestDesignFootprint` immediately after teardown nulls
            // it, and the next session partitions against the dead session's design pose. The
            // top-of-frame check cannot cover this; only a second one can.
            if (!isDestroying) footprint?.let(onDesignFootprintChanged)
            android.opengl.Matrix.scaleM(overlayLocalScratch, 0, overlayScale, overlayScale, 1f)
            android.opengl.Matrix.multiplyMM(
                overlayComposedScratch, 0, overlayBaseScratch, 0, overlayLocalScratch, 0
            )
            // What is DRAWN eases towards that. The correction is eased relative to the unfused
            // backbone, so an ARCore world rebase carries straight through.
            val consensusStep = anchorOrchestrator.takeMembershipStep()
            val drawnModel: FloatArray = if (!anchorEstablished) {
                correctionEaser.reset()
                overlayComposedScratch
            } else {
                val rigid = com.hereliesaz.sphereslam.math.RigidMath
                val drawnCorrection = correctionEaser.update(
                    target = rigid.multiply(rigid.rigidInverse(backbone), anchorMatrix),
                    nowNs = frameStartNs,
                    snapKey = Triple(anchorGeneration, poseFusion.snapSeq, fusionEnabled),
                    lost = trackingInterrupted || anchorOrchestrator.isHolding,
                    backboneStep = consensusStep,
                )
                composeOverlayBase(rigid.multiply(backbone, drawnCorrection), overlayDrawnBaseScratch)
                android.opengl.Matrix.multiplyMM(
                    overlayDrawnScratch, 0, overlayDrawnBaseScratch, 0, overlayLocalScratch, 0
                )
                overlayDrawnScratch
            }

            // Build the 2D perspective content rotation matrix for X/Y, matching Compose's
            // graphicsLayer rotationX/Y. The quad stays flat on the wall; only the content
            // appearance tilts. Camera distance is fixed, from QUAD_HALF_EXTENT (see buildContentRotation).
            val contentRot = buildContentRotation(overlayRotationX, overlayRotationY)
            // The artwork stops at the artist's surface outline, when there is one.
            overlayRenderer.setClip(surfaceOutlineProvider?.invoke()?.toFloatArray(), overlayLocalScratch)
            overlayRenderer.setCurtain(CurtainMask.hiddenBoxPx(curtainEdge, curtainFraction, surfaceWidth, surfaceHeight))

            overlayRenderer.draw(viewMatrix, projMatrix, drawnModel,
                if (hasMeshData) meshVerticesBuffer else null,
                if (hasMeshData) meshWeightsBuffer else null,
                contentRot
            )
            // Camera and design are all that is on the framebuffer: the time-lapse is copied here.
            timelapseCapture.copy(surfaceWidth, surfaceHeight)
            // What the passes are looking for, over the design, through the same placement and warp.
            if (cvPreviewVisible && cvPreviewRenderer.hasTexture) {
                cvPreviewRenderer.setExtent(overlayRenderer.extentHalfW, overlayRenderer.extentHalfH)
                cvPreviewRenderer.draw(viewMatrix, projMatrix, drawnModel,
                    if (hasMeshData) meshVerticesBuffer else null,
                    if (hasMeshData) meshWeightsBuffer else null,
                    contentRot
                )
            }

            val showBorder = !anchorEstablished && !isCapturingDoodle && showAnchorBoundary
            if (showBorder) {
                overlayRenderer.drawAnchorBorder(viewMatrix, projMatrix, anchorMatrix)
            }

            // Diagnostic perception view ("what is the AR seeing"): drawn last so it sits on top
            // of the artwork overlay. Shows ALL active layers of perception, not just ARCore's:
            //  - current-frame ARCore feature points (yellow, via ArDebugRenderer)
            //  - tracked planes as metric grids (orientation-readable, not silhouettes)
            //  - whatever representation the SLAM engine is actually building right now:
            //    CLOUD_POINTS mode -> the accumulated point cloud; MURAL mode -> the native
            //    engine's own draw (voxel splats or surface mesh per muralMethod).
            // With no design drawn above, this is the camera alone. A no-op once already copied.
            timelapseCapture.copy(surfaceWidth, surfaceHeight)
            lastStep = "debugView"
            // Throttled perception: refresh the world-locked layers (coverage, scan grids, feature
            // points, plane grids, point cloud, voxel splats, mesh) into the FBO only when the pose
            // moved or the map grew, capped at the selected rate (floored to 30 fps under thermal /
            // battery / lag), then composite every frame. Camera + overlay + gestures stay full-rate.
            // FBO-unavailable fallback: draw straight to the screen every frame so perception is never
            // blank. Relocating coverage + scan grids here moves them from under the artwork overlay to
            // over it, which is invisible during scanning (no overlay placed yet).
            val layerMask = (if (showFeaturePoints) 1 else 0) or (if (showPlaneGrids) 2 else 0) or
                (if (showPoints) 4 else 0)
            if (!perceptionVisible(hideVisualization, isTracking, anchorEstablished, layerMask != 0)) {
                // Nothing to show (hidden, lost or anchored): the cached picture is of an older pose.
                havePerceptionCache = false
            } else if (perceptionFbo.ready && perceptionFbo.isSized()) {
                val nowMs = android.os.SystemClock.elapsedRealtime()
                val intervalMs = 1000f / effectivePerceptionFps()
                val due = nowMs - lastPerceptionRefreshMs >= intervalMs
                val moved = perceptionPoseChanged(viewMatrix)
                // The accumulated ARCore cloud, not slamManager.getSplatCount() — that has
                // returned a hardcoded 0 since the voxel/splat map was deleted, so `mapGrew` was
                // permanently false and new geometry never triggered a perception redraw on its own.
                val mappedPoints = pointCloudRenderer.accumulatedPointCount
                val mapGrew = mappedPoints != lastPerceptionPointCount
                // A plane mid-dissolve changes every frame with nothing else moving, so it has to
                // count as a reason to redraw. Otherwise holding the phone still — exactly when the
                // artist is watching the surfaces settle — would freeze the dissolve part-way.
                val dissolving = nowMs < planeRenderer.dissolveCompletesAtMs
                // `moved` is deliberately NOT rate-limited. The cache holds world-anchored
                // geometry and PerceptionFbo.composite() pastes it over the live camera on a fixed
                // full-screen quad with no reprojection — so between refreshes the overlay is
                // rendered from an older camera pose than the image beneath it, and every degree the
                // phone turns in that window shows up as the grids and points sliding across the
                // wall. Rate-limiting a still scene is free; rate-limiting a moving one is the
                // artifact. Redraw whenever the pose moved, and keep the interval for the reasons
                // that are not pose-dependent.
                val refresh = !havePerceptionCache || layerMask != lastPerceptionLayerMask || moved ||
                    (due && (mapGrew || dissolving))
                if (refresh) {
                    val t0 = android.os.SystemClock.elapsedRealtime()
                    perceptionFbo.bindForRender()
                    drawPerceptionLayers(frame, activeSession, camera, viewMatrix, projMatrix, voxelRevealMaskActive, isTracking)
                    perceptionFbo.unbind(surfaceWidth, surfaceHeight)
                    System.arraycopy(viewMatrix, 0, lastPerceptionView, 0, 16)
                    lastPerceptionRefreshMs = nowMs
                    lastPerceptionPointCount = mappedPoints
                    havePerceptionCache = true
                    lastPerceptionLayerMask = layerMask
                    val dt = (android.os.SystemClock.elapsedRealtime() - t0).toFloat()
                    perceptionRefreshAvgMs = perceptionRefreshAvgMs * 0.9f + dt * 0.1f
                }
                // During voxel scanning, composite the perception layers as a dark reveal mask: the
                // mapped (voxel-covered) world shows through bright and full-colour, the rest dims.
                perceptionFbo.composite(reveal = voxelRevealMaskActive, dim = 0.85f)
            } else {
                drawPerceptionLayers(frame, activeSession, camera, viewMatrix, projMatrix, voxelRevealMaskActive, isTracking)
            }

            lastStep = "export"
            if (exportThisFrame) {
                exportRequested = false
                try {
                    // Read the composited GL framebuffer instead of the raw camera image. This MUST
                    // run after every draw call that touches the default framebuffer this frame —
                    // background camera texture (backgroundRenderer.draw, above), the wall-anchored
                    // overlay quad with its true perspective/lean (overlayRenderer.draw, above), and
                    // the perception layers (drawPerceptionLayers / perceptionFbo.composite, just
                    // above) — so the readback matches exactly what the user sees on-screen minus the
                    // Compose UI overlays (rail, settings, reticle chips, distance labels) — those
                    // live in a separate Compose window that never touches this framebuffer, so they
                    // naturally aren't captured. hideVisualization is latched true (by
                    // ArViewModel.requestExport, before exportRequested) before this frame's
                    // perception-layer gates are checked above, so the perception overlays are never
                    // drawn into an export in the first place — nothing to skip here. Camera-sensor
                    // rotation is baked in by ARCore's camera-texture draw (background renderer
                    // applies the display transform), so no post-rotate is needed here — unlike the
                    // raw-image path that had to correct sensor orientation.
                    // Snapshot the callback so a concurrent clear doesn't strand the readback
                    // in a bitmap nobody owns. Also short-circuits the whole allocate/draw block
                    // if nothing is listening — treat requestExport being unset here as a spurious
                    // flag flip rather than doing work for nothing.
                    val callback = onExportCaptured
                    val w = surfaceWidth
                    val h = surfaceHeight
                    if (callback != null && w > 0 && h > 0) {
                        val buf = ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.nativeOrder())
                        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
                        buf.rewind()
                        val flipped = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        // GL origin is bottom-left; Bitmap is top-left. Wrap the readback in an
                        // upside-down source Bitmap, then draw it into `flipped` with a vertical
                        // scale of -1 so the final Bitmap has natural (top-left) orientation.
                        val source = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        source.copyPixelsFromBuffer(buf)
                        val canvas = android.graphics.Canvas(flipped)
                        val matrix = android.graphics.Matrix().apply { postScale(1f, -1f, w / 2f, h / 2f) }
                        canvas.drawBitmap(source, matrix, null)
                        source.recycle()

                        callback(flipped)
                        onExportCaptured = null
                    }
                } catch (e: Exception) {
                    Timber.e(e, "Failed to capture export frame")
                }
            }

            lastStep = "stream"
            val streamSinkNow = streamSink
            if (streamSinkNow != null && !exportThisFrame) {
                val nowMs = android.os.SystemClock.elapsedRealtime()
                val w = surfaceWidth
                val h = surfaceHeight
                // While the receiver is still encoding the last frame this one would be dropped: skip
                // the readback entirely (and leave the clock alone, so the next free tick reads at once).
                if (nowMs - lastStreamMs >= STREAM_INTERVAL_MS && w > 0 && h > 0 && !streamBusy()) {
                    lastStreamMs = nowMs
                    try {
                        streamReadback.read(w, h, streamMaxEdgePx)?.let(streamSinkNow)
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to capture stream frame")
                    }
                }
            }

            // A stall reported at "frameDone" means onDrawFrame COMPLETED and the GL thread never
            // came back for the next frame — wedge is in eglSwapBuffers / the GLThread scheduler /
            // a pause request, not in this frame body.
            lastStep = "frameDone"
        }
    }

    /**
     * ARDIAG: once a second while an anchor is established (and straight after each new anchor), logs how
     * the overlay's drawing axes sit against the camera. Diagnostic only.
     *
     *  - `det`: sign of the axes' determinant. Negative means a REFLECTION is in the basis (a mirror), which
     *    no rotation can produce.
     *  - `xRight`, `yUp`, `zToCam`: cosines of the overlay's +X with camera-right, +Y with camera-up and
     *    +Z with the direction to the camera. The AR drag handler assumes xRight is positive (it passes the
     *    finger's x straight through as local +X), and the renderer assumes zToCam is positive.
     *  - `nToCam`: the same for the stored wall normal.
     */
    private fun logOverlayBasisDiag(base: FloatArray, view: FloatArray) {
        if (!anchorEstablished) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastOverlayDiagMs < 1000L) return
        lastOverlayDiagMs = now
        fun len(x: Float, y: Float, z: Float) = Math.sqrt((x * x + y * y + z * z).toDouble()).toFloat().coerceAtLeast(1e-6f)
        val xx = base[0]; val xy = base[1]; val xz = base[2]
        val yx = base[4]; val yy = base[5]; val yz = base[6]
        val zx = base[8]; val zy = base[9]; val zz = base[10]
        val det = xx * (yy * zz - yz * zy) - xy * (yx * zz - yz * zx) + xz * (yx * zy - yy * zx)
        // View matrix is column-major: camera right/up/back in world are its rows.
        val rx = view[0]; val ry = view[4]; val rz = view[8]
        val ux = view[1]; val uy = view[5]; val uz = view[9]
        // Camera position = -Rᵀ·t.
        val cx = -(view[0] * view[12] + view[1] * view[13] + view[2] * view[14])
        val cy = -(view[4] * view[12] + view[5] * view[13] + view[6] * view[14])
        val cz = -(view[8] * view[12] + view[9] * view[13] + view[10] * view[14])
        val tx = cx - base[12]; val ty = cy - base[13]; val tz = cz - base[14]
        val tl = len(tx, ty, tz)
        val xl = len(xx, xy, xz); val yl = len(yx, yy, yz); val zl = len(zx, zy, zz)
        val xRight = (xx * rx + xy * ry + xz * rz) / xl
        val yUp = (yx * ux + yy * uy + yz * uz) / yl
        val zToCam = (zx * tx + zy * ty + zz * tz) / (zl * tl)
        val n = anchorSurfaceNormal
        val nToCam = (n[0] * tx + n[1] * ty + n[2] * tz) / tl
        Timber.i(
            "ARDIAG overlayBasis path=%s det=%.2f xRight=%.2f yUp=%.2f zToCam=%.2f nToCam=%.2f corrApplied=%b corrPending=%b",
            anchorPathTag, det / (xl * yl * zl), xRight, yUp, zToCam, nToCam,
            overlayRotationCorrectionApplied, overlayRotationCorrectionPending,
        )
    }

    /**
     * True when [anchorPose] (a column-major world anchor pose, +Y = the wall normal) is a wall of
     * the wrong orientation for the saved target: see [WallOrientationCheck]. False when nothing can
     * be compared (no saved normal, or an anchor whose +Y is not a usable normal).
     */
    private fun wallOrientationRejects(
        frame: com.google.ar.core.Frame,
        anchorPose: FloatArray,
        turnVeto: com.hereliesaz.graffitixr.feature.ar.TurnVetoOverride? = null,
    ): Boolean {
        val saved = slamManager.getWallNormalEnu() ?: return false
        val cam = frame.camera.pose
        val toCam = floatArrayOf(cam.tx() - anchorPose[12], cam.ty() - anchorPose[13], cam.tz() - anchorPose[14])
        val toCamLen = Math.sqrt((toCam[0] * toCam[0] + toCam[1] * toCam[1] + toCam[2] * toCam[2]).toDouble()).toFloat()
        val normal = floatArrayOf(anchorPose[4], anchorPose[5], anchorPose[6])
        // A legacy fallback anchor has identity rotation, so its +Y is not a wall normal.
        if (!(toCamLen > 1e-4f) ||
            kotlin.math.abs((normal[0] * toCam[0] + normal[1] * toCam[1] + normal[2] * toCam[2]) / toCamLen) <= 0.5f
        ) return false
        var worldFromEarth: FloatArray? = null
        val att = relocAttitude?.invoke()
            ?.takeIf { it.ageNs(android.os.SystemClock.elapsedRealtimeNanos()) <= com.hereliesaz.graffitixr.feature.ar.RelocAttitude.MAX_AGE_NS }
        // A magnetometer that says it is unreliable gets no say on the turn; gravity still judges tilt.
        val headingTrusted = com.hereliesaz.graffitixr.feature.ar.DoodleSearchHintMath
            .isHeadingTrusted(attitudeSampler?.invoke()?.magneticAccuracy ?: -1)
        if (att != null && headingTrusted) {
            val earthFromCv = com.hereliesaz.graffitixr.feature.ar.RelocAttitude.earthFromCvCamera(
                att.quaternion,
                com.hereliesaz.sphereslam.attitude.DeviceCameraRotation.cameraFromDeviceForDisplayFrame(displayRotationHelper.getRotation() * 90),
            )
            val m = FloatArray(16)
            cam.toMatrix(m, 0)
            val glRot = FloatArray(9) { i -> m[(i % 3) * 4 + i / 3] } // row-major 3x3 of the column-major 4x4
            worldFromEarth = com.hereliesaz.graffitixr.feature.ar.WallOrientationCheck.worldFromEarth(glRot, earthFromCv)
        }
        val verdict = com.hereliesaz.graffitixr.feature.ar.WallOrientationCheck.check(saved, normal, worldFromEarth)
        val turnMismatch = verdict == com.hereliesaz.graffitixr.feature.ar.WallOrientationCheck.Verdict.TURN_MISMATCH
        if (turnMismatch && turnVeto?.overrules(anchorPose) == true) return false
        val rejected = verdict == com.hereliesaz.graffitixr.feature.ar.WallOrientationCheck.Verdict.TILT_MISMATCH ||
            turnMismatch
        if (rejected) Timber.w("ARDIAG return-visit anchor refused: wall orientation $verdict")
        return rejected
    }

    /** A pose at the plane point `[0..2]` whose local +Y is the plane normal `[3..5]` (a plane pose's convention). */
    private fun poseOnPlane(plane: FloatArray): com.google.ar.core.Pose? {
        val nx = plane[3]; val ny = plane[4]; val nz = plane[5]
        val len = Math.sqrt((nx * nx + ny * ny + nz * nz).toDouble()).toFloat()
        if (!(len > 1e-4f) || !len.isFinite()) return null
        val ux = nx / len; val uy = ny / len; val uz = nz / len
        // Shortest rotation taking +Y to the normal: axis = Y x n, w = 1 + Y.n.
        val w = 1f + uy
        val q = if (w < 1e-4f) floatArrayOf(1f, 0f, 0f, 0f) // normal is -Y: half-turn about X
        else {
            val qx = uz; val qz = -ux // Y x n = (uz, 0, -ux)
            val ql = Math.sqrt((qx * qx + qz * qz + w * w).toDouble()).toFloat()
            floatArrayOf(qx / ql, 0f, qz / ql, w / ql)
        }
        return com.google.ar.core.Pose(floatArrayOf(plane[0], plane[1], plane[2]), q)
    }

    /**
     * The overlay's base frame for an anchor pose: its position, with [overlayRotationCorrection] on
     * its rotation when there is a surface normal.
     */
    private fun composeOverlayBase(anchor: FloatArray, out: FloatArray) {
        System.arraycopy(anchor, 0, out, 0, 16)
        if (anchorSurfaceNormal[0] == 0f && anchorSurfaceNormal[1] == 0f && anchorSurfaceNormal[2] == 0f) return
        System.arraycopy(anchor, 0, overlayRotScratch, 0, 16)
        overlayRotScratch[12] = 0f; overlayRotScratch[13] = 0f; overlayRotScratch[14] = 0f
        android.opengl.Matrix.multiplyMM(overlayRotScratch2, 0, overlayRotationCorrection, 0, overlayRotScratch, 0)
        out[0] = overlayRotScratch2[0]; out[1] = overlayRotScratch2[1]; out[2] = overlayRotScratch2[2]
        out[4] = overlayRotScratch2[4]; out[5] = overlayRotScratch2[5]; out[6] = overlayRotScratch2[6]
        out[8] = overlayRotScratch2[8]; out[9] = overlayRotScratch2[9]; out[10] = overlayRotScratch2[10]
        // Translation stays the live anchor position (cols 12-14 copied above).
    }

    fun setPrimaryAnchor(anchor: com.google.ar.core.Anchor) {
        anchorOrchestrator.setInitialAnchor(anchor)
    }

    /**
     * Confirms a reloc-restored anchor's surface: a screen-centre hit on a tracked plane (a wall, or a
     * table under a canvas) whose normal matches [anchorSurfaceNormal] and which passes within a few
     * cm of the anchor. Only then is [anchorNormalIsWall] set, so Measure works on a real surface.
     */
    private fun confirmRelocWallFromPlaneHit(frame: Frame, anchorMatrix: FloatArray) {
        val n = anchorSurfaceNormal
        if (n[0] == 0f && n[1] == 0f && n[2] == 0f) return
        val hits = try {
            frame.hitTest(0.5f * surfaceWidth.toFloat(), 0.5f * surfaceHeight.toFloat())
        } catch (_: Exception) { return }
        for (h in hits) {
            val plane = h.trackable as? com.google.ar.core.Plane ?: continue
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            if (!plane.isPoseInPolygon(h.hitPose)) continue
            val axis = FloatArray(3)
            h.hitPose.getTransformedAxis(1, 1f, axis, 0)
            val dot = axis[0] * n[0] + axis[1] * n[1] + axis[2] * n[2]
            if (kotlin.math.abs(dot) < 0.9f) continue
            // Anchor's offset from the hit plane, along the plane normal.
            val off = (anchorMatrix[12] - h.hitPose.tx()) * axis[0] +
                (anchorMatrix[13] - h.hitPose.ty()) * axis[1] +
                (anchorMatrix[14] - h.hitPose.tz()) * axis[2]
            if (kotlin.math.abs(off) > 0.1f) continue
            anchorNormalIsWall = true
            relocWallUnconfirmed = false
            return
        }
    }

    /**
     * Continuously refines the overlay anchor by finding the best VERTICAL ARCore plane
     * in the camera's forward direction and updating the SLAM anchor transform to match it.
     * Called at ~1 Hz from onDrawFrame to keep the overlay flush with the wall as ARCore
     * refines its plane estimates over time.
     */
    private fun refineAnchorFromBestPlane(
        session: Session,
        viewMatrix: FloatArray
    ) {
        // Extract camera world position and forward vector from the view matrix
        val cameraMat = FloatArray(16)
        android.opengl.Matrix.invertM(cameraMat, 0, viewMatrix, 0)
        val camX = cameraMat[12]; val camY = cameraMat[13]; val camZ = cameraMat[14]
        val fwdX = -cameraMat[8]; val fwdY = -cameraMat[9]; val fwdZ = -cameraMat[10]

        // Find the plane most directly ahead of the camera (unbiased search)
        val planes = session.getAllTrackables(com.google.ar.core.Plane::class.java)
        var bestPlane: com.google.ar.core.Plane? = null
        var bestDot = 0f
        var bestArea = 0f

        for (plane in planes) {
            if (plane.trackingState != TrackingState.TRACKING) continue
            // A subsumed plane is a stale fragment ARCore has already merged into a larger one. It
            // keeps its own centerPose, so leaving it in the search let the anchor snap onto a
            // leftover shard of the wall and jump between shards as the artist moved.
            if (plane.subsumedBy != null) continue

            val pose = plane.centerPose
            val dx = pose.tx() - camX
            val dy = pose.ty() - camY
            val dz = pose.tz() - camZ
            val len = kotlin.math.sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()
            if (len < 0.3f || len > 15f) continue

            val dot = (dx * fwdX + dy * fwdY + dz * fwdZ) / len
            if (dot < PLANE_PICK_MIN_DOT) continue
            val area = plane.extentX * plane.extentZ
            // Within a tie band of "most directly ahead", prefer the LARGER plane. ARCore leaves
            // co-planar fragments of one wall un-subsumed, and they all point roughly the same way,
            // so a raw argmax on the dot product picked whichever shard happened to be centred
            // nearest the view axis — the anchor then hopped between fragments of the same surface
            // from frame to frame, which reads as the overlay refusing to settle.
            val better = when {
                bestPlane == null -> true
                dot > bestDot + PLANE_PICK_DOT_TIE -> true   // clearly more centred
                dot < bestDot - PLANE_PICK_DOT_TIE -> false  // clearly less centred
                else -> area > bestArea                      // as centred as each other → bigger wins
            }
            if (better) {
                // max(), so the tie band stays anchored to the best centring seen rather than
                // sliding every time a larger-but-less-centred plane wins.
                bestDot = kotlin.math.max(bestDot, dot)
                bestArea = area
                bestPlane = plane
            }
        }

        val plane = bestPlane ?: return

        val planeMatrix = FloatArray(16)
        plane.centerPose.toMatrix(planeMatrix, 0)
        val nx = planeMatrix[4]; val ny = planeMatrix[5]; val nz = planeMatrix[6]  // plane normal (Y col)

        // Ray–plane intersection: where does the camera's forward ray hit this plane?
        val nDotD = nx * fwdX + ny * fwdY + nz * fwdZ
        if (kotlin.math.abs(nDotD) < 0.0001f) return   // Ray parallel to plane
        val t = ((planeMatrix[12] - camX) * nx +
                 (planeMatrix[13] - camY) * ny +
                 (planeMatrix[14] - camZ) * nz) / nDotD
        if (t < 0.1f) return   // Intersection behind camera

        val hitX = camX + fwdX * t
        val hitY = camY + fwdY * t
        val hitZ = camZ + fwdZ * t

        // Build an orthonormal anchor frame: Z = plane normal, X = horizontal, Y = up
        val zx = nx; val zy = ny; val zz = nz
        var refX = 0f; var refY = 1f; var refZ = 0f
        if (kotlin.math.abs(zy) > 0.9f) { refX = 1f; refY = 0f; refZ = 0f }
        
        var xx = refY * zz - refZ * zy
        var xy = refZ * zx - refX * zz
        var xz = refX * zy - refY * zx
        val xLen = kotlin.math.sqrt((xx * xx + xy * xy + xz * xz).toDouble()).toFloat()
        if (xLen < 0.0001f) return   // Degenerate
        xx /= xLen; xy /= xLen; xz /= xLen
        val yx = zy * xz - zz * xy   // Y = Z × X
        val yy = zz * xx - zx * xz
        val yz = zx * xy - zy * xx

        val anchorMat = FloatArray(16)
        android.opengl.Matrix.setIdentityM(anchorMat, 0)
        anchorMat[0] = xx;   anchorMat[1] = xy;   anchorMat[2] = xz
        anchorMat[4] = yx;   anchorMat[5] = yy;   anchorMat[6] = yz
        anchorMat[8] = zx;   anchorMat[9] = zy;   anchorMat[10] = zz
        anchorMat[12] = hitX; anchorMat[13] = hitY; anchorMat[14] = hitZ

        slamManager.updateAnchorTransform(anchorMat)
    }

    /**
     * Deletes all GL objects owned by the sub-renderers. MUST be invoked on the GL
     * thread (e.g. via `GLSurfaceView.queueEvent`) while the EGL context is still
     * alive — never directly from [destroy], which runs off the GL thread.
     */
    fun releaseGlResources() {
        backgroundRenderer.release()
        overlayRenderer.release()
        cvPreviewRenderer.release()
        // Drop the reference only. This runs from queueEvent concurrently with [destroy] and the
        // owner's Session.close on other threads, with no sessionLock held: a native Anchor.detach
        // here could race either one. As [destroy] documents for the page anchor, an unserialized
        // best-effort detach is worse than leaving the anchor to Session.close.
        cloudAnchor = null
        pointCloudRenderer.release()
        planeRenderer.release()
        arDebugRenderer.release()
        perceptionFbo.release()
        streamReadback.release()
        timelapseCapture.release()
    }

    /**
     * The tripod stream's readback, GL thread only: the bound framebuffer ([w] × [h]) is blitted into
     * a small FBO (long side at most maxEdge, linear filtering, flipped so the bitmap comes out
     * top-left first) and only that is read back, into a buffer and bitmap kept across ticks. Where
     * the blit is refused (a multisampled surface cannot be resolved into a different size) it falls
     * back to a full-size readback, still into reused buffers, scaled on the CPU.
     */
    private class StreamReadback {
        private var fbo = 0
        private var rbo = 0
        private var fboW = 0
        private var fboH = 0
        private var buffer: ByteBuffer? = null
        private var bitmap: Bitmap? = null
        private var blitUnsupported = false

        fun read(w: Int, h: Int, maxEdge: Int): Bitmap? {
            val k = minOf(1f, maxEdge.coerceAtLeast(1).toFloat() / maxOf(w, h))
            val dw = (w * k).toInt().coerceAtLeast(1)
            val dh = (h * k).toInt().coerceAtLeast(1)
            if (!blitUnsupported) {
                val out = blitAndRead(w, h, dw, dh)
                if (out != null) return out
                blitUnsupported = true
                Timber.w("Tripod stream: framebuffer blit refused; falling back to full-size readback")
            }
            return fullRead(w, h, dw, dh)
        }

        private fun blitAndRead(w: Int, h: Int, dw: Int, dh: Int): Bitmap? {
            val prev = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, prev, 0)
            if (fbo == 0 || fboW != dw || fboH != dh) allocate(dw, dh)
            while (GLES30.glGetError() != GLES30.GL_NO_ERROR) { /* clear stale errors */ }
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, prev[0])
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fbo)
            // Destination rows swapped: GL's bottom-left origin lands as the bitmap's top-left.
            GLES30.glBlitFramebuffer(0, 0, w, h, 0, dh, dw, 0, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_LINEAR)
            val ok = GLES30.glGetError() == GLES30.GL_NO_ERROR
            var out: Bitmap? = null
            if (ok) {
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fbo)
                out = readInto(dw, dh)
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, prev[0])
            return out
        }

        private fun fullRead(w: Int, h: Int, dw: Int, dh: Int): Bitmap {
            val full = readInto(w, h, keep = false)
            val target = bitmapOf(dw, dh)
            val canvas = android.graphics.Canvas(target)
            val m = android.graphics.Matrix().apply { postScale(dw.toFloat() / w, -dh.toFloat() / h); postTranslate(0f, dh.toFloat()) }
            canvas.drawBitmap(full, m, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            full.recycle()
            return target
        }

        /** glReadPixels of the bound read framebuffer's [w] × [h] into the reused buffer, then a bitmap. */
        private fun readInto(w: Int, h: Int, keep: Boolean = true): Bitmap {
            val bytes = w * h * 4
            val buf = buffer?.takeIf { it.capacity() >= bytes }
                ?: ByteBuffer.allocateDirect(bytes).order(java.nio.ByteOrder.nativeOrder()).also { buffer = it }
            buf.clear()
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
            val bmp = if (keep) bitmapOf(w, h) else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buf)
            return bmp
        }

        private fun bitmapOf(w: Int, h: Int): Bitmap =
            bitmap?.takeIf { !it.isRecycled && it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap?.recycle(); bitmap = it }

        private fun allocate(w: Int, h: Int) {
            releaseGl()
            val ids = IntArray(1)
            GLES30.glGenFramebuffers(1, ids, 0); fbo = ids[0]
            GLES30.glGenRenderbuffers(1, ids, 0); rbo = ids[0]
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rbo)
            GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, w, h)
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, 0)
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fbo)
            GLES30.glFramebufferRenderbuffer(GLES30.GL_DRAW_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rbo)
            fboW = w; fboH = h
        }

        private fun releaseGl() {
            if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            if (rbo != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(rbo), 0)
            fbo = 0; rbo = 0; fboW = 0; fboH = 0
        }

        /** GL thread (releaseGlResources). The bitmap is dropped, not recycled: a receiver may still hold it. */
        fun release() {
            releaseGl()
            buffer = null
            bitmap = null
            blitUnsupported = false
        }
    }

    /**
     * Detach the session with a bounded wait for the GL thread to leave the frame body.
     * Returns true when [sessionLock] was acquired within [timeoutMs] — i.e. the GL thread is
     * provably outside [onDrawFrame] and (with the session nulled) cannot touch ARCore again.
     * Returns false when the GL thread stayed wedged inside the frame (e.g. blocked in
     * session.update() on a camera that never feeds); in that case [session] is left untouched and
     * ownership stays with the renderer.
     * A timeout means ownership was not transferred; callers must not touch the ARCore Session until
     * a later successful handoff. Safe from any thread; never blocks longer than [timeoutMs].
     * Does NOT set [isDestroying]: callers that are tearing down
     * set it themselves, while live-reconfigure callers re-attach via [attachSession] afterwards.
     */
    fun detachSessionBounded(timeoutMs: Long): Boolean {
        val locked = try {
            sessionLock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            // Catching InterruptedException clears the thread's interrupt flag (JVM semantics) — if
            // that flag is not restored here, [deferArSessionCloseUntilRendererHandoff]'s own
            // `while (!Thread.currentThread().isInterrupted)` retry loop can never observe the
            // interrupt that was meant to stop it, and spins forever regardless of who calls
            // Thread.interrupt() on it.
            Thread.currentThread().interrupt()
            false
        }
        if (!locked) return false
        try {
            session = null
        } finally {
            sessionLock.unlock()
        }
        return true
    }

    /**
     * Runs ARCore [Session] calls that must originate off the GL thread (Session.resume()/pause() are
     * lifecycle calls the ViewModel drives; recording start/stop are a debug/eval-only control on a
     * Compose onClick) while holding [sessionLock] — the same lock [onDrawFrame] holds for the whole
     * frame body. Session.resume()/pause() were previously called directly from the ViewModel's own
     * coroutine with no synchronization against the GL thread — which is inside onDrawFrame calling
     * session.update() and other Session methods under sessionLock concurrently — the exact class of
     * race that produced a native SIGSEGV on ARCore's MTC_vio thread elsewhere in this app (see
     * [updateFlashlight]'s doc). Unlike [updateFlashlight]/[updateAutoFocus] (which defer to a flag
     * consumed at the top of the NEXT frame), this cannot wait for "the next frame": the host can stop
     * feeding [onDrawFrame] (e.g. the GLSurfaceView's render thread paused) around the very lifecycle
     * event that triggers a resume/pause, so a flag would sit unconsumed. Instead this takes
     * [sessionLock] directly with the same bounded tryLock [detachSessionBounded] uses, so [block]
     * still cannot run concurrently with a frame in progress, but a wedged GL thread (blocked inside a
     * native call in session.update()) cannot hang the caller forever either.
     *
     * Returns null — without invoking [block] — when there is no live session or the lock could not be
     * acquired within [timeoutMs]; otherwise returns [block]'s result.
     */
    fun <T> withLockedSession(timeoutMs: Long = 1500L, block: (Session) -> T): T? {
        val locked = try {
            sessionLock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            // Restore the flag the catch cleared, as [detachSessionBounded] does.
            Thread.currentThread().interrupt()
            false
        }
        if (!locked) return null
        try {
            val s = session ?: return null
            return block(s)
        } finally {
            sessionLock.unlock()
        }
    }

    /**
     * Binds the camera texture to [target] once this renderer holds it and the GL surface exists,
     * waiting up to [timeoutMs]. The shared camera needs the texture before it is opened. Never call
     * on the main or GL thread.
     */
    fun awaitCameraTexture(target: Session, timeoutMs: Long): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val bound = sessionLock.withLock {
                (isSurfaceCreated && session === target).also {
                    if (it) target.setCameraTextureName(backgroundRenderer.textureId)
                }
            }
            if (bound) return true
            if (android.os.SystemClock.elapsedRealtime() >= deadline) return false
            Thread.sleep(50)
        }
    }

    /**
     * Resume the ARCore session, serialized against [onDrawFrame] with the same bounded-lock
     * discipline as [withLockedSession] (see its doc for why this can't use the
     * flag-consumed-in-onDrawFrame pattern [updateFlashlight] uses). Implemented separately from
     * [withLockedSession] rather than in terms of it so a lock timeout is distinguishable from "no
     * session" in the result — callers care about that distinction here, but not for recording start/
     * stop, which is the only other [withLockedSession] caller.
     */
    fun requestResume(timeoutMs: Long = 1500L): SessionLifecycleOutcome {
        val locked = try {
            sessionLock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            // Restore the flag the catch cleared, as [detachSessionBounded] does.
            Thread.currentThread().interrupt()
            false
        }
        if (!locked) return SessionLifecycleOutcome.LockTimeout
        try {
            val s = session ?: return SessionLifecycleOutcome.NoSession
            s.resume()
            resumeStallWatchdog()
            // The phone may have moved anywhere while paused (pocket, screen off). ARCore does not
            // always report a non-tracking frame first, so arm the cold snap here as well.
            resumedSinceLastFrame = true
            return SessionLifecycleOutcome.Applied
        } catch (e: Exception) {
            return SessionLifecycleOutcome.Failed(e)
        } finally {
            sessionLock.unlock()
        }
    }

    /**
     * Pause the ARCore session, serialized against [onDrawFrame] with the same bounded-lock
     * discipline as [withLockedSession]. See [requestResume]'s doc for why this is not simply
     * implemented in terms of [withLockedSession].
     */
    fun requestPause(timeoutMs: Long = 1500L): SessionLifecycleOutcome {
        // Before the lock: a GL thread already going quiet for the pause must not be reported as stalled.
        pauseStallWatchdog()
        val locked = try {
            sessionLock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            // Restore the flag the catch cleared, as [detachSessionBounded] does.
            Thread.currentThread().interrupt()
            false
        }
        if (!locked) {
            resumeStallWatchdog() // not paused: a GL thread stuck on the lock still needs watching
            return SessionLifecycleOutcome.LockTimeout
        }
        try {
            val s = session ?: return SessionLifecycleOutcome.NoSession
            s.pause()
            return SessionLifecycleOutcome.Applied
        } catch (e: Exception) {
            resumeStallWatchdog()
            return SessionLifecycleOutcome.Failed(e)
        } finally {
            sessionLock.unlock()
        }
    }

    /**
     * Non-GL teardown: stops the render loop, cancels the background coroutine
     * scope (previously never cancelled — a coroutine leak), detaches the session,
     * and drops retained references. Safe to call from any thread — including the
     * main thread while the GL thread is wedged inside [onDrawFrame]: the session
     * detach uses a bounded tryLock instead of an unconditional withLock, because
     * the GL thread holds [sessionLock] for the whole frame and can block forever
     * inside session.update() / a native SLAM call when the camera never feeds.
     * An unconditional withLock here hard-froze the entire app on AR exit. GL
     * objects are freed separately via [releaseGlResources] on the GL thread.
     */
    fun destroy() {
        isDestroying = true
        watchdog?.interrupt()
        watchdog = null
        // attachSession registered a DisplayListener (displayRotationHelper.onResume); only a later
        // attachSession(null) unregistered it, which teardown does not always reach. Unregister here
        // so a destroyed renderer is not kept alive by the DisplayManager. Idempotent.
        displayRotationHelper.onPause()
        backgroundScope.cancel("Renderer detached and destroyed.")
        anticipation.close()
        sphereSlamTracker.close()
        // Bounded acquisition only. If the GL thread is wedged mid-frame holding the lock, null the
        // @Volatile session and drop Java references without making ANY off-lock ARCore native calls.
        // isDestroying stops future frames; the ViewModel/session owner performs the eventual session
        // close after renderer handoff. Unsafe best-effort Anchor.detach is worse than leaving cleanup
        // to Session.close on this timeout path.
        val locked = try {
            sessionLock.tryLock(500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        try {
            session = null
            if (locked) {
                // Hybrid state (pose history, references) is what an in-flight frame reads and
                // writes on the GL thread, so it is cleared only while holding the frame lock.
                // Unlocked, it is left to the GC: isDestroying stops every later frame from using it.
                resetHybridReference(detachPageAnchor = false)
                detachHybridPageAnchorLocked()
                // clear() also calls Anchor.detach(), so it belongs under exactly the same lock.
                anchorOrchestrator.clear()
            } else {
                // Do not retain an ARCore Anchor from a renderer that is now dead. Deliberately no
                // native detach here because serialization could not be proven.
                hybridPageAnchor = null
            }
        } finally {
            if (locked) sessionLock.unlock()
        }
        failPendingHitTests()
        pendingOverlayBitmap = null
        pendingCvPreview = null
        latestFrame.set(null)
        latestFrameTimestampNs = 0L
    }

    private companion object {
        /** Frames between re-sends of the saved outline to the native map mask (~2 s at 60 fps). */
        const val OUTLINE_MASK_PERIOD = 120

        // Tripod stream cadence: ~5 frames a second is smooth enough to aim a brush by and cheap to read back.
        const val STREAM_INTERVAL_MS = 200L

        // KPM is a relocalization sidecar, not the primary frame-to-frame tracker. 10 Hz at a
        // typical 60-fps render cadence is enough for wall reacquisition while ARCore stays full-rate.
        const val SPHERESLAM_FEED_DIVISOR = 6

        // PnP inlier floor for the doodle swap — self-grow itself trusts a relock at >= 20 inliers
        // (MobileGS), so the same bar means "relocalization has confidently latched onto the marks".
        const val DOODLE_MIN_RELOC_INLIERS = 20

        // Multiplier for the overlay half-extent to derive the camera distance used in the
        // 2D perspective content rotation (matching Compose's graphicsLayer rotationX/Y).
        // Higher values → subtler perspective; lower → more dramatic. 3.0 gives a moderate
        // effect visible at 20-30° and dramatic at 45°+.
        const val CONTENT_PERSPECTIVE_FACTOR = 3.0f

        // Anchor plane pick: minimum cos(angle) between the camera forward axis and the direction to
        // a plane's centre for that plane to be considered "ahead" at all (the previous inline 0.4f).
        const val PLANE_PICK_MIN_DOT = 0.4f
        // Planes whose centring differs by less than this count as equally centred, and the larger
        // one wins — so the anchor settles on the whole wall instead of the nearest-centred fragment.
        const val PLANE_PICK_DOT_TIE = 0.05f

        // Bound on how many frames [overlayRotationCorrectionPending] is retried while its candidate
        // fails validation (anchor not yet TRACKING, or a degenerate up-vector fallback), before the
        // invalid candidate is discarded and the existing live correction is kept. At a typical
        // 30-60fps this is well under a second — long enough for a freshly-created anchor to reach
        // TRACKING, short enough that a persistently non-tracking anchor doesn't leave the artwork's
        // orientation undecided for the rest of the session.
        const val MAX_OVERLAY_CORRECTION_RETRY_FRAMES = 15

        const val PERCEPTION_FULL_FPS = 60
        const val PERCEPTION_FLOOR_FPS = 30
        // Rolling-average perception-refresh cost (ms) above which the lag trigger floors the rate.
        const val PERCEPTION_LAG_MS = 16f
        // Per-element view-matrix delta below which the pose is treated as unchanged (skip the
        // offscreen perception-FBO redraw and reuse the cached composite). Was 1e-4f — an order of
        // magnitude BELOW IDLE_POSE_EPSILON's calibrated handheld-jitter noise floor (~0.09°/1.5mm,
        // see its doc below), so ordinary hand tremor while holding the phone "still" already exceeded
        // it most frames: perceptionPoseChanged() returned true almost every frame even with no real
        // motion, and the cache this epsilon exists to enable was never actually used handheld. Set
        // equal to IDLE_POSE_EPSILON — the same calibrated noise floor already trusted elsewhere in
        // this file — rather than a new independently-chosen value, and deliberately not looser than
        // that: plane-grid/point-cloud perception layers should redraw at least as eagerly as heavy
        // SLAM/VIO work re-arms from idle, so genuine motion (which moves the view matrix far more
        // than a jitter-scale delta) still triggers an immediate redraw.
        const val PERCEPTION_POSE_EPSILON = 1.5e-3f

        // --- Adaptive idle gating ---
        // Per-element view-matrix delta below which the phone is treated as "still" for idle —
        // calibrated to sit above handheld micro-jitter so it doesn't count as motion (≈0.09° / 1.5mm).
        // PERCEPTION_POSE_EPSILON above is intentionally set to this same value.
        const val IDLE_POSE_EPSILON = 1.5e-3f
        // Continuous no-motion + no-interaction time before entering idle (slow to sleep).
        const val IDLE_ENTER_DEBOUNCE_MS = 700L
        // After resuming from idle, hold full rate this long so a single threshold-straddling jitter
        // frame can't immediately re-sleep (instant to wake, brief hold).
        const val RESUME_HOLD_MS = 500L
    }
}

/**
 * Angular velocity (rad/s) from two unit rotation quaternions [x,y,z,w] sampled [dt] apart:
 * the relative rotation q_rel = q_cur * conj(q_prev), converted to an axis-angle vector divided
 * by dt. Returns a zero vector for degenerate inputs.
 */
private fun angularVelocity(prev: FloatArray, cur: FloatArray, dt: Float): FloatArray {
    if (dt <= 0f) return floatArrayOf(0f, 0f, 0f)
    val px = -prev[0]; val py = -prev[1]; val pz = -prev[2]; val pw = prev[3] // conj(prev)
    val cx = cur[0]; val cy = cur[1]; val cz = cur[2]; val cw = cur[3]
    // q_rel = cur * conj(prev)  (Hamilton product)
    var rw = cw * pw - cx * px - cy * py - cz * pz
    var rx = cw * px + cx * pw + cy * pz - cz * py
    var ry = cw * py - cx * pz + cy * pw + cz * px
    var rz = cw * pz + cx * py - cy * px + cz * pw
    val n = kotlin.math.sqrt(rw * rw + rx * rx + ry * ry + rz * rz)
    if (n <= 1e-6f) return floatArrayOf(0f, 0f, 0f)
    rw /= n; rx /= n; ry /= n; rz /= n
    if (rw < 0f) { rw = -rw; rx = -rx; ry = -ry; rz = -rz } // shorter arc
    val angle = 2f * kotlin.math.acos(rw.coerceIn(-1f, 1f))
    val s = kotlin.math.sqrt(1f - rw * rw)
    if (s <= 1e-6f) return floatArrayOf(0f, 0f, 0f)
    val k = angle / (s * dt)
    return floatArrayOf(rx * k, ry * k, rz * k)
}

/**
 * Whether the ARCore-sidecar SphereSLAM is actually being fed frames: native available, a reference
 * registered, AND fusion on (the only consumer — with fusion off the renderer submits no KPM frames).
 */
internal fun isSphereSlamSidecarActive(
    available: Boolean,
    referenceReady: Boolean,
    fusionEnabled: Boolean,
): Boolean = available && referenceReady && fusionEnabled
