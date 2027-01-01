// FILE: app/src/main/java/com/hereliesaz/graffitixr/MainScreen.kt
package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.design.help.helped
import com.hereliesaz.graffitixr.design.help.HelpTopic
import androidx.compose.foundation.systemGestureExclusion
import com.hereliesaz.graffitixr.common.model.fullResBitmap
import com.hereliesaz.graffitixr.common.model.shown
import com.hereliesaz.graffitixr.common.model.stepLayer
import com.hereliesaz.graffitixr.design.components.checkerboard
import androidx.compose.ui.graphics.drawscope.clipRect
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Color.Companion.Transparent
import com.hereliesaz.graffitixr.common.model.Layer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.hereliesaz.graffitixr.design.R as DesignR
import com.hereliesaz.graffitixr.feature.editor.createColorMatrix
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hereliesaz.graffitixr.common.model.ArUiState
import com.hereliesaz.graffitixr.common.model.EditorMode
import com.hereliesaz.graffitixr.common.util.LineHit
import com.hereliesaz.graffitixr.common.model.linesShowing
import com.hereliesaz.graffitixr.common.model.EditorUiState
import com.hereliesaz.graffitixr.common.model.ModeAdjustment
import com.hereliesaz.graffitixr.common.model.FeedbackEvent
import com.hereliesaz.graffitixr.feature.ar.ArViewModel
import com.hereliesaz.graffitixr.feature.ar.CameraPreview
import com.hereliesaz.graffitixr.feature.ar.CircleLassoOverlay
import com.hereliesaz.graffitixr.feature.ar.CircleLoopHighlight
import com.hereliesaz.graffitixr.feature.ar.detectCircleOrTap
import com.hereliesaz.graffitixr.feature.ar.takePictureAsBitmap
import com.hereliesaz.graffitixr.feature.ar.rendering.ArRenderer
import com.hereliesaz.graffitixr.feature.editor.EditorViewModel
import com.hereliesaz.graffitixr.nativebridge.SlamManager
import com.hereliesaz.graffitixr.design.detectSmartOverlayGestures
import android.graphics.Bitmap as AndroidBitmap
import androidx.core.graphics.createBitmap

