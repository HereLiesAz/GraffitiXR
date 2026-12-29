package com.hereliesaz.graffitixr.feature.ar

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.HandlerThread
import com.google.ar.core.Session
import timber.log.Timber
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * ARCore shared camera: the app opens the camera, lets auto exposure settle on the scene, and only
 * then lets `Session.resume()` take it over. No UI, and nothing is set on the camera after that:
 * ARCore forbids the app's own repeating request while it is active.
 *
 * The call order is Google's shared_camera_java sample and must not be rearranged: GL camera texture
 * bound to the session, open, create the capture session, set the repeating request, wait for
 * `onActive`, `Session.resume()`, then [onResumed].
 *
 * Off when dual-lens depth is on (see [wanted]). ARCore also cannot use a hardware depth sensor in
 * this mode.
 *
 * Call [open] before `Session.resume()`, [onResumed] after it, and [release] after `Session.pause()`,
 * off the main thread: [open] and [release] block.
 */
internal class SharedCameraHost private constructor(
    private val manager: CameraManager,
    private val session: Session,
) {
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var deviceClosed: CountDownLatch? = null
    private var handler: Handler? = null
    private var captureCallback: CameraCaptureSession.CaptureCallback? = null

    /** True once the camera is open and streaming; false means ARCore cannot be resumed on it. */
    @Synchronized
    @SuppressLint("MissingPermission") // AR mode is only entered with the camera permission.
    fun open(): Boolean {
        if (device != null && captureSession != null) return true
        closeCamera()
        return try {
            val worker = HandlerThread("shared-camera").also { it.start() }
            thread = worker
            val handler = Handler(worker.looper)
            this.handler = handler
            val shared = session.sharedCamera
            val opened = CountDownLatch(1)
            val closed = CountDownLatch(1)
            deviceClosed = closed
            var camera: CameraDevice? = null
            val deviceCallback = object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { camera = d; opened.countDown() }
                override fun onDisconnected(d: CameraDevice) { d.close(); forget(d); opened.countDown() }
                override fun onError(d: CameraDevice, error: Int) {
                    Timber.w("shared camera: device error $error")
                    d.close(); forget(d); opened.countDown()
                }
                override fun onClosed(d: CameraDevice) { closed.countDown() }
            }
            manager.openCamera(
                session.cameraConfig.cameraId,
                shared.createARDeviceStateCallback(deviceCallback, handler),
                handler,
            )
            if (!opened.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return fail("open timed out")
            val d = camera ?: return fail("open failed")
            device = d

            val surfaces = shared.arCoreSurfaces
            val request = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                surfaces.forEach { addTarget(it) }
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            }
            val configured = CountDownLatch(1)
            val settled = CountDownLatch(1)
            var streaming: CameraCaptureSession? = null
            val active = CountDownLatch(1)
            val exposure = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    s: CameraCaptureSession,
                    r: CaptureRequest,
                    result: TotalCaptureResult,
                ) {
                    if (isExposureSettled(result.get(CaptureResult.CONTROL_AE_STATE))) settled.countDown()
                }
            }
            captureCallback = exposure
            val sessionCallback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    try {
                        s.setRepeatingRequest(request.build(), exposure, handler)
                        streaming = s
                    } catch (e: Exception) {
                        Timber.w(e, "shared camera: preview request refused")
                    }
                    configured.countDown()
                }
                override fun onActive(s: CameraCaptureSession) { active.countDown() }
                override fun onConfigureFailed(s: CameraCaptureSession) { configured.countDown() }
            }
            @Suppress("DEPRECATION") // SessionConfiguration needs API 28; minSdk is lower.
            d.createCaptureSession(surfaces, shared.createARSessionStateCallback(sessionCallback, handler), handler)
            if (!configured.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return fail("configure timed out")
            val started = streaming ?: return fail("configure failed")
            if (!active.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return fail("session never went active")
            captureSession = started
            // A scene that never converges still resumes: ARCore carries on metering.
            val inTime = settled.await(SETTLE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            Timber.i("shared camera: open, exposure ${if (inTime) "settled" else "not settled in time"}")
            true
        } catch (e: Exception) {
            Timber.w(e, "shared camera: could not open")
            fail("exception")
        }
    }

    /** Call once `Session.resume()` has returned: hands ARCore's camera our capture callback. */
    @Synchronized
    fun onResumed() {
        val callback = captureCallback ?: return
        val onThread = handler ?: return
        session.sharedCamera.setCaptureCallback(callback, onThread)
    }

    private fun fail(why: String): Boolean {
        Timber.w("shared camera: $why")
        closeCamera()
        return false
    }

    /** A camera lost to another app: the next [open] starts over. */
    private fun forget(lost: CameraDevice) {
        if (device === lost) {
            device = null
            captureSession = null
        }
    }

    @Synchronized
    private fun closeCamera() {
        runCatching { captureSession?.close() }
        captureSession = null
        device?.let {
            runCatching { it.close() }
            runCatching { deviceClosed?.await(OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
        }
        device = null
        thread?.quitSafely()
        thread = null
        handler = null
        captureCallback = null
    }

    companion object {
        private const val OPEN_TIMEOUT_MS = 3_000L
        private const val SETTLE_TIMEOUT_MS = 1_500L
        private val hosts = WeakHashMap<Session, SharedCameraHost>()

        /** Off until the shared-camera paths have been checked on a phone. */
        const val ENABLED = false

        /** Whether a new session should use the shared camera. */
        fun wanted(dualLensDepth: Boolean, safeMode: Boolean, failedBefore: Boolean, enabled: Boolean = ENABLED): Boolean =
            enabled && !dualLensDepth && !safeMode && !failedBefore

        /** `CONTROL_AE_STATE` values after which exposure is as good as it will get. */
        fun isExposureSettled(aeState: Int?): Boolean =
            aeState == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
                aeState == CameraMetadata.CONTROL_AE_STATE_LOCKED ||
                aeState == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED

        /** Binds a host to [session], which must have been created with `Feature.SHARED_CAMERA`. */
        fun attach(context: Context, session: Session) {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            synchronized(hosts) { hosts[session] = SharedCameraHost(manager, session) }
        }

        /** The session's host, or null for a session on ARCore's own camera. */
        fun of(session: Session): SharedCameraHost? = synchronized(hosts) { hosts[session] }

        /**
         * Closes the camera behind [session], if it is shared, and keeps the host for the next
         * resume. Safe to call for any session.
         */
        fun release(session: Session) {
            of(session)?.closeCamera()
        }

        /**
         * [release], and forget the host: for a session about to be closed. The entry has to be
         * removed by hand, because the host holds its session and the weak key is never collected.
         */
        fun discard(session: Session) {
            synchronized(hosts) { hosts.remove(session) }?.closeCamera()
        }
    }
}
