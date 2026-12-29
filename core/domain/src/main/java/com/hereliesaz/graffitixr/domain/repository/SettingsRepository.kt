package com.hereliesaz.graffitixr.domain.repository

import com.hereliesaz.graffitixr.common.model.AnticipationSettings
import com.hereliesaz.graffitixr.common.model.AppLanguage
import com.hereliesaz.graffitixr.common.model.CoverageGlowStyle
import kotlinx.coroutines.flow.Flow

/**
 * Interface for managing application-wide settings.
 */
interface SettingsRepository {
    /**
     * A flow emitting the current user preference for app language.
     */
    val language: Flow<AppLanguage>

    /**
     * Updates the user's language preference.
     */
    suspend fun setLanguage(language: AppLanguage)

    /**
     * A flow emitting the current user preference for handedness.
     * True for right-handed (default), False for left-handed.
     */
    val isRightHanded: Flow<Boolean>

    /**
     * Updates the user's handedness preference.
     *
     * @param isRight True for right-handed, False for left-handed.
     */
    suspend fun setRightHanded(isRight: Boolean)

    /**
     * Whether the 360-degree ambient sweep is required before the wall scan begins. Default true.
     *
     * Replaces the old Canvas/Mural `arScanMode`: the two modes named two mapping engines (splatting
     * and surface mesh) that no longer exist, and the only behaviour that still differed between them
     * was this sweep.
     */
    val ambientScanEnabled: Flow<Boolean>

    suspend fun setAmbientScanEnabled(enabled: Boolean)

    /**
     * Pass B, the change-against-the-clean-wall pass. OFF by default and never turned on by anything
     * but the user's own switch in Settings. Even on, the pass judges nothing without the clean-wall
     * photo.
     */
    val changePassEnabled: Flow<Boolean>

    suspend fun setChangePassEnabled(on: Boolean)
    
    

    /** Whether to draw an orange boundary rectangle around the AR overlay quad when anchor is active. */
    val showAnchorBoundary: Flow<Boolean>

    suspend fun setShowAnchorBoundary(show: Boolean)

    /**
     * Whether relocalization corrections are fused onto the overlay ("drift correction").
     *
     * Persisted, and that is the whole point. It was session-scoped, which cost a real field run:
     * the artist enabled it, the session ended, and the next run silently reverted to off. Every
     * relocalization correction computed while it was off is discarded, so the overlay drifts
     * exactly as if nothing worked, with nothing in the UI to say why.
     *
     * On by default: without it a saved target never pulls the overlay onto the wall. A switch the artist has to remember
     * to find and re-flip on every launch is not a switch they have.
     */
    val driftCorrectionEnabled: Flow<Boolean>

    suspend fun setDriftCorrectionEnabled(on: Boolean)

    /**
     * Whether self-grow may promote validated new marks into the reloc doodle.
     *
     * On by default: it is the stage that keeps the lock alive as the original marks are painted
     * over, and promotion is gated (`MobileGS::growTrusted`). Persisted so an explicit choice survives.
     */
    val selfGrowEnabled: Flow<Boolean>

    suspend fun setSelfGrowEnabled(on: Boolean)

    /**
     * Whether the artist has opted in to auto-uploading a crash report (device model, OS version,
     * and recent logcat) to this project's public GitHub issue tracker after a crash.
     *
     * Off by default, and must stay that way: this app's own pitch is "no cloud dependencies, zero
     * data collection," for artists who — per the README — are frequently doing something illegal.
     * Uploading a device identifier and a logcat dump to a PUBLIC tracker without asking is exactly
     * the kind of silent collection that pitch promises doesn't happen. See `CrashUploadWorker`.
     */
    val crashReportingConsent: Flow<Boolean>

    suspend fun setCrashReportingConsent(on: Boolean)

    /**
     * The GitHub token used to file a crash report as an issue on this project's tracker.
     *
     * Entered by the artist in Settings, never compiled into the APK — the old build-time
     * `BuildConfig.CRASH_REPORT_TOKEN` shipped a live credential inside every published binary, where
     * decompiling it took minutes. Blank by default; a blank token makes [CrashUploadWorker] no-op, so
     * an install that never enters one uploads nothing regardless of [crashReportingConsent]. Only an
     * account with issue-write access to HereLiesAz/GraffitiXR can actually file, so in practice this
     * is a maintainer/tester field, not an end-user one.
     */
    val crashReportToken: Flow<String>