@Composable
fun MainScreen(
    /** Height of the stage chrome at the bottom: anything pinned there sits above it. */
    bottomClearance: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp.Hairline,
    /** Height of the top HUD below the status bar: anything this layer pins to the top starts below it. */
    topClearance: androidx.compose.ui.unit.Dp = 56.dp,
    uiState: EditorUiState,
    arUiState: ArUiState,
    isTouchLocked: Boolean,
    isCameraActive: Boolean,
    isWaitingForTap: Boolean,
    mainUiState: MainUiState,
    mainViewModel: MainViewModel,
    editorViewModel: EditorViewModel,
    arViewModel: ArViewModel,
    slamManager: SlamManager,
    hasCameraPermission: Boolean,
    cameraController: androidx.camera.view.LifecycleCameraController,
    isExporting: Boolean = false,
    // First-run DETECT stage: enables the renderer's tap-free auto-anchor so the doodle builder
    // has a pose to work against while it looks for the marks the user drew. The scribble itself is
    // NOT projected — it was drawn on the wall in the preceding step, so the overlay shows the user's
    // artwork throughout. Defaulted off — no effect on the normal path.
    doodleDetectActive: Boolean = false,
    // Hand-off of the standalone overlay's interactive UI to the host's onscreen layer (and of the
    // rail's Target action to the overlay). Null: the overlay draws its UI inline.
    standaloneUiHost: com.hereliesaz.graffitixr.feature.ar.StandaloneOverlayUiHost? = null,
    /** The placed design's width and height on the wall in metres (ARCore only). */
    onDesignSize: (Pair<Float, Float>) -> Unit = {},
    /** The time-lapse recording in the current mode, or null. */
    timelapse: com.hereliesaz.graffitixr.common.timelapse.TimelapseRecorder? = null,
) {
    val activeLayer = uiState.design
    val isImageLocked = activeLayer?.isImageLocked ?: false
    // Paint stage: the placement is locked, so the screen belongs to opacity and the curtain.
    val isPaintStage = com.hereliesaz.graffitixr.common.model.StageRules.stageFor(
        uiState.editorMode,
        activeLayer != null,
        uiState.modeAdjustments[EditorMode.AR]?.isTransformLocked == true,
    ) == com.hereliesaz.graffitixr.common.model.Stage.PAINT
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Last isCaptureRequested pushed to the renderer (edge detection; see the AndroidView update).
    val captureRequestApplied = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val rendererRef = remember { mutableStateOf<ArRenderer?>(null) }
    // Overlay's camera view, which the time-lapse reads.
    var overlayPreview by remember { mutableStateOf<androidx.camera.view.PreviewView?>(null) }
    val cloudConsent = remember { CloudAnchorConsent.of(context.applicationContext) }
    val cloudGateRef = remember { mutableStateOf<CloudAnchorGate?>(null) }
    CloudAnchorPrompt(cloudConsent, cloudGateRef.value)
    // Overlay's curtain: an edge drag pulls it, and while one is under the finger the design's own drag,
    // pinch and twist must not also move the artwork.
    val isOverlayMode = uiState.editorMode == EditorMode.OVERLAY
    val curtainTouch = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    // The renderer is built once and reports from the GL thread.
    val reportDesignSize by rememberUpdatedState(onDesignSize)
    val showGrid = uiState.showDesignGrid && isPaintStage
    val edgeWidthPx = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    val edgeHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) { 200.dp.toPx() }
    // Paint-stage curtain to the renderer; outside Paint the picture is always whole.
    LaunchedEffect(rendererRef.value, uiState.paintCurtain, isPaintStage) {
        rendererRef.value?.let { r ->
            val c = if (isPaintStage) uiState.paintCurtain else com.hereliesaz.graffitixr.common.gesture.Curtain.NONE
            r.curtainFraction = c.fraction
            r.curtainEdge = c.edge
        }
    }
    // ARCore mode publishes metres/pixel through ArRenderer. Standalone SphereSLAM has no
    // ArRenderer, so its CameraX/KPM path publishes the same wall-unit/pixel quantity here.
    var standaloneArUnitsPerPixel by remember { mutableFloatStateOf(0f) }

    val bgColor = if (uiState.editorMode == EditorMode.AR || uiState.editorMode == EditorMode.OVERLAY) Transparent else uiState.canvasBackground
    // The checkerboard choice is a transparent grey sentinel (CanvasBackground.CHECKERBOARD): drawn as a pattern.
    val checkerBg = bgColor != Transparent && uiState.canvasBackground.alpha == 0f
    Box(
        modifier = Modifier.fillMaxSize().then(
            if (checkerBg) Modifier.checkerboard() else Modifier.background(bgColor)
        )
    ) {

        // Surface one-off AR failures (camera unavailable, session-init failure) as a HUD message
        // so the user isn't left on a silent frozen preview.
        LaunchedEffect(Unit) {
            arViewModel.feedback.collect { event ->
                val message = when (event) {
                    is FeedbackEvent.Error -> event.message
                    is FeedbackEvent.Toast -> event.message
                    else -> null
                }
                if (message != null) {
                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(message, long = true, error = event is FeedbackEvent.Error)
                }
            }
        }

        DisposableEffect(lifecycleOwner) {
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                arViewModel.onActivityResumed()
            }

            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> arViewModel.onActivityResumed()
                    Lifecycle.Event.ON_PAUSE -> arViewModel.onActivityPaused()
                    Lifecycle.Event.ON_STOP -> arViewModel.onActivityStopped()
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        // The same AR controls drive two different coordinate frames. Keep their persisted
        // adjustments separate and swap which one EditorViewModel exposes to gestures/undo when
        // backend ownership changes.
        LaunchedEffect(
            uiState.projectId,
            uiState.editorMode,
            arUiState.isArCoreAvailabilityResolved,
            arUiState.isArCoreAvailable,
        ) {
            editorViewModel.setStandaloneArBackendActive(
                uiState.editorMode == EditorMode.AR &&
                    arUiState.isArCoreAvailabilityResolved &&
                    !arUiState.isArCoreAvailable,
            )
        }

        if (hasCameraPermission && isCameraActive && uiState.editorMode != EditorMode.TRACE) {
            // Nothing here arms a Doodle capture: entering Place does, once per visit (StageChromeHost).
            // An effect here that re-armed whenever no capture was running made Cancel, Back and the
            // Paint stage fight it in an endless on/off loop.

        when (uiState.editorMode) {
                EditorMode.AR -> {
                    if (!arUiState.isArCoreAvailabilityResolved) {
                        // Do not start an ARCore Session until capability resolution completes.
                        // CameraX is safe on every supported install and becomes the standalone
                        // SphereSLAM camera if ARCore resolves unavailable.
                        CameraPreview(
                            controller = cameraController,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (
                        !arUiState.isArCoreAvailable &&
                        !arUiState.isSphereSlamAvailabilityResolved
                    ) {
                        // ARCore is known unavailable, but don't claim the fallback until the native
                        // KPM smoke probe completes. CameraX is safe to keep warm while this resolves.
                        CameraPreview(
                            controller = cameraController,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            androidx.compose.material3.Text(
                                text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.status_preparing_tracking),
                                color = Color.White,
                                modifier = Modifier
                                    .statusBarsPadding()
                                    .padding(top = topClearance, start = 16.dp, end = 16.dp)
                                    .background(
                                        Color.Black.copy(alpha = 0.55f),
                                        androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                                    )
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    } else if (
                        !arUiState.isArCoreAvailable &&
                        !arUiState.isSphereSlamAvailable
                    ) {
                        // This is a packaging/runtime capability failure, not "ARCore unsupported".
                        // Keep AR reachable so the failure is explicit and diagnosable rather than
                        // silently redirecting the artist into a different editor mode.
                        CameraPreview(
                            controller = cameraController,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.material3.Text(
                                text = androidx.compose.ui.res.stringResource(com.hereliesaz.graffitixr.design.R.string.standalone_failure_native_library_unavailable),
                                color = Color.White,
                                modifier = Modifier
                                    .background(
                                        Color.Black.copy(alpha = 0.75f),
                                        androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                                    )
                                    .padding(20.dp),
                            )
                        }
                    } else if (!arUiState.isArCoreAvailable) {
                        // ARCore is optional. Keep the user in AR mode and let CameraX +
                        // SphereSLAM/KPM own wall tracking instead of redirecting to Overlay mode.
                        KeepTorch(cameraController, arUiState.isFlashlightOn)
                        // Camera attitude sampling starts with CameraX + the photosphere
                        // (SPHERESLAM_SPHERE_MAP.md §5.1). The analyzer records no photosphere
                        // keyframe without it, so a target capture could never bind to the map.
                        // Released while paused so the compass does not run in the background.
                        DisposableEffect(lifecycleOwner) {
                            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                arViewModel.startStandaloneCameraAttitude()
                            }
                            val attitudeObserver = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_RESUME -> arViewModel.startStandaloneCameraAttitude()
                                    Lifecycle.Event.ON_PAUSE -> arViewModel.stopStandaloneCameraAttitude()
                                    else -> {}
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(attitudeObserver)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(attitudeObserver)
                                arViewModel.stopStandaloneCameraAttitude()
                            }
                        }
                        CameraPreview(
                            controller = cameraController,
                            modifier = Modifier.fillMaxSize(),
                        )

                        LaunchedEffect(
                            arUiState.isCaptureRequested,
                            arUiState.sphereSlamRuntimeStatus.mode,
                        ) {
                            if (
                                arUiState.isCaptureRequested &&
                                arUiState.sphereSlamRuntimeStatus.mode ==
                                    com.hereliesaz.graffitixr.common.model.SphereSlamRuntimeMode.STANDALONE
                            ) {
                                runCatching {
                                    cameraController.takePictureAsBitmap(context)
                                }.onSuccess { bitmap ->
                                    arViewModel.onStandaloneTargetCaptured(bitmap)
                                }.onFailure { error ->
                                    arViewModel.onCaptureRequestHandled()
                                    arViewModel.appendDiag(
                                        "SphereSLAM shared target capture failed: " +
                                            (error.message ?: error.javaClass.simpleName)
                                    )
                                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(com.hereliesaz.graffitixr.design.R.string.standalone_capture_failed), long = true)
                                }
                            }
                        }

                        val standaloneDesign = uiState.design?.takeIf {
                            it.isVisible && it.bitmap != null
                        }
                        // EditorViewModel exposes the SphereSLAM-specific adjustment while this
                        // backend owns AR; ARCore's independent adjustment remains persisted offscreen.
                        val standaloneAdj = uiState.modeAdjustments[EditorMode.AR]
                        var standaloneTexture by remember { mutableStateOf<AndroidBitmap?>(null) }

                        // Match ARCore mode's texture treatment: tone fields are baked into the
                        // texture, while pan/scale/rotation stay geometric in the renderer.
                        LaunchedEffect(
                            standaloneDesign,
                            uiState.soloSheetBitmap,
                            uiState.selectedStencilSheet,
                            uiState.stepLayer,
                            uiState.detailBitmap,
                            isExporting,
                            standaloneAdj?.brightness,
                            standaloneAdj?.contrast,
                            standaloneAdj?.saturation,
                            standaloneAdj?.opacity,
                            standaloneAdj?.isInverted,
                            showGrid,
                        ) {
                            standaloneTexture = if (standaloneDesign == null) {
                                null
                            } else {
                                withContext(Dispatchers.Default) {
                                    compositeShownDesignForAr(uiState, standaloneDesign, !isExporting, standaloneAdj)
                                        .withDesignGrid(showGrid)
                                }
                            }
                        }


                        // Painting progress is about WHAT is being painted, not display tone. Use
                        // the untoned design composite just like ARCore mode does. The standalone
                        // doodle value is part of the key so a newly accepted wall page
                        // re-registers the same design against the new MobileGS wall frame.
                        LaunchedEffect(
                            standaloneDesign?.bitmap,
                            standaloneDesign?.uri,
                            standaloneDesign?.scale,
                            standaloneDesign?.rotationZ,
                            arUiState.sphereSlamFingerprint,
                            arUiState.sphereSlamReferenceUri,
                        ) {
                            if (
                                standaloneDesign != null &&
                                arUiState.sphereSlamFingerprint != null
                            ) {
                                val guide = withContext(Dispatchers.Default) {
                                    compositeDesignForAr(guideLayer(standaloneDesign))
                                }
                                val guideKey =
                                    (standaloneDesign.uri?.toString() ?: "memory") + "|" +
                                        (arUiState.sphereSlamReferenceUri?.toString() ?: "no-page")
                                arViewModel.updateStandalonePaintingGuide(guide, guideKey)
                            }
                        }

                        val sweepCoverageValue by arViewModel.sphereCoverageFraction.collectAsState()
                        com.hereliesaz.graffitixr.feature.ar.SphereSlamStandaloneOverlay(
                            bottomClearance = bottomClearance,
                            uiHost = standaloneUiHost,
                            isImperialUnits = arUiState.isImperialUnits,
                            cameraController = cameraController,
                            designBitmap = standaloneTexture,
                            slamManager = slamManager,
                            mobileGsDoodle = arUiState.sphereSlamFingerprint,
                            mobileGsDoodleFrameVersion =
                                arUiState.sphereSlamFingerprintFrameVersion,
                            mobileGsMapFromDoodle =
                                arUiState.sphereSlamMapFromFingerprint,
                            mobileGsWallFeatureMap = arUiState.sphereSlamWallFeatureMap,
                            mobileGsWallFeatureMapFrameVersion =
                                arUiState.sphereSlamWallFeatureMapFrameVersion,
                            persistedReferenceUri = arUiState.sphereSlamReferenceUri,
                            persistedReferenceWidthMeters = arUiState.sphereSlamReferenceWidthMeters,
                            persistedReferencePhysicallyMetric =
                                arUiState.sphereSlamReferencePhysicallyMetric,
                            persistedAtlasPages = arUiState.sphereSlamAtlasPages,
                            coopPeerSpatialFrame = arUiState.coopPeerSpatialFrame,
                            coopPeerDoodle = arUiState.coopPeerDoodle,
                            sharedTargetCapture = true,
                            // A co-op guest keeps the session's spatial frame: no re-targeting
                            // (ArViewModel.onScreenTap ignores its taps).
                            onNewTargetRequested = if (
                                arUiState.coopRole ==
                                com.hereliesaz.graffitixr.common.model.CoopRole.GUEST
                            ) {
                                null
                            } else {
                                {
                                    // Same reset as the rail's Target action, then the shared flow.
                                    arViewModel.clearCaptureForRetry()
                                    arViewModel.cancelOutline()
                                    // Close up or over a tabletop, an ARCore phone switches to the standalone tracker first.
                                    arViewModel.prepareCloseRangeBackend()
                                    mainViewModel.startDoodleCapture()
                                }
                            },
                            onReferenceCaptured = { bitmap, widthMeters, physicallyMetric ->
                                arViewModel.saveSphereSlamReference(
                                    bitmap,
                                    widthMeters,
                                    physicallyMetric,
                                )
                            },
                            onPersistedReferenceInvalid = { uri ->
                                // An unreadable replacement rolls back to the previous target.
                                if (!mainViewModel.onStandaloneReferenceRejected(uri)) {
                                    arViewModel.clearSphereSlamReferenceIfMatches(uri)
                                }
                            },
                            onPersistedReferenceRegistered = { uri ->
                                mainViewModel.onStandaloneReferenceRegistered(uri)
                            },
                            onPersistedReferenceRejected = { uri ->
                                mainViewModel.onStandaloneReferenceRejected(uri)
                            },
                            onPersistedAtlasPageInvalid = { pageNo, uri ->
                                arViewModel.clearSphereSlamAtlasPageIfMatches(pageNo, uri)
                            },
                            onAtlasPageCaptured = {
                                    bitmap,
                                    pageNo,
                                    referenceWidthUnits,
                                    physicallyMetric,
                                    canonicalFromPage,
                                ->
                                arViewModel.saveSphereSlamAtlasPage(
                                    bitmap = bitmap,
                                    pageNo = pageNo,
                                    referenceWidthUnits = referenceWidthUnits,
                                    physicallyMetric = physicallyMetric,
                                    canonicalFromPage = canonicalFromPage,
                                )
                            },
                            adjustment = standaloneAdj,
                            onUnitsPerPixel = { standaloneArUnitsPerPixel = it },
                            onTrackingTick = { arViewModel.onStandaloneTrackingTick(it) },
                            onReferenceRegistrationChanged = {
                                arViewModel.onStandaloneReferenceRegistrationChanged(it)
                            },
                            onDiagnostic = { text -> arViewModel.appendDiag(text) },
                            onKeyframeOrientation = { timestampNs, quaternion ->
                                arViewModel.recordStandaloneKeyframeOrientation(timestampNs, quaternion)
                            },
                            onPhotosphereKeyframe = { keyframe ->
                                arViewModel.onStandalonePhotosphereKeyframe(keyframe)
                            },
                            onMapFromFingerprintSolved = { mapFromFingerprint ->
                                arViewModel.onStandaloneMapFromFingerprintSolved(mapFromFingerprint)
                            },
                            depthEstimator = arViewModel.standaloneDepthEstimatorOrNull(),
                            sweepCoverage = sweepCoverageValue,
                            coverageCurrentRegions = {
                                arViewModel.sphereCurrentRegions.value
                            },
                            coverageRegionsNeedingUpdate = {
                                arViewModel.sphereRegionsNeedingUpdate.value
                            },
                            coverageRegionsInProgress = {
                                arViewModel.sphereRegionsInProgress.value
                            },
                            coverageGlowAppearance = arUiState.coverageGlow,
                            cameraAttitude = { cameraFromDevice ->
                                arViewModel.latestCameraAttitude(cameraFromDevice)
                            },
                            // Only with a rotation-vector sensor: without one these stay empty, and
                            // null lets the analyzer fall back to its own game-rotation sensor (frame
                            // attitude + gyro bridge) with no predictor, keeping one sensor per path.
                            attitudeExtrapolator = arViewModel.standaloneAttitudeExtrapolator
                                .takeIf { arViewModel.isStandaloneAttitudeSensorAvailable },
                            attitudeSample = if (arViewModel.isStandaloneAttitudeSensorAvailable) {
                                arViewModel::latestStandaloneAttitudeSample
                            } else {
                                null
                            },
                            cameraTargetFps = arUiState.cameraTargetFps,
                            adaptiveRateEnabled = arUiState.adaptiveRateEnabled,
                            batteryTier = arUiState.batteryTier,
                            perceptionSystemThrottle = arUiState.perceptionSystemThrottle,
                            anticipationSettings = arUiState.anticipation,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        var glView by remember { mutableStateOf<GLSurfaceView?>(null) }
    
                        DisposableEffect(uiState.editorMode) {
                            // Release the CameraX (editor/overlay) camera BEFORE ARCore opens the
                            // device. Otherwise the two camera clients race for the device: ARCore
                            // opening evicts CameraX (ERROR_CAMERA_DEVICE) and CameraX's in-flight
                            // capture-session open then throws an uncaught camera SecurityException
                            // ("Attempt to use camera from a different process than original client"),
                            // hard-crashing the app on AR entry.
                            runCatching { cameraController.unbind() }
                            arViewModel.setArMode(true, context)
                            onDispose {
                                // Fully close the session (not just pause) when leaving AR — e.g. into
                                // the library to load a project, then back via Trace. A paused-but-open
                                // session gets resumed on re-entry instead of rebuilt, which on many
                                // devices comes back as a black/uninitialised camera. exitArMode() tears
                                // it down so the next AR entry creates a fresh session.
                                arViewModel.exitArMode()
                                // Reset in-flight capture state so stale isWaitingForTap doesn't
                                // block gestures on AR re-entry.
                                mainViewModel.cancelTapMode()
                            }
                        }
    
                        // Method-aware layer defaults: on AR entry and whenever the mural method
                        // changes, the matching representation defaults on and the other two off.
                        // Keyed on the method, so a user who manually enables another layer keeps it
                        // until the method changes again.
    
                        DisposableEffect(lifecycleOwner, glView) {
                            if (glView == null) return@DisposableEffect onDispose {}
    
                            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                glView?.onResume()
                            }
    
                            val observer = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_RESUME -> glView?.onResume()
                                    Lifecycle.Event.ON_PAUSE -> glView?.onPause()
                                    else -> {}
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(observer)
                            }
                        }
    
                        LaunchedEffect(arUiState.isFlashlightOn, rendererRef.value) {
                            rendererRef.value?.updateFlashlight(arUiState.isFlashlightOn)
                        }

                        // The phone's north-referenced attitude, for MobileGS to turn a lost frame
                        // square-on to the wall. The same sensor the standalone path samples; released
                        // while paused so the compass does not run in the background.
                        DisposableEffect(lifecycleOwner) {
                            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                arViewModel.startStandaloneCameraAttitude()
                            }
                            val attitudeObserver = LifecycleEventObserver { _, event ->
                                when (event) {
                                    Lifecycle.Event.ON_RESUME -> arViewModel.startStandaloneCameraAttitude()
                                    Lifecycle.Event.ON_PAUSE -> arViewModel.stopStandaloneCameraAttitude()
                                    else -> {}
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(attitudeObserver)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(attitudeObserver)
                                arViewModel.stopStandaloneCameraAttitude()
                            }
                        }
                        LaunchedEffect(rendererRef.value) {
                            rendererRef.value?.relocAttitude =
                                if (arViewModel.isStandaloneAttitudeSensorAvailable) {
                                    { arViewModel.latestStandaloneAttitudeSample() }
                                } else {
                                    null
                                }
                        }
    
                        // Dead-camera watchdog. On some devices (e.g. Samsung SM-A236U) the camera HAL
                        // never feeds ARCore — the session opens but no frame ever lands (frame.timestamp
                        // stays 0). Left alone, ARCore's internal camera pipe keeps thrashing the device
                        // through ERROR_CAMERA_DEVICE/reopen cycles, which can end in an uncatchable
                        // teardown crash. If no frame has arrived after the timeout, leave AR: switching
                        // editorMode off AR disposes this branch, whose onDispose calls exitArMode() for a
                        // clean teardown. Keyed on the renderer so it (re)starts with each AR session and
                        // is cancelled the moment we leave AR.
                        LaunchedEffect(rendererRef.value) {
                            val r = rendererRef.value ?: return@LaunchedEffect
                            var startMs = android.os.SystemClock.elapsedRealtime()
                            while (true) {
                                kotlinx.coroutines.delay(1000)
                                // Only time spent with a session attached counts: AR entry (probe,
                                // camera gate) legitimately runs for seconds with no session.
                                startMs = com.hereliesaz.graffitixr.feature.ar.ArCameraHealth.watchStartMs(
                                    startMs,
                                    android.os.SystemClock.elapsedRealtime(),
                                    com.hereliesaz.graffitixr.feature.ar.isArSessionAttached(r),
                                )
                                // Read via a :feature:ar helper that returns a Long — :app can't access
                                // ARCore's Frame type (it's an implementation dep of :feature:ar).
                                val ts = com.hereliesaz.graffitixr.feature.ar.lastArFrameTimestampNs(r)
                                if (ts > 0L) break // camera is streaming — healthy, stop watching
                                val elapsed = android.os.SystemClock.elapsedRealtime() - startMs
                                if (com.hereliesaz.graffitixr.feature.ar.ArCameraHealth.isCameraDead(elapsed, ts)) {
                                    // Tell AR the HAL never streamed: the next AR entry this process drops
                                    // to ARCore's safest default camera config (skips the fps-variant swap),
                                    // a best-effort recovery for budget HALs (e.g. Galaxy A26) that open a
                                    // config but never feed it.
                                    arViewModel.onCameraStreamStalled()
                                    com.hereliesaz.graffitixr.design.feedback.HudMessages.show(context.getString(DesignR.string.camera_stalled_error), long = true)
                                    editorViewModel.setEditorMode(EditorMode.DESIGN)
                                    break
                                }
                            }
                        }
    
                        val visibleDesign = uiState.design?.takeIf { it.isVisible && it.bitmap != null }
    
                        // Push the AR whole-design adjustment (set via the rail's "Layer" item) to the
                        // renderer, which applies it as an in-plane move/scale/rotate of the overlay along
                        // the wall plane. Offsets are stored in world meters (converted at the gesture site).
                        val arOverlayAdj = uiState.modeAdjustments[EditorMode.AR]
                        LaunchedEffect(arOverlayAdj, rendererRef.value) {
                            rendererRef.value?.let { r ->
                                r.overlayPanX = arOverlayAdj?.offsetX ?: 0f
                                r.overlayPanY = arOverlayAdj?.offsetY ?: 0f
                                r.overlayScale = arOverlayAdj?.scale ?: 1f
                                // Model stores rotationZ CW+ (Compose/y-down convention). The AR
                                // renderer rotates around a camera-facing wall-local +Z, which is
                                // CCW+ under the right-hand rule — negate here so a CW slider drag
                                // and a CW gesture both rotate the overlay CW on the wall.
                                r.overlayRotationDeg = -(arOverlayAdj?.rotation ?: 0f)
                                r.overlayRotationX = arOverlayAdj?.rotationX ?: 0f
                                r.overlayRotationY = arOverlayAdj?.rotationY ?: 0f
                            }
                        }
    
                        // Tone/opacity/invert live on modeAdjustments[AR], not on the renderer, so a
                        // slider change has to re-composite the wall texture. Include the tone-only
                        // fields in the key list; the geometric fields (offset/scale/rotation) do NOT
                        // affect the bitmap contents (the renderer applies them on the quad), so
                        // omitting them avoids a full re-composite on every pan/zoom gesture.
                        // remember() keyed on the primitive tone fields so the list + 5 boxes are only
                        // allocated when a slider actually moves — MainScreen recomposes at tracking
                        // rate (~15fps), so a per-frame allocation storm here shows up in GC.
                        val arToneKey = remember(
                            arOverlayAdj?.brightness, arOverlayAdj?.contrast, arOverlayAdj?.saturation,
                            arOverlayAdj?.opacity, arOverlayAdj?.isInverted,
                        ) {
                            arOverlayAdj?.let {
                                listOf(it.brightness, it.contrast, it.saturation, it.opacity, it.isInverted)
                            }
                        }
                        LaunchedEffect(
                            visibleDesign, arUiState.isAnchorEstablished, arToneKey,
                            uiState.soloSheetBitmap, uiState.selectedStencilSheet, showGrid, uiState.stepLayer, isExporting,
                            uiState.detailBitmap,
                        ) {
                            if (!arUiState.isAnchorEstablished || visibleDesign == null) {
                                rendererRef.value?.updateOverlayBitmap(null)
                                return@LaunchedEffect
                            }
    
                            val composite = withContext(Dispatchers.Default) {
                                compositeShownDesignForAr(uiState, visibleDesign, !isExporting, arOverlayAdj).withDesignGrid(showGrid)
                            }
                            rendererRef.value?.updateOverlayBitmap(composite)
                        }
    
                        // Split from the effect above, and NOT keyed on the tone: brightness, contrast,
                        // saturation, opacity and invert are how the artist wants the overlay to LOOK on
                        // screen, not what the artwork is. Registering the toned composite as the
                        // validator meant nudging the opacity slider re-ran the detector and re-registered
                        // the design, which resets painting progress — cheap before Phase 4, when the
                        // published value was the current frame's ratio and reappeared on the next reloc
                        // tick, and expensive after it, when progress accumulates over confirmed features
                        // and has to climb back one feature at a time. A tone slider must not cost the
                        // artist their progress bar.
                        //
                        // Composites a second time rather than sharing the bitmap above, because the two
                        // now legitimately differ. Only on a layer change, which is rare — the recompose
                        // storm this file worries about elsewhere is driven by the tone key, and that no
                        // longer reaches here.
                        // Auto-fit (see ArViewModel.designFits): applied as an ordinary, undoable AR edit.
                        LaunchedEffect(Unit) {
                            arViewModel.designFits.collect { fit ->
                                editorViewModel.applyArFit(fit.dx, fit.dy, fit.dThetaRad, fit.scale)
                            }
                        }
                        // Keyed on what the composite is made of (the source bitmap and the geometry baked
                        // into it), never the whole Layer: a tone or opacity edit must not re-register.
                        LaunchedEffect(
                            visibleDesign?.bitmap,
                            visibleDesign?.uri,
                            visibleDesign?.scale,
                            visibleDesign?.rotationZ,
                            arUiState.isAnchorEstablished,
                        ) {
                            if (!arUiState.isAnchorEstablished || visibleDesign == null) {
                                return@LaunchedEffect
                            }
                            val guide = withContext(Dispatchers.Default) {
                                compositeDesignForAr(guideLayer(visibleDesign))
                            }
                            arViewModel.updatePaintingGuide(guide, visibleDesign.uri?.toString())
                        }
    
                        AndroidView(
                            factory = { ctx ->
                                val renderer = ArRenderer(
                                    context = ctx,
                                    slamManager = slamManager,
                                    onDoodleCaptured = { bmp, cw, ch, depth, dw, dh, stride, intr, viewMat, rot, tapDist, wallPlane, environment ->
                                        arViewModel.onDoodleCaptured(
                                            bmp, depth,
                                            cw, ch,
                                            dw, dh, stride,
                                            intr, viewMat, rot, tapDist, wallPlane, environment
                                        )
                                    },
                                    onTrackingUpdated = { isTracking, mappedPoints, isDepthSupported, yaw, distanceMeters, relDir, isHardwareStereo, centerDepth ->
                                        arViewModel.setTrackingState(
                                            isTracking, mappedPoints, isDepthSupported, yaw, distanceMeters, relDir,
                                            isHardwareStereo, centerDepth
                                        )
                                    },
                                    onLightUpdated = { level ->
                                        arViewModel.updateLightLevel(level)
                                        slamManager.updateLightLevel(level)
                                    },
                                    onDiag = { text ->
                                        arViewModel.appendDiag(text)
                                    },
                                    onCaptureFailed = { e ->
                                        arViewModel.onCaptureFailed(e)
                                    },
                                    onAnchorEstablished = {
                                        arViewModel.onPrimaryAnchorEstablished()
                                    },
                                    onPlaneDetected = {
                                        arViewModel.onFirstPlaneDetected()
                                    },
                                    onDoodleLocked = {
                                        arViewModel.onDoodleLocked()
                                    },
                                    onFlashlightUnavailable = {
                                        arViewModel.onFlashlightUnavailable()
                                    },
                                    onDesignFootprintChanged = { footprint ->
                                        reportDesignSize(footprint.halfW * 2f to footprint.halfH * 2f)
                                        arViewModel.onDesignFootprintChanged(footprint)
                                    }
                                )
                                renderer.hideVisualization = isExporting
                                rendererRef.value = renderer
                                arViewModel.attachSessionToRenderer(renderer)
                                // Nothing goes to ARCore Cloud Anchors until the artist has allowed it.
                                val cloudGate = CloudAnchorGate(renderer, cloudConsent) {
                                    ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                                        android.content.pm.PackageManager.PERMISSION_GRANTED
                                }
                                cloudGateRef.value = cloudGate
                                val view = GLSurfaceView(ctx).apply {
                                    setEGLContextClientVersion(3)
                                    // Keep the artwork/perception GL objects across background →
                                    // foreground where the driver allows it. Not guaranteed (the
                                    // context can still be lost), so ArRenderer.onSurfaceCreated
                                    // also rebuilds every GL handle and re-uploads the artwork.
                                    preserveEGLContextOnPause = true
                                    setZOrderMediaOverlay(true)
                                    holder.setFormat(PixelFormat.TRANSLUCENT)
                                    setRenderer(cloudGate)
                                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                                }
                                glView = view
                                view
                            },
                            update = { view ->
                                rendererRef.value?.let { r ->
                                    r.ambientScanEnabled = arUiState.ambientScanEnabled
                                    // Rising edge only: the GL thread clears the flag when it starts the
                                    // capture, but the UI request stays up until the capture lands, and
                                    // any recomposition in between would otherwise re-arm a second one.
                                    val requested = arUiState.isCaptureRequested
                                    if (requested && !captureRequestApplied.get()) r.captureRequested = true
                                    if (!requested) r.captureRequested = false
                                    captureRequestApplied.set(requested)
                                    r.isCapturingDoodle = mainUiState.isCapturingDoodle
                                    r.hideVisualization = isExporting
                                    r.timelapse = timelapse
                                    r.scanPhase = arUiState.scanPhase
                                    r.doodleLockActive = doodleDetectActive
                                    // Independent in-world perception layers (Settings; feature points default off).
                                    r.showFeaturePoints = uiState.showFeaturePoints
                                    r.showPlaneGrids = uiState.showPlaneGrids
                                    r.showPoints = uiState.showPoints
                                    // Perception throttle: system triggers (OR-ed in the VM) + the lag
                                    // trigger's enable flag (evaluated renderer-side).
                                    r.systemThrottle = arUiState.perceptionSystemThrottle
                                    r.lagThrottleEnabled = arUiState.throttleOnLag
                                    // Adaptive idle rate: policy ceilings from the VM + the live
                                    // interaction flag (so a gesture instantly forces full rate).
                                    r.adaptiveRateEnabled = arUiState.adaptiveRateEnabled
                                    r.anticipationSettings = arUiState.anticipation
                                    r.idleRateCeilingFps = arUiState.idleRateCeilingFps
                                    r.activeRateCeilingFps = arUiState.activeRateCeilingFps
                                    r.gestureInProgress = uiState.gestureInProgress
                                }
                            },
                            onRelease = { view ->
                                // The AR view is leaving composition (mode switch / teardown).
                                // Free GL objects on the GL thread while the context is still
                                // alive, then run non-GL teardown (cancels the renderer's
                                // coroutine scope and detaches the session).
                                rendererRef.value?.let { r ->
                                    r.isDestroying = true
                                    view.queueEvent { r.releaseGlResources() }
                                    r.destroy()
                                }
                                rendererRef.value = null
                                cloudGateRef.value = null
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                EditorMode.OVERLAY -> {
                    KeepTorch(cameraController, arUiState.isFlashlightOn)

                    CameraPreview(
                        controller = cameraController,
                        modifier = Modifier.fillMaxSize(),
                        onPreviewView = { overlayPreview = it },
                    )

                }

                EditorMode.MOCKUP, EditorMode.TRACE -> {}
                // DESIGN needs no camera preview here; the canvas (layers, gestures, drawing) is
                // drawn full-screen by the shared background rendering below, so it fills the
                // screen behind the rail as a background component.
                EditorMode.DESIGN -> {}
            }
        }

        // A locked mode's transform gestures and Reset are silently ignored by the reducer (see
        // EditorUiState.showLockedFeedback's doc) — previously the ONLY cue was a color highlight
        // on the "Lock" rail sub-item, which can be on a collapsed accordion host. Surface it once,
        // clearing the flag immediately so it doesn't repeat on every subsequent blocked gesture.
        LaunchedEffect(uiState.showLockedFeedback) {
            if (uiState.showLockedFeedback) {
                com.hereliesaz.graffitixr.design.feedback.HudMessages.show(com.hereliesaz.graffitixr.design.feedback.HudMessages.appString(
                    if (uiState.editorMode == EditorMode.AR) com.hereliesaz.graffitixr.design.R.string.msg_locked
                    else com.hereliesaz.graffitixr.design.R.string.msg_locked_mode
                ), long = false)
                editorViewModel.onLockedFeedbackShown()
            }
        }

        // Isolate/Outline falling back to the unchanged input (see EditorUiState.
        // effectFailureMessage's doc) used to leave the rail's "done" highlight lit with no other
        // sign the effect didn't apply.
        // The second Doodle search's model, offered the first time it is needed.
        val da3Download by arViewModel.da3Download.collectAsState()
        LineModelPrompt(
            state = da3Download,
            megabytes = arViewModel.da3Megabytes,
            onAccept = arViewModel::onDa3Accepted,
            onDecline = arViewModel::onDa3Declined,
            onFailureShown = arViewModel::onDa3FailureShown,
            title = com.hereliesaz.graffitixr.design.R.string.da3_title,
            help = com.hereliesaz.graffitixr.design.help.HelpTopic.DA3_MODEL,
        )
        LineModelPrompt(
            state = uiState.lineModel,
            megabytes = uiState.lineModelMegabytes,
            onAccept = { editorViewModel.onLineModelAccepted() },
            onDecline = { editorViewModel.onLineModelDeclined() },
            onFailureShown = { editorViewModel.onLineModelFailureShown() },
        )
        LaunchedEffect(uiState.effectFailureMessage) {
            val message = uiState.effectFailureMessage
            if (message != null) {
                com.hereliesaz.graffitixr.design.feedback.HudMessages.show(message, long = true)
                editorViewModel.onEffectFailureMessageShown()
            }
        }
        uiState.backgroundBitmap?.takeIf { uiState.editorMode == EditorMode.MOCKUP }
            ?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(DesignR.string.desc_bg_mockup),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }


        // Overlay ▸ Gyro: tripod stabilisation. Off (and released: sensor listener unregistered)
        // whenever we are not in Overlay with the camera showing, so returning to
        // Overlay never silently re-arms it against a different reference.
        val overlayCameraShowing = uiState.editorMode == EditorMode.OVERLAY && isCameraActive && hasCameraPermission
        // Keyed on the toggle too: keyed on visibility alone, a tap while the camera was already
        // hidden (no permission) armed Gyro with no effect, and it then started on its own once the
        // permission arrived. Now any armed-while-hidden state is released at once.
        LaunchedEffect(overlayCameraShowing, mainUiState.isOverlayGyroActive) {
            mainViewModel.onOverlayCameraShowingChanged(overlayCameraShowing)
        }
        var overlayViewSize by remember { mutableStateOf(IntSize.Zero) }
        val gyroHomography = com.hereliesaz.graffitixr.feature.ar.rememberOverlayGyroCompensation(
            active = overlayCameraShowing && mainUiState.isOverlayGyroActive,
            cameraController = cameraController,
            viewWidth = overlayViewSize.width,
            viewHeight = overlayViewSize.height,
            onRelease = { reason ->
                mainViewModel.setOverlayGyroActive(false)
                val message = when (reason) {
                    com.hereliesaz.graffitixr.feature.ar.OverlayGyroRelease.MOVED ->
                        context.getString(DesignR.string.gyro_released_moved)
                    com.hereliesaz.graffitixr.feature.ar.OverlayGyroRelease.SENSOR_UNAVAILABLE ->
                        context.getString(DesignR.string.gyro_unavailable)
                }
                com.hereliesaz.graffitixr.design.feedback.HudMessages.show(message, long = false)
            },
        )
        val gyroMatrix = remember { Matrix() }

        // Overlay's time-lapse: the frame the design layer is asked to record.
        var overlayShot by remember { mutableStateOf<OverlayShot?>(null) }
        val timelapseLayer = rememberGraphicsLayer()
        val preview = overlayPreview
        if (timelapse != null && preview != null && uiState.editorMode == EditorMode.OVERLAY) {
            OverlayTimelapseCapture(timelapse, preview, timelapseLayer) { overlayShot = it }
        }

        // Overlay draws the edited design over the camera on every device; only AR renders it GL-side.
        if (uiState.editorMode != EditorMode.AR) {
            // Per-mode whole-design adjustment: position/scale/rotate/fade and tone the entire
            // composited design as a unit for this mode (DESIGN mode is the global, unadjusted view).
            val modeAdj = if (uiState.editorMode != EditorMode.DESIGN) {
                uiState.modeAdjustments[uiState.editorMode] ?: ModeAdjustment()
            } else {
                ModeAdjustment()
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { overlayViewSize = it }
                    // Overlay ▸ Gyro's compensation, applied in SCREEN space around everything below
                    // (outside the mode adjustment's graphicsLayer), so the user's edits and Overlay
                    // adjustments are untouched and it simply falls away (null) when Gyro is off.
                    // Read in the draw phase only: per-frame updates redraw, never recompose.
                    .drawWithContent {
                        val h = if (uiState.editorMode == EditorMode.OVERLAY) gyroHomography.value else null
                        // Overlay's curtain: the band it covers is left undrawn, as AR's shader discards it.
                        val curtain = if (uiState.editorMode == EditorMode.OVERLAY) uiState.paintCurtain else com.hereliesaz.graffitixr.common.gesture.Curtain.NONE
                        fun drawMasked() {
                            if (curtain.isNone) { drawContent(); return }
                            val f = curtain.fraction.coerceIn(0f, 1f)
                            val w = size.width
                            val ht = size.height
                            val (l, t, r, b) = when (curtain.edge) {
                                com.hereliesaz.graffitixr.common.gesture.CurtainEdge.LEFT -> listOf(0f, 0f, f * w, ht)
                                com.hereliesaz.graffitixr.common.gesture.CurtainEdge.RIGHT -> listOf(w - f * w, 0f, w, ht)
                                com.hereliesaz.graffitixr.common.gesture.CurtainEdge.TOP -> listOf(0f, 0f, w, f * ht)
                                com.hereliesaz.graffitixr.common.gesture.CurtainEdge.BOTTOM -> listOf(0f, ht - f * ht, w, ht)
                            }
                            clipRect(l, t, r, b, androidx.compose.ui.graphics.ClipOp.Difference) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        // A DrawScope of its own, so the same design drawing also goes into the time-lapse.
                        fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDesign() {
                            if (h == null) {
                                drawMasked()
                            } else {
                                gyroMatrix.setValues(h)
                                drawIntoCanvas { it.nativeCanvas.save(); it.nativeCanvas.concat(gyroMatrix) }
                                drawMasked()
                                drawIntoCanvas { it.nativeCanvas.restore() }
                            }
                        }
                        val shot = overlayShot
                        if (shot != null && !shot.recorded.isCompleted) {
                            timelapseLayer.record {
                                drawImage(
                                    shot.camera,
                                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                                )
                                drawDesign()
                            }
                            shot.recorded.complete(Unit)
                        }
                        drawDesign()
                    }
                    .graphicsLayer {
                        translationX = modeAdj.offsetX
                        translationY = modeAdj.offsetY
                        scaleX = modeAdj.scale
                        scaleY = modeAdj.scale
                        // Tilt the whole design about its own width/height (X/Y) and spin about its
                        // normal (Z), so the double-tap axis cycle works in Overlay/Mockup/Trace too.
                        rotationX = modeAdj.rotationX
                        rotationY = modeAdj.rotationY
                        rotationZ = modeAdj.rotation
                        alpha = modeAdj.opacity
                        transformOrigin = TransformOrigin.Center
                        // Fade each draw instead of rendering this whole group into an offscreen
                        // buffer. The default (Auto) goes offscreen as soon as alpha < 1, which
                        // isolates the design's blend mode inside a transparent buffer: Multiply,
                        // Screen etc. then blend against nothing instead of the camera/mockup
                        // behind, so the preview stopped matching ExportManager.composite (which
                        // blends the design straight onto the background with the combined alpha).
                        // There is a single design inside, so per-draw alpha is exact.
                        compositingStrategy =
                            androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                    }
            ) {
                uiState.design?.takeIf { it.isVisible }?.let { uiState.shown(it, steps = !isExporting) }?.let { layer ->
                    androidx.compose.runtime.key(layer.id) {
                        layer.bitmap?.let { displayBmp ->
                            val imageBitmap = remember(displayBmp) { displayBmp.asImageBitmap() }
                            // Memoize the colour filter. createColorMatrix() was rebuilt on EVERY
                            // recomposition for EVERY layer — a per-frame allocation storm that makes
                            // the whole screen lag. Recompute only when the inputs actually change.
                            val colorFilter = remember(
                                layer.saturation, layer.contrast, layer.brightness,
                                layer.colorBalanceR, layer.colorBalanceG, layer.colorBalanceB,
                                layer.isInverted, modeAdj.saturation, modeAdj.contrast,
                                modeAdj.brightness, modeAdj.isInverted
                            ) {
                                ColorFilter.colorMatrix(
                                    createColorMatrix(
                                        saturation = layer.saturation * modeAdj.saturation,
                                        contrast = layer.contrast * modeAdj.contrast,
                                        brightness = layer.brightness + modeAdj.brightness,
                                        colorBalanceR = layer.colorBalanceR,
                                        colorBalanceG = layer.colorBalanceG,
                                        colorBalanceB = layer.colorBalanceB,
                                        isInverted = layer.isInverted != modeAdj.isInverted
                                    )
                                )
                            }
                            // Offscreen compositing forces a full-screen offscreen buffer + extra pass
                            // per layer, every frame. It's only needed to isolate a non-default blend
                            // mode; for normal (SrcOver) layers, Auto avoids that cost.
                            val needsOffscreen =
                                layer.blendMode != androidx.compose.ui.graphics.BlendMode.SrcOver
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = null,
                                colorFilter = colorFilter,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        translationX = layer.offset.x
                                        translationY = layer.offset.y
                                        scaleX = layer.scale
                                        scaleY = layer.scale
                                        rotationX = layer.rotationX
                                        rotationY = layer.rotationY
                                        rotationZ = layer.rotationZ
                                        alpha = layer.opacity
                                        transformOrigin = TransformOrigin.Center
                                        blendMode = layer.blendMode
                                        compositingStrategy = if (needsOffscreen)
                                            androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                        else
                                            androidx.compose.ui.graphics.CompositingStrategy.Auto
                                    },
                                contentScale = ContentScale.Fit
                            )
                        }
                    }
                }
            }
        }

        val isGuest = arUiState.coopRole == com.hereliesaz.graffitixr.common.model.CoopRole.GUEST
        val isOutlining = arUiState.outline.active && uiState.editorMode == EditorMode.AR

        // The finger's path while circling the Doodle (see detectCircleOrTap).
        var lassoPoints by remember { mutableStateOf<List<androidx.compose.ui.geometry.Offset>>(emptyList()) }
        // The stroke clears once the capture is requested (or cancelled), so none lingers over the next one.
        LaunchedEffect(isWaitingForTap) { lassoPoints = emptyList() }
        // The loop that was taken (stroke, loop), shown for about 400 ms after release, fading out.
        var takenLoop by remember {
            mutableStateOf<Pair<List<androidx.compose.ui.geometry.Offset>, List<androidx.compose.ui.geometry.Offset>>?>(null)
        }
        val takenAlpha = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(takenLoop) {
            if (takenLoop != null) {
                takenAlpha.snapTo(1f)
                takenAlpha.animateTo(0f, androidx.compose.animation.core.tween(400))
                takenLoop = null
            }
        }
        if (isCameraActive) {
            Box(
                modifier = Modifier
                    // "?" explains the camera view and swallows the gesture.
                    .helped(
                        when {
                            isWaitingForTap -> HelpTopic.CANVAS_CAPTURE
                            isOutlining -> HelpTopic.CANVAS_EDGES
                            isPaintStage -> HelpTopic.CANVAS_PAINT
                            else -> HelpTopic.CANVAS_MOVE
                        }
                    )
                    .fillMaxSize()
                    .then(
                        // The curtain is pulled from a side edge, which is also the system Back swipe.
                        // Android honours at most 200 dp of exclusion per edge.
                        if (hasCurtainGesture(uiState.editorMode, if (isPaintStage) com.hereliesaz.graffitixr.common.model.Stage.PAINT else null)) {
                            Modifier
                                .systemGestureExclusion { it.edgeRect(edgeWidthPx, edgeHeightPx, left = true) }
                                .systemGestureExclusion { it.edgeRect(edgeWidthPx, edgeHeightPx, left = false) }
                        } else Modifier
                    )
                    .pointerInput(isOverlayMode, isTouchLocked) {
                        // Overlay: a drag that starts at a screen edge pulls the curtain along that axis, as in Paint. A
                        // touch anywhere else is left alone, so the design still moves under the finger.
                        if (!isOverlayMode || isTouchLocked) return@pointerInput
                        val zone = 24.dp.toPx()
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val x0 = down.position.x
                            val y0 = down.position.y
                            val edge = when {
                                x0 < zone -> com.hereliesaz.graffitixr.common.gesture.CurtainEdge.LEFT
                                x0 > w - zone -> com.hereliesaz.graffitixr.common.gesture.CurtainEdge.RIGHT
                                y0 < zone -> com.hereliesaz.graffitixr.common.gesture.CurtainEdge.TOP
                                y0 > h - zone -> com.hereliesaz.graffitixr.common.gesture.CurtainEdge.BOTTOM
                                else -> return@awaitEachGesture
                            }
                            curtainTouch.set(true)
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) { ch.consume(); break }
                                    val f = when (edge) {
                                        com.hereliesaz.graffitixr.common.gesture.CurtainEdge.LEFT -> ch.position.x / w
                                        com.hereliesaz.graffitixr.common.gesture.CurtainEdge.RIGHT -> (w - ch.position.x) / w
                                        com.hereliesaz.graffitixr.common.gesture.CurtainEdge.TOP -> ch.position.y / h
                                        com.hereliesaz.graffitixr.common.gesture.CurtainEdge.BOTTOM -> (h - ch.position.y) / h
                                    }.coerceIn(0f, 1f)
                                    editorViewModel.onPaintCurtainChanged(
                                        com.hereliesaz.graffitixr.common.gesture.Curtain(edge, f)
                                    )
                                    ch.consume()
                                }
                            } finally {
                                curtainTouch.set(false)
                            }
                        }
                    }
                    .pointerInput(isPaintStage, isTouchLocked) {
                        // Paint: vertical drag = opacity, edge drag = curtain; any touch shows the tray, which hides when left alone.
                        if (!isPaintStage || isTouchLocked) return@pointerInput
                        val cfg = com.hereliesaz.graffitixr.common.gesture.PaintGestureConfig(pxPerDp = density)
                        var g = com.hereliesaz.graffitixr.common.gesture.PaintGestureState()
                        val tapSlop = viewConfiguration.touchSlop
                        // One opacity drag is one undo step, saved and shared when it ends.
                        var opacityStarted = false
                        fun push(r: com.hereliesaz.graffitixr.common.gesture.PaintGestureResult) {
                            g = r.state
                            r.opacity?.let {
                                if (!opacityStarted) {
                                    opacityStarted = true
                                    editorViewModel.onAdjustmentStart()
                                }
                                editorViewModel.onPlacementOpacityChanged(it)
                            }
                            r.curtain?.let { editorViewModel.onPaintCurtainChanged(it) }
                            if (r.openTray) editorViewModel.onPaintTrayRequested()
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            editorViewModel.onPaintTouch(true)
                            opacityStarted = false
                            // Also runs when the gesture is cancelled (stage change, freeze).
                            try {
                                g = g.copy(
                                    curtain = editorViewModel.uiState.value.paintCurtain,
                                    opacity = editorViewModel.uiState.value.modeAdjustments[EditorMode.AR]?.opacity ?: 1f,
                                )
                                push(com.hereliesaz.graffitixr.common.gesture.PaintGestureReducer.reduce(
                                    g, com.hereliesaz.graffitixr.common.gesture.PaintGestureInput.Down(
                                        down.position.x, down.position.y, size.width.toFloat(), size.height.toFloat()), cfg))
                                // A short touch that stays put is a tap: in Learning, on a line.
                                var tap = true
                                while (true) {
                                    val ev = withTimeoutOrNull(com.hereliesaz.graffitixr.common.gesture.PaintGestureConfig.HOLD_MS) {
                                        awaitPointerEvent()
                                    }
                                    if (ev == null) {
                                        tap = false
                                        push(com.hereliesaz.graffitixr.common.gesture.PaintGestureReducer.reduce(
                                            g, com.hereliesaz.graffitixr.common.gesture.PaintGestureInput.HoldElapsed, cfg))
                                        continue
                                    }
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if ((ch.position - down.position).getDistance() > tapSlop) tap = false
                                    if (!ch.pressed) {
                                        ch.consume()
                                        if (tap) onTapLine(editorViewModel, down.position, size)
                                        break
                                    }
                                    push(com.hereliesaz.graffitixr.common.gesture.PaintGestureReducer.reduce(
                                        g, com.hereliesaz.graffitixr.common.gesture.PaintGestureInput.Move(ch.position.x, ch.position.y), cfg))
                                    ch.consume()
                                }
                                push(com.hereliesaz.graffitixr.common.gesture.PaintGestureReducer.reduce(
                                    g, com.hereliesaz.graffitixr.common.gesture.PaintGestureInput.Up, cfg))
                            } finally {
                                if (opacityStarted) editorViewModel.onAdjustmentEnd()
                                editorViewModel.onPaintTouch(false)
                            }
                        }
                    }
                    .pointerInput(uiState.design?.id, isImageLocked, isWaitingForTap, isTouchLocked, isGuest, uiState.editorMode, isOutlining, isPaintStage) {
                        // The outline is placed with the capture button, not screen taps: swallow them.
                        if (isOutlining || isPaintStage) return@pointerInput
                        // Guests edit too since co-op v4: their edits are sent to the host. Target
                        // capture stays host-only (below).

                        // Outside Design there is only ONE layer (the whole design), so transform
                        // gestures always edit the mode adjustment — no "Layer" toggle. This isn't gated
                        // by the active layer's image lock, so double-tap to cycle the rotation axis works
                        // even while the artwork is locked for painting.
                        val editingMode = uiState.editorMode != EditorMode.DESIGN
                        if (isWaitingForTap) {
                            // Not for a guest: a new target would re-anchor only this device, and no
                            // Op carries that, so the peers' spatial frames would split.
                            if (!isGuest) {
                                // Circle the Doodle: a closed lasso's centroid is the capture "tap" and its
                                // polygon limits the marks kept; a plain tap (or a drag that is not a
                                // circle) behaves exactly as the old tap did.
                                detectCircleOrTap(
                                    onPoints = { pts -> lassoPoints = pts },
                                    onLoop = { stroke, loop -> takenLoop = stroke to loop },
                                    onCapture = { nx, ny, polygon ->
                                        // The pixel size lets standalone undo the FILL_CENTER preview
                                        // crop; this Box and CameraPreview both fill the same screen.
                                        arViewModel.onScreenTap(nx, ny, size.width, size.height, polygon)
                                    },
                                )
                            }
                        } else if (!isTouchLocked && (editingMode || !isImageLocked)) {
                            detectTapGestures(
                                onDoubleTap = { editorViewModel.onCycleRotationAxis() },
                                // A plain tap no longer creates an AR target. Target creation only
                                // happens while the Target button is selected (isWaitingForTap):
                                // once a target is accepted the user must re-select that button to
                                // make another, and the active layer takes over screen gestures.
                                onTap = {
                                    editorViewModel.onDismissPanel()
                                    onTapLine(editorViewModel, it, size)
                                }
                            )
                        }
                    }
                    .pointerInput(uiState.design?.id, isImageLocked, isWaitingForTap, isTouchLocked, isGuest, uiState.editorMode, isOutlining, isPaintStage) {
                        // While measuring, a drag must not also move the artwork it is measuring under.
                        if (isOutlining || isPaintStage) return@pointerInput
                        // Outside Design the whole design is the single layer, so transform gestures
                        // always drive the mode adjustment instead of a per-layer transform.
                        val editingMode = uiState.editorMode != EditorMode.DESIGN
                        // editingMode edits the whole design, so it isn't gated by the active layer's
                        // image lock (the mode has its own Lock via isTransformLocked, in the reducer).
                        if (!isTouchLocked && !isWaitingForTap && (editingMode || (!isImageLocked && activeLayer != null))) {
                            detectSmartOverlayGestures(
                                getValidBounds = { androidx.compose.ui.geometry.Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()) },
                                onGestureStart = { if (!curtainTouch.get()) editorViewModel.onGestureStart() },
                                onGestureEnd = { if (!curtainTouch.get()) editorViewModel.onGestureEnd() },
                                onGesture = { _, pan, zoom, rotation ->
                                    if (curtainTouch.get()) return@detectSmartOverlayGestures
                                    // Model convention: positive rotationZ is clockwise in
                                    // screen coordinates, matching Compose's graphicsLayer
                                    // (y-down, CW+) and calculateRotation()'s return value.
                                    // Pass the delta through unchanged so both slider and
                                    // gesture yield the same visual direction in Design/Mockup/
                                    // Overlay/Trace. The AR renderer alone rotates around a
                                    // camera-facing +Z (CCW+ in OpenGL/right-handed convention),
                                    // so the sign flip lives there (see the LaunchedEffect that
                                    // pushes overlayRotationDeg to the renderer).
                                    val turn = rotation
                                    if (editingMode) {
                                        // In AR the overlay lives on the wall in meters, so convert
                                        // the screen-pixel drag to in-plane meters. Local +X on the
                                        // wall is camera-right (matches screen +X), local +Y is
                                        // wall-up (opposite screen +Y), so x passes through and y
                                        // is negated so the artwork follows the finger.
                                        val adjustedPan = if (uiState.editorMode == EditorMode.AR) {
                                            val mpp = rendererRef.value?.currentMetersPerPixel
                                                ?: standaloneArUnitsPerPixel
                                            androidx.compose.ui.geometry.Offset(pan.x * mpp, -pan.y * mpp)
                                        } else pan
                                        editorViewModel.onModeTransformGesture(uiState.editorMode, adjustedPan, zoom, turn)
                                    } else {
                                        editorViewModel.onTransformGesture(pan, zoom, turn)
                                    }
                                }
                            )
                        }
                    }
            ) {}
            // The lasso being drawn; empty (nothing drawn) outside Doodle capture and after release.
            if (isWaitingForTap) CircleLassoOverlay(lassoPoints)
            // After release: the loop that was taken, highlighted, fading (outside the waiting gate, since
            // the capture clears it at once).
            takenLoop?.let { (stroke, loop) -> CircleLoopHighlight(stroke, loop, takenAlpha.value) }
        }

        if (uiState.isLoading && !isExporting) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                com.hereliesaz.graffitixr.design.components.GxrYieldBar(progress = null, width = 160.dp)
            }
        }

    }
}

