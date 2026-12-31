package com.hereliesaz.graffitixr

import android.opengl.GLSurfaceView
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor
import com.hereliesaz.graffitixr.feature.ar.rendering.ArRenderer
import javax.microedition.khronos.opengles.GL10
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The decisions behind [CloudAnchorGate], free of ARCore and Android. */
internal object CloudAnchorPolicy {
    /**
     * The stored anchor as the renderer may see it. Withheld, it gets a fresh stand-in: one the renderer
     * will neither replace (so it asks for no more camera angles and hosts nothing) nor, with Cloud Anchors
     * off in the session, be able to resolve.
     */
    fun record(allowed: Boolean, stored: EdgeCloudAnchor.Record?, nowMillis: Long): EdgeCloudAnchor.Record? =
        if (allowed) stored else EdgeCloudAnchor.Record("withheld", nowMillis, EdgeCloudAnchor.TTL_DAYS)

    fun shouldPrompt(state: CloudAnchorConsent.State, edgesMarked: Boolean): Boolean =
        state == CloudAnchorConsent.State.UNASKED && edgesMarked
}

/**
 * Enforces [CloudAnchorConsent] on the AR renderer. Before every frame, on the GL thread, the session's
 * Cloud Anchor mode is switched off unless the artist allowed it; ARCore then refuses to host or resolve.
 *
 * Construct after `ArViewModel.attachSessionToRenderer`, which installs the record provider wrapped here.
 */
internal class CloudAnchorGate(
    private val renderer: ArRenderer,
    private val consent: CloudAnchorConsent,
    private val locationGranted: () -> Boolean,
) : GLSurfaceView.Renderer by renderer {
    private val _edgesMarked = MutableStateFlow(false)

    /** True once the renderer holds marked edges or a Doodle in a session that can do Cloud Anchors. */
    val edgesMarked: StateFlow<Boolean> = _edgesMarked.asStateFlow()

    private var checkedSession: Session? = null
    @Volatile private var supported = false
    private var lastAllowed = isAllowed()

    init {
        val stored = renderer.edgeCloudRecordProvider
        // The renderer asks for the record only while it holds marked edges.
        renderer.edgeCloudRecordProvider = {
            if (supported) _edgesMarked.value = true
            CloudAnchorPolicy.record(isAllowed(), stored?.invoke(), System.currentTimeMillis())
        }
    }

    private fun isAllowed() = consent.state.value == CloudAnchorConsent.State.ALLOWED

    override fun onDrawFrame(gl: GL10?) {
        val allowed = isAllowed()
        if (allowed != lastAllowed) {
            lastAllowed = allowed
            // Forget the stand-in (or the anchor in flight) and start over with what may now be used.
            renderer.edgeCloudResetRequested = true
        }
        if (supported && renderer.hasDoodleAnchor) _edgesMarked.value = true
        renderer.withLockedSession(Long.MAX_VALUE) { apply(it, allowed) }
        renderer.onDrawFrame(gl)
    }

    private fun apply(session: Session, allowed: Boolean) {
        runCatching {
            val config = session.config
            if (session !== checkedSession) {
                val mode = config.cloudAnchorMode
                config.cloudAnchorMode = Config.CloudAnchorMode.ENABLED
                supported = session.isSupported(config)
                config.cloudAnchorMode = mode
                checkedSession = session
            }
            val wanted = if (allowed && supported) Config.CloudAnchorMode.ENABLED else Config.CloudAnchorMode.DISABLED
            // Geospatial and Streetscape Geometry send Google the same kind of data, under the same consent,
            // and ARCore refuses them without the precise-location permission.
            val geo = if (allowed && locationGranted() &&
                session.isGeospatialModeSupported(Config.GeospatialMode.ENABLED)
            ) Config.GeospatialMode.ENABLED else Config.GeospatialMode.DISABLED
            if (config.cloudAnchorMode != wanted || config.geospatialMode != geo) {
                config.cloudAnchorMode = wanted
                config.geospatialMode = geo
                config.streetscapeGeometryMode = if (geo == Config.GeospatialMode.ENABLED) {
                    Config.StreetscapeGeometryMode.ENABLED
                } else {
                    Config.StreetscapeGeometryMode.DISABLED
                }
                session.configure(config)
            }
        }
    }
}