    suspend fun setCrashReportToken(token: String)

    /**
     * The persistent wall FEATURE MAP (`IMPLEMENTATION.md` phases 2b/3): grow it from
     * relocalization-locked frames, and match against it as a second relocalization source.
     *
     * On by default (it only adds a relocalization source), and persisted so an explicit choice survives.
     * Until this existed, `SlamManager.setMapRelocEnabled`/`setMapBuildEnabled` had no caller at
     * all: the native flags stayed at their `false` defaults for the process lifetime, so the map
     * was never built, never matched, and the `WallFeatureMap` the project record persists for it
     * was always empty — a whole persistence path carrying nothing.
     */
    val featureMapEnabled: Flow<Boolean>

    suspend fun setFeatureMapEnabled(on: Boolean)

    /**
     * ARCore camera autofocus. Default ON, which is the shipped behaviour.
     *
     * A real trade-off rather than a setting with a right answer. FIXED parks the lens at infinity
     * and keeps the optics constant, which is what ARCore's triangulation wants; at arm's length in
     * low light it also delivers a blurred frame with no usable texture, so no features and no
     * planes. AUTO fixes the blur and in exchange sweeps the effective focal length mid-stream,
     * which on devices with sloppy OEM intrinsics destabilises tracking. Persisted so an artist who
     * has found which one their device and their working distance prefer keeps it.
     */
    val autoFocusEnabled: Flow<Boolean>

    suspend fun setAutoFocusEnabled(on: Boolean)

    /**
     * Set once a device proves it can't run forced hardware-stereo (ARCore motion-stereo disparity
     * fails / VIO never tracks): future sessions skip the stereo config and stay mono, so the
     * broken path can't thrash the device. Cleared when the user re-enables the ambient scan
     * (see [setAmbientScanEnabled]).
     */
    val forcedStereoUnstable: Flow<Boolean>

    suspend fun setForcedStereoUnstable(unstable: Boolean)

    /**
     * Cached result of the one-time dual-lens depth-triangulation capability probe:
     * -1 = not yet probed, 0 = device can't run forced stereo (use mono), 1 = the dual lenses proved
     * they can triangulate real depth (use stereo). A stereo config that merely exists and tracks is
     * not enough to score 1 — the probe requires an actual populated depth map.
     * Probing runs a short throwaway stereo session in the isolated `:probe` process
     * (`StereoProbeService`, out-of-process so a crash there can't take down the main process), the
     * first time AR is entered, so we only adopt the dual-lens path on a device that actually
     * produces usable depth.
     */
    val stereoCapability: Flow<Int>

    suspend fun setStereoCapability(value: Int)

    /** Whether distances are displayed in imperial (ft) rather than metric (m/cm). */
    val isImperialUnits: Flow<Boolean>

    suspend fun setImperialUnits(imperial: Boolean)

    /** Canvas background color as ARGB Int. Default is opaque black (0xFF000000). */
    val backgroundColor: Flow<Int>
    suspend fun setBackgroundColor(argb: Int)

    /**
     * ARCore camera frame-rate choice (see `CameraTargetFps`). Default `DEVICE_DEFAULT` (0): no
     * filter, ARCore picks its own camera config. 30 / 60 / `DEVICE_MAX` are opt-in; lower = less
     * power/heat.
     */
    val cameraTargetFps: Flow<Int>
    suspend fun setCameraTargetFps(fps: Int)

    /** Use ARCore when available. Default on; off forces the standalone SphereSLAM/KPM path. */
    val arCoreEnabled: Flow<Boolean>
    suspend fun setArCoreEnabled(on: Boolean)

    /** Enable ARCore's Depth API (DepthMode.AUTOMATIC) where supported. Default on. */
    val arCoreDepthEnabled: Flow<Boolean>
    suspend fun setArCoreDepthEnabled(on: Boolean)

    /** Monocular depth (MiDaS Small) for the standalone (non-ARCore) path. Beta; default on. */
    val monocularDepthEnabled: Flow<Boolean>
    suspend fun setMonocularDepthEnabled(on: Boolean)