/** A tap on the picture while Learning shows its lines: the line under the finger is drawn instead. */
private fun onTapLine(
    viewModel: EditorViewModel,
    at: androidx.compose.ui.geometry.Offset,
    view: IntSize,
) {
    val point = linePixel(viewModel, at, view) ?: return
    viewModel.onLineTapped(point.first, point.second)
}

/** A contact on the locked Trace screen: the lines follow it. */
internal fun onTraceContact(
    viewModel: EditorViewModel,
    id: Long,
    at: androidx.compose.ui.geometry.Offset,
    view: IntSize,
    down: Boolean,
) {
    val point = linePixel(viewModel, at, view) ?: return
    viewModel.onTraceTouch(id, point.first, point.second, down)
}

/** The picture pixel under screen point [at], while Learning shows its lines. */
private fun linePixel(
    viewModel: EditorViewModel,
    at: androidx.compose.ui.geometry.Offset,
    view: IntSize,
): Pair<Float, Float>? {
    val state = viewModel.uiState.value
    if (!state.linesShowing || view.width <= 0 || view.height <= 0) return null
    val art = state.stepLineArt ?: return null
    val design = state.design ?: return null
    return if (state.editorMode == EditorMode.AR) {
        val (u, v) = com.hereliesaz.graffitixr.feature.ar.rendering.ScreenQuad.textureAt(
            2f * at.x / view.width - 1f, 1f - 2f * at.y / view.height,
        ) ?: return null
        LineHit.fromTexture(u, v, art.width, art.height, design.rotationZ)
    } else {
        val mode = state.modeAdjustments[state.editorMode] ?: com.hereliesaz.graffitixr.common.model.ModeAdjustment()
        LineHit.fromScreen(
            at.x, at.y, view.width.toFloat(), view.height.toFloat(), art.width, art.height,
            LineHit.FlatTransform(design.offset.x, design.offset.y, design.scale, design.rotationZ),
            LineHit.FlatTransform(mode.offsetX, mode.offsetY, mode.scale, mode.rotation),
        ) ?: return null
    }
}