    /** Perception-throttle triggers: each, when on, drops perception to 30fps while active. Default on. */
    val throttleOnThermal: Flow<Boolean>
    suspend fun setThrottleOnThermal(on: Boolean)
    val throttleOnPowerSave: Flow<Boolean>
    suspend fun setThrottleOnPowerSave(on: Boolean)
    val throttleOnLowBattery: Flow<Boolean>
    suspend fun setThrottleOnLowBattery(on: Boolean)
    val throttleOnLag: Flow<Boolean>
    suspend fun setThrottleOnLag(on: Boolean)

    /**
     * Master toggle for the adaptive AR frame-rate coach (gates heavy SLAM work while idle, plus the
     * battery-tier degradation). Default on. Off = always full rate (more drain, no behaviour change).
     */
    val adaptiveRateEnabled: Flow<Boolean>
    suspend fun setAdaptiveRateEnabled(on: Boolean)

    /** ARCore shared camera in AR, off unless the artist turns it on. Read when an AR session is created. */
    val sharedCameraEnabled: Flow<Boolean>
    suspend fun setSharedCameraEnabled(on: Boolean)

    /** Link, hand phone: its camera also feeds the tripod phone's tracking. Default on; off = view-only. */
    val linkContributeEnabled: Flow<Boolean>
    suspend fun setLinkContributeEnabled(on: Boolean)

    /**
     * Set of completed-tutorial/explainer keys. Caller-defined: any string identifying a
     * completed tutorial or one-time explainer (e.g. "first_run_ar_doodle", "ar_unavailable_explainer").
     */
    val completedTutorials: Flow<Set<String>>

    suspend fun markTutorialComplete(key: String)

    /** Clears every completed-tutorial key, allowing first-run flows to fire again. */
    suspend fun clearCompletedTutorials()

    /**
     * The four AR perception-debug overlays (diagnostic HUD, feature points, plane grids, point
     * cloud). Previously these only ever dispatched an in-memory reducer intent — indistinguishable
     * in Settings from the handedness toggle two rows above, which genuinely persists, until the
     * process was killed and every one of them silently reverted to its hardcoded default.
     */
    val showDiagOverlay: Flow<Boolean>
    suspend fun setShowDiagOverlay(on: Boolean)

    val showFeaturePoints: Flow<Boolean>
    suspend fun setShowFeaturePoints(on: Boolean)

    val showPlaneGrids: Flow<Boolean>
    suspend fun setShowPlaneGrids(on: Boolean)

    val showPoints: Flow<Boolean>
    suspend fun setShowPoints(on: Boolean)

    /**
     * Standalone SphereSLAM photosphere coverage glow. Colour as opaque ARGB (default hot pink),
     * intensity as opacity in `[CoverageGlowIntensity.MIN, CoverageGlowIntensity.MAX]` (default 14%),
     * and style (default [CoverageGlowStyle.WASH]). Out-of-range or unknown stored values read back
     * as the nearest valid value / the default.
     */
    val coverageGlowColor: Flow<Int>
    suspend fun setCoverageGlowColor(argb: Int)

    val coverageGlowIntensity: Flow<Float>
    suspend fun setCoverageGlowIntensity(intensity: Float)

    val coverageGlowStyle: Flow<CoverageGlowStyle>
    suspend fun setCoverageGlowStyle(style: CoverageGlowStyle)

    /** Settings → Doodle: what a new target's doodle is made of; default [DoodleFeatures.DEFAULT]. */
    val doodleFeatures: Flow<com.hereliesaz.graffitixr.common.model.DoodleFeatures>
    suspend fun setDoodleFeatures(features: com.hereliesaz.graffitixr.common.model.DoodleFeatures)

    /**
     * Anticipation: the half-sphere of views of the target the trackers relock from (distance,
     * latitude, longitude, roll) and how far battery, heat and load may cut it. Stored values out of
     * range read back clamped ([AnticipationSettings.sanitized]).
     */
    val anticipationSettings: Flow<AnticipationSettings>
    suspend fun setAnticipationSettings(settings: AnticipationSettings)

    /**
     * Id of the project that was open when the app last ran, or null when none was (or it was
     * closed or deleted since).
     *
     * ProjectRepository holds the open project in memory only, but the navigation back stack is
     * restored after process death, so the editor route can come back with no project behind it.
     * This is what lets the app reopen the project the user was in, or fall back to the library when
     * it no longer exists. Never a co-op spectator copy: those belong to a session that is gone.
     */
    val lastOpenProjectId: Flow<String?>
    suspend fun setLastOpenProjectId(id: String?)
}