/**
 * The layer as the painting guide sees it: the artwork itself, at full opacity and neutral tone.
 * Tone and opacity are how the overlay looks on screen. Baked into the guide, a faint overlay
 * would weight every grid cell to zero and hold progress at 0%.
 */
internal fun guideLayer(layer: Layer): Layer = layer.copy(
    opacity = 1f,
    brightness = 0f,
    contrast = 1f,
    saturation = 1f,
    colorBalanceR = 1f,
    colorBalanceG = 1f,
    colorBalanceB = 1f,
    isInverted = false,
)

/**
 * Composites the visible layers into the AR wall texture.
 *
 * [modeAdj] is the whole-design ModeAdjustment for AR (from `uiState.modeAdjustments[EditorMode.AR]`).
 * Its geometric fields (offset/scale/rotation) are applied by the renderer on the quad, so this
 * function only consumes its tone fields — brightness / contrast / saturation / opacity / isInverted
 * — and folds them into the per-layer ColorMatrix and paint alpha exactly the way the Design/Overlay/
 * Mockup/Trace paths do it (see the `graphicsLayer{alpha}` + per-Image ColorFilter block above).
 * Passing null means "no whole-design tone" (Design mode baseline).
 */
internal fun compositeShownDesignForAr(
    uiState: EditorUiState,
    design: Layer,
    steps: Boolean,
    modeAdj: ModeAdjustment?,
): AndroidBitmap {
    val shown = uiState.shown(design, steps)
    return try {
        compositeDesignForAr(shown, modeAdj)
    } catch (e: OutOfMemoryError) {
        // Only the full-resolution copy is large enough to be worth retrying without.
        if (shown.bitmap !== uiState.fullResBitmap(design)) throw e
        timber.log.Timber.w(e, "Not enough memory for the full-resolution overlay")
        compositeDesignForAr(design, modeAdj)
    }
}

internal fun compositeDesignForAr(design: Layer?, modeAdj: ModeAdjustment? = null): AndroidBitmap {
    val layers = listOfNotNull(design)
    if (layers.isEmpty()) return createBitmap(1, 1, AndroidBitmap.Config.ARGB_8888)

    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    // -Float.MAX_VALUE, not Float.MIN_VALUE (the smallest *positive* float): a layer panned into
    // negative screen coordinates would otherwise never update max, undersizing the composite.
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE

    for (layer in layers) {
        val bmp = layer.bitmap ?: continue
        val halfW = bmp.width / 2f * layer.scale
        val halfH = bmp.height / 2f * layer.scale
        // The layer is drawn rotated about its center, so the composite must be sized to the ROTATED
        // bounding box. Using the unrotated half-extents here undersized the canvas and clipped the
        // corners of any rotated layer.
        val rad = Math.toRadians(layer.rotationZ.toDouble())
        val cos = kotlin.math.abs(kotlin.math.cos(rad)).toFloat()
        val sin = kotlin.math.abs(kotlin.math.sin(rad)).toFloat()
        val rotHalfW = halfW * cos + halfH * sin
        val rotHalfH = halfW * sin + halfH * cos
        val left = layer.offset.x - rotHalfW
        val top = layer.offset.y - rotHalfH
        val right = layer.offset.x + rotHalfW
        val bottom = layer.offset.y + rotHalfH

        if (left < minX) minX = left
        if (top < minY) minY = top
        if (right > maxX) maxX = right
        if (bottom > maxY) maxY = bottom
    }

    val rawWidth = (maxX - minX).coerceAtLeast(1f)
    val rawHeight = (maxY - minY).coerceAtLeast(1f)

    // Cap the composite size: a zoomed-in (large layer.scale) or far-panned layer can otherwise
    // request a multi-hundred-MB ARGB_8888 bitmap and OOM. Downscale proportionally past the cap so
    // the result still fits as an overlay texture; downscale == 1 leaves the common case untouched.
    val maxDim = 4096f
    val downscale = minOf(1f, maxDim / rawWidth, maxDim / rawHeight)
    val width = (rawWidth * downscale).toInt().coerceAtLeast(1)
    val height = (rawHeight * downscale).toInt().coerceAtLeast(1)

    val result = createBitmap(width, height, AndroidBitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    // Layer matrices are built in raw composite coordinates; this maps them into the capped bitmap.
    canvas.scale(downscale, downscale)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Whole-design tone/opacity. Defaults leave the layer's own values untouched (multiply-by-1,
    // add-0, XOR-false) so a null modeAdj degrades cleanly to the original per-layer behaviour.
    val modeSaturation = modeAdj?.saturation ?: 1f
    val modeContrast = modeAdj?.contrast ?: 1f
    val modeBrightness = modeAdj?.brightness ?: 0f
    val modeOpacity = modeAdj?.opacity ?: 1f
    val modeInvert = modeAdj?.isInverted ?: false

    for (layer in layers) {
        val bmp = layer.bitmap ?: continue
        // This composite runs on Dispatchers.Default; the bitmap could be recycled on the main
        // thread (design replaced, mode transition) after we captured our reference but before
        // the draw. Skip a recycled bitmap instead of crashing with
        // "Canvas: trying to use a recycled bitmap".
        if (bmp.isRecycled) continue
        // Whole-design opacity multiplies the per-layer alpha, matching Design's outer
        // `graphicsLayer { alpha = modeAdj.opacity }` wrapping the per-Image `alpha = layer.opacity`.
        val combinedAlpha = (layer.opacity * modeOpacity).coerceIn(0f, 1f)
        paint.alpha = (combinedAlpha * 255).toInt()
        val cm = createColorMatrix(
            // Design mode composes per-layer × whole-design for sat/contrast (multiplicative),
            // brightness (additive), invert (XOR). Mirror that exactly, so the wall texture matches
            // what the user sees in Design mode.
            saturation = layer.saturation * modeSaturation,
            contrast = layer.contrast * modeContrast,
            brightness = layer.brightness + modeBrightness,
            colorBalanceR = layer.colorBalanceR,
            colorBalanceG = layer.colorBalanceG,
            colorBalanceB = layer.colorBalanceB,
            isInverted = layer.isInverted != modeInvert
        )
        paint.colorFilter = android.graphics.ColorMatrixColorFilter(
            android.graphics.ColorMatrix(cm.values)
        )
        val matrix = Matrix()
        matrix.postTranslate(-bmp.width / 2f, -bmp.height / 2f)
        matrix.postScale(layer.scale, layer.scale)
        matrix.postRotate(layer.rotationZ)
        matrix.postTranslate(layer.offset.x - minX, layer.offset.y - minY)
        canvas.drawBitmap(bmp, matrix, paint)
    }
    return result
}

/**
 * The CameraX flashlight, re-asserted on every return to the screen. CameraX drops the torch when the
 * camera closes and refuses a request until the camera has reopened, so it is asked again for a few
 * seconds.
 */
@Composable
private fun KeepTorch(controller: androidx.camera.view.LifecycleCameraController, on: Boolean) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(controller, on, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            controller.enableTorch(on)
            if (on) repeat(TORCH_RETRIES) {
                kotlinx.coroutines.delay(TORCH_RETRY_MS)
                if (controller.torchState.value != androidx.camera.core.TorchState.ON) controller.enableTorch(true)
            }
        }
    }
}

private const val TORCH_RETRIES = 10
private const val TORCH_RETRY_MS = 300L

/** The middle 200 dp of a side edge, 24 dp deep (the curtain's edge zone), taken from the Back swipe. */
private fun androidx.compose.ui.layout.LayoutCoordinates.edgeRect(width: Float, height: Float, left: Boolean): androidx.compose.ui.geometry.Rect {
    val w = size.width.toFloat()
    val h = size.height.toFloat()
    val top = ((h - height) / 2f).coerceAtLeast(0f)
    return androidx.compose.ui.geometry.Rect(
        left = if (left) 0f else w - width, top = top,
        right = if (left) width else w, bottom = (top + height).coerceAtMost(h),
    )
}

/** Squares across the design's shorter side. */
private const val GRID_CELLS = 4

/**
 * Where the grid's lines fall along a side [length] pixels long, for square cells [cell] pixels wide:
 * from one edge to the other, the last cell being whatever remains.
 */
internal fun gridLines(length: Int, cell: Float): List<Float> {
    if (length <= 0 || cell <= 0f) return emptyList()
    val inner = generateSequence(cell) { it + cell }.takeWhile { it < length - cell * 0.01f }.toList()
    return listOf(0f) + inner + length.toFloat()
}

/**
 * The classic scaling grid: equal squares over the whole design, scaling with it on the wall. White on a
 * black edge, so it reads over any picture. A copy; the design itself, and what tracking and progress
 * are registered from, are left alone.
 */
private fun AndroidBitmap.withDesignGrid(show: Boolean): AndroidBitmap {
    if (!show || width < GRID_CELLS || height < GRID_CELLS) return this
    val out = copy(AndroidBitmap.Config.ARGB_8888, true)
    val canvas = android.graphics.Canvas(out)
    val cell = minOf(width, height) / GRID_CELLS.toFloat()
    val line = (minOf(width, height) / 300f).coerceAtLeast(1f)
    val paint = android.graphics.Paint()
    for ((color, stroke) in listOf(android.graphics.Color.BLACK to line * 3f, android.graphics.Color.WHITE to line)) {
        paint.color = color
        paint.strokeWidth = stroke
        for (x in gridLines(width, cell)) canvas.drawLine(x, 0f, x, height.toFloat(), paint)
        for (y in gridLines(height, cell)) canvas.drawLine(0f, y, width.toFloat(), y, paint)
    }
    return out
}
